package top.literpan.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.CredentialStore
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.data.remote.AuthExpiredException
import top.literpan.app.data.remote.OAuthClient
import top.literpan.app.data.remote.OAuthTokens
import top.literpan.app.data.remote.Pan115Api
import top.literpan.app.data.remote.Pan115Exception
import top.literpan.app.data.remote.RequestThrottle
import top.literpan.app.data.remote.RetryableException
import top.literpan.app.data.settings.SettingsStore
import top.literpan.app.domain.ScanEntry

/**
 * 账号仓库。负责凭证存储、按账号构建 API 客户端、令牌刷新。
 */
class AccountRepository(
    context: Context,
    private val db: AppDatabase,
    private val credentialStore: CredentialStore,
    private val oauthClient: OAuthClient,
    private val settings: SettingsStore,
    private val throttle: RequestThrottle = RequestThrottle(),
) {
    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** UA 缓存，供同步的 tokenProvider 回调使用 */
    @Volatile
    private var cachedUserAgent: String = SettingsStore.DEFAULT_UA

    init {
        scope.launch {
            runCatching {
                settings.userAgent.collect { cachedUserAgent = it }
            }
        }
    }

    fun observeAccounts() = db.accountDao().observeAll()

    suspend fun accounts(): List<AccountEntity> = db.accountDao().getAll()

    suspend fun account(id: String): AccountEntity? = db.accountDao().get(id)

    suspend fun defaultAccount(): AccountEntity? =
        db.accountDao().getDefault() ?: db.accountDao().getAll().firstOrNull()

    /** 创建账号：拿到 token 后立即拉一次用户信息，便于列表展示。 */
    suspend fun createAccount(name: String, tokens: OAuthTokens): AccountEntity =
        withContext(Dispatchers.IO) {
            val id = java.util.UUID.randomUUID().toString()
            credentialStore.save(id, tokens.accessToken, tokens.refreshToken)
            val entity = AccountEntity(
                id = id,
                name = name.trim().ifBlank { "115 账号" },
                createdAt = System.currentTimeMillis(),
            )
            db.accountDao().upsert(entity)
            if (db.accountDao().getAll().size <= 1) {
                db.accountDao().clearDefault()
                db.accountDao().markDefault(id)
            }
            refreshProfile(id)
            db.accountDao().get(id) ?: entity
        }

    suspend fun setDefault(accountId: String) {
        db.accountDao().clearDefault()
        db.accountDao().markDefault(accountId)
    }

    /** 删除账号：连带清理凭证、目录数据、绑定的库与条目。 */
    suspend fun deleteAccount(accountId: String) = withContext(Dispatchers.IO) {
        credentialStore.clear(accountId)
        db.dirDao().clearByAccount(accountId)
        db.libraryDao().getAll()
            .filter { it.accountId == accountId }
            .forEach { lib ->
                db.libraryDao().deleteEntriesOfLibrary(lib.id)
                db.libraryDao().delete(lib.id)
            }
        db.accountDao().delete(accountId)
        if (db.accountDao().getDefault() == null) {
            db.accountDao().getAll().firstOrNull()?.let { db.accountDao().markDefault(it.id) }
        }
        apiCache.remove(accountId)
    }

    suspend fun refreshProfile(accountId: String) = withContext(Dispatchers.IO) {
        runCatching {
            val info = apiFor(accountId).getUserInfo()
            val existing = db.accountDao().get(accountId) ?: return@runCatching
            db.accountDao().upsert(
                existing.copy(
                    nickname = info.userName.ifBlank { existing.nickname.orEmpty() }.ifBlank { null },
                    vipName = info.vipName.ifBlank { null },
                    usedBytes = info.usedBytes,
                    totalBytes = info.totalBytes,
                )
            )
        }
        Unit
    }

    suspend fun refreshTokens(accountId: String): OAuthTokens? = withContext(Dispatchers.IO) {
        val rt = credentialStore.refreshToken(accountId) ?: return@withContext null
        val tokens = runCatching { oauthClient.refreshToken(rt) }.getOrNull() ?: return@withContext null
        credentialStore.save(accountId, tokens.accessToken, tokens.refreshToken)
        tokens
    }

    suspend fun hasCredentials(accountId: String): Boolean = credentialStore.hasCredentials(accountId)

    /**
     * 每个账号复用一个 API 客户端。
     *
     * 之前每次 apiFor() 都新建 Pan115Api，而它构造时会创建新的 OkHttpClient，
     * 导致连接池与线程池反复重建 —— 这是界面卡顿的主要原因之一。
     */
    private val apiCache = mutableMapOf<String, Pan115Api>()

    @Synchronized
    fun apiFor(accountId: String): Pan115Api = apiCache.getOrPut(accountId) {
        Pan115Api(
            throttle = throttle,
            userAgentProvider = { cachedUserAgent },
            tokenProvider = { credentialStore.accessToken(accountId) },
            onTokenExpired = { refreshTokens(accountId)?.accessToken },
            // 上传出问题时用户能在「诊断日志」里看到签名串和 OSS 响应
            logSink = { msg -> CrashLogger.log(appContext, "OSS", msg) },
        )
    }

    suspend fun currentUserAgent(): String = runCatching { settings.userAgent.first() }
        .getOrDefault(SettingsStore.DEFAULT_UA)
}

/** 目录仓库：持久化数据，不自动失效。 */
class DirectoryRepository(
    private val db: AppDatabase,
    private val accounts: AccountRepository,
) {
    fun observeEntries(accountId: String, parentId: String) =
        db.dirDao().observeEntries(accountId, parentId)

    suspend fun cachedEntries(accountId: String, parentId: String) =
        db.dirDao().getEntries(accountId, parentId)

    suspend fun meta(accountId: String, parentId: String) =
        db.dirDao().getMeta(accountId, parentId)

    /** 本地已知的全部目录 —— 用于重建目录树，不发网络请求 */
    suspend fun allKnownDirs(accountId: String) = db.dirDao().allDirs(accountId)

    /** 本地已知的全部文件 —— 用于统计每个目录有多少视频 */
    suspend fun allKnownFiles(accountId: String) = db.dirDao().allFiles(accountId)

    /** 列表已拉取过的目录 id —— 判断「这个目录里有什么是否已知」 */
    suspend fun listedDirIds(accountId: String) = db.dirDao().listedDirIds(accountId)

    /**
     * 本地文件名搜索。
     *
     * 只查已缓存的目录结构，**不发任何网络请求**。
     * 代价是搜不到没浏览过的目录 —— 这是刻意的取舍，
     * 文件页搜索应该是「快速找回看过的东西」，不是全盘检索。
     */
    suspend fun searchLocal(accountId: String, keyword: String, limit: Int = 200) =
        db.dirDao().searchFileNames(accountId, keyword, limit)

    /**
     * 从条目所在目录一路往上拼路径，用于搜索结果里显示它在哪里。
     *
     * 只读本地 dir_entries 表，零网络请求。
     * 遇到找不到父目录（未缓存）就停下来，不硬凑。
     */
    suspend fun pathOf(accountId: String, itemId: String, maxDepth: Int = 8): String {
        val parts = mutableListOf<String>()
        var current = db.dirDao().entryById(accountId, itemId)?.parentId
        var depth = 0
        while (!current.isNullOrBlank() && current != "0" && depth < maxDepth) {
            val parent = db.dirDao().entryById(accountId, current) ?: break
            parts.add(0, parent.name)
            current = parent.parentId
            depth++
        }
        return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
    }

    /**
     * 加载目录。默认读数据库，不发请求。
     * 只有 forceRefresh=true（用户点刷新）或 meta 为 dirty / 不存在时才请求。
     */
    suspend fun load(
        accountId: String,
        parentId: String,
        forceRefresh: Boolean,
    ): DirectoryLoadResult = withContext(Dispatchers.IO) {
        val meta = db.dirDao().getMeta(accountId, parentId)
        val cached = db.dirDao().getEntries(accountId, parentId)
        // 首次进入（meta 不存在）、用户点刷新、写操作后 dirty 时才请求网络
        val needFetch = forceRefresh || meta == null || meta.dirty
        if (!needFetch) {
            return@withContext DirectoryLoadResult(
                entries = cached,
                fromNetwork = false,
                parentName = meta?.parentName.orEmpty(),
            )
        }
        try {
            val remote = accounts.apiFor(accountId).listFilesAll(parentId)
            val mapped = remote.mapIndexed { index, e ->
                DirEntryEntity(
                    accountId = accountId,
                    parentId = parentId,
                    itemId = e.entryId,
                    name = e.entryName,
                    isDir = e.isDirectory,
                    size = e.entrySize,
                    pickCode = e.entryPickCode.ifBlank { null },
                    sha1 = e.entrySha1.ifBlank { null },
                    thumb = e.entryThumb.ifBlank { null },
                    modifiedAt = e.entryModifiedAt,
                    sortIndex = index,
                )
            }.filter { it.itemId.isNotBlank() && it.name.isNotBlank() }

            // 拉取到空结果且本地也没有旧数据时，不把它当成"干净的已知空目录"，
            // 保持 dirty 让下次进入自动重试，避免把偶发失败固化成永久空目录
            val suspiciousEmpty = mapped.isEmpty() && cached.isEmpty()
            db.dirDao().replaceEntries(accountId, parentId, "", mapped)
            if (suspiciousEmpty) {
                db.dirDao().markDirty(accountId, parentId)
            }
            DirectoryLoadResult(
                entries = mapped,
                fromNetwork = true,
                parentName = "",
                suspiciousEmpty = suspiciousEmpty,
            )
        } catch (e: Exception) {
            // 拉取失败保留已有数据，不破坏持久化内容，也不写入空 meta
            DirectoryLoadResult(
                entries = cached,
                fromNetwork = false,
                parentName = meta?.parentName.orEmpty(),
                error = describeError(e),
            )
        }
    }

    private fun describeError(e: Exception): String = when (e) {
        is Pan115Exception -> "115 错误 ${e.code}：${e.message}"
        is AuthExpiredException -> "登录已失效，请在设置页重新授权"
        is RetryableException -> "网络异常：${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    /**
     * 供扫描器 / 目录选择器使用的「缓存优先」读取。
     *
     * 规则与文件页一致：本地有该目录的干净缓存就直接用，不发请求；
     * 没有缓存或 dirty 才请求网络并写回数据库。
     *
     * 这样扫描一个大目录不会每次都把 115 全量拉一遍 ——
     * 之前扫描和选择器都直接 listFilesAll()，完全绕过缓存，
     * 重复扫描同一目录会反复触发节流（每请求 800ms）与风控。
     *
     * @return 目录条目（按 sortIndex 顺序）
     */
    suspend fun listDirCached(
        accountId: String,
        dirId: String,
        forceRefresh: Boolean = false,
    ): CachedDirResult = withContext(Dispatchers.IO) {
        val meta = db.dirDao().getMeta(accountId, dirId)
        val cached = db.dirDao().getEntries(accountId, dirId)
        val needFetch = forceRefresh || meta == null || meta.dirty

        if (!needFetch && cached.isNotEmpty()) {
            return@withContext CachedDirResult(
                entries = cached.map { it.toScanEntry() },
                fromCache = true,
            )
        }

        try {
            val remote = accounts.apiFor(accountId).listFilesAll(dirId)
            val mapped = remote.mapIndexed { index, e ->
                DirEntryEntity(
                    accountId = accountId,
                    parentId = dirId,
                    itemId = e.entryId,
                    name = e.entryName,
                    isDir = e.isDirectory,
                    size = e.entrySize,
                    pickCode = e.entryPickCode.ifBlank { null },
                    sha1 = e.entrySha1.ifBlank { null },
                    thumb = e.entryThumb.ifBlank { null },
                    modifiedAt = e.entryModifiedAt,
                    sortIndex = index,
                )
            }.filter { it.itemId.isNotBlank() && it.name.isNotBlank() }

            val suspiciousEmpty = mapped.isEmpty() && cached.isEmpty()
            db.dirDao().replaceEntries(accountId, dirId, "", mapped)
            if (suspiciousEmpty) db.dirDao().markDirty(accountId, dirId)

            CachedDirResult(entries = mapped.map { it.toScanEntry() }, fromCache = false)
        } catch (e: Exception) {
            // 请求失败时尽量退回缓存，别让扫描整体崩掉
            if (cached.isNotEmpty()) {
                CachedDirResult(entries = cached.map { it.toScanEntry() }, fromCache = true)
            } else {
                throw e
            }
        }
    }

    /** 写操作后标记 dirty，下次进入自动重新拉取。 */
    suspend fun markDirty(accountId: String, parentId: String) {
        db.dirDao().markDirty(accountId, parentId)
    }

    suspend fun clearByAccount(accountId: String) {
        db.dirDao().clearByAccount(accountId)
    }

    /**
     * 一次性修复：把"有 meta 但零条目"的目录标脏，下次进入自动重拉。
     * 旧版本在高版本首次实现时可能把接口失败写成了空目录。
     */
    suspend fun repairEmptyDirs() = withContext(Dispatchers.IO) {
        db.dirDao().markEmptyDirsDirty()
    }

    /**
     * 强制刷新单个目录：忽略缓存，直接请求 115 并覆盖写回数据库。
     * 库管理页的「刷新这个目录」用它 —— 必须是真刷新，不能读缓存。
     *
     * @return 刷新后的条目与是否有变化
     */
    suspend fun refreshDir(
        accountId: String,
        dirId: String,
    ): RefreshDirResult = withContext(Dispatchers.IO) {
        val before = db.dirDao().getEntries(accountId, dirId)
        val remote = accounts.apiFor(accountId).listFilesAll(dirId)
        val mapped = remote.mapIndexed { index, e ->
            DirEntryEntity(
                accountId = accountId,
                parentId = dirId,
                itemId = e.entryId,
                name = e.entryName,
                isDir = e.isDirectory,
                size = e.entrySize,
                pickCode = e.entryPickCode.ifBlank { null },
                sha1 = e.entrySha1.ifBlank { null },
                thumb = e.entryThumb.ifBlank { null },
                modifiedAt = e.entryModifiedAt,
                sortIndex = index,
            )
        }.filter { it.itemId.isNotBlank() && it.name.isNotBlank() }

        db.dirDao().replaceEntries(accountId, dirId, "", mapped)

        // 简单比对：数量或名称集合变化即视为有变化
        val changed = before.size != mapped.size ||
            before.map { it.itemId }.toSet() != mapped.map { it.itemId }.toSet()

        RefreshDirResult(
            entries = mapped.map { it.toScanEntry() },
            changed = changed,
        )
    }

    suspend fun stats(accountId: String): DirStats =
        DirStats(db.dirDao().countDirs(accountId), db.dirDao().countItems(accountId))

    suspend fun statsAll(): DirStats =
        DirStats(db.dirDao().countAllDirs(), db.dirDao().countAllItems())
}

/** 单目录强制刷新的结果 */
data class RefreshDirResult(
    val entries: List<ScanEntry>,
    val changed: Boolean,
)

/** 扫描器 / 选择器用的目录读取结果 */
data class CachedDirResult(
    val entries: List<ScanEntry>,
    val fromCache: Boolean,
)

/** 本地目录条目 → 扫描器条目 */
fun DirEntryEntity.toScanEntry(): ScanEntry = ScanEntry(
    id = itemId,
    name = name,
    isDir = isDir,
    size = size,
    pickCode = pickCode.orEmpty(),
)

data class DirectoryLoadResult(
    val entries: List<DirEntryEntity>,
    val fromNetwork: Boolean,
    val parentName: String,
    val error: String? = null,
    /** 网络成功但返回空，且本地无旧数据 —— 可能是接口异常，需提示用户重试 */
    val suspiciousEmpty: Boolean = false,
)

data class DirStats(val dirCount: Int, val itemCount: Int)
