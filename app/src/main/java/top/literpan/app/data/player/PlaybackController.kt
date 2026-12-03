package top.literpan.app.data.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.literpan.app.data.AccountRepository
import top.literpan.app.data.LibraryRepository

/**
 * 播放门面：把库条目解析成可播放 URL。
 *
 * 内置播放器走本地代理；外部播放器走直链 + headers。
 */
class PlaybackController(
    private val accounts: AccountRepository,
    private val libraries: LibraryRepository,
) {
    private var proxyServer: LocalProxyServer? = null

    /** 幂等启动代理，返回端口 */
    fun ensureProxy(): LocalProxyServer {
        proxyServer?.let { if (it.port > 0) return it }
        val server = LocalProxyServer(
            userAgentProvider = { uaCache },
            linkResolver = { entryId -> resolveLink(entryId) },
        )
        server.start()
        proxyServer = server
        return server
    }

    @Volatile
    private var uaCache: String = top.literpan.app.data.settings.SettingsStore.DEFAULT_UA

    suspend fun prepare() {
        uaCache = accounts.currentUserAgent()
    }

    fun stopProxy() {
        proxyServer?.stop()
        proxyServer = null
    }

    /** 内置播放器 URL：指向本地代理 */
    suspend fun internalUrl(entryId: String): String? {
        prepare()
        val server = ensureProxy()
        if (server.port <= 0) return null
        return "http://127.0.0.1:${server.port}/stream/$entryId"
    }

    /**
     * 解析直链。pick_code 从条目读，失效时回查文件详情。
     * UA 必须与实际播放一致（ops.go:54-75）。
     */
    suspend fun resolveLink(entryId: String): ResolvedLink? = withContext(Dispatchers.IO) {
        val entry = libraries.entry(entryId) ?: return@withContext null
        val ua = accounts.currentUserAgent()
        uaCache = ua
        val api = accounts.apiFor(entry.accountId)

        var pickCode = entry.pickCode
        if (pickCode.isNullOrBlank()) {
            // 回查详情补 pick_code
            val info = runCatching { api.getFileInfo(entry.remoteFileId) }.getOrNull()
            pickCode = info?.entryPickCode
            if (!pickCode.isNullOrBlank()) {
                // 更新本地缓存，避免下次再查
                runCatching {
                    libraries.savePickCode(entryId, pickCode)
                }
            }
        }
        if (pickCode.isNullOrBlank()) {
            libraries.markStale(entryId, true)
            return@withContext null
        }

        val info = runCatching { api.resolveDownloadUrl(pickCode, ua, entry.remoteFileName) }.getOrNull()
        if (info == null) {
            libraries.markStale(entryId, true)
            return@withContext null
        }
        libraries.markStale(entryId, false)
        ResolvedLink(url = info.url, size = info.size, fileName = info.fileName)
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
