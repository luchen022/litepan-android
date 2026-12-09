package top.literpan.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import top.literpan.app.ui.library.EntryDetailScreen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.literpan.app.AppContainer
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.domain.PlaybackProgress

/**
 * 播放历史。
 *
 * 只列「播过一段、还没看完」的条目，按最近播放时间倒序。
 * 每行带播放进度条 —— 用户关心的就是「看到哪了」。
 *
 * 点条目进**详情页**，和影视库首页一致。
 * 之前是直接开播，用户点错了就没法回看简介、演员这些信息。
 * 真正开始播放在详情页里点。
 */
@Composable
fun HistoryScreen(
    container: AppContainer,
    onPlayEntry: (entryId: String, title: String) -> Unit,
    vm: HistoryViewModel = viewModel(
        viewModelStoreOwner = LocalContext.current as androidx.activity.ComponentActivity,
    ) { HistoryViewModel(container) },
) {
    val items by remember(container) {
        container.libraryRepository.observeContinueWatching(100)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val actorRows by vm.actors.collectAsStateWithLifecycle()
    val genreRows by vm.genres.collectAsStateWithLifecycle()

    // 当前打开的详情条目
    var detailEntry by remember { mutableStateOf<MediaEntryEntity?>(null) }

    // 返回键：详情页开着时先退出详情，而不是退出整个页面
    BackHandler(enabled = detailEntry != null) {
        detailEntry = null
        vm.clearRelations()
    }

    detailEntry?.let { opened ->
        // 列表里的数据可能已更新（比如刚播过），优先用最新的
        val latest = items.firstOrNull { it.id == opened.id } ?: opened
        EntryDetailScreen(
            entry = latest,
            actorRows = actorRows,
            genreRows = genreRows,
            onBack = {
                detailEntry = null
                vm.clearRelations()
            },
            onPlay = {
                detailEntry = null
                vm.clearRelations()
                onPlayEntry(latest.id, latest.title.ifBlank { latest.remoteFileName })
            },
            // 历史页只读：不显示编辑入口，避免和影视库页状态打架
            onEdit = {},
            onReparseNfo = {},
            onOpenActor = {},
            onOpenGenre = {},
            showEditActions = false,
        )
        return
    }

    if (items.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "还没有观看记录",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "播放过的影片会出现在这里，方便接着看",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { it.id }) { entry ->
            HistoryRow(
                entry = entry,
                onClick = {
                    // 进详情，不直接播
                    detailEntry = entry
                    vm.loadRelations(entry.id)
                },
            )
        }
    }
}

@Composable
private fun HistoryRow(
    entry: MediaEntryEntity,
    onClick: () -> Unit,
) {
    val ratio = PlaybackProgress.ratio(entry.playPositionMs, entry.durationMs)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        // 左侧海报
        Box(
            modifier = Modifier
                .height(96.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val posterPath = remember(entry.posterLocalPath) {
                entry.posterLocalPath?.takeIf {
                    runCatching { File(it).exists() }.getOrDefault(false)
                }
            }
            if (posterPath != null) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(File(posterPath))
                        .crossfade(true)
                        .build(),
                    contentDescription = entry.displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        entry.displayTitle.take(1),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .padding(start = 10.dp)
                .fillMaxWidth(),
        ) {
            Text(
                entry.displayTitle,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                buildString {
                    append("看到 ")
                    append(PlaybackProgress.format(entry.playPositionMs))
                    if (entry.durationMs > 0) {
                        append(" / ")
                        append(PlaybackProgress.format(entry.durationMs))
                    }
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            if (entry.durationMs > 0) {
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
                Text(
                    "剩余 ${(100 - ratio * 100).toInt()}%",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            if (entry.lastPlayedAt > 0) {
                Text(
                    relativeTime(entry.lastPlayedAt),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** 相对时间：刚刚 / N 分钟前 / N 小时前 / N 天前 / 具体日期 */
private fun relativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    if (diff < 0) return "刚刚"
    val minute = 60_000L
    val hour = 60 * minute
    val day = 24 * hour
    return when {
        diff < minute -> "刚刚"
        diff < hour -> "${diff / minute} 分钟前"
        diff < day -> "${diff / hour} 小时前"
        diff < 7 * day -> "${diff / day} 天前"
        else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ts))
    }
}

/** 条目的显示名：优先 title，回落到原始文件名 */
private val MediaEntryEntity.displayTitle: String
    get() = title.ifBlank { remoteFileName }
