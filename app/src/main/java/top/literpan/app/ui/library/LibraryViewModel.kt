package top.literpan.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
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

@OptIn(FlowPreview::class)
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

    /** 搜索关键词。非空时列表切到搜索结果，空则显示本库全部条目 */
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _searchOnlyWithMeta = MutableStateFlow(false)
    val searchOnlyWithMeta: StateFlow<Boolean> = _searchOnlyWithMeta.asStateFlow()

    /** 搜索中（结果来自数据库 LIKE 查询） */
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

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
        // 库切换 + 关键词变化共同驱动列表。
        // 关键词为空走 observeEntries（全部）；非空走 searchEntries（本地 LIKE）。
        // flatMapLatest 保证上一次查询被取消，不会泄漏数据源。
        viewModelScope.launch {
            combine(
                // StateFlow 本身已去重，无需再 distinctUntilChanged
                _selectedLibraryId.filterNotNull(),
                _query.debounce(300),
                _searchOnlyWithMeta,
            ) { libId, q, onlyMeta -> Triple(libId, q.trim(), onlyMeta) }
                .flatMapLatest { (libId, q, onlyMeta) ->
                    _searching.value = q.isNotEmpty()
                    if (q.isEmpty()) {
                        repo.observeEntries(libId)
                    } else {
                        repo.searchEntries(libId, q, onlyMeta)
                    }
                }
                .collect { _entries.value = it }
        }
    }

    fun selectLibrary(id: String) {
        _selectedLibraryId.value = id
    }

    // ---------------------------------------------------------------- 搜索

    fun setQuery(text: String) {
        _query.value = text
    }

    fun clearQuery() {
        _query.value = ""
        _searchOnlyWithMeta.value = false
    }

    fun setSearchOnlyWithMeta(only: Boolean) {
        _searchOnlyWithMeta.value = only
    }

    // ---------------------------------------------------------------- 改名

    fun renameLibrary(libraryId: String, newName: String) {
        viewModelScope.launch {
            repo.renameLibrary(libraryId, newName)
                .onSuccess { _message.value = "已改名为「${newName.trim()}」" }
                .onFailure { _message.value = "改名失败：${it.message}" }
        }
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
        if (r.updated > 0) append("，更新 ${r.updated} 个已有条目的刮削")
        if (r.artifactCount > 0) append("，共抓取 ${r.artifactCount} 个附件")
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

    // ---------------------------------------------------------- 库文件管理

    private val _managerOpen = MutableStateFlow(false)
    val managerOpen: StateFlow<Boolean> = _managerOpen.asStateFlow()

    /** 管理页当前路径栈 */
    private val _managerStack = MutableStateFlow<List<ManagerCrumb>>(emptyList())
    val managerStack: StateFlow<List<ManagerCrumb>> = _managerStack.asStateFlow()

    /** 管理页当前目录的子项 */
    private val _managerItems = MutableStateFlow<List<ManagerItem>>(emptyList())
    val managerItems: StateFlow<List<ManagerItem>> = _managerItems.asStateFlow()

    private val _managerBusy = MutableStateFlow(false)
    val managerBusy: StateFlow<Boolean> = _managerBusy.asStateFlow()

    /** 正在刷新的目录 id 集合，用于给单行转菊花 */
    private val _refreshingDirs = MutableStateFlow<Set<String>>(emptySet())
    val refreshingDirs: StateFlow<Set<String>> = _refreshingDirs.asStateFlow()

    /** 强制重新下载刮削附件（忽略 fileId 是否变化） */
    private val _forceScrape = MutableStateFlow(false)
    val forceScrape: StateFlow<Boolean> = _forceScrape.asStateFlow()

    private val _managerStats = MutableStateFlow<ManagerStats?>(null)
    val managerStats: StateFlow<ManagerStats?> = _managerStats.asStateFlow()

    /** 管理页刷新后的结果提示 */
    private val _managerNotice = MutableStateFlow<String?>(null)
    val managerNotice: StateFlow<String?> = _managerNotice.asStateFlow()

    fun openManager() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: run {
            _message.value = "请先选择一个影视库"
            return
        }
        _managerOpen.value = true
        _managerStack.value = listOf(ManagerCrumb(lib.remoteRootId, "库根目录"))
        loadManagerDir(lib.accountId, lib.remoteRootId, forceRefresh = false)
        refreshManagerStats(lib.id)
    }

    fun closeManager() {
        _managerOpen.value = false
        _managerItems.value = emptyList()
        _managerStack.value = emptyList()
        _refreshingDirs.value = emptySet()
        _managerNotice.value = null
    }

    /** 管理页进入子目录 */
    fun managerEnter(dirId: String, dirName: String) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        _managerStack.value = _managerStack.value + ManagerCrumb(dirId, dirName)
        loadManagerDir(lib.accountId, dirId, forceRefresh = false)
    }

    fun managerUp() {
        val stack = _managerStack.value
        if (stack.size <= 1) return
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val newStack = stack.dropLast(1)
        _managerStack.value = newStack
        loadManagerDir(lib.accountId, newStack.last().dirId, forceRefresh = false)
    }

    /** 读一层目录。forceRefresh=false 走缓存 */
    private fun loadManagerDir(accountId: String, dirId: String, forceRefresh: Boolean) {
        viewModelScope.launch {
            _managerBusy.value = true
            runCatching {
                val entries = if (forceRefresh) {
                    dirRepo.refreshDir(accountId, dirId).entries
                } else {
                    dirRepo.listDirCached(accountId, dirId).entries
                }
                _managerItems.value = entries.map { ManagerItem.from(it) }
            }.onFailure {
                _message.value = "读取目录失败：${it.message}"
            }
            _managerBusy.value = false
        }
    }

    /**
     * 强制刷新指定目录（绕过缓存并更新缓存）。
     * 这是管理页的核心能力：只刷一个文件夹，不影响其他目录。
     */
    fun setForceScrape(force: Boolean) {
        _forceScrape.value = force
    }

    fun refreshDir(dirId: String, dirName: String) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        viewModelScope.launch {
            _refreshingDirs.value = _refreshingDirs.value + dirId
            _managerNotice.value = null
            runCatching {
                // 1) 强制刷新目录缓存（绕过缓存，直接请求 115）
                val result = dirRepo.refreshDir(lib.accountId, dirId)
                if (_managerStack.value.lastOrNull()?.dirId == dirId) {
                    _managerItems.value = result.entries.map { ManagerItem.from(it) }
                }

                // 2) 同步该目录下**已入库**视频的刮削附件。
                // 之前只刷目录缓存，已有条目的 nfo/海报永远不会更新。
                _managerNotice.value = "正在同步「$dirName」的刮削信息…"
                val sync = repo.syncArtifactsForDir(
                    libraryId = lib.id,
                    accountId = lib.accountId,
                    dirId = dirId,
                    dirEntries = result.entries,
                    force = _forceScrape.value,
                )

                _managerNotice.value = buildString {
                    append("「$dirName」刷新完成")
                    append("，目录 ${result.entries.size} 项")
                    if (result.changed) append("（有变化）")
                    append("；已入库 ${sync.checkedEntries} 个视频，更新刮削 ${sync.updatedEntries} 个")
                    sync.errors.firstOrNull()?.let { append("；$it") }
                }
                refreshManagerStats(lib.id)
            }.onFailure {
                _managerNotice.value = "「$dirName」刷新失败：${it.message}"
            }
            _refreshingDirs.value = _refreshingDirs.value - dirId
        }
    }

    /** 刷新当前所在目录 */
    fun refreshCurrentDir() {
        val crumb = _managerStack.value.lastOrNull() ?: return
        refreshDir(crumb.dirId, crumb.name)
    }

    /** 递归刷新当前目录下的所有子目录 */
    fun refreshCurrentDirRecursive() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val crumb = _managerStack.value.lastOrNull() ?: return
        viewModelScope.launch {
            _managerBusy.value = true
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            var failed = 0
            runCatching {
                // 先收集所有子目录
                val pending = ArrayDeque<String>()
                pending.add(crumb.dirId)
                val visited = mutableSetOf<String>()
                var guard = 0

                var synced = 0
                while (pending.isNotEmpty() && guard < 300) {
                    val id = pending.removeFirst()
                    if (!visited.add(id)) continue
                    guard++
                    _managerNotice.value =
                        "正在刷新 ${done.get()} 个目录，已更新刮削 $synced 个条目…"
                    val result = runCatching { dirRepo.refreshDir(lib.accountId, id) }
                    result.onSuccess { r ->
                        done.incrementAndGet()
                        r.entries.filter { it.isDir }.forEach { pending.add(it.id) }
                        // 递归刷新同样要同步每个目录里已入库视频的刮削
                        runCatching {
                            val sync = repo.syncArtifactsForDir(
                                libraryId = lib.id,
                                accountId = lib.accountId,
                                dirId = id,
                                dirEntries = r.entries,
                                force = _forceScrape.value,
                            )
                            synced += sync.updatedEntries
                        }
                    }.onFailure { failed++ }
                }
                _managerNotice.value = buildString {
                    append("递归刷新完成，共 ${done.get()} 个目录")
                    append("，更新刮削 $synced 个条目")
                    if (failed > 0) append("，失败 $failed 个")
                }
                val dir = dirRepo.listDirCached(lib.accountId, crumb.dirId)
                _managerItems.value = dir.entries.map { ManagerItem.from(it) }
                refreshManagerStats(lib.id)
            }.onFailure {
                _managerNotice.value = "递归刷新失败：${it.message}"
            }
            _managerBusy.value = false
        }
    }

    /** 统计库里已入库的条目数，以及当前目录的网盘项目数 */
    private fun refreshManagerStats(libraryId: String) {
        viewModelScope.launch {
            runCatching {
                val entries = repo.entriesCount(libraryId)
                _managerStats.value = ManagerStats(
                    libraryEntryCount = entries,
                    remoteItemCount = _managerItems.value.size,
                )
            }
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

/** 管理页路径项 */
data class ManagerCrumb(val dirId: String, val name: String)

/** 管理页的一个网盘项目 */
data class ManagerItem(
    val itemId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val isMedia: Boolean,
) {
    companion object {
        fun from(e: ScanEntry) = ManagerItem(
            itemId = e.id,
            name = e.name,
            isDir = e.isDir,
            size = e.size,
            isMedia = !e.isDir && MediaFormats.isMedia(e.name),
        )
    }
}

data class ManagerStats(
    /** 该库已入库的条目数 */
    val libraryEntryCount: Int,
    /** 当前目录下的网盘项目数 */
    val remoteItemCount: Int,
)
