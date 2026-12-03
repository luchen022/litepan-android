package top.literpan.app.ui.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.DirEntryEntity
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
}

data class Crumb(val dirId: String, val name: String)
