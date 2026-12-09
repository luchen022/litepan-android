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
import top.literpan.app.data.ArtifactSet
import top.literpan.app.data.InboundFile
import top.literpan.app.data.UploadAllResult
import top.literpan.app.data.UploadableInfo
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.domain.SearchScope
import kotlinx.coroutines.flow.flowOf
import top.literpan.app.domain.FolderSelectionAggregator
import top.literpan.app.domain.LocalTreeBuilder
import top.literpan.app.domain.SortMode
import top.literpan.app.domain.EntrySorter
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.task.TaskKind
import top.literpan.app.data.task.buildInboundFiles
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.domain.MediaFormats
import top.literpan.app.domain.ScanEntry

/** 添加方式：逐个选文件，或选中文件夹递归扫描 */
enum class AddMode { FILES, FOLDER }

@OptIn(FlowPreview::class)
class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.libraryRepository
    private val accountRepo = container.accountRepository
    private val dirRepo = container.directoryRepository
    private val taskService = container.libraryTaskService
    private val taskManager = container.taskManager

    val libraries: StateFlow<List<LibraryEntity>> =
        repo.observeLibraries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val accounts: StateFlow<List<AccountEntity>> =
        accountRepo.observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedLibraryId = MutableStateFlow<String?>(null)
    val selectedLibraryId: StateFlow<String?> = _selectedLibraryId.asStateFlow()

    private val _entries = MutableStateFlow<List<MediaEntryEntity>>(emptyList())
    val entries: StateFlow<List<MediaEntryEntity>> = _entries.asStateFlow()

    // ---------------------------------------------------------- 详情页关联数据

    /** 当前详情页的演员（按 order） */
    private val _detailActors = MutableStateFlow<List<EntryActorEntity>>(emptyList())
    val detailActors: StateFlow<List<EntryActorEntity>> = _detailActors.asStateFlow()

    /** 当前详情页的类型标签 */
    private val _detailGenres = MutableStateFlow<List<EntryGenreEntity>>(emptyList())
    val detailGenres: StateFlow<List<EntryGenreEntity>> = _detailGenres.asStateFlow()

    /** 打开详情页时加载该条目的演员与类型 */
    fun loadDetailRelations(entryId: String) {
        viewModelScope.launch {
            runCatching {
                repo.actorsOf(entryId) to repo.genresOf(entryId)
            }.onSuccess { (actors, genres) ->
                _detailActors.value = actors
                _detailGenres.value = genres
            }.onFailure {
                _detailActors.value = emptyList()
                _detailGenres.value = emptyList()
            }
        }
    }

    /** 详情页关闭时清掉，避免切换条目时闪现上一条的数据 */
    fun clearDetailRelations() {
        _detailActors.value = emptyList()
        _detailGenres.value = emptyList()
    }

    // ---------------------------------------------------------- 作品检索页

    /** 当前正在查看关联作品的筛选条件，null 表示没打开 */
    private val _workFilter = MutableStateFlow<WorkFilter?>(null)
    val workFilter: StateFlow<WorkFilter?> = _workFilter.asStateFlow()

    /** 检索结果（未排序的原始列表） */
    private val _workResults = MutableStateFlow<List<MediaEntryEntity>>(emptyList())
    val workResults: StateFlow<List<MediaEntryEntity>> = _workResults.asStateFlow()

    private val _workLoading = MutableStateFlow(false)
    val workLoading: StateFlow<Boolean> = _workLoading.asStateFlow()

    private val _workSort = MutableStateFlow(SortMode.RATING)
    val workSort: StateFlow<SortMode> = _workSort.asStateFlow()

    /** 当前已排序的展示列表 */
    val sortedWorkResults: StateFlow<List<MediaEntryEntity>> =
        combine(_workResults, _workSort) { results, sort ->
            EntrySorter.sort(results, sort)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 搜索关键词。非空时列表切到搜索结果，空则显示本库全部条目 */
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _searchOnlyWithMeta = MutableStateFlow(false)
    val searchOnlyWithMeta: StateFlow<Boolean> = _searchOnlyWithMeta.asStateFlow()

    /** 搜索范围：哪些字段参与匹配，默认全开 */
    private val _searchScope = MutableStateFlow(SearchScope.ALL)
    val searchScope: StateFlow<SearchScope> = _searchScope.asStateFlow()

    fun toggleSearchField(field: SearchScope.Field) {
        _searchScope.value = _searchScope.value.toggle(field)
    }

    /** 搜索中（结果来自数据库 LIKE 查询） */
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    /** 主列表排序方式，默认按入库时间（最新在前） */
    private val _sortMode = MutableStateFlow(SortMode.RECENT)
    val sortMode: StateFlow<SortMode> = _sortMode.asStateFlow()

    fun setSortMode(mode: SortMode) {
        _sortMode.value = mode
    }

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

    /**
     * 浏览过的所有文件的累积缓存。
     *
     * 为什么需要：入选集可以跨目录。在 A 目录勾两个，进 B 目录再勾一个，
     * 入库时要把三个都带上。而 _pickerItems 只有当前目录，
     * 之前只从当前目录筛选，导致跨目录勾选的内容被静默丢弃。
     */
    private val _pickedFiles = mutableMapOf<String, PickerItem>()

    /**
     * 每个文件夹的已选统计。
     *
     * key = 文件夹 itemId，value = 该文件夹内已选 / 已知总数。
     * **只有进入过（因此知道内容）的文件夹才有记录** —— 没进过的文件夹
     * 程序不知道里面有什么，圆点显示为空心。
     */
    private val _folderStats = MutableStateFlow<Map<String, FolderSelection>>(emptyMap())
    val folderStats: StateFlow<Map<String, FolderSelection>> = _folderStats.asStateFlow()

    /**
     * 最近一次扫描算出的聚合状态（含子孙），优先级高于浏览估算。
     * 换目录不会清空 —— 换目录恰恰是用户最需要看到父级汇总的时候。
     */
    private var scanAggregates: Map<String, FolderSelection> = emptyMap()

    /**
     * 从本地数据库重建出的目录树。
     * 扫描结果到来前，父文件夹的汇总状态就靠它。
     */
    private var localTree: List<top.literpan.app.domain.ScannedDir> = emptyList()

    /** 每个网盘目录里**已入库**的媒体数量，来自数据库，key = parentId */
    private val _ingestedByParent = MutableStateFlow<Map<String, Int>>(emptyMap())
    val ingestedByParent: StateFlow<Map<String, Int>> = _ingestedByParent.asStateFlow()

    /** 文件夹模式下扫描到的结果，展示在确认页 */
    private val _scanResult = MutableStateFlow<ScanPreview?>(null)
    val scanResult: StateFlow<ScanPreview?> = _scanResult.asStateFlow()

    /** 当前扫描任务 id，用于取消 */
    private val _scanTaskId = MutableStateFlow<String?>(null)
    val scanTaskId: StateFlow<String?> = _scanTaskId.asStateFlow()

    private val _includeSubDirs = MutableStateFlow(true)
    val includeSubDirs: StateFlow<Boolean> = _includeSubDirs.asStateFlow()

    /** 是否连带抓取同目录的 nfo / poster / fanart / thumb */
    private val _fetchArtifacts = MutableStateFlow(true)
    val fetchArtifacts: StateFlow<Boolean> = _fetchArtifacts.asStateFlow()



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
                _selectedLibraryId.filterNotNull(),
                _query.debounce(300),
                _searchOnlyWithMeta,
                _searchScope,
            ) { libId, q, onlyMeta, scope ->
                SearchRequest(libId, q.trim(), onlyMeta, scope)
            }
                .flatMapLatest { req ->
                    _searching.value = req.keyword.isNotEmpty()
                    if (req.keyword.isEmpty()) {
                        repo.observeEntries(req.libraryId)
                    } else if (!req.scope.hasAny) {
                        // 一个字段都没开，直接给空结果，不必查库
                        flowOf(emptyList())
                    } else {
                        repo.searchEntries(req.libraryId, req.keyword, req.onlyMeta, req.scope)
                    }
                }
                // 排序随模式变化实时重排，不重新查库
                .combine(_sortMode) { list, mode -> EntrySorter.sort(list, mode) }
                .collect { _entries.value = it }
        }
    }

    /** 搜索请求参数集合，避免 combine 里塞四元组 */
    private data class SearchRequest(
        val libraryId: String,
        val keyword: String,
        val onlyMeta: Boolean,
        val scope: SearchScope,
    )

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
                .onSuccess { created ->
                    // 等库列表 Flow 把新库推上来再切换选中，
                    // 否则会在同一次重组里既改 libraries 又改 selectedId，
                    // 组合函数可能读到「选中的库还不在列表里」的中间态。
                    val known = libraries.value.any { it.id == created.id }
                    if (!known) {
                        kotlinx.coroutines.delay(50)
                    }
                    _selectedLibraryId.value = created.id
                }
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
        _pickedFiles.clear()
        _folderStats.value = emptyMap()
        scanAggregates = emptyMap()
        _scanResult.value = null
        _pathStack.value = listOf(PickerCrumb(lib.remoteRootId, "根目录"))
        rebuildLocalTree(lib)
        browse(lib.accountId, lib.remoteRootId)
    }

    fun setIncludeSubDirs(include: Boolean) {
        _includeSubDirs.value = include
    }

    fun setFetchArtifacts(fetch: Boolean) {
        _fetchArtifacts.value = fetch
    }

    /** 切换模式：文件模式清掉扫描结果，文件夹模式清掉单选 */
    fun switchMode(mode: AddMode) {
        _addMode.value = mode
        _pickedSelection.value = emptySet()
        _folderStats.value = emptyMap()
        _scanResult.value = null
    }

    fun closePicker() {
        _pickerOpen.value = false
        _pickerItems.value = emptyList()
        _pathStack.value = emptyList()
        _pickedSelection.value = emptySet()
        _pickedFiles.clear()
        _folderStats.value = emptyMap()
        scanAggregates = emptyMap()
        _ingestedByParent.value = emptyMap()
        _scanResult.value = null
    }

    fun togglePick(itemId: String) {
        val current = _pickedSelection.value
        _pickedSelection.value = if (itemId in current) current - itemId else current + itemId
        refreshFolderStats()
    }

    /**
     * 重建每个文件夹的选择状态。
     *
     * 两路数据合并：
     * - **已入库数量**：查数据库（remoteParentId），不用进目录就知道
     * - **本次勾选数量**：浏览过程中缓存在内存里的文件
     *
     * 只查数据库也能覆盖「没进过但库里已有条目」的文件夹 ——
     * 这正是之前圆点全空的原因：只依赖内存缓存，用户没点进去就什么都不知道。
     */
    private fun refreshFolderStats() {
        val selection = _pickedSelection.value
        val ingested = _ingestedByParent.value

        // 本次浏览过程中看到的所有文件夹里可入库的文件
        val browsed = _pickedFiles.values
            .filter { it.isMedia }
            .groupBy { it.parentId }
            .mapValues { (_, files) -> files.size to files.count { it.itemId in selection } }

        val parentIds = browsed.keys + ingested.keys
        val stats = parentIds.associateWith { parentId ->
            val (total, picked) = browsed[parentId] ?: (0 to 0)
            FolderSelection(
                total = total,
                selected = picked,
                ingested = ingested[parentId] ?: 0,
                // 进过这个目录（知道它的直接内容）就算已知
                known = total > 0 || parentId in browsed,
                hasUnknown = false,
            )
        }
        // 已有汇总结果（来自本地树或扫描）的目录：
        // total / ingested 用汇总值 —— 那是含子孙的统计，比只看本层准确；
        // selected 用当前勾选 —— 勾选状态是实时的，不能沿用旧值。
        val base = scanAggregates
        _folderStats.value = if (base.isEmpty()) {
            stats
        } else {
            base.mapValues { (id, old) ->
                val fresh = stats[id]
                if (fresh == null) old else old.copy(selected = fresh.selected)
            } + stats.filterKeys { it !in base }
        }
    }

    /**
     * 根据最近一次扫描的目录树，递归计算每个文件夹的选中状态。
     *
     * 这是用户要的效果：A 下有 A1..A10，A1 全选了 →
     * A 显示半满、A1 显示全满、A2..A10 显示空。
     * 靠 [FolderSelectionAggregator] 自底向上汇总。
     */
    private fun recomputeFolderStatsFromScan() {
        val preview = _scanResult.value ?: return
        val dirs = preview.dirs
        if (dirs.isEmpty()) return

        // 每个目录直接包含的视频数、其中被选中的数
        val filesByDir = preview.files.groupingBy { it.parentId }.eachCount()
        val selectedByDir = preview.files
            .filter { it.fileId in preview.selected }
            .groupingBy { it.parentId }
            .eachCount()

        // 扫描覆盖到的目录 = 这次知道内容的目录
        val visited = dirs.map { it.dirId }.toSet()

        val aggregated = FolderSelectionAggregator.aggregate(
            dirs = dirs,
            visited = visited,
            filesByDir = filesByDir,
            selectedByDir = selectedByDir,
        )

        val ingested = _ingestedByParent.value
        scanAggregates = aggregated.mapValues { (dirId, agg) ->
            FolderSelection(
                total = agg.total,
                selected = agg.selected,
                ingested = ingested[dirId] ?: 0,
                known = agg.known,
                hasUnknown = agg.hasUnknown,
            )
        }
        _folderStats.value = scanAggregates
    }

    /**
     * 从**本地缓存重建整棵目录树**，算出每个目录的入库状态。
     *
     * 关键：不需要扫描网盘。
     * `dir_entries` 已经缓存了所有浏览过/扫描过的目录结构，
     * `media_entries.remoteParentId` 记录了每个已入库视频的归属目录。
     * 两者拼起来，父文件夹就能显示「子树里有多少视频、已入库多少」。
     */
    private fun rebuildLocalTree(lib: LibraryEntity) {
        viewModelScope.launch {
            runCatching {
                val dirs = dirRepo.allKnownDirs(lib.accountId)
                val files = dirRepo.allKnownFiles(lib.accountId)
                val listed = dirRepo.listedDirIds(lib.accountId).toSet()
                val ingested = repo.countMediaByParent(lib.id)
                LocalTreeBuilder.build(
                    rootId = lib.remoteRootId,
                    dirs = dirs,
                    files = files,
                    ingestedByParent = ingested,
                    listedDirIds = listed,
                    isMedia = MediaFormats::isMedia,
                ) to ingested
            }.onSuccess { (result, ingested) ->
                _ingestedByParent.value = ingested
                localTree = result.dirs

                // 圆点表达「已入库进度」：total 是子树视频总数，ingested 是已入库数。
                // selected（本次勾选）单独维护，不影响入库进度判定。
                val built = result.states.mapValues { (_, st) ->
                    FolderSelection(
                        total = st.total,
                        selected = 0,          // 本地树不负责本次勾选
                        ingested = st.ingested,
                        known = st.known,
                        // 子树里有没扫过的分支时必须传 true，
                        // 否则只有 A1 扫过、A2..A10 没扫时，A 会被判成「全部收录」
                        hasUnknown = st.hasUnknown,
                    )
                }
                scanAggregates = built
                _folderStats.value = built
            }.onFailure {
                _ingestedByParent.value = emptyMap()
            }
        }
    }

    /** 文件夹模式下点目录：选中该目录并开始扫描 */
    fun selectFolderAndScan(dirId: String, dirName: String) {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        scanFolder(lib, dirId, dirName)
    }

    /** 扫描当前目录（文件夹模式下的"入库这个文件夹"） */
    fun scanCurrentFolder() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val crumb = _pathStack.value.lastOrNull() ?: return
        scanFolder(lib, crumb.dirId, crumb.name)
    }

    /**
     * 扫描文件夹 —— 交给全局任务队列，后台执行。
     *
     * 扫完通过 onScanned 回填确认页。任务在 TaskManager 里跑，
     * 用户中途关掉面板、切 Tab 都不会中断。
     */
    private fun scanFolder(library: LibraryEntity, dirId: String, dirName: String) {
        _scanResult.value = null
        val taskId = taskService.startScan(
            library = library,
            dirId = dirId,
            dirName = dirName,
            includeSubDirs = _includeSubDirs.value,
        ) { payload ->
            viewModelScope.launch {
                _scanResult.value = ScanPreview(
                    dirName = payload.dirName,
                    dirId = payload.dirId,
                    files = payload.files,
                    skippedNonMedia = payload.skippedNonMedia,
                    skippedDirs = payload.skippedDirs,
                    truncated = payload.truncated,
                    selected = payload.files.map { it.fileId }.toSet(),
                    matchedArtifacts = payload.matchedArtifacts,
                    dirs = payload.dirs,
                )
                // 扫描完成后重算文件夹圆点：现在知道子树里有什么了
                recomputeFolderStatsFromScan()
                if (payload.files.isEmpty()) {
                    _message.value = "这个文件夹里没有找到视频文件"
                }
            }
        }
        _scanTaskId.value = taskId
    }

    /** 扫描结果里勾选/取消单个文件 */
    fun toggleScanFile(fileId: String) {
        val current = _scanResult.value ?: return
        val selected = current.selected
        _scanResult.value = current.copy(
            selected = if (fileId in selected) selected - fileId else selected + fileId
        )
        // 勾选变化要立刻反映到父文件夹的圆点状态
        recomputeFolderStatsFromScan()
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
                val mapped = dir.entries.mapNotNull { it.toPickerItem(dirId) }
                _pickerItems.value = mapped
                // 累积：跨目录勾选后入库时要用到，不能只留当前目录
                mapped.forEach { _pickedFiles[it.itemId] = it }
                refreshFolderStats()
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
        val files = selected
            .mapNotNull { id -> _pickedFiles[id] }
            .filter { it.isMedia }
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
            return
        }
        taskService.startImport(
            library = lib,
            files = files,
            withArtifacts = _fetchArtifacts.value,
        ) { summary ->
            viewModelScope.launch { _message.value = summary }
        }
        // 面板立即关闭，进度交给底部任务栏
        _pickerOpen.value = false
    }

    /** 文件夹模式：入库扫描结果中仍被勾选的文件 —— 走后台任务 */
    fun confirmScanAdd() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val preview = _scanResult.value ?: return
        if (preview.selected.isEmpty()) {
            _message.value = "请至少勾选一个文件"
            return
        }

        val files = buildInboundFiles(preview.files, preview.selected)
        taskService.startImport(
            library = lib,
            files = files,
            withArtifacts = _fetchArtifacts.value,
        ) { summary ->
            viewModelScope.launch {
                _message.value = summary
                _scanResult.value = null
            }
        }
        // 立刻关闭面板，任务在后台继续，底部任务栏可见
        _scanResult.value = null
        _pickerOpen.value = false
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

    // ---------------------------------------------------------- 演员 / 类型作品页

    /**
     * 打开「某演员 / 某类型的全部作品」。
     *
     * 跨库检索：同一个演员可能散落在多个影视库里。
     * 结果是内存过滤，量大时会有短暂延迟，所以给了 loading 状态。
     */
    fun openActorWorks(actorName: String) {
        if (actorName.isBlank()) return
        _workFilter.value = WorkFilter.Actor(actorName)
        loadWorks(WorkFilter.Actor(actorName))
    }

    fun openGenreWorks(genre: String) {
        if (genre.isBlank()) return
        _workFilter.value = WorkFilter.Genre(genre)
        loadWorks(WorkFilter.Genre(genre))
    }

    private fun loadWorks(filter: WorkFilter) {
        viewModelScope.launch {
            _workLoading.value = true
            runCatching {
                when (filter) {
                    is WorkFilter.Actor -> repo.entriesByActor(filter.name)
                    is WorkFilter.Genre -> repo.entriesByGenre(filter.name)
                }
            }.onSuccess {
                _workResults.value = it
            }.onFailure {
                _workResults.value = emptyList()
                _message.value = "检索失败：${it.message}"
            }
            _workLoading.value = false
        }
    }

    fun closeWorks() {
        _workFilter.value = null
        _workResults.value = emptyList()
    }

    fun setWorkSort(mode: SortMode) {
        _workSort.value = mode
    }

    fun closeManager() {
        _managerOpen.value = false
        _managerItems.value = emptyList()
        _managerStack.value = emptyList()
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
        _managerNotice.value = null
        val taskId = taskService.startRefreshDir(
            library = lib,
            dirId = dirId,
            dirName = dirName,
            forceScrape = _forceScrape.value,
        )
        observeRefreshTask(taskId, lib, dirId)
    }

    /**
     * 监听单个刷新任务结束，回填提示并重新读列表。
     * 用任务 id 精确匹配，避免按标题匹配在重名目录上误判。
     */
    private fun observeRefreshTask(taskId: String, library: LibraryEntity, dirId: String) {
        viewModelScope.launch {
            taskManager.tasks.collect { list ->
                val task = list.firstOrNull { it.id == taskId } ?: return@collect
                if (!task.isFinished) return@collect
                _managerNotice.value = task.error?.let { "刷新失败：$it" } ?: task.result
                if (_managerStack.value.lastOrNull()?.dirId == dirId) {
                    loadManagerDir(library.accountId, dirId, forceRefresh = false)
                }
                refreshManagerStats(library.id)
            }
        }
    }

    /** 刷新当前所在目录 */
    fun refreshCurrentDir() {
        val crumb = _managerStack.value.lastOrNull() ?: return
        refreshDir(crumb.dirId, crumb.name)
    }

    /** 递归刷新当前目录下的所有子目录 —— 后台任务 */
    fun refreshCurrentDirRecursive() {
        val lib = libraries.value.firstOrNull { it.id == _selectedLibraryId.value } ?: return
        val crumb = _managerStack.value.lastOrNull() ?: return
        _managerNotice.value = null
        val taskId = taskService.startRefreshRecursive(
            library = lib,
            rootId = crumb.dirId,
            rootName = crumb.name,
            forceScrape = _forceScrape.value,
        )
        observeRefreshTask(taskId, lib, crumb.dirId)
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

    /** 重新解析本地的 meta.nfo（不需要重新下载） */
    fun reparseNfo(entryId: String) {
        viewModelScope.launch {
            repo.reparseEntryNfo(entryId)
                .onSuccess { _message.value = "已重新解析 NFO" }
                .onFailure { _message.value = "重新解析失败：${it.message}" }
        }
    }

    fun attachNfo(entryId: String, nfoText: String) {
        viewModelScope.launch {
            runCatching { repo.attachNfo(entryId, nfoText) }
                .onSuccess { _message.value = "NFO 已保存" }
                .onFailure { _message.value = "NFO 解析失败：${it.message}" }
        }
    }

    /** 当前编辑中的 NFO 原文。null 表示没打开编辑器 */
    private val _nfoDraft = MutableStateFlow<String?>(null)
    val nfoDraft: StateFlow<String?> = _nfoDraft.asStateFlow()

    /** 正在编辑哪个条目。null 表示编辑器没打开 */
    private val _nfoEditingEntryId = MutableStateFlow<String?>(null)
    val nfoEditingEntryId: StateFlow<String?> = _nfoEditingEntryId.asStateFlow()

    /** 打开 NFO 编辑器：读取原文（本地没有就按现有数据生成一份） */
    fun openNfoEditor(entryId: String) {
        _nfoEditingEntryId.value = entryId
        _nfoDraft.value = "载入中…"
        viewModelScope.launch {
            val text = runCatching { repo.nfoTextOf(entryId) }.getOrNull()
            _nfoDraft.value = text ?: "读取 NFO 失败"
        }
    }

    fun updateNfoDraft(text: String) {
        _nfoDraft.value = text
    }

    fun closeNfoEditor() {
        _nfoDraft.value = null
        _nfoEditingEntryId.value = null
    }

    /** 保存 NFO：写文件 + 重新解析 + 回填数据库 */
    fun saveNfoDraft(entryId: String, onDone: () -> Unit = {}) {
        val text = _nfoDraft.value ?: return
        viewModelScope.launch {
            runCatching { repo.attachNfo(entryId, text) }
                .onSuccess {
                    _message.value = "NFO 已保存并重新解析"
                    _nfoDraft.value = null
                    _nfoEditingEntryId.value = null
                    onDone()
                }
                .onFailure { _message.value = "保存失败：${it.message}" }
        }
    }

    /** 上传对话框要展示的「本地有哪些可传的文件」 */
    private val _uploadable = MutableStateFlow<UploadableInfo?>(null)
    val uploadable: StateFlow<UploadableInfo?> = _uploadable.asStateFlow()

    /** 打开上传对话框前，先查本地有什么 */
    fun prepareUpload(entryId: String) {
        _uploadable.value = null
        viewModelScope.launch {
            _uploadable.value = runCatching { repo.uploadableFiles(entryId) }
                .getOrDefault(UploadableInfo(false, false, 0))
        }
    }

    fun clearUploadInfo() {
        _uploadable.value = null
    }

    /** 按用户勾选的内容上传 */
    fun uploadAllToCloud(
        entryId: String,
        uploadNfo: Boolean,
        uploadImages: Boolean,
    ) {
        viewModelScope.launch {
            _message.value = "正在上传…"
            when (val r = repo.uploadAllToCloud(entryId, uploadNfo, uploadImages)) {
                is UploadAllResult.Success -> _message.value = r.summary
                is UploadAllResult.Failure -> _message.value = "上传失败：${r.reason}"
            }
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
        originalTitle: String = "",
        director: String = "",
        genres: List<String> = emptyList(),
        rating: Double? = null,
        runtimeMinutes: Int? = null,
        premiered: String = "",
        studio: String = "",
        countryCode: String = "",
        mpaa: String = "",
        tagline: String = "",
        trailer: String = "",
    ) {
        viewModelScope.launch {
            runCatching {
                repo.saveManualMeta(
                    entryId = entryId,
                    title = title,
                    year = year,
                    mediaType = mediaType,
                    season = season,
                    episode = episode,
                    plot = plot,
                    actors = actors,
                    originalTitle = originalTitle,
                    director = director,
                    genres = genres,
                    rating = rating,
                    runtimeMinutes = runtimeMinutes,
                    premiered = premiered,
                    studio = studio,
                    countryCode = countryCode,
                    mpaa = mpaa,
                    tagline = tagline,
                    trailer = trailer,
                )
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

/**
 * 文件夹的入库状态 —— 驱动右侧圆点。
 *
 * **语义核心：圆点表达「这个文件夹（含所有子目录）里的视频，已经入库了多少」。**
 *
 * - 已入库的算「满」，用户在添加页新勾选的也算「满」（勾了就是打算入库）
 * - 只有真正没碰过的才是空心
 *
 * 为什么要把 ingested 和 selected 分开：
 * 用户在同一棵树上反复操作，已经入库的不该被当成「没选」，
 * 否则每次都显示空心，看不出哪些目录已经处理过了。
 */
data class FolderSelection(
    /** 子树里已知的可入库视频总数 */
    val total: Int,
    /** 本次在添加页勾选的数量 */
    val selected: Int,
    /** 子树里**已经入库**的数量，来自数据库 */
    val ingested: Int,
    /** 这个目录（含子树）的内容是否已知 */
    val known: Boolean,
    /** 子树里是否还有没扫描过、无法统计的分支 */
    val hasUnknown: Boolean = false,
) {
    /**
     * 有效覆盖数：已入库 + 本次勾选。
     * 两者不重叠（已入库的不可能再被勾选入库），可以直接相加。
     */
    val covered: Int get() = ingested + selected

    /** 全满：内容已知、无未知分支，且全部覆盖 */
    val allFilled: Boolean
        get() = known && !hasUnknown && total > 0 && covered >= total

    /** 半满：覆盖了一部分，但没满 */
    val partial: Boolean
        get() = known && covered > 0 && covered < total

    /** 已知且完全没覆盖 */
    val empty: Boolean
        get() = known && covered == 0

    /** 有内容可显示（已入库或本次勾了） */
    val hasContent: Boolean get() = covered > 0
}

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
    /** 扫描走过的目录树（含父子关系），用于文件夹圆点递归聚合 */
    val dirs: List<top.literpan.app.domain.ScannedDir> = emptyList(),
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

/** 作品检索条件 */
sealed class WorkFilter(val label: String) {
    data class Actor(val name: String) : WorkFilter(name)
    data class Genre(val name: String) : WorkFilter(name)
}
