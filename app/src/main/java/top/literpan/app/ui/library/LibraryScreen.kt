package top.literpan.app.ui.library

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
import top.literpan.app.domain.EntrySorter
import top.literpan.app.domain.SortMode
import top.literpan.app.domain.SearchScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import top.literpan.app.AppContainer
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.ui.common.EmptyState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    onPlayEntry: (entryId: String, title: String) -> Unit,
    vm: LibraryViewModel = viewModel(
        viewModelStoreOwner = LocalContext.current as androidx.activity.ComponentActivity,
    ) { LibraryViewModel(container) },
) {
    val libraries by vm.libraries.collectAsStateWithLifecycle()
    val selectedId by vm.selectedLibraryId.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val pickerOpen by vm.pickerOpen.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val onlyWithMeta by vm.searchOnlyWithMeta.collectAsStateWithLifecycle()
    val managerOpen by vm.managerOpen.collectAsStateWithLifecycle()
    val workFilter by vm.workFilter.collectAsStateWithLifecycle()
    val detailActors by vm.detailActors.collectAsStateWithLifecycle()
    val detailGenres by vm.detailGenres.collectAsStateWithLifecycle()
    val sortMode by vm.sortMode.collectAsStateWithLifecycle()
    val searchScope by vm.searchScope.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    var showCreate by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showLibraryMenu by remember { mutableStateOf(false) }
    var detailEntry by remember { mutableStateOf<MediaEntryEntity?>(null) }
    var showEditFor by remember { mutableStateOf<MediaEntryEntity?>(null) }
    // 上传确认弹窗：覆盖会先删网盘旧文件，需要用户确认
    var uploadConfirmFor by remember { mutableStateOf<MediaEntryEntity?>(null) }

    val currentLibrary = libraries.firstOrNull { it.id == selectedId }

    /**
     * 系统返回键：按「由内到外」的顺序关闭当前层，最后才交给系统退出。
     *
     * 之前完全没处理，详情页打开时按返回会直接退出 App，
     * 用户丢失整个浏览位置。
     */
    val hasOverlay = detailEntry != null || showEditFor != null || pickerOpen ||
        managerOpen || showCreate || showLibraryMenu || showSearch || workFilter != null
    BackHandler(enabled = hasOverlay) {
        // 由内到外逐层关闭，一次只关一层
        when {
            showEditFor != null -> showEditFor = null
            detailEntry != null -> detailEntry = null
            workFilter != null -> vm.closeWorks()
            showLibraryMenu -> showLibraryMenu = false
            showCreate -> showCreate = false
            pickerOpen -> vm.closePicker()
            managerOpen -> vm.closeManager()
            showSearch -> showSearch = false
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("影视库") },
                actions = {
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Default.Search, contentDescription = "搜索")
                    }
                    // 库设置：改名 / 管理库文件 / 删除
                    if (currentLibrary != null) {
                        IconButton(onClick = { showLibraryMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "库设置")
                        }
                    }
                    IconButton(onClick = { showCreate = true }) {
                        Icon(Icons.Default.Add, contentDescription = "新建库")
                    }
                    Box {
                        IconButton(onClick = { showAddMenu = true }) {
                            Icon(Icons.Default.Movie, contentDescription = "添加视频")
                        }
                        DropdownMenu(
                            expanded = showAddMenu,
                            onDismissRequest = { showAddMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("逐个选文件") },
                                onClick = {
                                    showAddMenu = false
                                    vm.openPicker(AddMode.FILES)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("选文件夹扫描") },
                                onClick = {
                                    showAddMenu = false
                                    vm.openPicker(AddMode.FOLDER)
                                },
                            )
                        }
                    }
                },
            )

            if (libraries.isEmpty()) {
                EmptyState(
                    title = "还没有影视库",
                    hint = "点右上角 + 新建一个库，绑定网盘账号与目录，然后用影片按钮添加视频。",
                )
            } else {
                ScrollableTabRow(
                    selectedTabIndex = libraries.indexOfFirst { it.id == selectedId }.coerceAtLeast(0),
                    edgePadding = 12.dp,
                ) {
                    libraries.forEach { lib ->
                        // 注意：Tab 内部自带 clickable，外部再套 combinedClickable 会被覆盖，
                        // 长按不会触发。库操作改为顶栏的「库设置」按钮。
                        Tab(
                            selected = lib.id == selectedId,
                            onClick = { vm.selectLibrary(lib.id) },
                            text = { Text(lib.name) },
                        )
                    }
                }

                // 排序栏：横向可滚动，避免小屏挤爆
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SortMode.entries.forEach { mode ->
                        FilterChip(
                            selected = sortMode == mode,
                            onClick = { vm.setSortMode(mode) },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }

                // 搜索栏：点搜索图标展开
                if (showSearch) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { vm.setQuery(it) },
                        placeholder = {
                            val hint = if (searchScope.hasAny) {
                                val names = SearchScope.Field.entries
                                    .filter { searchScope.isOn(it) }
                                    .map { it.label }
                                "搜索" + names.joinToString("、")
                            } else {
                                "请先选择搜索范围"
                            }
                            Text(hint)
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { vm.setQuery("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    // 搜索范围：点一下切换某个字段是否参与匹配
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SearchScope.Field.entries.forEach { field ->
                            FilterChip(
                                selected = searchScope.isOn(field),
                                onClick = { vm.toggleSearchField(field) },
                                label = { Text(field.label, fontSize = 12.sp) },
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                    ) {
                        Checkbox(
                            checked = onlyWithMeta,
                            onCheckedChange = { vm.setSearchOnlyWithMeta(it) },
                        )
                        Text("只看已配置元数据", fontSize = 13.sp)
                    }
                }

                if (entries.isEmpty()) {
                    if (query.isNotEmpty()) {
                        EmptyState(
                            title = if (!searchScope.hasAny) "没有选择搜索范围" else "没有匹配的结果",
                            hint = if (!searchScope.hasAny) {
                                "上面至少要开启一个字段（标题 / 文件名 / 简介 / 演员 / 类型）。"
                            } else {
                                "换个关键词试试，或者调整上面的搜索范围。"
                            },
                        )
                    } else {
                        EmptyState(
                            title = "这个库还没有内容",
                            hint = "点右上角影片按钮，从网盘选择视频入库。",
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            EntryCard(
                                entry = entry,
                                showRating = sortMode == SortMode.RATING,
                                onClick = {
                                    detailEntry = entry
                                    vm.loadDetailRelations(entry.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (showCreate) {
            CreateLibraryDialog(
                container = container,
                onDismiss = { showCreate = false },
                onCreate = { name, accountId, rootId ->
                    vm.createLibrary(name, accountId, rootId)
                    showCreate = false
                },
            )
        }

        // 库操作菜单（长按 Tab 触发）
        if (showLibraryMenu) {
            LibraryActionsSheet(
                library = currentLibrary,
                onDismiss = { showLibraryMenu = false },
                onRename = {
                    showLibraryMenu = false
                    showRename = true
                },
                onManageFiles = {
                    showLibraryMenu = false
                    vm.openManager()
                },
                onDelete = {
                    showLibraryMenu = false
                    currentLibrary?.let { vm.deleteLibrary(it.id) }
                },
            )
        }

        if (showRename && currentLibrary != null) {
            RenameLibraryDialog(
                current = currentLibrary!!.name,
                onDismiss = { showRename = false },
                onConfirm = { newName ->
                    vm.renameLibrary(currentLibrary!!.id, newName)
                    showRename = false
                },
            )
        }

        // 添加视频改成全屏页：弹层自带拖拽手势，滑动列表时会误把面板滑走
        if (pickerOpen) {
            AddVideoScreen(vm = vm, onDismiss = { vm.closePicker() })
        }

        if (managerOpen) {
            LibraryFilesSheet(vm = vm, onDismiss = { vm.closeManager() })
        }


        // 详情页作为覆盖层放在 Box 内，才能盖住整屏；
        // 放在 Box 外面会和 Box 平分空间，只占半屏。
        detailEntry?.let { entry ->
            val latest = entries.firstOrNull { it.id == entry.id } ?: entry
            EntryDetailScreen(
                entry = latest,
                actorRows = detailActors,
                genreRows = detailGenres,
                onBack = {
                    detailEntry = null
                    vm.clearDetailRelations()
                },
                onPlay = {
                    detailEntry = null
                    onPlayEntry(entry.id, entry.title.ifBlank { entry.remoteFileName })
                },
                onEdit = { showEditFor = entry },
                onEditNfo = { vm.openNfoEditor(entry.id) },
                onUploadToCloud = { uploadConfirmFor = entry },
                onReparseNfo = { vm.reparseNfo(entry.id) },
                onOpenActor = { name ->
                    detailEntry = null
                    vm.openActorWorks(name)
                },
                onOpenGenre = { genre ->
                    detailEntry = null
                    vm.openGenreWorks(genre)
                },
            )
        }

        // 演员 / 类型作品页 —— 放在 Box 内作为全屏覆盖层
        if (workFilter != null) {
            WorkListScreen(
                vm = vm,
                onBack = { vm.closeWorks() },
                onOpenEntry = { entry ->
                    vm.closeWorks()
                    detailEntry = entry
                    vm.loadDetailRelations(entry.id)
                },
            )
        }
    }

    // 上传确认：覆盖会先删网盘上的旧文件，必须让用户知道
    uploadConfirmFor?.let { entry ->
        AlertDialog(
            onDismissRequest = { uploadConfirmFor = null },
            title = { Text("上传到网盘") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "会把这个条目的 NFO 和图片传到视频所在的网盘目录：",
                        fontSize = 13.sp,
                    )
                    Text(
                        "· meta.nfo\n· 海报（poster）\n· 背景图（fanart）\n· 缩略图（thumb）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "网盘上已有同名文件时会**先删除旧文件再上传**，" +
                            "保证不会出现两个同名的。这是「覆盖」行为。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = entry.id
                        uploadConfirmFor = null
                        vm.uploadAllToCloud(id)
                    },
                ) { Text("覆盖并上传") }
            },
            dismissButton = {
                TextButton(onClick = { uploadConfirmFor = null }) { Text("取消") }
            },
        )
    }

    // NFO 原文编辑器
    val nfoDraft by vm.nfoDraft.collectAsStateWithLifecycle()
    val nfoEditingFor by vm.nfoEditingEntryId.collectAsStateWithLifecycle()
    if (nfoEditingFor != null) {
        NfoEditorDialog(
            text = nfoDraft,
            onChange = { vm.updateNfoDraft(it) },
            onSave = { vm.saveNfoDraft(nfoEditingFor!!) },
            onDismiss = { vm.closeNfoEditor() },
        )
    }

    showEditFor?.let { entry ->
        val latest = entries.firstOrNull { it.id == entry.id } ?: entry
        // 编辑框里要预填演员/类型，这两个来自关联表。
        // 详情页没打开过时它们是空的，这里主动拉一次。
        LaunchedEffect(entry.id) { vm.loadDetailRelations(entry.id) }
        ManualMetaDialog(entry = latest, vm = vm, onDismiss = { showEditFor = null })
    }
}

@Composable
private fun EntryCard(
    entry: MediaEntryEntity,
    showRating: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
            contentAlignment = Alignment.Center,
        ) {
            // 海报是否存在只在条目变化时算一次，不要在每帧组合里查文件系统
            val posterPath = remember(entry.posterLocalPath) {
                entry.posterLocalPath?.takeIf { runCatching { File(it).exists() }.getOrDefault(false) }
            }
            if (posterPath != null) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(File(posterPath))
                        .crossfade(true)
                        .build(),
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // 无海报时用渐变底 + 首字，比空图标更耐看
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = entry.title.ifBlank { entry.remoteFileName }.take(1),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    )
                }
            }
            // 按评分排序时把分数显示出来，否则看不出排序依据
            if (showRating) {
                val rating = EntrySorter.ratingOf(entry)
                if (rating != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(5.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        val ratingText = if (rating % 1.0 == 0.0) {
                            rating.toInt().toString()
                        } else {
                            String.format(java.util.Locale.US, "%.1f", rating)
                        }
                        Text(
                            "★ $ratingText",
                            fontSize = 10.sp,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            if (entry.metaState == MediaEntryEntity.META_NONE) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        "待配置",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        Text(
            text = entry.title.ifBlank { entry.remoteFileName },
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}
