package top.literpan.app.ui.library

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.ui.text.font.FontWeight
import top.literpan.app.data.local.LibraryEntity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.literpan.app.AppContainer
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.ui.common.formatBytes

/** 新建库：填库名、选账号、填网盘目录 ID */
@Composable
fun CreateLibraryDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
    onCreate: (name: String, accountId: String, rootId: String) -> Unit,
) {
    var accounts by remember { mutableStateOf<List<AccountEntity>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var rootId by remember { mutableStateOf("0") }
    var selectedAccountId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val list = container.accountRepository.accounts()
        accounts = list
        selectedAccountId = list.firstOrNull()?.id
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建影视库") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("库名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = rootId,
                    onValueChange = { rootId = it },
                    label = { Text("网盘目录 ID（根目录填 0）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (accounts.isEmpty()) "请先在设置页添加 115 账号" else "绑定账号",
                    style = MaterialTheme.typography.bodyMedium,
                )
                accounts.forEach { acc ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = acc.id == selectedAccountId,
                            onCheckedChange = { selectedAccountId = acc.id },
                        )
                        Text(acc.name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && selectedAccountId != null,
                onClick = {
                    onCreate(name, selectedAccountId.orEmpty(), rootId.ifBlank { "0" })
                },
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 添加视频面板。两种模式：
 * - FILES：逐个勾选视频文件
 * - FOLDER：选中一个目录，递归扫描其下全部视频，可勾选/取消，支持「包含子目录」开关
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddVideoSheet(vm: LibraryViewModel, onDismiss: () -> Unit) {
    val items by vm.pickerItems.collectAsStateWithLifecycle()
    val busy by vm.pickerBusy.collectAsStateWithLifecycle()
    val selection by vm.pickedSelection.collectAsStateWithLifecycle()
    val stack by vm.pathStack.collectAsStateWithLifecycle()
    val mode by vm.addMode.collectAsStateWithLifecycle()
    val preview by vm.scanResult.collectAsStateWithLifecycle()
    val progress by vm.scanProgress.collectAsStateWithLifecycle()
    val includeSub by vm.includeSubDirs.collectAsStateWithLifecycle()
    val fetchArt by vm.fetchArtifacts.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 扫描结果优先展示，扫完再选
            if (preview != null) {
                ScanResultView(vm = vm, preview = preview!!, busy = busy)
                return@Column
            }

            Text("添加方式", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = mode == AddMode.FILES,
                    onClick = { vm.switchMode(AddMode.FILES) },
                    label = { Text("逐个选文件") },
                )
                FilterChip(
                    selected = mode == AddMode.FOLDER,
                    onClick = { vm.switchMode(AddMode.FOLDER) },
                    label = { Text("选文件夹扫描") },
                )
            }

            if (mode == AddMode.FOLDER) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Checkbox(
                            checked = includeSub,
                            onCheckedChange = { vm.setIncludeSubDirs(it) },
                        )
                        Text("包含子目录", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = fetchArt,
                            onCheckedChange = { vm.setFetchArtifacts(it) },
                        )
                        Text("抓取刮削信息", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(
                    "从同目录读取 <视频名>.nfo 与 poster.jpg / fanart.jpg / thumb.jpg",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stack.lastOrNull()?.name ?: "网盘目录",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row {
                    OutlinedButton(
                        onClick = { vm.goUp() },
                        enabled = !busy && stack.size > 1,
                    ) { Text("上级") }
                    if (mode == AddMode.FILES) {
                        Button(
                            onClick = { vm.confirmAdd() },
                            enabled = !busy && selection.isNotEmpty(),
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("入库 (${selection.size})") }
                    } else {
                        Button(
                            onClick = { vm.scanCurrentFolder() },
                            enabled = !busy && stack.isNotEmpty(),
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("扫描此目录") }
                    }
                }
            }

            if (progress != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Text(progress!!, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (busy && preview == null && progress == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text("正在读取网盘目录…", modifier = Modifier.padding(top = 8.dp))
                }
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(items, key = { it.itemId }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item.isDir) {
                                // 点名字进入浏览，文件夹模式下右侧另有「扫描此目录」按钮
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { vm.enterDir(item.itemId, item.name) },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("📁", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            item.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            modifier = Modifier.padding(start = 6.dp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (mode == AddMode.FOLDER) {
                                        TextButton(
                                            onClick = {
                                                vm.selectFolderAndScan(item.itemId, item.name)
                                            },
                                            enabled = !busy,
                                        ) { Text("扫描") }
                                    }
                                }
                            } else {
                                Checkbox(
                                    checked = item.itemId in selection,
                                    onCheckedChange = { vm.togglePick(item.itemId) },
                                    enabled = item.isMedia && mode == AddMode.FILES,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (item.isMedia) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Text(
                                        formatBytes(item.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 扫描结果确认页：勾选/取消单个文件，显示跳过统计 */
@Composable
private fun ScanResultView(
    vm: LibraryViewModel,
    preview: ScanPreview,
    busy: Boolean,
) {
    var filter by remember { mutableStateOf("") }
    val importProgress by vm.importProgress.collectAsStateWithLifecycle()

    Text(
        "扫描「${preview.dirName}」",
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        buildString {
            append("找到 ${preview.files.size} 个视频")
            if (preview.skippedNonMedia > 0) append("，跳过 ${preview.skippedNonMedia} 个非媒体文件")
            if (preview.skippedDirs > 0) append("，跳过 ${preview.skippedDirs} 个目录")
            if (preview.matchedArtifacts > 0) append("，配对 ${preview.matchedArtifacts} 个刮削附件")
            append("，已选 ${preview.selected.size} 个")
            if (preview.cacheHits > 0 || preview.networkHits > 0) {
                append("\n目录来源：缓存 ${preview.cacheHits} / 网络 ${preview.networkHits}")
            }
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
    if (preview.truncated) {
        Text(
            "已达扫描上限，结果不完整，请缩小范围后重新扫描",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    if (importProgress != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp))
            Text(
                importProgress!!,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(onClick = { vm.cancelScan() }, enabled = !busy) { Text("返回") }
        Button(
            onClick = { vm.confirmScanAdd() },
            enabled = !busy && preview.selected.isNotEmpty(),
        ) { Text("入库 (${preview.selected.size})") }
    }

    OutlinedTextField(
        value = filter,
        onValueChange = { filter = it },
        label = { Text("按文件名筛选") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    )

    val shown = if (filter.isBlank()) {
        preview.files
    } else {
        preview.files.filter { it.relativePath.contains(filter, ignoreCase = true) }
    }

    LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
        items(shown, key = { it.fileId }) { file ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { vm.toggleScanFile(file.fileId) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = file.fileId in preview.selected,
                    onCheckedChange = { vm.toggleScanFile(file.fileId) },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${file.relativePath} · ${formatBytes(file.size)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 条目详情：播放 + 元数据配置 */
@Composable
fun EntryDetailDialog(
    entry: MediaEntryEntity,
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
) {
    var showManual by remember { mutableStateOf(false) }
    var showNfoInput by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                entry.title.ifBlank { entry.remoteFileName },
                style = MaterialTheme.typography.titleLarge,
                fontSize = 20.sp,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entry.plot.isNotBlank()) {
                    Text(
                        entry.plot,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 15.sp,
                    )
                }
                if (entry.metaState == MediaEntryEntity.META_NONE) {
                    Text(
                        "尚无元数据。可以用下面的按钮补上标题、简介与海报。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onPlay) { Text("播放") }
                TextButton(onClick = { showNfoInput = true }) { Text("NFO") }
                TextButton(onClick = { showManual = true }) { Text("编辑") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    if (showManual) {
        ManualMetaDialog(entry = entry, vm = vm, onDismiss = { showManual = false })
    }
    if (showNfoInput) {
        NfoInputDialog(entry = entry, vm = vm, onDismiss = { showNfoInput = false })
    }
}

/**
 * NFO 上传：当前用文本框粘贴 NFO 内容。
 * 接系统文件选择器需要 SAF（ActivityResultContracts.OpenDocument），见 README 未完成项。
 */
@Composable
private fun NfoInputDialog(entry: MediaEntryEntity, vm: LibraryViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴 NFO 内容") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "把 .nfo 文件的 XML 内容粘贴到这里，根节点需为 <movie> 或 <tvshow>。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 260.dp),
                    placeholder = { Text("<movie>\n  <title>…</title>\n</movie>") },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    vm.attachNfo(entry.id, text)
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ManualMetaDialog(entry: MediaEntryEntity, vm: LibraryViewModel, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(entry.title.ifBlank { entry.remoteFileName }) }
    var year by remember { mutableStateOf(entry.year?.toString().orEmpty()) }
    var plot by remember { mutableStateOf(entry.plot) }
    var isTv by remember { mutableStateOf(entry.mediaType == MediaEntryEntity.MEDIA_TV) }
    var season by remember { mutableStateOf(entry.season?.toString().orEmpty()) }
    var episode by remember { mutableStateOf(entry.episode?.toString().orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("填写信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = year,
                    onValueChange = { year = it.filter { c -> c.isDigit() } },
                    label = { Text("年份") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isTv, onCheckedChange = { isTv = it })
                    Text("剧集")
                }
                if (isTv) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = season,
                            onValueChange = { season = it.filter { c -> c.isDigit() } },
                            label = { Text("季") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = episode,
                            onValueChange = { episode = it.filter { c -> c.isDigit() } },
                            label = { Text("集") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                OutlinedTextField(
                    value = plot,
                    onValueChange = { plot = it },
                    label = { Text("简介") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    vm.saveManualMeta(
                        entryId = entry.id,
                        title = title,
                        year = year.toIntOrNull(),
                        mediaType = if (isTv) MediaEntryEntity.MEDIA_TV else MediaEntryEntity.MEDIA_MOVIE,
                        season = season.toIntOrNull(),
                        episode = episode.toIntOrNull(),
                        plot = plot,
                        actors = emptyList(),
                    )
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 库操作菜单（长按 Tab 弹出） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryActionsSheet(
    library: LibraryEntity?,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onManageFiles: () -> Unit,
    onDelete: () -> Unit,
) {
    if (library == null) return
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                library.name,
                style = MaterialTheme.typography.titleLarge,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "选择要对这个库执行的操作",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
            )

            ListItem(
                headlineContent = { Text("重命名") },
                supportingContent = { Text("修改库的显示名称") },
                leadingContent = { Icon(Icons.Default.Edit, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onRename),
            )
            ListItem(
                headlineContent = { Text("管理文件") },
                supportingContent = { Text("浏览这个库包含的文件夹，可单独刷新某个目录") },
                leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onManageFiles),
            )
            ListItem(
                headlineContent = {
                    Text("删除这个库", color = MaterialTheme.colorScheme.error)
                },
                supportingContent = { Text("同时删除库内已入库的条目与本地元数据") },
                leadingContent = {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier.clickable(onClick = onDelete),
            )
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** 重命名库 */
@Composable
fun RenameLibraryDialog(
    current: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(current) }
    val valid = name.trim().isNotEmpty() && name.trim() != current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名影视库") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 40) name = it },
                label = { Text("库名称") },
                singleLine = true,
                isError = name.trim().isEmpty(),
                supportingText = {
                    Text("${name.trim().length}/40")
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = valid) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
