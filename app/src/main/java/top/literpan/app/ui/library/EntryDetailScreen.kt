package top.literpan.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.parseMetaJson

/**
 * 条目详情页 —— 全屏沉浸式。
 *
 * 背景优先用 fanart（背景图），没有则退回 poster。
 * 这是用户明确要的效果：点进去后整页背景变成与该视频相关的图，
 * 下方展示 NFO 解析出的信息（标题/年份/简介/演员）。
 */
@Composable
fun EntryDetailScreen(
    entry: MediaEntryEntity,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onReparseNfo: () -> Unit,
) {
    // 背景：优先 fanart，其次 poster。都做存在性检查（只算一次）
    val background = remember(entry.fanartLocalPath, entry.posterLocalPath) {
        listOfNotNull(entry.fanartLocalPath, entry.posterLocalPath)
            .firstOrNull { runCatching { File(it).exists() }.getOrDefault(false) }
    }
    // 封面小图
    val poster = remember(entry.posterLocalPath) {
        entry.posterLocalPath?.takeIf { runCatching { File(it).exists() }.getOrDefault(false) }
    }

    val actors = remember(entry.actorsJson) { parseActors(entry.actorsJson) }
    val meta = remember(entry.metaJson) { parseMetaJson(entry.metaJson) }
    val title = entry.title.ifBlank { entry.remoteFileName }

    Box(modifier = Modifier.fillMaxSize()) {
        // ---- 背景层
        if (background != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(File(background))
                    .crossfade(true)
                    // 限制解码尺寸：全屏背景不需要原图分辨率。
                    // 之前用 Modifier.blur 对整屏做 RenderEffect，大图会把
                    // 内存翻倍占满，低端机直接 OOM 闪退。
                    .size(1080)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 渐变遮罩：让底部信息区有足够对比度
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Black.copy(alpha = 0.82f),
                            Color.Black.copy(alpha = 0.95f),
                        )
                    )
                )
        )

        // ---- 内容层
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "编辑信息",
                        tint = Color.White,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.Top) {
                // 海报
                if (poster != null && poster != background) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(File(poster))
                            .size(320)
                            .crossfade(true)
                            .build(),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(108.dp)
                            .height(162.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.width(14.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 原名（与标题不同时展示）
                    val originalTitle = meta["originalTitle"].orEmpty()
                    if (originalTitle.isNotBlank() && originalTitle != title) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            originalTitle,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        meta["rating"]?.let { MetaChip("★ $it") }
                        entry.year?.let { MetaChip("$it") }
                        MetaChip(if (entry.mediaType == MediaEntryEntity.MEDIA_TV) "剧集" else "电影")
                        meta["runtime"]?.let { MetaChip("${it}分钟") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        entry.remoteFileName,
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 播放按钮
            Button(
                onClick = onPlay,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("播放", fontSize = 16.sp)
            }

            Spacer(Modifier.height(22.dp))

            // 类型 / 导演 / 发行
            val infoRows = buildList {
                meta["genre"]?.takeIf { it.isNotBlank() }?.let { add("类型" to it) }
                meta["director"]?.takeIf { it.isNotBlank() }?.let { add("导演" to it) }
                meta["studio"]?.takeIf { it.isNotBlank() }?.let { add("制作" to it) }
                meta["premiered"]?.takeIf { it.isNotBlank() }?.let { add("发行" to it) }
                meta["num"]?.takeIf { it.isNotBlank() }?.let { add("番号" to it) }
            }
            if (infoRows.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    infoRows.forEach { (label, value) ->
                        Row {
                            Text(
                                label,
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                                modifier = Modifier.width(44.dp),
                            )
                            Text(
                                value,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }

            // 简介
            if (entry.plot.isNotBlank()) {
                SectionLabel("简介")
                Text(
                    entry.plot,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(20.dp))
            }

            // 演员
            if (actors.isNotEmpty()) {
                SectionLabel("演职人员")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actors.take(12).forEach { actor ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ActorAvatar(actor.name, actor.thumb)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    actor.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (actor.role.isNotBlank()) {
                                    Text(
                                        "饰 ${actor.role}",
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            // 完全没有元数据时给出明确指引
            if (entry.plot.isBlank() && actors.isEmpty()) {
                Surface(
                    color = Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "还没有解析到 NFO 信息",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (entry.nfoLocalPath.isNullOrBlank()) {
                                "这个条目没有 NFO 文件。可以在库管理页点刷新，或手动上传 NFO。"
                            } else {
                                "NFO 已下载但没能解析出标题/简介。可能是格式不标准，" +
                                    "可以在「编辑」里手动填写，或检查 NFO 内容。"
                            },
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        if (!entry.nfoLocalPath.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onReparseNfo,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text("重新解析 NFO", fontSize = 13.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun MetaChip(text: String) {
    Surface(
        color = Color.White.copy(alpha = 0.16f),
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = Color.White.copy(alpha = 0.5f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** 演员头像：有 thumb 就加载，没有就用首字占位 */
@Composable
private fun ActorAvatar(name: String, thumb: String) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        // 网络头像可能地址非法，Coil 解析失败不该让页面崩掉，降级成首字
        if (thumb.isNotBlank() && safeUrl(thumb)) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(thumb)
                    .crossfade(true)
                    .build(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                name.take(1),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 从 actorsJson 解析演员。json 格式见 NfoParser.NfoData.actorsJson */
private fun parseActors(json: String): List<UiActor> {
    if (json.isBlank() || json == "[]") return emptyList()
    return runCatching {
        Regex("""\{"name":"(.*?)","role":"(.*?)"(?:,"thumb":"(.*?)")?\}""")
            .findAll(json)
            .map { m ->
                UiActor(
                    name = m.groupValues[1].replace("\\\"", "\""),
                    role = m.groupValues[2].replace("\\\"", "\""),
                    thumb = m.groupValues.getOrNull(3).orEmpty(),
                )
            }
            .take(30)
            .toList()
    }.getOrDefault(emptyList())
}

private data class UiActor(val name: String, val role: String, val thumb: String)

/** 只允许 http/https，避免 file:// 或畸形地址让图片库抛异常 */
private fun safeUrl(url: String): Boolean = runCatching {
    val trimmed = url.trim()
    trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
}.getOrDefault(false)
