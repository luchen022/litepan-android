package top.literpan.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CloudUpload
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.parseActorsJson
import top.literpan.app.data.parseMetaJson

/**
 * 条目详情页 —— 全屏沉浸式。
 *
 * 设计约束（针对线上闪退问题）：
 * - **渲染层只吃纯数据**。所有解析（JSON / 正则 / 文件读取）都在
 *   [EntryDetailData] 里预先完成，UI 不做任何可能抛异常的操作。
 * - 图片加载走 Coil 的容错路径，地址或文件异常只会导致不显示，不会崩。
 * - 不再对整屏做 RenderEffect（blur），避免额外的渲染内存。
 */
@Composable
fun EntryDetailScreen(
    entry: MediaEntryEntity,
    actorRows: List<EntryActorEntity>,
    genreRows: List<EntryGenreEntity>,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onReparseNfo: () -> Unit,
    onOpenActor: (String) -> Unit,
    onOpenGenre: (String) -> Unit,
    /** 打开 NFO 原文编辑器 */
    onEditNfo: () -> Unit = {},
    /** 把本地 NFO 和图片上传到网盘 */
    onUploadToCloud: () -> Unit = {},
    /** 是否显示编辑/重解析入口。历史页等只读场景传 false */
    showEditActions: Boolean = true,
) {
    // 构造展示数据。传入的都是已结构化好的数据，不做任何 JSON 解析。
    val data = remember(entry, actorRows, genreRows) {
        EntryDetailData.from(entry, actorRows, genreRows)
    }
    val title = entry.title.ifBlank { entry.remoteFileName }

    Box(modifier = Modifier.fillMaxSize()) {
        // ---- 背景层（只有确定存在的本地文件才会尝试加载）
        if (data.backgroundPath != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(File(data.backgroundPath))
                    .size(1080)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 渐变遮罩：保证前景文字可读
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    // 上方轻、下方重：顶部能看到背景图，底部保证文字可读
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.30f),
                            Color.Black.copy(alpha = 0.70f),
                            Color.Black.copy(alpha = 0.94f),
                        ),
                        startY = 0f,
                        endY = 1600f,
                    )
                )
        )

        // ---- 内容层
        // 注意修饰符顺序：**不能**写 fillMaxSize().verticalScroll()。
        // fillMaxSize 会把高度约束固定为父容器高度，而 verticalScroll
        // 要求内容高度不受限，两者冲突会崩。正确做法是 fillMaxWidth
        // 让高度由内容撑开，再由外层 Box 定尺寸。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // MainActivity 开了 enableEdgeToEdge，详情页是全屏覆盖层，
                // 必须自己避让状态栏，否则标题会被状态栏压住。
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 24.dp)
        ) {
            // 顶部操作条
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                if (showEditActions) {
                    // 直接编辑 NFO 原文 —— 表单能填的字段有限，
                    // 想要精细控制（海报 URL、分集、特殊标签）得改原文
                    IconButton(onClick = onEditNfo) {
                        Icon(
                            Icons.Default.Code,
                            contentDescription = "编辑 NFO",
                            tint = Color.White,
                        )
                    }
                    // 把本地改好的 NFO 和图片推回网盘
                    IconButton(onClick = onUploadToCloud) {
                        Icon(
                            Icons.Default.CloudUpload,
                            contentDescription = "上传到云盘",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "编辑信息",
                            tint = Color.White,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 海报 + 标题区
            Row(verticalAlignment = Alignment.Top) {
                if (data.posterPath != null && data.posterPath != data.backgroundPath) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(File(data.posterPath))
                            .size(320)
                            .crossfade(true)
                            .build(),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(104.dp)
                            .height(156.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.width(14.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (data.originalTitle.isNotBlank() && data.originalTitle != title) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            data.originalTitle,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))

                    // 元信息 chip 行，可能为空时不渲染
                    val chips = data.chips(entry)
                    if (chips.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chips.forEach { MetaChip(it) }
                        }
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

            // 类型标签：可点进同类作品
            if (data.genres.isNotEmpty()) {
                SectionLabel("类型")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    data.genres.take(4).forEach { genre ->
                        Surface(
                            color = Color.White.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.clickable { onOpenGenre(genre) },
                        ) {
                            Text(
                                genre,
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            // 信息表
            if (data.infoRows.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.infoRows.forEach { row ->
                        Row {
                            Text(
                                row.first,
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                                modifier = Modifier.width(44.dp),
                            )
                            Text(
                                row.second,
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
            if (data.actors.isNotEmpty()) {
                SectionLabel("演职人员")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.actors.forEach { actor ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenActor(actor.name) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActorAvatar(actor)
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
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            // 没有任何元数据时的说明与补救入口
            if (entry.plot.isBlank() && data.actors.isEmpty()) {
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
                                    "可以点下面的按钮重新解析，或在「编辑」里手动填写。"
                            },
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        if (!entry.nfoLocalPath.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onReparseNfo,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            ) {
                                Text("重新解析 NFO", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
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

@Composable
private fun ActorAvatar(actor: UiActor) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (actor.avatarUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(actor.avatarUrl)
                    .size(120)
                    .crossfade(true)
                    .build(),
                contentDescription = actor.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                actor.name.take(1),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 渲染用的演员数据，已在解析阶段脱敏 */
data class UiActor(val name: String, val role: String, val avatarUrl: String?)

/**
 * 详情页所需的全部纯数据。
 *
 * 构造过程把所有可能抛异常的操作（JSON 解析、正则、文件存在性检查）
 * 全部封在 runCatching 里，产出一个「保证安全」的数据对象。
 * UI 只做渲染，不再接触任何解析逻辑。
 */
data class EntryDetailData(
    val backgroundPath: String?,
    val posterPath: String?,
    val originalTitle: String,
    val rating: String?,
    val runtime: String?,
    /** 类型标签，每个可点进「同类作品」 */
    val genres: List<String>,
    val infoRows: List<Pair<String, String>>,
    val actors: List<UiActor>,
) {
    /** 标题下方的 chip，缺失的项自动跳过 */
    fun chips(entry: MediaEntryEntity): List<String> = buildList {
        rating?.let { add("★ $it") }
        entry.year?.let { add(it.toString()) }
        add(if (entry.mediaType == MediaEntryEntity.MEDIA_TV) "剧集" else "电影")
        entry.season?.let { s ->
            add("S$s" + (entry.episode?.let { e -> "E$e" } ?: ""))
        }
        runtime?.let { add("${it}分钟") }
    }

    companion object {
        /**
         * 从**结构化数据**构造展示对象。
         *
         * 演员、类型来自关联表（EntryActorEntity / EntryGenreEntity），
         * 其余字段直接读 MediaEntryEntity 的独立列 —— 不再解析任何 JSON。
         */
        fun from(
            entry: MediaEntryEntity,
            actorRows: List<EntryActorEntity>,
            genreRows: List<EntryGenreEntity>,
        ): EntryDetailData {
            val background = firstExisting(entry.fanartLocalPath, entry.posterLocalPath)
            val poster = firstExisting(entry.posterLocalPath)

            val rows = buildList {
                entry.director.takeIf { it.isNotBlank() }?.let { add("导演" to it) }
                entry.studio.takeIf { it.isNotBlank() }?.let { add("制作" to it) }
                entry.premiered.takeIf { it.isNotBlank() }?.let { add("发行" to it) }
                entry.num.takeIf { it.isNotBlank() }?.let { add("番号" to it) }
                entry.mpaa.takeIf { it.isNotBlank() }?.let { add("分级" to it) }
                entry.countryCode.takeIf { it.isNotBlank() }?.let { add("地区" to it) }
                entry.seriesName.takeIf { it.isNotBlank() }?.let { add("系列" to it) }
            }

            return EntryDetailData(
                backgroundPath = background,
                posterPath = poster,
                originalTitle = entry.originalTitle,
                rating = entry.rating?.let(::formatRating),
                runtime = entry.runtimeMinutes?.takeIf { it > 0 }?.toString(),
                genres = genreRows.map { it.genre },
                infoRows = rows,
                actors = actorRows.map { a ->
                    UiActor(
                        name = a.name,
                        role = a.role,
                        avatarUrl = a.thumb.takeIf { isHttpUrl(it) },
                    )
                },
            )
        }

        private fun firstExisting(vararg paths: String?): String? =
            paths.filterNotNull().firstOrNull { p ->
                p.isNotBlank() && runCatching { File(p).isFile }.getOrDefault(false)
            }
    }
}

/** 8.0 显示为 "8"，8.5 显示为 "8.5" */
private fun formatRating(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format("%.1f", value)

private fun isHttpUrl(url: String): Boolean {
    val t = url.trim()
    return t.startsWith("http://", true) || t.startsWith("https://", true)
}
