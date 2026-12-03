package top.literpan.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.AddResult
import top.literpan.app.data.ArtifactSet
import top.literpan.app.data.InboundFile
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.domain.MediaFormats
import top.literpan.app.domain.MediaScanner
import top.literpan.app.domain.ScanEntry

/** 添加方式：逐个选文件，或选中文件夹递归扫描 */
enum class AddMode { FILES, FOLDER }

class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.libraryRepository
    private val accountRepo = container.accountRepository
    private val dirRepo = container.directoryRepository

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

    private val _addMode = MutableStateFlow(AddMode.FILES)
    val addMode: StateFlow<AddMode> = _addMode.asStateFlow()

    /** 当前浏览的目录栈，最后一个是当前目录 */
    private val _pathStack = MutableStateFlow<List<PickerCrumb>>(emptyList())
    val pathStack: StateFlow<List<PickerCrumb>> = _pathStack.asStateFlow()

    private val _pickerItems = MutableStateFlow<List<PickerItem>>(emptyList())
    val pickerItems: StateFlow<List<PickerItem>> = _pickerItems.asStateFlow()

    private val _pickedSelection = MutableStateFlow<Set<String>>(emptySet())
    val pickedSelection: StateFlow<Set<String>> = _pickedSelection.asStateFlow()

    /** 文件夹模式下扫描到的结果，展示在确认页 */
    private val _scanResult = MutableStateFlow<ScanPreview?>(null)
    val scanResult: StateFlow<ScanPreview?> = _scanResult.asStateFlow()

    private val _scanProgress = MutableStateFlow<String?>(null)
    val scanProgress: StateFlow<String?> = _scanProgress.asStateFlow()

    private val _includeSubDirs = MutableStateFlow(true)
    val includeSubDirs: StateFlow<Boolean> = _includeSubDirs.asStateFlow()

    /** 是否连带抓取同目录的 nfo / poster / fanart / thumb */
    private val _fetchArtifacts = MutableStateFlow(true)
    val fetchArtifacts: StateFlow<Boolean> = _fetchArtifacts.asStateFlow()

    /** 入库 / 抓取附件进度 */
    private val _importProgress = MutableStateFlow<String?>(null)
    val importProgress: StateFlow<String?> = _importProgress.asStateFlow()

    init {
        // 只收集一次 libraries：之前 libraries 属性（stateIn）和这里各收集一次，
        // Room 每次变更会触发两条独立查询链，白白消耗主线程
        viewModelScope.launch {
            repo.observeLibraries().collect { list ->
                val current = _selectedLibraryId.value
                if (current == null || list.none { it.id == current }) {
                    _selectedLibraryId.value = list.firstOrNull()?.id
                }
            }
        }
        // flatMapLatest 保证切换库时取消上一个目录的 Flow，避免旧数据源泄漏
        viewModelScope.launch {
            _selectedLibraryId
                .filterNotNull()
                .distinctUntilChanged()
                .flatMapLatest { id -> repo.observeEntries(id) }
                .collect { _entries.value = it }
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

    fun openPicker(mode: AddMode = AddMode.FILES) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value }
        if (lib == null) {
            _message.value = "请先创建一个影视库"
            return
        }
        _addMode.value = mode
        _pickerOpen.value = true
        _pickedSelection.value = emptySet()
        _scanResult.value = null
        _pathStack.value = listOf(PickerCrumb(lib.remoteRootId, "根目录"))
        browse(lib.accountId, lib.remoteRootId)
    }

    fun setIncludeSubDirs(include: Boolean) {
        _includeSubDirs.value = include
    }

    fun setFetchArtifacts(fetch: Boolean) {
        _fetchArtifacts.value = fetch
    }

    /** 入库结果转成一句人话 */
    private fun describeAdd(r: AddResult): String = buildString {
        append("已入库 ${r.added} 个文件")
        if (r.artifactCount > 0) append("，抓取 ${r.artifactCount} 个刮削附件")
        if (r.skipped > 0) append("，跳过 ${r.skipped} 个已存在")
        if (r.errors.isNotEmpty()) append("；${r.errors.first()}")
    }

    /** 切换模式：文件模式清掉扫描结果，文件夹模式清掉单选 */
    fun switchMode(mode: AddMode) {
        _addMode.value = mode
        _pickedSelection.value = emptySet()
        _scanResult.value = null
    }

    fun closePicker() {
        _pickerOpen.value = false
        _pickerItems.value = emptyList()
        _pathStack.value = emptyList()
        _pickedSelection.value = emptySet()
        _scanResult.value = null
        _scanProgress.value = null
    }

    fun togglePick(itemId: String) {
        val current = _pickedSelection.value
        _pickedSelection.value = if (itemId in current) current - itemId else current + itemId
    }

    /** 文件夹模式下点目录：选中该目录并开始扫描 */
    fun selectFolderAndScan(dirId: String, dirName: String) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        scanFolder(lib.accountId, dirId, dirName)
    }

    /** 扫描当前目录（文件夹模式下的"入库这个文件夹"） */
    fun scanCurrentFolder() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val crumb = _pathStack.value.lastOrNull() ?: return
        scanFolder(lib.accountId, crumb.dirId, crumb.name)
    }

    private fun scanFolder(accountId: String, dirId: String, dirName: String) {
        viewModelScope.launch {
            _scanResult.value = null
            _scanProgress.value = "准备扫描…"
            runCatching {
                // 走缓存优先：本地有干净缓存就直接读库，不请求 115。
                // 递归扫描会产生大量请求，重复扫描同一目录时缓存能显著减少
                // 节流等待（每请求 800ms）与被风控的概率。
                // 用原子计数：lambda 内跨挂起点修改普通 var 会被 Kotlin 拒绝
                val cacheHits = java.util.concurrent.atomic.AtomicInteger(0)
                val networkHits = java.util.concurrent.atomic.AtomicInteger(0)
                val scanner = MediaScanner(
                    listDir = { id ->
                        val dir = dirRepo.listDirCached(accountId, id)
                        if (dir.fromCache) cacheHits.incrementAndGet() else networkHits.incrementAndGet()
                        dir.entries
                    }
                )
                val result = scanner.scan(
                    rootId = dirId,
                    rootName = dirName,
                    includeSubDirs = _includeSubDirs.value,
                    onProgress = { dirs, files ->
                        _scanProgress.value =
                            "已扫描 $dirs 个目录（缓存 ${cacheHits.get()} / 网络 ${networkHits.get()}），找到 $files 个视频…"
                    },
                )
                _scanResult.value = ScanPreview(
                    dirName = dirName,
                    dirId = dirId,
                    files = result.files,
                    skippedNonMedia = result.skippedNonMedia,
                    skippedDirs = result.skippedDirs,
                    truncated = result.truncated,
                    selected = result.files.map { it.fileId }.toSet(),
                    matchedArtifacts = result.matchedArtifacts,
                    cacheHits = cacheHits.get(),
                    networkHits = networkHits.get(),
                )
                _scanProgress.value = null
                if (result.files.isEmpty()) {
                    _message.value = "这个文件夹里没有找到视频文件"
                }
            }.onFailure {
                _scanProgress.value = null
                _message.value = "扫描失败：${it.message}"
            }
        }
    }

    /** 扫描结果里勾选/取消单个文件 */
    fun toggleScanFile(fileId: String) {
        val current = _scanResult.value ?: return
        val selected = current.selected
        _scanResult.value = current.copy(
            selected = if (fileId in selected) selected - fileId else selected + fileId
        )
    }

    fun cancelScan() {
        _scanResult.value = null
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

    /**
     * 浏览目录。走缓存优先：本地有干净缓存就直接读库。
     * 之前这里每次翻一层目录都全量请求 115，翻几层就要等好几个 800ms 节流。
     */
    private fun browse(accountId: String, dirId: String) {
        viewModelScope.launch {
            _pickerBusy.value = true
            runCatching {
                val dir = dirRepo.listDirCached(accountId, dirId)
                _pickerItems.value = dir.entries.mapNotNull { it.toPickerItem(dirId) }
            }.onFailure {
                _message.value = "读取网盘目录失败：${it.message}"
            }
            _pickerBusy.value = false
        }
    }

    /** 文件模式：入库勾选的视频 */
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
                    val result = repo.addFiles(
                        libraryId = lib.id,
                        accountId = lib.accountId,
                        files = files,
                        withArtifacts = _fetchArtifacts.value,
                        onProgress = { done, total, current ->
                            _importProgress.value = if (total > 0) {
                                "入库 $done/$total" + if (current.isNotBlank()) "：$current" else ""
                            } else null
                        },
                    )
                    _message.value = describeAdd(result)
                    _importProgress.value = null
                }
                _pickerOpen.value = false
            }.onFailure { _message.value = "入库失败：${it.message}" }
            _pickerBusy.value = false
        }
    }

    /** 文件夹模式：入库扫描结果中仍被勾选的文件 */
    fun confirmScanAdd() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val preview = _scanResult.value ?: return
        val selected = preview.selected
        if (selected.isEmpty()) {
            _message.value = "请至少勾选一个文件"
            return
        }
        viewModelScope.launch {
            _pickerBusy.value = true
            runCatching {
                val files = preview.files
                    .filter { it.fileId in selected }
                    .map {
                        InboundFile(
                            fileId = it.fileId,
                            parentId = it.parentId,
                            name = it.name,
                            size = it.size,
                            // 保留层级：文件夹入库的路径信息
                            path = it.relativePath,
                            pickCode = it.pickCode,
                            // 同目录配对到的 nfo / poster / fanart / thumb
                            artifacts = ArtifactSet(
                                nfo = it.nfo,
                                poster = it.poster,
                                fanart = it.fanart,
                                thumb = it.thumb,
                            ),
                        )
                    }
                val result = repo.addFiles(
                    libraryId = lib.id,
                    accountId = lib.accountId,
                    files = files,
                    withArtifacts = _fetchArtifacts.value,
                    onProgress = { done, total, current ->
                        _importProgress.value = if (total > 0) {
                            "入库 $done/$total" + if (current.isNotBlank()) "：$current" else ""
                        } else null
                    },
                )
                _message.value = describeAdd(result)
                _importProgress.value = null
                _scanResult.value = null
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

/** 扫描确认页数据 */
data class ScanPreview(
    val dirName: String,
    val dirId: String,
    val files: List<top.literpan.app.domain.ScannedFile>,
    val skippedNonMedia: Int,
    val skippedDirs: Int,
    val truncated: Boolean,
    val selected: Set<String>,
    /** 配对到视频的附件总数，用于在确认页提示 */
    val matchedArtifacts: Int = 0,
    /** 本次扫描命中缓存的目录数 */
    val cacheHits: Int = 0,
    /** 本次扫描实际发起网络请求的目录数 */
    val networkHits: Int = 0,
)

private fun ScanEntry.toPickerItem(parentId: String): PickerItem? {
    if (id.isBlank() || name.isBlank()) return null
    if (isDir && MediaFormats.shouldSkipDir(name)) return null
    return PickerItem(
        itemId = id,
        parentId = parentId,
        name = name,
        isDir = isDir,
        size = size,
        pickCode = pickCode.ifBlank { null },
        isMedia = !isDir && MediaFormats.isMedia(name),
    )
}
