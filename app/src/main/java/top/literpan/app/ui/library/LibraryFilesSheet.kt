package top.literpan.app.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.literpan.app.ui.common.formatBytes

/**
 * 库文件管理面板。
 *
 * 浏览这个影视库绑定的网盘目录结构，每个文件夹右侧有单独的刷新按钮：
 * 点某个文件夹只刷新它自己 —— 绕过缓存直接请求 115，并覆盖写回数据库。
 * 这正是需求里的「A 文件夹 / B 文件夹 可以单独刷新」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryFilesSheet(vm: LibraryViewModel, onDismiss: () -> Unit) {
    val stack by vm.managerStack.collectAsStateWithLifecycle()
    val items by vm.managerItems.collectAsStateWithLifecycle()
    val busy by vm.managerBusy.collectAsStateWithLifecycle()
    val refreshing by vm.refreshingDirs.collectAsStateWithLifecycle()
    val notice by vm.managerNotice.collectAsStateWithLifecycle()
    val stats by vm.managerStats.collectAsStateWithLifecycle()
    val forceScrape by vm.forceScrape.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stack.lastOrNull()?.name ?: "库文件",
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    stats?.let {
                        Text(
                            "库内已入库 ${it.libraryEntryCount} 项 · 当前目录 ${it.remoteItemCount} 项",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { vm.managerUp() },
                    enabled = !busy && stack.size > 1,
                ) { Text("上级") }
            }

            Text(
                "刷新会同时做两件事：① 绕过缓存重新拉取该目录 ② 同步目录里已入库视频的刮削附件（nfo / 海报 / 背景图）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp),
            ) {
                Checkbox(
                    checked = forceScrape,
                    onCheckedChange = { vm.setForceScrape(it) },
                )
                Text("强制重新下载刮削（忽略是否变化）", fontSize = 12.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.refreshCurrentDir() },
                    enabled = !busy && stack.isNotEmpty(),
                ) { Text("刷新本目录") }
                OutlinedButton(
                    onClick = { vm.refreshCurrentDirRecursive() },
                    enabled = !busy && stack.isNotEmpty(),
                ) { Text("递归刷新") }
            }

            if (notice != null) {
                Text(
                    notice!!,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))

            if (busy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Text("正在处理…", style = MaterialTheme.typography.bodySmall)
                }
            }

            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(items, key = { it.itemId }) { item ->
                    val isRefreshing = item.itemId in refreshing
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (item.isDir) {
                                        Modifier.clickable {
                                            vm.managerEnter(item.itemId, item.name)
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (item.isDir) {
                                    Icons.Default.Folder
                                } else {
                                    Icons.Default.Movie
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (item.isDir) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(
                                    item.name,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (item.isDir) "文件夹" else formatBytes(item.size),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        // 只对文件夹给刷新按钮：刷文件没有意义，刷目录才会更新目录缓存
                        if (item.isDir) {
                            if (isRefreshing) {
                                Box(
                                    modifier = Modifier.size(48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                }
                            } else {
                                IconButton(
                                    onClick = { vm.refreshDir(item.itemId, item.name) },
                                    enabled = !busy,
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "刷新此目录",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                if (items.isEmpty() && !busy) {
                    item {
                        Text(
                            "这个目录下没有内容",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.size(8.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("关闭") }
            Spacer(Modifier.size(8.dp))
        }
    }
}
