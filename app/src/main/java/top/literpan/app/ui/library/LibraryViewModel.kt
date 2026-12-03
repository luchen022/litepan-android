package top.literpan.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.InboundFile
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.remote.Pan115FileEntry
import top.literpan.app.domain.MediaFormats

class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.libraryRepository
    private val accountRepo = container.accountRepository

    val libraries: StateFlow<List<LibraryEntity>> =
        repo.observeLibraries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val accounts: StateFlow<List<AccountEntity>> =
        accountRepo.observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedLibraryId = MutableStateFlow<String?>(null)
    val selectedLibraryId: StateFlow<String?> = _selectedLibraryId.asStateFlow()

    private val _entries = MutableStateFlow<List<MediaEntryEntity>>(emptyList())
    val entries: StateFlow<List<MediaEntryEntity>> = _entries.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    // ---------------- 添加流程
    private val _pickerOpen = MutableStateFlow(false)
    val pickerOpen: StateFlow<Boolean> = _pickerOpen.asStateFlow()

    private val _pickerBusy = MutableStateFlow(false)
    val pickerBusy: StateFlow<Boolean> = _pickerBusy.asStateFlow()

    /** 当前浏览的目录栈，最后一个是当前目录 */
    private val _pathStack = MutableStateFlow<List<PickerCrumb>>(emptyList())
    val pathStack: StateFlow<List<PickerCrumb>> = _pathStack.asStateFlow()

    private val _pickerItems = MutableStateFlow<List<PickerItem>>(emptyList())
    val pickerItems: StateFlow<List<PickerItem>> = _pickerItems.asStateFlow()

    private val _pickedSelection = MutableStateFlow<Set<String>>(emptySet())
    val pickedSelection: StateFlow<Set<String>> = _pickedSelection.asStateFlow()

    init {
        viewModelScope.launch {
            repo.observeLibraries().collect { list ->
                val current = _selectedLibraryId.value
                if (current == null || list.none { it.id == current }) {
                    _selectedLibraryId.value = list.firstOrNull()?.id
                }
            }
        }
        viewModelScope.launch {
            _selectedLibraryId.collect { id ->
                if (id != null) {
                    repo.observeEntries(id).collect { _entries.value = it }
                }
            }
        }
    }

    fun selectLibrary(id: String) {
        _selectedLibraryId.value = id
    }

    fun createLibrary(name: String, accountId: String, remoteRootId: String) {
        viewModelScope.launch {
            runCatching { repo.createLibrary(name, accountId, remoteRootId) }
                .onSuccess { _selectedLibraryId.value = it.id }
                .onFailure { _message.value = "创建库失败：${it.message}" }
        }
    }

    fun deleteLibrary(libraryId: String) {
        viewModelScope.launch {
            repo.deleteLibrary(libraryId)
            _message.value = "库已删除"
        }
    }

    // ---------------------------------------------------------- 添加视频

    fun openPicker() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value }
        if (lib == null) {
            _message.value = "请先创建一个影视库"
            return
        }
        _pickerOpen.value = true
        _pickedSelection.value = emptySet()
        _pathStack.value = listOf(PickerCrumb(lib.remoteRootId, "根目录"))
        browse(lib.accountId, lib.remoteRootId)
    }

    fun closePicker() {
        _pickerOpen.value = false
        _pickerItems.value = emptyList()
        _pathStack.value = emptyList()
        _pickedSelection.value = emptySet()
    }

    fun togglePick(itemId: String) {
        val current = _pickedSelection.value
        _pickedSelection.value = if (itemId in current) current - itemId else current + itemId
    }

    fun enterDir(dirId: String, dirName: String) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        _pathStack.value = _pathStack.value + PickerCrumb(dirId, dirName)
        browse(lib.accountId, dirId)
    }

    fun goUp() {
        val stack = _pathStack.value
        if (stack.size <= 1) return
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val newStack = stack.dropLast(1)
        _pathStack.value = newStack
        browse(lib.accountId, newStack.last().dirId)
    }

    private fun browse(accountId: String, dirId: String) {
        viewModelScope.launch {
            _pickerBusy.value = true
            runCatching {
                val remote = accountRepo.apiFor(accountId).listFilesAll(dirId)
                _pickerItems.value = remote.mapNotNull { it.toPickerItem(dirId) }
            }.onFailure {
                _message.value = "读取网盘目录失败：${it.message}"
            }
            _pickerBusy.value = false
        }
    }

    /** 把选中的文件加入当前库。只接受视频文件。 */
    fun confirmAdd() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val selected = _pickedSelection.value
        if (selected.isEmpty()) {
            _message.value = "请先选择视频文件"
            return
        }
        viewModelScope.launch {
            _pickerBusy.value = true
            runCatching {
                val files = _pickerItems.value
                    .filter { it.itemId in selected && it.isMedia }
                    .map {
                        InboundFile(
                            fileId = it.itemId,
                            parentId = it.parentId,
                            name = it.name,
                            size = it.size,
                            path = it.name,
                            pickCode = it.pickCode.orEmpty(),
                        )
                    }
                if (files.isEmpty()) {
                    _message.value = "选中的项目里没有可入库的视频"
                } else {
                    val added = repo.addFiles(lib.id, lib.accountId, files)
                    _message.value = if (added > 0) "已入库 $added 个文件" else "这些文件已在库中"
                }
                _pickerOpen.value = false
            }.onFailure { _message.value = "入库失败：${it.message}" }
            _pickerBusy.value = false
        }
    }

    // ---------------------------------------------------------- 元数据

    fun attachNfo(entryId: String, nfoText: String) {
        viewModelScope.launch {
            runCatching { repo.attachNfo(entryId, nfoText) }
                .onSuccess { _message.value = "NFO 已保存" }
                .onFailure { _message.value = "NFO 解析失败：${it.message}" }
        }
    }

    fun saveManualMeta(
        entryId: String,
        title: String,
        year: Int?,
        mediaType: String,
        season: Int?,
        episode: Int?,
        plot: String,
        actors: List<Pair<String, String>>,
    ) {
        viewModelScope.launch {
            runCatching {
                repo.saveManualMeta(entryId, title, year, mediaType, season, episode, plot, actors)
            }.onSuccess { _message.value = "信息已保存" }
                .onFailure { _message.value = "保存失败：${it.message}" }
        }
    }

    fun attachPoster(entryId: String, bytes: ByteArray) {
        viewModelScope.launch {
            runCatching { repo.attachPoster(entryId, bytes) }
                .onSuccess { _message.value = "海报已更新" }
                .onFailure { _message.value = "海报保存失败：${it.message}" }
        }
    }

    fun deleteEntry(entryId: String) {
        viewModelScope.launch {
            repo.deleteEntry(entryId)
            _message.value = "条目已删除"
        }
    }

    suspend fun entryOf(entryId: String): MediaEntryEntity? = repo.entry(entryId)

    fun clearMessage() {
        _message.value = null
    }
}

data class PickerCrumb(val dirId: String, val name: String)

data class PickerItem(
    val itemId: String,
    val parentId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val pickCode: String?,
    val isMedia: Boolean,
)

private fun Pan115FileEntry.toPickerItem(parentId: String): PickerItem? {
    val id = entryId
    val name = entryName
    if (id.isBlank() || name.isBlank()) return null
    // 跳过隐藏文件与常见非正片子目录
    if (isDirectory && MediaFormats.shouldSkipDir(name)) return null
    return PickerItem(
        itemId = id,
        parentId = parentId,
        name = name,
        isDir = isDirectory,
        size = entrySize,
        pickCode = entryPickCode.ifBlank { null },
        isMedia = !isDirectory && MediaFormats.isMedia(name),
    )
}
