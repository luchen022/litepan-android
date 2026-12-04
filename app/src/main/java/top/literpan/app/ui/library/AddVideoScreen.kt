package top.literpan.app.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.literpan.app.ui.common.formatBytes

/**
 * 添加视频 —— 全屏页面。
 *
 * 设计变更原因：
 * 原来是 ModalBottomSheet，有两个硬伤：
 * 1. 弹层自带垂直拖拽手势，用户滑动文件列表时经常被判定成拖弹层，直接把面板滑走
 * 2. 高度受限（最多半屏多一点），长目录文件列表只能反复滚动
 *
 * 改成全屏后：没有任何拖拽手势，列表滚动不会误触；空间也够。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddVideoScreen(
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
) {
    val items by vm.pickerItems.collectAsStateWithLifecycle()
    val busy by vm.pickerBusy.collectAsStateWithLifecycle()
    val selection by vm.pickedSelection.collectAsStateWithLifecycle()
    val stack by vm.pathStack.collectAsStateWithLifecycle()
    val mode by vm.addMode.collectAsStateWithLifecycle()
    val preview by vm.scanResult.collectAsStateWithLifecycle()
    val includeSub by vm.includeSubDirs.collectAsStateWithLifecycle()
    val fetchArt by vm.fetchArtifacts.collectAsStateWithLifecycle()
    val folderStats by vm.folderStats.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(if (mode == AddMode.FOLDER) "选择文件夹" else "选择视频文件")
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (mode == AddMode.FOLDER) {
                            "扫描整个目录，逐个确认后再入库"
                        } else {
                            "已选 ${selection.size} 个"
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (mode == AddMode.FILES) {
                        Button(
                            onClick = { vm.confirmAdd() },
                            enabled = !busy && selection.isNotEmpty(),
                        ) { Text("入库 (${selection.size})") }
                    } else {
                        Button(
                            onClick = { vm.scanCurrentFolder() },
                            enabled = !busy && stack.isNotEmpty(),
                        ) { Text("扫描此目录") }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // 扫描结果优先展示
            if (preview != null) {
                ScanResultPane(vm = vm, preview = preview!!, busy = busy)
                return@Column
            }

            // 模式切换
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Checkbox(
                            checked = includeSub,
                            onCheckedChange = { vm.setIncludeSubDirs(it) },
                        )
                        Text("包含子目录", fontSize = 13.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = fetchArt,
                            onCheckedChange = { vm.setFetchArtifacts(it) },
                        )
                        Text("抓取刮削", fontSize = 13.sp)
                    }
                }
                Text(
                    "从同目录读取 <视频名>.nfo 与 poster.jpg / fanart.jpg / thumb.jpg",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            // 当前路径
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stack.lastOrNull()?.name ?: "网盘目录",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { vm.goUp() },
                    enabled = !busy && stack.size > 1,
                ) { Text("上级") }
            }

            HorizontalDivider()

            if (busy) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(
                            "正在读取网盘目录…",
                            modifier = Modifier.padding(top = 10.dp),
                            fontSize = 13.sp,
                        )
                    }
                }
            } else {
                // 全屏高度，可以放心滚动，不会被误判成拖拽面板
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items, key = { it.itemId }) { item ->
                        PickerRow(
                            item = item,
                            mode = mode,
                            checked = item.itemId in selection,
                            busy = busy,
                            folderStat = folderStats[item.itemId],
                            onToggle = { vm.togglePick(item.itemId) },
                            onEnter = { vm.enterDir(item.itemId, item.name) },
                            onScan = { vm.selectFolderAndScan(item.itemId, item.name) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    item: PickerItem,
    mode: AddMode,
    checked: Boolean,
    busy: Boolean,
    folderStat: FolderSelection?,
    onToggle: () -> Unit,
    onEnter: () -> Unit,
    onScan: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.isDir) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            // 整个标题区可点进入目录
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onEnter)
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    item.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (mode == AddMode.FOLDER) {
                    Text(
                        folderSubtitle(folderStat),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (mode == AddMode.FOLDER) {
                SelectionDot(
                    stat = folderStat,
                    enabled = !busy,
                    onClick = onScan,
                )
            }
        } else {
            Checkbox(
                checked = checked,
                onCheckedChange = { if (item.isMedia && mode == AddMode.FILES) onToggle() },
                enabled = item.isMedia && mode == AddMode.FILES,
            )
            Icon(
                Icons.Default.Movie,
                contentDescription = null,
                tint = if (item.isMedia) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                },
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = item.isMedia && mode == AddMode.FILES) { onToggle() },
            ) {
                Text(
                    item.name,
                    fontSize = 13.sp,
                    color = if (item.isMedia) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatBytes(item.size),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 文件夹状态圆点。
 *
 * 语义按用户反馈修正过：**已入库的文件夹不该显示成空心** ——
 * 库里本来就有记录，没必要等用户点进去才发现。
 *
 * - **实心** —— 本次看到的全都勾上了
 * - **半满** —— 勾了一部分
 * - **内部小点** —— **已入库**但本次没勾（表达「这里面已经有东西了」）
 * - **空心** —— 真的什么都没有
 */
@Composable
private fun SelectionDot(
    stat: FolderSelection?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 圆点表达「已收录 + 本次勾选」的覆盖进度
    val filled = stat?.allFilled == true
    val partial = stat?.partial == true
    // 有没扫描过的分支：外圈画成虚线段，提示「这里还有不知道的部分」
    val hasUnknown = stat?.hasUnknown == true
    val alpha = if (enabled) 1f else 0.4f
    val activeColor = MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.outline

    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(22.dp)) {
            val r = size.minDimension / 2f
            val stroke = r * 0.22f

            when {
                filled -> drawCircle(color = activeColor.copy(alpha = alpha), radius = r)

                partial -> {
                    // 外环：有未知分支时画成断续弧，直观表达「只覆盖了一部分」
                    if (hasUnknown) {
                        val dashCount = 8
                        repeat(dashCount) { i ->
                            drawArc(
                                color = activeColor.copy(alpha = alpha * 0.85f),
                                startAngle = (360f / dashCount) * i + 8f,
                                sweepAngle = (360f / dashCount) * 0.6f,
                                useCenter = false,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                            )
                        }
                    } else {
                        drawCircle(
                            color = activeColor.copy(alpha = alpha),
                            radius = r - stroke / 2,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                        )
                    }
                    // 内部填满一部分，直观表达「选了一部分」
                    val innerRadius = (r - stroke * 1.2f).coerceAtLeast(0f)
                    val ratio = if (stat != null && stat.total > 0) {
                        (stat.covered.toFloat() / stat.total).coerceIn(0.15f, 0.85f)
                    } else {
                        0.5f
                    }
                    drawArc(
                        color = activeColor.copy(alpha = alpha),
                        startAngle = 90f,
                        sweepAngle = 360f * ratio,
                        useCenter = true,
                        topLeft = androidx.compose.ui.geometry.Offset(
                            center.x - innerRadius,
                            center.y - innerRadius,
                        ),
                        size = androidx.compose.ui.geometry.Size(innerRadius * 2, innerRadius * 2),
                    )
                }

                else -> drawCircle(
                    color = idleColor.copy(alpha = alpha),
                    radius = r - stroke / 2,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                )
            }
        }
    }
}

/**
 * 文件夹副标题 —— 直接告诉用户入库进度。
 *
 * 用户的核心诉求是「方便管理」：一眼看出哪些目录已经处理完、哪些还有漏的。
 * 所以这里优先显示「已入库 x / 总数 y」，而不是勾选状态。
 */
private fun folderSubtitle(stat: FolderSelection?): String {
    if (stat == null) return "本地无记录，点圆点扫描"
    return when {
        // 全知道、全入库
        stat.allFilled -> "已全部收录 ${stat.ingested} 部"

        // 有未知分支 —— 必须显式说「部分扫描」，不能假装全知道
        stat.hasUnknown && stat.ingested > 0 ->
            "已收录 ${stat.ingested} / ${stat.total}，部分目录未扫描"

        stat.hasUnknown && stat.total > 0 -> "已收录 ${stat.total} 部，部分目录未扫描"

        // 已知但部分入库
        stat.ingested > 0 && stat.total > 0 ->
            "已收录 ${stat.ingested} / ${stat.total}" +
                if (stat.selected > 0) "，本次勾选 ${stat.selected}" else ""

        // 有视频但一个都没入库
        stat.known && stat.total > 0 -> "共 ${stat.total} 部，未收录"

        // 已知确实没视频
        stat.known && stat.total == 0 -> "这里没有可入库的视频"

        else -> "本地无记录，点圆点扫描"
    }
}

/** 扫描结果确认区（全屏页面内使用） */
@Composable
private fun ScanResultPane(
    vm: LibraryViewModel,
    preview: ScanPreview,
    busy: Boolean,
) {
    var filter by remember { mutableStateOf("") }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            "扫描「${preview.dirName}」",
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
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
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (preview.truncated) {
            Text(
                "已达扫描上限，结果不完整，请缩小范围后重新扫描",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.error,
            )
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

        val shown = remember(preview, filter) {
            if (filter.isBlank()) {
                preview.files
            } else {
                preview.files.filter { it.relativePath.contains(filter, ignoreCase = true) }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(shown, key = { it.fileId }) { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.toggleScanFile(file.fileId) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = file.fileId in preview.selected,
                        onCheckedChange = { vm.toggleScanFile(file.fileId) },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            file.name,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${file.relativePath} · ${formatBytes(file.size)}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
