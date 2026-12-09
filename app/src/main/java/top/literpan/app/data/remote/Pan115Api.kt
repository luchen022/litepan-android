package top.literpan.app.data.remote

import android.util.Log
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 115 Open API 客户端。
 *
 * 关键行为对齐 LitePan 源码：
 * - 请求统一带 Bearer 令牌与浏览器 UA（transport.go:102-117）
 * - 收到 401 时刷新一次令牌后重试原请求（transport.go:69-85）
 * - 业务错误码映射：406 限流、430004 不存在（transport.go:231-245）
 */
class Pan115Api(
    private val throttle: RequestThrottle = RequestThrottle(),
    private val userAgentProvider: () -> String,
    private val tokenProvider: () -> String?,
    private val onTokenExpired: suspend () -> String?,
    /**
     * 诊断日志出口。上传这类问题在 release 包没法看 logcat，
     * 需要写进用户能翻到的文件里。null 表示不记录。
     */
    private val logSink: ((String) -> Unit)? = null,
) {

    private val moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // ---------------------------------------------------------------- 目录

    /**
     * 列目录。
     *
     * 115 的响应结构是：{ "state": true, "count": 3, "data": [ ... ] }
     * **count 与 data 和 state 同级**，不是嵌在 data 对象里。
     * 依据：LitePan 把整个响应体直接 Unmarshal 进 listPageResp{Count, Data}
     * （drivers/115_Open/transport.go:130-136 + models.go:12-15）。
     */
    suspend fun listFiles(
        cid: String,
        limit: Int,
        offset: Int,
        showDir: Boolean = true,
    ): Pan115ListPage {
        val query = "cid=${enc(cid)}&limit=$limit&offset=$offset&show_dir=${if (showDir) 1 else 0}"
        val raw = request("GET", Pan115Protocol.PATH_LIST, query, null)
        val page = decode<ListPageResponse>(raw)
        if (page == null) {
            Log.w(TAG, "listFiles 解析失败 cid=$cid raw=${raw.take(200)}")
            return Pan115ListPage()
        }
        Log.d(
            TAG,
            "listFiles cid=$cid offset=$offset count=${page.count} got=${page.data?.size ?: 0}"
        )
        return Pan115ListPage(
            count = page.count,
            data = page.data.orEmpty(),
        )
    }

    /** 递归列目录：按 300 / 600 / 1000 递进分页（driver.go:120-196）。 */
    suspend fun listFilesAll(cid: String, showDir: Boolean = true): List<Pan115FileEntry> {
        val out = mutableListOf<Pan115FileEntry>()
        var offset = 0
        var pageNum = 0
        var total = 0L
        var fetched = 0
        while (true) {
            pageNum++
            val limit = when (pageNum) {
                1 -> Pan115Protocol.PAGE_FIRST
                2 -> Pan115Protocol.PAGE_SECOND
                else -> Pan115Protocol.PAGE_FOLLOW
            }
            val page = listFiles(cid, limit, offset, showDir)
            if (pageNum == 1) total = page.count
            if (page.data.isEmpty()) break
            out += page.data.filterNot { it.isTrashed }
            // offset 必须按实际请求到的条数推进，不能按过滤后的数量
            fetched += page.data.size
            offset += page.data.size
            if (total > 0 && fetched >= total) break
            if (page.data.size < limit) break
            if (out.size >= MAX_RECURSIVE_ITEMS) break
        }
        Log.d(TAG, "listFilesAll cid=$cid total=$total returned=${out.size}")
        return out
    }

    suspend fun getFileInfo(fileId: String): Pan115FileEntry? {
        val raw = request("GET", Pan115Protocol.PATH_FILE_INFO, "file_id=${enc(fileId)}", null)
        // 该接口可能返回对象或单元素数组，两种都试
        decode<FileInfoEnvelope>(raw)?.data?.let { return it }
        val listType = Types.newParameterizedType(List::class.java, Pan115FileEntry::class.java)
        val list = decodeWith<List<Pan115FileEntry>>(raw, listType)
        return list?.firstOrNull()
    }

    suspend fun getUserInfo(): Pan115UserInfo {
        val raw = request("GET", Pan115Protocol.PATH_USER_INFO, null, null)
        val v = decode<UserInfoEnvelope>(raw)?.data ?: return Pan115UserInfo()
        return Pan115UserInfo(
            userId = v.userId,
            userName = v.userName,
            usedBytes = v.rtSpaceInfo?.allUse?.size ?: 0L,
            totalBytes = v.rtSpaceInfo?.allTotal?.size ?: 0L,
            vipName = v.vipInfo?.levelName.orEmpty(),
        )
    }

    // ---------------------------------------------------------------- 直链

    /**
     * 取直链。UA 必须与实际播放的 UA 一致，否则 115 会拒绝（ops.go:54-75）。
     */
    suspend fun resolveDownloadUrl(
        pickCode: String,
        ua: String?,
        fileName: String = "",
    ): Pan115DownloadInfo {
        val form = FormBody.Builder().add("pick_code", pickCode).build()
        val raw = request("POST", Pan115Protocol.PATH_DOWNLOAD, null, form, extraUa = ua)
        return parseDownloadPayload(raw, fileName)
    }

    // ---------------------------------------------------------------- 写操作

    suspend fun deleteFiles(fileIds: List<String>) {
        request("POST", Pan115Protocol.PATH_DELETE, null, idsForm("file_ids", fileIds))
    }

    suspend fun moveFiles(fileIds: List<String>, toCid: String) {
        val form = FormBody.Builder()
            .add("file_ids", fileIds.joinToString(","))
            .add("to_cid", toCid)
            .build()
        request("POST", Pan115Protocol.PATH_MOVE, null, form)
    }

    suspend fun copyFiles(fileIds: List<String>, pid: String) {
        val form = FormBody.Builder()
            .add("file_id", fileIds.joinToString(","))
            .add("pid", pid)
            .add("nodupli", "0")
            .build()
        request("POST", Pan115Protocol.PATH_COPY, null, form)
    }

    suspend fun renameFile(fileId: String, newName: String) {
        val form = FormBody.Builder()
            .add("file_id", fileId)
            .add("file_name", newName)
            .build()
        request("POST", Pan115Protocol.PATH_RENAME, null, form)
    }

    suspend fun createFolder(pid: String, name: String): String? {
        val form = FormBody.Builder()
            .add("pid", pid)
            .add("file_name", name)
            .build()
        val raw = request("POST", Pan115Protocol.PATH_MKDIR, null, form)
        val v = decode<MkdirEnvelope>(raw)?.data
        return v?.cid?.ifBlank { null } ?: v?.fileId?.ifBlank { null }
    }

    // ---------------------------------------------------------------- 上传

    /**
     * 上传初始化：提交 SHA1 与 preid（前 128KB 的 SHA1），让 115 判断能否秒传。
     *
     * status 语义（OpenList drivers/115_open/driver.go:Put）：
     * - 2      → 命中秒传，file_id 已经有值，不用传字节
     * - 6/7/8  → 需要二次校验，按 sign_check 的区间算局部 SHA1 再 init 一次
     * - 其它   → 正常上传
     *
     * SHA1 必须**大写**，这是 115 的要求，小写会一直判为未命中。
     */
    suspend fun uploadInit(
        target: String,
        fileName: String,
        size: Long,
        sha1: String,
        preid: String,
        signKey: String? = null,
        signVal: String? = null,
    ): Pan115UploadInit? {
        // target 必须是 U_1_<目录id> 格式。U_1_ 是固定前缀，
        // 后面的数字是目录 id（根目录用 0）。
        // 直接传裸目录 id 会被 115 拒绝 —— 这是「115 API 错误」的来源。
        val normalizedTarget = when {
            target.startsWith("U_1_") -> target
            target.isBlank() -> "U_1_0"
            else -> "U_1_$target"
        }
        val builder = FormBody.Builder()
            .add("target", normalizedTarget)
            .add("file_name", fileName)
            .add("file_size", size.toString())
            .add("fileid", sha1.uppercase())
            .add("preid", preid.uppercase())
        if (signKey != null && signVal != null) {
            builder.add("sign_key", signKey)
            builder.add("sign_val", signVal.uppercase())
        }
        val raw = requestAllowBusinessError(
            "POST", Pan115Protocol.PATH_UPLOAD_INIT, builder.build(),
        )
        // 外层 code 是二次认证的判据（700/701/702），必须带进结果里
        val outerCode = decode<StateProbe>(raw)?.code
        val data = decode<UploadInitEnvelope>(raw)?.data
            ?: decode<Pan115UploadInit>(raw)
            ?: return null
        return data.copy(code = data.code ?: outerCode)
    }

    /**
     * 取 OSS STS 直传凭证。**不接受参数**，115 按当前账号签发。
     *
     * 必须是 **GET**。文档写「GET/POST」，但用 POST 会被拒：
     * `method post does not exist` —— 这才是真正的报错来源。
     */
    suspend fun uploadToken(): Pan115UploadToken? {
        val raw = request("GET", Pan115Protocol.PATH_UPLOAD_TOKEN, null, null)

        // 不能用固定字段名解析。115 返回的 key 命名不稳定，
        // 而且凭证可能嵌在 data / value 之类的子对象里。
        // 这里完全照 LitePan 的做法：在整个 JSON 树里按别名递归查找。
        val root = runCatching {
            moshi.adapter(Any::class.java).fromJson(raw)
        }.getOrNull()

        logSink?.invoke("get_token 响应=${raw.take(600)}")

        val token = normalizeOssToken(root)
        if (token.accessKeyId.isNullOrEmpty() || token.accessKeySecret.isNullOrEmpty()) {
            logSink?.invoke(
                "get_token 解析失败：找不到 access_key_id / access_key_secret，" +
                    "endpoint=${token.endpoint}"
            )
        }
        return token.takeIf { !it.accessKeyId.isNullOrEmpty() }
    }

    /**
     * 归一化 STS 凭证。
     *
     * 照 LitePan `normalizeOSSTokenAt` 的做法：
     * - 每个字段支持多个别名（蛇形 / 驼峰 / 首字母大写）
     * - 找不到就在整个 JSON 树里**递归一层层往下找**
     *
     * 之前写死 `access_key_id` 等字段名，115 一换命名就全空
     * —— 日志里 `ak=false sk=false` 就是这么来的。
     */
    private fun normalizeOssToken(root: Any?): Pan115UploadToken {
        fun find(node: Any?, keys: List<String>, depth: Int = 0): String? {
            val map = node as? Map<*, *> ?: return null
            for (k in keys) {
                val v = map[k]
                if (v != null && v is String && v.isNotBlank()) return v.trim()
            }
            if (depth >= 3) return null
            // 别名都没命中，往子对象里递归找（限制层数防环）
            for (v in map.values) {
                if (v is Map<*, *>) {
                    find(v, keys, depth + 1)?.let { return it }
                }
            }
            return null
        }

        val idKeys = listOf("access_key_id", "accessKeyId", "AccessKeyId")
        val secretKeys = listOf("access_key_secret", "accessKeySecret", "AccessKeySecret")
        val stKeys = listOf("security_token", "securityToken", "SecurityToken")
        val epKeys = listOf("endpoint", "endPoint", "Endpoint", "EndPoint")

        return Pan115UploadToken(
            endpoint = find(root, epKeys),
            accessKeyId = find(root, idKeys),
            accessKeySecret = find(root, secretKeys),
            securityToken = find(root, stKeys),
        )
    }

    /**
     * 直传阿里云 OSS。
     *
     * 三个必须做对的点：
     * 1. **不带 115 的 Bearer 令牌** —— OSS 用自己的 STS 签名
     * 2. 必须带 `x-oss-callback` 与 `x-oss-callback-var`，
     *    否则 OSS 收下了字节但 115 侧不会生成文件，上传等于白做
     * 3. 签名覆盖所有 x-oss-* 头，漏一个就是 SignatureDoesNotMatch
     *
     * @param init upload/init 拿到的响应（bucket / object / callback 都在这里）
     */
    suspend fun uploadToOss(
        token: Pan115UploadToken,
        init: Pan115UploadInit,
        fileBytes: ByteArray,
        fileSha1: String = "",
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = normalizeOssEndpoint(token.endpoint ?: return@runCatching false)
            val bucket = init.bucket?.trim().orEmpty()
            val objectKey = init.objectKey?.trim()?.let { it.trimStart('/') }.orEmpty()
            val accessKeyId = token.accessKeyId.orEmpty()
            val accessKeySecret = token.accessKeySecret.orEmpty()
            val securityToken = token.securityToken.orEmpty()

            if (endpoint.isEmpty() || bucket.isEmpty() || objectKey.isEmpty() ||
                accessKeyId.isEmpty() || accessKeySecret.isEmpty() || securityToken.isEmpty()
            ) {
                logSink?.invoke(
                    "凭证不完整 endpoint=$endpoint bucket=$bucket key=$objectKey " +
                        "ak=${accessKeyId.isNotEmpty()} sk=${accessKeySecret.isNotEmpty()}"
                )
                return@runCatching false
            }

            // ---- 回调信息：callback 和 callback_var 是两个独立字段
            val (callbackRaw, callbackVarRaw) = extractOssCallback(init, fileSha1)
            val callbackB64 = callbackRaw
                ?.takeIf { it.isNotEmpty() }
                ?.let { b64(it) }
                .orEmpty()
            val callbackVarB64 = callbackVarRaw
                ?.takeIf { it.isNotEmpty() }
                ?.let { b64(it) }
                .orEmpty()

            val contentType = "application/octet-stream"
            // OSS 要求 RFC 1123：`Wed, 28 Dec 2022 10:27:41 GMT`
            val date = java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US,
            ).apply {
                timeZone = java.util.TimeZone.getTimeZone("GMT")
            }.format(java.util.Date())

            // ---- CanonicalizedOSSHeaders：所有 x-oss-* 头，小写、字典序、键值间无空格
            //
            // **必须按「名称」排序，不能按「名称:值」整体字符串排序。**
            // 这是个隐蔽的坑：
            //   按名称比：x-oss-callback 是 x-oss-callback-var 的前缀，短的在前 ✓
            //   按整串比：x-oss-callback-var... 里前缀后是 '-' (0x2D)，
            //            x-oss-callback:... 里前缀后是 ':' (0x3A)，
            //            '-' < ':'，于是 -var 排到了 callback 前面 ✗
            // 顺序一错，签名必然不匹配 —— OSS 返回的 <StringToSign> 就是这个差异。
            val ossHeaderPairs = buildList {
                add("x-oss-security-token" to securityToken)
                if (callbackB64.isNotEmpty()) add("x-oss-callback" to callbackB64)
                if (callbackVarB64.isNotEmpty()) add("x-oss-callback-var" to callbackVarB64)
            }.sortedBy { it.first }

            val ossHeaders = ossHeaderPairs
                .joinToString("") { (k, v) -> "$k:$v\n" }

            // ---- CanonicalizedResource
            val resource = "/$bucket/$objectKey"

            // ---- 待签名串
            // VERB + Content-MD5 + Content-Type + Date + CanonicalizedOSSHeaders + CanonicalizedResource
            val stringToSign = listOf(
                "PUT",
                "",              // Content-MD5 空
                contentType,
                date,
                ossHeaders + resource,
            ).joinToString("\n")

            val signature = ossSignature(accessKeySecret, stringToSign)

            logSink?.invoke(
                "签名串=${stringToSign.replace("\n", "\\n")} | " +
                    "bucket=$bucket endpoint=$endpoint object=$objectKey " +
                    "ak=${accessKeyId.take(8)} sig=$signature"
            )

            // ---- 实际 URL：https://{bucket}.{host}/{object}
            // object 每一段都要 URL 编码，但 "/" 保留
            val escapedObject = objectKey.split("/").joinToString("/") {
                java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            val url = "https://$bucket.$endpoint/$escapedObject"

            val reqBuilder = Request.Builder()
                .url(url)
                .put(fileBytes.toRequestBody(contentType.toMediaType()))
                .header("Date", date)
                .header("Content-Type", contentType)
                .header("Content-Length", fileBytes.size.toString())
                .header("x-oss-security-token", securityToken)
                .header("Authorization", "OSS $accessKeyId:$signature")
            if (callbackB64.isNotEmpty()) reqBuilder.header("x-oss-callback", callbackB64)
            if (callbackVarB64.isNotEmpty()) {
                reqBuilder.header("x-oss-callback-var", callbackVarB64)
            }

            client.newCall(reqBuilder.build()).execute().use { r ->
                val body = runCatching { r.body?.string()?.take(1000) }.getOrNull()
                // **只认 200**。OSS 在回调失败时返回 203，此时字节传上去了
                // 但 115 侧没生成文件 —— 必须当失败处理，不能算成功。
                val ok = r.code == 200
                logSink?.invoke("HTTP ${r.code} url=$url 响应=$body")
                ok
            }
        }.onFailure { e ->
            logSink?.invoke("OSS 异常 ${e.javaClass.simpleName}: ${e.message}")
        }.getOrDefault(false)
    }

    /** endpoint 可能带 / 或协议前缀，统一成纯 host */
    private fun normalizeOssEndpoint(raw: String): String =
        raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')

    private fun b64(text: String): String =
        android.util.Base64.encodeToString(text.toByteArray(), android.util.Base64.NO_WRAP)

    /**
     * 从 init 响应里取 callback / callback_var。
     *
     * 按 Go 实现的逻辑逐种情况处理：
     * - callback 字段可能是字符串
     * - 可能是 `{callback, callback_var}` 对象
     * - 可能是 `{value: {callback, callback_var}}`
     * - 实在解析不出就用原始文本
     * - callback 里的 `${sha1}` 要替换成大写 SHA1
     */
    private fun extractOssCallback(
        init: Pan115UploadInit,
        fileSha1: String,
    ): Pair<String?, String?> {
        var callback: String? = null
        var callbackVar: String? = init.callbackVar

        // callback 可能是字符串，也可能是对象 —— 统一转成 JSON 文本再解析
        val raw = when (val cb = init.callbackRaw) {
            null -> null
            is String -> cb.trim().ifEmpty { null }
            else -> runCatching {
                moshi.adapter(Any::class.java).toJson(cb)
            }.getOrNull()?.trim()
        }
        if (!raw.isNullOrEmpty()) {
            // 先试对象结构（含嵌套 value）
            val inner = runCatching {
                moshi.adapter(Pan115UploadCallbackInner::class.java).fromJson(raw)
            }.getOrNull()
            val node = inner?.let { it.takeIf { n -> n.callback != null } ?: it.value }
            if (node?.callback != null || node?.callbackVar != null) {
                callback = node.callback
                if (!node.callbackVar.isNullOrEmpty()) callbackVar = node.callbackVar
            } else {
                // 退化成原始文本（Go 里也是这个兜底）
                callback = raw
            }
        }

        // 顶层 callback_var 兜底（Go 里也是这么处理的）
        if (callbackVar.isNullOrEmpty()) callbackVar = init.callbackVar
        callbackVar = callbackVar?.takeIf { it.isNotEmpty() }

        // ${sha1} 占位符替换
        if (!callback.isNullOrEmpty() && fileSha1.isNotEmpty()) {
            callback = callback.replace("\${sha1}", fileSha1)
        }
        return callback to callbackVar
    }

    private fun ossSignature(secret: String, stringToSign: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA1")
        mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(), "HmacSHA1"))
        val digest = mac.doFinal(stringToSign.toByteArray())
        return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
    }

    // ---------------------------------------------------------------- 内部

    private suspend fun request(
        method: String,
        path: String,
        query: String?,
        form: FormBody?,
        extraUa: String? = null,
    ): String = withContext(Dispatchers.IO) {
        throttle.acquire()
        val token = tokenProvider()
        try {
            execute(method, path, query, form, token, extraUa)
        } catch (e: Pan115Exception) {
            if (!e.isAuthExpired) throw e
            // 刷新一次并重试原请求
            val refreshed = onTokenExpired() ?: throw AuthExpiredException()
            throttle.acquire()
            execute(method, path, query, form, refreshed, extraUa)
        }
    }

    /**
     * 与 [request] 相同，但**不把业务失败当异常**。
     *
     * upload/init 需要二次认证时返回 state=false + code=700/701/702，
     * 调用方要拿到这个 code 和 sign_key / sign_check 继续走下去。
     * 如果这里抛异常，二次认证流程永远走不到。
     */
    private suspend fun requestAllowBusinessError(
        method: String,
        path: String,
        form: FormBody,
    ): String = withContext(Dispatchers.IO) {
        throttle.acquire()
        val token = tokenProvider()
        try {
            executeRaw(method, path, null, form, token)
        } catch (e: AuthExpiredException) {
            val refreshed = onTokenExpired() ?: throw AuthExpiredException()
            throttle.acquire()
            executeRaw(method, path, null, form, refreshed)
        }
    }

    /** 只做 HTTP 层检查，不校验响应外壳的 state */
    private fun executeRaw(
        method: String,
        path: String,
        query: String?,
        form: FormBody?,
        token: String?,
    ): String {
        val url = buildString {
            append(Pan115Protocol.BASE_URL).append(path)
            if (!query.isNullOrBlank()) append("?").append(query)
        }
        val body = form ?: if (method == "POST") FormBody.Builder().build() else null
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgentProvider())
            .header("Accept", "application/json, text/plain, */*")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        builder.method(method, body)

        val resp = try {
            client.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw RetryableException("网络请求失败：${e.message}", e)
        }
        resp.use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401) throw AuthExpiredException()
            if (text.isBlank()) throw Pan115Exception(0, "115 返回空响应")
            return text
        }
    }

    /** 返回完整响应文本（含 state/code/data 外壳），由 decode 负责取 data 段。 */
    private fun execute(
        method: String,
        path: String,
        query: String?,
        form: FormBody?,
        token: String?,
        extraUa: String?,
    ): String {
        val url = buildString {
            append(Pan115Protocol.BASE_URL).append(path)
            if (!query.isNullOrBlank()) append("?").append(query)
        }
        val body = form ?: if (method == "POST") FormBody.Builder().build() else null
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", extraUa ?: userAgentProvider())
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        builder.method(method, body)

        val resp = try {
            client.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw RetryableException("网络请求失败：${e.message}", e)
        }

        resp.use { r ->
            val text = r.body?.string().orEmpty()
            when {
                r.code == 401 -> throw AuthExpiredException()
                r.code == 429 -> throw Pan115Exception(406, "请求过于频繁，请稍后重试", isRateLimited = true)
                r.code != 200 -> throw Pan115Exception(0, "115 HTTP ${r.code}：${text.take(200)}")
                text.isBlank() -> throw Pan115Exception(0, "115 返回空响应")
            }
            // 先校验外壳 state，避免业务失败被当成成功
            val probe = runCatching { decode<StateProbe>(text) }.getOrNull()
                ?: throw Pan115Exception(0, "115 返回非 JSON：${text.take(200)}")
            if (!probe.isSuccess) {
                throw mapError(probe.code ?: 0L, probe.message.orEmpty())
            }
            return text
        }
    }

    private inline fun <reified T> decode(raw: String): T? {
        if (raw.isBlank()) return null
        return runCatching { moshi.adapter(T::class.java).fromJson(raw) }.getOrNull()
    }

    private fun <T> decodeWith(raw: String, type: java.lang.reflect.Type): T? {
        if (raw.isBlank()) return null
        return runCatching { moshi.adapter<T>(type).fromJson(raw) }.getOrNull()
    }

    private fun mapError(code: Long, msg: String): IOException {
        val message = msg.ifBlank { "未知错误" }
        return when {
            code == Pan115Protocol.CODE_NOT_FOUND ->
                Pan115Exception(code, "文件不存在（$code）：$message", isNotFound = true)
            code == Pan115Protocol.CODE_RATE_LIMITED ->
                Pan115Exception(code, "访问受限：$message", isRateLimited = true)
            code.toString().startsWith("401") ->
                Pan115Exception(code, "认证失败：$message", isAuthExpired = true)
            else -> Pan115Exception(code, "115 API 错误（$code）：$message")
        }
    }

    private fun parseDownloadPayload(raw: String, fileName: String): Pan115DownloadInfo {
        if (raw.isBlank()) throw Pan115Exception(0, "115 未返回下载数据")

        // 形态一：data 直接是 URL 字符串
        decode<DownloadStringEnvelope>(raw)?.data?.let { url ->
            if (url.startsWith("http")) return Pan115DownloadInfo(clean(url), 0, fileName)
        }

        // 形态二：data 是按 file_id 为键的对象，值内含 url
        val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        val outer = decodeWith<Map<String, Any?>>(raw, mapType)
            ?: throw Pan115Exception(0, "115 未返回有效下载链接")
        val dataNode = outer["data"] ?: outer
        val candidates = when (dataNode) {
            is Map<*, *> -> dataNode.values
            else -> listOf(dataNode)
        }
        for (value in candidates) {
            val url = extractUrl(value) ?: continue
            return Pan115DownloadInfo(
                url = clean(url),
                size = extractLong(value, "file_size") ?: 0L,
                fileName = extractString(value, "file_name") ?: fileName,
            )
        }
        throw Pan115Exception(0, "115 未返回有效下载链接")
    }

    /**
     * 下载接口的 data 层级不稳定，递归找 url 字段。
     * 实际形态可能是 { "file_id": { "url": { "url": "http..." } } }。
     */
    private fun extractUrl(value: Any?): String? {
        return when (value) {
            is String -> value.takeIf { it.startsWith("http") }
            is Map<*, *> -> {
                when (val direct = value["url"]) {
                    is String -> direct.takeIf { it.startsWith("http") }
                    is Map<*, *> -> (direct["url"] as? String)?.takeIf { it.startsWith("http") }
                    else -> value.values.mapNotNull { extractUrl(it) }.firstOrNull()
                }
            }
            else -> null
        }
    }

    private fun extractLong(value: Any?, key: String): Long? {
        val map = value as? Map<*, *> ?: return null
        return when (val v = map[key]) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }
    }

    private fun extractString(value: Any?, key: String): String? {
        val map = value as? Map<*, *> ?: return null
        return (map[key] as? String)?.trim()?.ifBlank { null }
    }

    /** 去掉直链里可能夹带的空白与反引号 */
    private fun clean(url: String): String = url.trim().trim('`').trimEnd('\u0000').trim()

    private fun idsForm(key: String, ids: List<String>): FormBody =
        FormBody.Builder().add(key, ids.joinToString(",")).build()

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    companion object {
        private const val TAG = "Pan115Api"

        /** 单次递归列举的安全上限，避免超大目录吃满内存 */
        const val MAX_RECURSIVE_ITEMS = 5000
    }
}

// ---------------------------------------------------------------- Moshi DTO

/** 通用外壳，只用来探测 state / code / message */
@JsonClass(generateAdapter = false)
data class StateProbe(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "code") val code: Long? = null,
    @Json(name = "message") val message: String? = null,
) {
    /** state 兼容 true / 1 / "true"（transport.go:205-222） */
    val isSuccess: Boolean
        get() = when (val v = state) {
            null -> true
            is Boolean -> v
            is Number -> v.toInt() == 1
            is String -> v.trim().equals("true", ignoreCase = true) || v.trim() == "1"
            else -> false
        }
}

/**
 * 列目录响应。count 与 data 和 state 同级（不是嵌在 data 里）。
 * 依据 drivers/115_Open/models.go:12-15。
 */
@JsonClass(generateAdapter = false)
data class ListPageResponse(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "count") val count: Long = 0,
    @Json(name = "data") val data: List<Pan115FileEntry>? = null,
)

@JsonClass(generateAdapter = false)
data class FileInfoEnvelope(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "data") val data: Pan115FileEntry? = null,
)

@JsonClass(generateAdapter = false)
data class DownloadStringEnvelope(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "data") val data: String? = null,
)

@JsonClass(generateAdapter = false)
data class MkdirEnvelope(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "data") val data: MkdirData? = null,
)

@JsonClass(generateAdapter = false)
data class MkdirData(
    @Json(name = "cid") val cid: String? = null,
    @Json(name = "file_id") val fileId: String? = null,
    @Json(name = "file_name") val fileName: String? = null,
)

@JsonClass(generateAdapter = false)
data class UploadInitEnvelope(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "data") val data: Pan115UploadInit? = null,
)

@JsonClass(generateAdapter = false)
data class UserInfoEnvelope(
    @Json(name = "state") val state: Any? = null,
    @Json(name = "data") val data: UserInfoData? = null,
)

@JsonClass(generateAdapter = false)
data class UserInfoData(
    @Json(name = "user_id") val userId: Long = 0,
    @Json(name = "user_name") val userName: String = "",
    @Json(name = "rt_space_info") val rtSpaceInfo: RtSpaceData? = null,
    @Json(name = "vip_info") val vipInfo: VipData? = null,
)

@JsonClass(generateAdapter = false)
data class RtSpaceData(
    @Json(name = "all_total") val allTotal: SpaceSize? = null,
    @Json(name = "all_use") val allUse: SpaceSize? = null,
)

@JsonClass(generateAdapter = false)
data class SpaceSize(
    @Json(name = "size") val size: Long = 0,
)

@JsonClass(generateAdapter = false)
data class VipData(
    @Json(name = "level_name") val levelName: String = "",
    @Json(name = "expire") val expire: Long = 0,
)
