package top.literpan.app.ui.library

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
import androidx.compose.ui.unit.dp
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

/** 添加视频：浏览网盘目录，多选视频入库 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddVideoSheet(vm: LibraryViewModel, onDismiss: () -> Unit) {
    val items by vm.pickerItems.collectAsStateWithLifecycle()
    val busy by vm.pickerBusy.collectAsStateWithLifecycle()
    val selection by vm.pickedSelection.collectAsStateWithLifecycle()
    val stack by vm.pathStack.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stack.lastOrNull()?.name ?: "网盘目录",
                    style = MaterialTheme.typography.titleMedium,
                )
                Row {
                    OutlinedButton(
                        onClick = { vm.goUp() },
                        enabled = !busy && stack.size > 1,
                    ) { Text("上级") }
                    Button(
                        onClick = { vm.confirmAdd() },
                        enabled = !busy && selection.isNotEmpty(),
                        modifier = Modifier.padding(start = 8.dp),
                    ) { Text("入库 (${selection.size})") }
                }
            }

            if (busy) {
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
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(items, key = { it.itemId }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item.isDir) {
                                Text(
                                    "📁 ${item.name}",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 8.dp)
                                        .clickable { vm.enterDir(item.itemId, item.name) },
                                )
                            } else {
                                Checkbox(
                                    checked = item.itemId in selection,
                                    onCheckedChange = { vm.togglePick(item.itemId) },
                                    enabled = item.isMedia,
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

/** 条目详情：播放 + 元数据配置 */
@Composable
fun EntryDetailDialog(
    entry: MediaEntryEntity,
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
) {
    var showManual by remember { mutableStateOf(false) }
    var showNfoInput by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.title.ifBlank { entry.remoteFileName }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("类型：${entry.mediaType}")
                entry.year?.let { Text("年份：$it") }
                if (entry.plot.isNotBlank()) Text(entry.plot)
                if (entry.metaState == MediaEntryEntity.META_NONE) {
                    Text(
                        "尚无元数据，上传 NFO 或手动填写。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { showNfoInput = true }) { Text("上传 NFO") }
                TextButton(onClick = { showManual = true }) { Text("手动填写") }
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
