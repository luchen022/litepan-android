package top.literpan.app.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.literpan.app.AppContainer
import top.literpan.app.data.task.TaskState
import top.literpan.app.data.task.TaskStatus
import top.literpan.app.ui.common.EmptyState

/**
 * 任务页 —— 与影视库/文件/设置同级的第四个 Tab。
 *
 * 任务栏只在底栏上方显示「当前正在跑的一个」，这里是完整的管理界面：
 * 全部任务、进度、暂停/继续、失败重试、取消、清理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskScreen(container: AppContainer) {
    val manager = container.taskManager
    val tasks by manager.tasks.collectAsStateWithLifecycle()

    val active = tasks.filter { it.isActive }
    val finished = tasks.filter { it.isFinished }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("任务") },
                actions = {
                    if (finished.isNotEmpty()) {
                        TextButton(onClick = { manager.clearFinished() }) {
                            Text("清除已完成", fontSize = 13.sp)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (active.isNotEmpty()) {
                Text(
                    "进行中 ${active.size} 个",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                )
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(active, key = { it.id }) { task ->
                    TaskCard(task, manager)
                    HorizontalDivider()
                }
                if (finished.isNotEmpty()) {
                    item {
                        Text(
                            "已完成",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                    items(finished, key = { it.id }) { task ->
                        TaskCard(task, manager)
                        HorizontalDivider()
                    }
                }
                if (tasks.isEmpty()) {
                    item {
                        EmptyState(
                            title = "没有任务",
                            hint = "在影视库里扫描文件夹、入库视频或刷新目录，都会在这里显示进度。",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: TaskState,
    manager: top.literpan.app.data.task.TaskManager,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusIcon(task.status)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            ) {
                Text(
                    task.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when (task.status) {
                        TaskStatus.QUEUED -> "排队中…"
                        TaskStatus.RUNNING -> "执行中"
                        TaskStatus.PAUSED -> "已暂停"
                        TaskStatus.SUCCESS -> "已完成"
                        TaskStatus.FAILED -> "失败"
                        TaskStatus.CANCELLED -> "已取消"
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 操作按钮：按状态给出不同组合
            when (task.status) {
                TaskStatus.RUNNING -> {
                    IconButton(onClick = { manager.pause(task.id) }) {
                        Icon(
                            Icons.Default.Pause,
                            contentDescription = "暂停",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = { manager.cancel(task.id) }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "取消",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                TaskStatus.PAUSED -> {
                    IconButton(onClick = { manager.resume(task.id) }) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "继续",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = { manager.cancel(task.id) }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "取消",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                TaskStatus.QUEUED -> {
                    IconButton(onClick = { manager.cancel(task.id) }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "取消",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                TaskStatus.FAILED -> {
                    if (task.retryable) {
                        IconButton(onClick = { manager.retry(task.id) }) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "重试",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = { manager.remove(task.id) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "移除",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                else -> {
                    IconButton(onClick = { manager.remove(task.id) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "移除",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 进度条
        val fraction = task.progressFraction
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${task.current}/${task.total}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 细节 / 结果 / 错误
        val detailText = when {
            task.status == TaskStatus.FAILED -> task.error ?: ""
            task.status == TaskStatus.SUCCESS -> task.result
            task.status == TaskStatus.CANCELLED -> task.result
            else -> task.detail
        }
        if (detailText.isNotBlank()) {
            Text(
                detailText,
                fontSize = 12.sp,
                color = if (task.status == TaskStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun StatusIcon(status: TaskStatus) {
    when (status) {
        TaskStatus.QUEUED -> CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
        )

        TaskStatus.RUNNING -> CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
        )

        TaskStatus.PAUSED -> Icon(
            Icons.Default.Pause,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TaskStatus.SUCCESS -> Icon(
            Icons.Default.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.primary,
        )

        TaskStatus.FAILED -> Icon(
            Icons.Default.Error,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.error,
        )

        TaskStatus.CANCELLED -> Icon(
            Icons.Default.Close,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
