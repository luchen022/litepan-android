package top.literpan.app.ui.library

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import top.literpan.app.data.local.LibraryEntity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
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
        // 读数据库可能抛异常（磁盘 IO、库损坏）。放在 LaunchedEffect 里
        // 不捕获会直接崩掉主线程协程 —— 表现就是点「新建库」瞬间闪退。
        runCatching { container.accountRepository.accounts() }
            .onSuccess { list ->
                accounts = list
                selectedAccountId = list.firstOrNull()?.id
            }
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
    var originalTitle by remember { mutableStateOf(entry.originalTitle) }
    var year by remember { mutableStateOf(entry.year?.toString().orEmpty()) }
    var plot by remember { mutableStateOf(entry.plot) }
    var isTv by remember { mutableStateOf(entry.mediaType == MediaEntryEntity.MEDIA_TV) }
    var season by remember { mutableStateOf(entry.season?.toString().orEmpty()) }
    var episode by remember { mutableStateOf(entry.episode?.toString().orEmpty()) }

    // 之前只能改标题/年份/简介。这些字段数据库里本来就有独立列和关联表，
    // 只是 UI 没暴露出来。
    var director by remember { mutableStateOf(entry.director) }
    var rating by remember { mutableStateOf(entry.rating?.toString().orEmpty()) }
    var runtime by remember { mutableStateOf(entry.runtimeMinutes?.toString().orEmpty()) }
    var premiered by remember { mutableStateOf(entry.premiered) }
    var studio by remember { mutableStateOf(entry.studio) }
    var countryCode by remember { mutableStateOf(entry.countryCode) }
    var mpaa by remember { mutableStateOf(entry.mpaa) }
    var tagline by remember { mutableStateOf(entry.tagline) }
    var trailer by remember { mutableStateOf(entry.trailer) }

    val existingActors by vm.detailActors.collectAsStateWithLifecycle()
    val existingGenres by vm.detailGenres.collectAsStateWithLifecycle()

    var actorsDirty by remember { mutableStateOf(false) }
    var genresDirty by remember { mutableStateOf(false) }

    var actorsText by remember {
        mutableStateOf(formatActorsText(existingActors.map { it.name to it.role }))
    }
    var genresText by remember { mutableStateOf(formatGenres(existingGenres)) }

    // 关联数据异步到达，只在用户没动过输入框时回填，避免冲掉已输入内容
    LaunchedEffect(existingActors) {
        if (!actorsDirty && existingActors.isNotEmpty()) {
            actorsText = formatActorsText(existingActors.map { it.name to it.role })
        }
    }
    LaunchedEffect(existingGenres) {
        if (!genresDirty && existingGenres.isNotEmpty()) {
            genresText = formatGenres(existingGenres)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑信息") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Field(title, { title = it }, "标题")
                Field(originalTitle, { originalTitle = it }, "原始标题")

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        Field(
                            value = year,
                            onChange = { year = it.filter { c -> c.isDigit() } },
                            label = "年份",
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        Field(
                            value = premiered,
                            onChange = { premiered = it },
                            label = "上映日期",
                            hint = "2024-01-01",
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        Field(
                            value = rating,
                            onChange = { rating = it.filter { c -> c.isDigit() || c == '.' } },
                            label = "评分",
                            hint = "8.5",
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        Field(
                            value = runtime,
                            onChange = { runtime = it.filter { c -> c.isDigit() } },
                            label = "时长(分钟)",
                        )
                    }
                }

                Field(director, { director = it }, "导演")
                Field(
                    value = genresText,
                    onChange = { genresText = it; genresDirty = true },
                    label = "类型",
                    hint = "动作, 科幻（逗号分隔）",
                )
                OutlinedTextField(
                    value = actorsText,
                    onValueChange = { actorsText = it; actorsDirty = true },
                    label = { Text("演员") },
                    placeholder = { Text("张三|主角\n李四（一行一个，竖线后可写角色）") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isTv, onCheckedChange = { isTv = it })
                    Text("剧集")
                }

                if (isTv) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            Field(
                                value = season,
                                onChange = { season = it.filter { c -> c.isDigit() } },
                                label = "季",
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            Field(
                                value = episode,
                                onChange = { episode = it.filter { c -> c.isDigit() } },
                                label = "集",
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = plot,
                    onValueChange = { plot = it },
                    label = { Text("简介") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
                Field(tagline, { tagline = it }, "一句话简介")

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        Field(studio, { studio = it }, "出品方")
                    }
                    Box(Modifier.weight(1f)) {
                        Field(countryCode, { countryCode = it }, "国家", "CN")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        Field(mpaa, { mpaa = it }, "分级", "PG-13")
                    }
                    Box(Modifier.weight(2f)) {
                        Field(trailer, { trailer = it }, "预告片")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val actors = parseActorsText(actorsText)
                    val genres = parseGenresText(genresText)

                    vm.saveManualMeta(
                        entryId = entry.id,
                        title = title,
                        year = year.toIntOrNull(),
                        mediaType = if (isTv) {
                            MediaEntryEntity.MEDIA_TV
                        } else {
                            MediaEntryEntity.MEDIA_MOVIE
                        },
                        season = season.toIntOrNull(),
                        episode = episode.toIntOrNull(),
                        plot = plot,
                        actors = actors,
                        originalTitle = originalTitle,
                        director = director,
                        genres = genres,
                        rating = rating.toDoubleOrNull(),
                        runtimeMinutes = runtime.toIntOrNull(),
                        premiered = premiered,
                        studio = studio,
                        countryCode = countryCode,
                        mpaa = mpaa,
                        tagline = tagline,
                        trailer = trailer,
                    )
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 单个输入框。抽出来是为了让上面的组合代码短一些，也不容易漏闭合。 */
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        placeholder = hint?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 上传内容选择对话框。
 *
 * 为什么不默认全选：截图流程里如果开了「上传到云盘」，
 * 图片已经传过了。再传一遍既浪费流量，又会让网盘文件 ID 变化，
 * 下次刷新会被当成新文件重新下载。所以图片默认不勾。
 */
@Composable
fun UploadDialog(
    entryTitle: String,
    info: top.literpan.app.data.UploadableInfo?,
    onDismiss: () -> Unit,
    onConfirm: (uploadNfo: Boolean, uploadImages: Boolean) -> Unit,
) {
    if (info == null) {
        // 还在查本地有什么，先给个空对话框避免闪烁
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("上传到网盘") },
            text = { Text("正在检查本地文件…", fontSize = 13.sp) },
            confirmButton = {},
        )
        return
    }

    // 默认只勾 NFO —— 图片通常在截图时已经传过
    var uploadNfo by remember { mutableStateOf(info.hasNfo) }
    var uploadImages by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("上传到网盘") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    entryTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "选择要上传的内容：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                CheckRow(
                    checked = uploadNfo,
                    enabled = info.hasNfo,
                    onCheckedChange = { uploadNfo = it },
                    label = "NFO 信息文件",
                    hint = if (info.hasNfo) {
                        "meta.nfo，手动改过之后必须传"
                    } else {
                        "本地还没有 NFO，先在详情页点「编辑 NFO」"
                    },
                )

                CheckRow(
                    checked = uploadImages,
                    enabled = info.hasImages,
                    onCheckedChange = { uploadImages = it },
                    label = "图片（共 ${info.imageCount} 张）",
                    hint = if (info.hasImages) {
                        "海报、背景图、缩略图。截图时若已上传就不用再传"
                    } else {
                        "没有本地图片，先在播放页截图"
                    },
                )

                Text(
                    "网盘上已有同名文件时会先删除旧的再上传，不会产生重复。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = (uploadNfo && info.hasNfo) || (uploadImages && info.hasImages),
                onClick = { onConfirm(uploadNfo, uploadImages) },
            ) { Text("上传") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 一行勾选项：左边 Checkbox，右边标题+说明 */
@Composable
private fun CheckRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    hint: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked && enabled,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(
                label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                hint,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * NFO 原文编辑器。
 *
 * 表单只能填有限字段，想要精细控制（海报 URL、分集信息、
 * 自定义标签）必须改原文。这里直接编辑 XML 文本。
 *
 * 保存时走和服务端导入同一条解析链路，解析失败不会崩，
 * NfoParser 本身有正则兜底。
 */
@Composable
fun NfoEditorDialog(
    text: String?,
    onChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (text == null) return

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑 NFO 原文") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "直接编辑 XML。保存后会重新解析并更新标题、简介、演员等信息。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = onChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 300.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = 11.sp,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onSave) { Text("保存") }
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
