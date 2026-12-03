package top.literpan.app.data.player

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.literpan.app.data.AccountRepository
import top.literpan.app.data.LibraryRepository
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.data.settings.SettingsStore

/**
 * 播放门面。支持两类来源：
 * - 影视库条目（走 DB 里的条目，含 pick_code 缓存）
 * - 文件页的网盘文件（直接传 accountId + 条目，登记到临时待播表）
 *
 * 内置播放器一律走本地代理；外部播放器走直链。
 */
class PlaybackController(
    private val accounts: AccountRepository,
    private val libraries: LibraryRepository,
) {
    private var proxyServer: LocalProxyServer? = null

    @Volatile
    private var uaCache: String = SettingsStore.DEFAULT_UA

    /** 文件页的临时待播目标，key 即代理 URL 里的 id */
    private val pendingTargets = mutableMapOf<String, AdHocTarget>()

    fun ensureProxy(): LocalProxyServer {
        proxyServer?.let { if (it.port > 0) return it }
        val server = LocalProxyServer(
            userAgentProvider = { uaCache },
            linkResolver = { id -> resolveAny(id) },
        )
        server.start()
        proxyServer = server
        return server
    }

    suspend fun prepare() {
        uaCache = accounts.currentUserAgent()
    }

    fun stopProxy() {
        proxyServer?.stop()
        proxyServer = null
        pendingTargets.clear()
    }

    /** 影视库条目 → 本地代理 URL */
    suspend fun internalUrl(entryId: String): String? {
        prepare()
        val server = ensureProxy()
        if (server.port <= 0) return null
        return "http://127.0.0.1:${server.port}/stream/$entryId"
    }

    /** 文件页的网盘文件 → 本地代理 URL */
    suspend fun internalUrlForFile(accountId: String, item: DirEntryEntity): String? {
        prepare()
        val server = ensureProxy()
        if (server.port <= 0) return null
        val key = "ftp_${item.itemId}"
        pendingTargets[key] = AdHocTarget(
            accountId = accountId,
            fileId = item.itemId,
            fileName = item.name,
            pickCode = item.pickCode,
        )
        return "http://127.0.0.1:${server.port}/stream/$key"
    }

    /** 解析任意 id：影视库条目或临时文件目标 */
    suspend fun resolveAny(id: String): ResolvedLink? = withContext(Dispatchers.IO) {
        pendingTargets[id]?.let { target ->
            resolveAdHoc(target)?.let { return@withContext it }
        }
        resolveLink(id)
    }

    /** 解析影视库条目直链。pick_code 缺失时回查文件详情。 */
    suspend fun resolveLink(entryId: String): ResolvedLink? = withContext(Dispatchers.IO) {
        val entry = libraries.entry(entryId) ?: return@withContext null
        val ua = accounts.currentUserAgent()
        uaCache = ua
        val api = accounts.apiFor(entry.accountId)

        var pickCode = entry.pickCode
        if (pickCode.isNullOrBlank()) {
            val info = runCatching { api.getFileInfo(entry.remoteFileId) }.getOrNull()
            pickCode = info?.entryPickCode
            if (!pickCode.isNullOrBlank()) {
                runCatching { libraries.savePickCode(entryId, pickCode!!) }
            }
        }
        if (pickCode.isNullOrBlank()) {
            libraries.markStale(entryId, true)
            Log.w("Playback", "entry=$entryId 无 pick_code，无法取直链")
            return@withContext null
        }

        val info = runCatching { api.resolveDownloadUrl(pickCode, ua, entry.remoteFileName) }.getOrNull()
        if (info == null) {
            libraries.markStale(entryId, true)
            Log.w("Playback", "entry=$entryId 取直链失败")
            return@withContext null
        }
        libraries.markStale(entryId, false)
        ResolvedLink(url = info.url, size = info.size, fileName = info.fileName)
    }

    private suspend fun resolveAdHoc(target: AdHocTarget): ResolvedLink? {
        val ua = accounts.currentUserAgent()
        uaCache = ua
        val api = accounts.apiFor(target.accountId)
        var pickCode = target.pickCode
        if (pickCode.isNullOrBlank()) {
            pickCode = runCatching { api.getFileInfo(target.fileId) }.getOrNull()?.entryPickCode
        }
        if (pickCode.isNullOrBlank()) {
            Log.w("Playback", "file=${target.fileId} 无 pick_code")
            return null
        }
        val info = runCatching { api.resolveDownloadUrl(pickCode, ua, target.fileName) }.getOrNull()
            ?: return null
        return ResolvedLink(info.url, info.size, info.fileName)
    }

    /** 外部播放器需要的请求头 */
    suspend fun externalHeaders(): Map<String, String> {
        val ua = accounts.currentUserAgent()
        return mapOf(
            "User-Agent" to ua,
            "Referer" to "https://115.com/",
            "Accept-Encoding" to "identity",
        )
    }
}

private data class AdHocTarget(
    val accountId: String,
    val fileId: String,
    val fileName: String,
    val pickCode: String?,
)
