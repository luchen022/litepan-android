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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.literpan.app.AppContainer
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.MediaEntryEntity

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
fun ManualMetaDialog(entry: MediaEntryEntity, vm: LibraryViewModel, onDismiss: () -> Unit) {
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
