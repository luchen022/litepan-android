package top.literpan.app.ui.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.InboundFile
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.domain.MediaFormats

/**
 * 文件页 ViewModel。
 *
 * 关键：目录数据是持久化数据，默认无限期有效。
 * 只有用户点刷新（forceRefresh=true）或 dirty 时才请求网络。
 */
class FileViewModel(private val container: AppContainer) : ViewModel() {

    private val dirRepo = container.directoryRepository
    private val accountRepo = container.accountRepository

    private val _account = MutableStateFlow<AccountEntity?>(null)
    val account: StateFlow<AccountEntity?> = _account.asStateFlow()

    private val _entries = MutableStateFlow<List<DirEntryEntity>>(emptyList())
    val entries: StateFlow<List<DirEntryEntity>> = _entries.asStateFlow()

    /** 面包屑：dirId -> dirName 的栈 */
    private val _crumbs = MutableStateFlow<List<Crumb>>(emptyList())
    val crumbs: StateFlow<List<Crumb>> = _crumbs.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _offlineHint = MutableStateFlow(false)
    val offlineHint: StateFlow<Boolean> = _offlineHint.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 上次加载的失败原因，用于在页面上直接展示，而不是一闪而过的提示 */
    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    init {
        viewModelScope.launch {
            val acc = accountRepo.defaultAccount()
            _account.value = acc
            if (acc != null) {
                _crumbs.value = listOf(Crumb("0", "根目录"))
                // 首次进入自动拉一次；库里有记录则只读数据库
                openDir(acc.id, "0", forceRefresh = false)
            }
        }
    }

    /**
     * 进入目录。
     * - 首次进入（本地无该目录记录）会请求一次网络
     * - 之后只读数据库，不发请求
     * - forceRefresh=true（点刷新按钮）才强制请求
     */
    fun openDir(accountId: String, dirId: String, forceRefresh: Boolean) {
        viewModelScope.launch {
            _loading.value = true
            _loadError.value = null
            val result = dirRepo.load(accountId, dirId, forceRefresh)
            _entries.value = result.entries
            _offlineHint.value = !result.fromNetwork && result.error != null
            _loading.value = false
            when {
                result.error != null -> {
                    _loadError.value = result.error
                    _message.value = "读取失败：${result.error}"
                }
                result.suspiciousEmpty -> {
                    _loadError.value = "接口返回空列表，可能账号权限不足或目录 ID 不正确"
                }
            }
        }
    }

    fun enterDirectory(item: DirEntryEntity) {
        val acc = _account.value ?: return
        _crumbs.value = _crumbs.value + Crumb(item.itemId, item.name)
        openDir(acc.id, item.itemId, forceRefresh = false)
    }

    fun goUp() {
        if (_crumbs.value.size <= 1) return
        val acc = _account.value ?: return
        _crumbs.value = _crumbs.value.dropLast(1)
        val target = _crumbs.value.last()
        openDir(acc.id, target.dirId, forceRefresh = false)
    }

    /** 刷新按钮 / 下拉刷新 → 强制请求 */
    fun refresh() {
        val acc = _account.value ?: return
        val current = _crumbs.value.lastOrNull() ?: return
        viewModelScope.launch {
            _refreshing.value = true
            _loadError.value = null
            val result = dirRepo.load(acc.id, current.dirId, forceRefresh = true)
            _entries.value = result.entries
            _refreshing.value = false
            when {
                result.error != null -> {
                    _loadError.value = result.error
                    _message.value = "刷新失败：${result.error}"
                }
                result.suspiciousEmpty -> {
                    _loadError.value = "接口返回空列表，可能账号权限不足或目录 ID 不正确"
                }
            }
        }
    }

    suspend fun resolveDownloadUrl(entry: DirEntryEntity): String? {
        val acc = _account.value ?: return null
        val api = accountRepo.apiFor(acc.id)
        var pickCode = entry.pickCode
        if (pickCode.isNullOrBlank()) {
            pickCode = runCatching { api.getFileInfo(entry.itemId) }.getOrNull()?.entryPickCode
        }
        if (pickCode.isNullOrBlank()) return null
        val ua = accountRepo.currentUserAgent()
        return runCatching { api.resolveDownloadUrl(pickCode, ua, entry.name) }.getOrNull()?.url
    }

    /** 加入影视库：交给 LibraryRepository 处理，返回提示文本 */
    suspend fun addToLibrary(libraryId: String, entry: DirEntryEntity): String {
        val acc = _account.value ?: return "未登录"
        val lib = container.libraryRepository.library(libraryId) ?: return "库不存在"
        val result = container.libraryRepository.addFiles(
            libraryId = libraryId,
            accountId = acc.id,
            files = listOf(
                top.literpan.app.data.InboundFile(
                    fileId = entry.itemId,
                    parentId = entry.parentId,
                    name = entry.name,
                    size = entry.size,
                    path = entry.name,
                    pickCode = entry.pickCode.orEmpty(),
                )
            )
        )
        return if (result.added > 0) "已加入「${lib.name}」" else "该文件已在库中"
    }

    fun clearMessage() {
        _message.value = null
    }

    fun isMedia(item: DirEntryEntity): Boolean = !item.isDir && MediaFormats.isMedia(item.name)

    // ---------------------------------------------------------------- 本地搜索

    /** 搜索关键词。非空时列表切到搜索结果 */
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** 搜索结果。null 表示没在搜索（显示当前目录） */
    private val _searchResults = MutableStateFlow<List<SearchHit>?>(null)
    val searchResults: StateFlow<List<SearchHit>?> = _searchResults.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private var searchJob: Job? = null

    /**
     * 搜索本地已缓存的目录结构。
     *
     * **完全不发网络请求** —— dir_entries 表里存着所有浏览过/扫描过的
     * 目录内容，直接 LIKE 查询即可。代价是搜不到没浏览过的目录。
     */
    fun search(keyword: String) {
        _query.value = keyword
        val trimmed = keyword.trim()

        if (trimmed.isEmpty()) {
            searchJob?.cancel()
            _searchResults.value = null
            _searching.value = false
            return
        }

        val account = _account.value ?: return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            // 防抖：连续输入时只查最后一次
            delay(300)
            _searching.value = true
            runCatching {
                val hits = dirRepo.searchLocal(account.id, trimmed)
                // 结果里带上所在路径，用户才知道文件在哪。
                // 同一父目录的条目很多，缓存一下避免重复递归查询。
                val pathCache = mutableMapOf<String, String>()
                hits.map { entry ->
                    val path = pathCache.getOrPut(entry.parentId) {
                        dirRepo.pathOf(account.id, entry.itemId)
                    }
                    SearchHit(entry = entry, path = path)
                }
            }.onSuccess { _searchResults.value = it }
                .onFailure { _searchResults.value = emptyList() }
            _searching.value = false
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _query.value = ""
        _searchResults.value = null
        _searching.value = false
    }

    // ---------------------------------------------------------------- 入库

    /** 影视库列表 —— 入库时要让用户选目标库 */
    private val _libraries = MutableStateFlow<List<LibraryEntity>>(emptyList())
    val libraries: StateFlow<List<LibraryEntity>> = _libraries.asStateFlow()

    /** 正在等待选库的文件。非 null 时弹选择框 */
    private val _pendingImport = MutableStateFlow<DirEntryEntity?>(null)
    val pendingImport: StateFlow<DirEntryEntity?> = _pendingImport.asStateFlow()

    init {
        loadLibraries()
    }

    private fun loadLibraries() {
        viewModelScope.launch {
            runCatching { container.libraryRepository.libraries() }
                .onSuccess { _libraries.value = it }
        }
    }

    /** 用户点了「加入影视库」：有多个库就让他选 */
    fun requestImport(item: DirEntryEntity) {
        if (isMedia(item).not()) {
            _message.value = "不是可播放的媒体文件"
            return
        }
        if (_libraries.value.isEmpty()) {
            _message.value = "还没有影视库，请先在「影视库」页新建"
            return
        }
        // 只有一个库就直接进，不打断用户
        if (_libraries.value.size == 1) {
            importInto(_libraries.value.first(), item)
            return
        }
        _pendingImport.value = item
    }

    fun cancelImport() {
        _pendingImport.value = null
    }

    /** 确认把某个文件入库到指定影视库 */
    fun importInto(library: LibraryEntity, item: DirEntryEntity) {
        _pendingImport.value = null
        viewModelScope.launch {
            container.libraryTaskService.startImport(
                library = library,
                files = listOf(
                    InboundFile(
                        fileId = item.itemId,
                        parentId = item.parentId,
                        name = item.name,
                        size = item.size,
                        path = item.name,
                        pickCode = item.pickCode.orEmpty(),
                    )
                ),
                withArtifacts = true,
            ) { summary ->
                viewModelScope.launch { _message.value = summary }
            }
            _message.value = "已加入「${library.name}」，在后台处理"
        }
    }
}

data class Crumb(val dirId: String, val name: String)

/** 一条搜索结果：条目本身 + 它所在的路径 */
data class SearchHit(
    val entry: DirEntryEntity,
    val path: String,
)
