package top.literpan.app.ui.task

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.literpan.app.data.task.TaskManager
import top.literpan.app.data.task.TaskState
import top.literpan.app.data.task.TaskStatus

/**
 * 底部任务栏。
 *
 * 没有任务时完全不占位；有任务时固定显示一条，点开看详情列表。
 * 这样扫描 / 入库 / 刷新都能在后台跑，用户随时能看到进度。
 */
@Composable
fun TaskBar(
    manager: TaskManager,
    onOpenTasks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tasks by manager.tasks.collectAsStateWithLifecycle()

    // 任务详情在「任务」Tab 里管理，这里只做一行轻量提示
    val active = tasks.filter { it.isActive }
    val panelVisible = active.isNotEmpty()

    AnimatedVisibility(
        visible = panelVisible,
        enter = expandVertically(),
        exit = shrinkVertically(),
        modifier = modifier,
    ) {
        val current = active.firstOrNull()
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 3.dp,
        ) {
            Column(modifier = Modifier.clickable(onClick = onOpenTasks)) {
                if (current != null) {
                    TaskRow(
                        task = current,
                        compact = true,
                        onClick = onOpenTasks,
                        onCancel = { manager.cancel(current.id) },
                    )
                    if (active.size > 1) {
                        Text(
                            "另有 ${active.size - 1} 个任务，点此查看全部",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskRow(
    task: TaskState,
    compact: Boolean,
    onClick: () -> Unit,
    onCancel: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 状态图标
        when (task.status) {
            TaskStatus.QUEUED, TaskStatus.RUNNING -> CircularProgressIndicator(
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

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                task.title,
                fontSize = if (compact) 13.sp else 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val line = when (task.status) {
                TaskStatus.QUEUED -> "排队中…"
                TaskStatus.RUNNING -> task.detail.ifBlank { "处理中…" }
                TaskStatus.PAUSED -> "已暂停"
                TaskStatus.SUCCESS -> task.result.ifBlank { "已完成" }
                TaskStatus.FAILED -> task.error ?: "失败"
                TaskStatus.CANCELLED -> "已取消"
            }
            Text(
                line,
                fontSize = 11.sp,
                color = if (task.status == TaskStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )

            // 有确切进度才画进度条
            val fraction = task.progressFraction
            if (fraction != null && task.status == TaskStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (!task.isFinished) {
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "取消任务",
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "移除",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
