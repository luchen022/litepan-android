package top.literpan.app.ui.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.domain.EntrySorter
import top.literpan.app.domain.SortMode
import top.literpan.app.ui.common.EmptyState

/**
 * 「某演员 / 某类型的全部作品」列表页。
 *
 * 从详情页点演员头像或类型标签进入，跨库检索，
 * 顶部可切换排序方式（评分 / 名称 / 年份 / 入库时间）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkListScreen(
    vm: LibraryViewModel,
    onBack: () -> Unit,
    onOpenEntry: (MediaEntryEntity) -> Unit,
) {
    val filter by vm.workFilter.collectAsStateWithLifecycle()
    val results by vm.sortedWorkResults.collectAsStateWithLifecycle()
    val loading by vm.workLoading.collectAsStateWithLifecycle()
    val sort by vm.workSort.collectAsStateWithLifecycle()

    val current = filter ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(current.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            when (current) {
                                is WorkFilter.Actor -> "演员作品 · ${results.size} 部"
                                is WorkFilter.Genre -> "同类作品 · ${results.size} 部"
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 排序栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SortMode.entries.forEach { mode ->
                    FilterChip(
                        selected = sort == mode,
                        onClick = { vm.setWorkSort(mode) },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                results.isEmpty() -> EmptyState(
                    title = "没有找到作品",
                    hint = "这个库里没有其他条目属于「${current.label}」。",
                )

                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(results, key = { it.id }) { entry ->
                        WorkCard(
                            entry = entry,
                            showRating = sort == SortMode.RATING,
                            onClick = { onOpenEntry(entry) },
                        )
                    }
                }
            }
        }
    }
}

/** 作品卡片：海报 + 标题 + 可选评分角标 */
@Composable
private fun WorkCard(
    entry: MediaEntryEntity,
    showRating: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
            contentAlignment = Alignment.Center,
        ) {
            val posterPath = androidx.compose.runtime.remember(entry.posterLocalPath) {
                entry.posterLocalPath?.takeIf { p ->
                    p.isNotBlank() && runCatching { File(p).isFile }.getOrDefault(false)
                }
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
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = EntrySorter.displayTitle(entry).take(1),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    )
                }
            }

            // 评分角标
            if (showRating) {
                val rating = EntrySorter.ratingOf(entry)
                if (rating != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            "★ ${formatRating(rating)}",
                            fontSize = 10.sp,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        Text(
            text = EntrySorter.displayTitle(entry),
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
        )
    }
}

/** 8.0 显示为 "8"，8.5 显示为 "8.5" */
private fun formatRating(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format(java.util.Locale.US, "%.1f", value)
