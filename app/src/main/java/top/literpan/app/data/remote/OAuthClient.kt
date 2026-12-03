package top.literpan.app.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * OAuth 三步流程客户端。
 *
 * 安卓 App 直连官方 OAuth 服务（公网可访问，无需部署 LitePan 实例）：
 * - POST /api/oauth/start            发起授权
 * - GET  /api/oauth/status/{sid}     轮询状态
 * - POST /api/oauth/confirm-received/{sid} 确认领取
 *
 * 依据：internal/api/oauth.go:81-113、web/src/api/oauth.ts:25-38
 */
class OAuthClient(
    private val baseUrl: String = Pan115Protocol.OAUTH_BASE_URL,
) {
    private val moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun start(driverType: String = Pan115Protocol.OAUTH_DRIVER_NAME): OAuthStartResult =
        withContext(Dispatchers.IO) {
            val body = """{"driver_type":"$driverType","server_use":true}"""
                .toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("$baseUrl/api/oauth/start")
                .post(body)
                .header("Content-Type", "application/json")
                .build()
            val text = execute(req)
            val env = moshi.adapter(OAuthStartEnvelope::class.java).fromJson(text)
            if (env == null || env.success != true) {
                throw IOException(env?.message?.ifBlank { "启动 OAuth 认证失败" } ?: "启动 OAuth 认证失败")
            }
            val data = env.data ?: throw IOException("OAuth 服务未返回数据")
            val sessionId = data.sessionId
            val oauthUrl = data.oauthUrl
            if (sessionId.isNullOrBlank()) throw IOException("OAuth 服务未返回 session_id")
            if (oauthUrl.isNullOrBlank()) throw IOException("OAuth 服务未返回授权地址")
            OAuthStartResult(sessionId = sessionId, oauthUrl = oauthUrl)
        }

    suspend fun status(sessionId: String): OAuthStatusResult = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$baseUrl/api/oauth/status/$sessionId")
            .get()
            .build()
        val text = execute(req)
        val env = moshi.adapter(OAuthStatusEnvelope::class.java).fromJson(text)
        if (env == null || env.success != true) {
            throw IOException(env?.message?.ifBlank { "查询 OAuth 状态失败" } ?: "查询 OAuth 状态失败")
        }
        val data = env.data
        OAuthStatusResult(
            status = data?.status.orEmpty(),
            tokenData = data?.tokenData ?: emptyMap(),
            error = data?.error,
        )
    }

    suspend fun confirmReceived(sessionId: String) {
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$baseUrl/api/oauth/confirm-received/$sessionId")
                .post("".toRequestBody(jsonMedia))
                .header("Content-Type", "application/json")
                .build()
            runCatching { execute(req) } // 失败不致命，但不能不调
        }
    }

    /**
     * 完整授权流程：start → 用户在浏览器授权 → 轮询 → 确认。
     *
     * 轮询节奏对齐 LitePan（useOAuthAuth.ts:85,125,132）：
     * 最多 30 次，前 3 次 2 秒、4–10 次 3 秒、之后 4 秒；网络失败退避上限 10 秒。
     * status=success 后额外等 2000ms 再取字段（useOAuthAuth.ts:178-180）。
     */
    suspend fun awaitToken(
        sessionId: String,
        onStatus: (String) -> Unit = {},
    ): OAuthTokens = withContext(Dispatchers.IO) {
        var attempts = 0
        val maxAttempts = 30
        while (true) {
            if (attempts >= maxAttempts) throw IOException("OAuth 认证超时，请检查是否已完成授权")
            attempts++
            val result = try {
                status(sessionId)
            } catch (e: IOException) {
                onStatus("网络异常，正在重试…")
                delay(minOf(attempts * 2000L, 10_000L))
                continue
            }
            when (result.status) {
                "success" -> {
                    onStatus("授权成功，正在读取凭证…")
                    runCatching { confirmReceived(sessionId) }
                    // 115 特有的 2 秒等待
                    delay(2000)
                    val at = result.tokenData["access_token"].orEmpty()
                    val rt = result.tokenData["refresh_token"].orEmpty()
                    if (at.isBlank() || rt.isBlank()) {
                        throw IOException("OAuth 服务未返回有效的 access_token / refresh_token")
                    }
                    return@withContext OAuthTokens(accessToken = at, refreshToken = rt)
                }
                "error" -> throw IOException(result.error?.ifBlank { "OAuth 认证失败" } ?: "OAuth 认证失败")
                else -> {
                    onStatus("等待授权…")
                    val interval = when {
                        attempts <= 3 -> 2000L
                        attempts <= 10 -> 3000L
                        else -> 4000L
                    }
                    delay(interval)
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw IOException("OAuth 认证失败")
    }

    /** 刷新令牌。只需 refresh_token，无 client_secret（已实测 40140114 证明）。 */
    suspend fun refreshToken(refreshToken: String): OAuthTokens = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().add("refresh_token", refreshToken).build()
        val req = Request.Builder()
            .url(Pan115Protocol.PASSPORT_REFRESH_URL)
            .post(form)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("User-Agent", "")
            .build()
        val text = try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code != 200) throw RetryableException("令牌刷新失败 HTTP ${resp.code}")
                body
            }
        } catch (e: IOException) {
            throw RetryableException("令牌刷新网络异常：${e.message}", e)
        }
        val env = moshi.adapter(RefreshEnvelope::class.java).fromJson(text)
            ?: throw RetryableException("刷新响应不是合法 JSON")
        if (env.state != 1 || env.data == null) {
            throw classifyRefreshError(env.code ?: 0L, env.message.orEmpty())
        }
        val at = env.data.accessToken
        if (at.isNullOrBlank()) throw RetryableException("刷新响应缺少 access_token")
        OAuthTokens(accessToken = at, refreshToken = env.data.refreshToken?.ifBlank { refreshToken } ?: refreshToken)
    }

    private fun classifyRefreshError(code: Long, message: String): IOException = when {
        code in Pan115Protocol.REFRESH_FATAL_CODES -> AuthExpiredException(
            "刷新令牌失败（$code）：${message.ifBlank { "需重新授权" }}"
        )
        code in Pan115Protocol.REFRESH_RETRYABLE_CODES -> RetryableException(
            "刷新令牌暂时失败（$code）：$message"
        )
        message.contains("refresh_token", true) && message.contains("empty", true) ->
            AuthExpiredException("缺少 refresh_token，无法刷新")
        else -> RetryableException("刷新令牌失败（$code）：$message")
    }

    private fun execute(req: Request): String {
        val resp = try {
            client.newCall(req).execute()
        } catch (e: IOException) {
            throw IOException("OAuth 服务不可用：${e.message}", e)
        }
        resp.use {
            val text = it.body?.string().orEmpty()
            if (it.code != 200) throw IOException("OAuth 服务返回 HTTP ${it.code}")
            return text
        }
    }
}

// ---------------------------------------------------------------- DTO

data class OAuthStartResult(val sessionId: String, val oauthUrl: String)

data class OAuthStatusResult(
    val status: String,
    val tokenData: Map<String, String>,
    val error: String?,
)

data class OAuthTokens(val accessToken: String, val refreshToken: String)

@JsonClass(generateAdapter = false)
data class OAuthStartEnvelope(
    @Json(name = "success") val success: Boolean? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "data") val data: OAuthStartData? = null,
)

@JsonClass(generateAdapter = false)
data class OAuthStartData(
    @Json(name = "session_id") val sessionId: String? = null,
    @Json(name = "oauth_url") val oauthUrl: String? = null,
    @Json(name = "expires_in") val expiresIn: Int = 600,
)

@JsonClass(generateAdapter = false)
data class OAuthStatusEnvelope(
    @Json(name = "success") val success: Boolean? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "data") val data: OAuthStatusData? = null,
)

@JsonClass(generateAdapter = false)
data class OAuthStatusData(
    @Json(name = "status") val status: String? = null,
    @Json(name = "token_data") val tokenData: Map<String, String>? = null,
    @Json(name = "error") val error: String? = null,
)

@JsonClass(generateAdapter = false)
data class RefreshEnvelope(
    @Json(name = "state") val state: Int = 0,
    @Json(name = "code") val code: Long? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "data") val data: RefreshData? = null,
)

@JsonClass(generateAdapter = false)
data class RefreshData(
    @Json(name = "access_token") val accessToken: String? = null,
    @Json(name = "refresh_token") val refreshToken: String? = null,
)
