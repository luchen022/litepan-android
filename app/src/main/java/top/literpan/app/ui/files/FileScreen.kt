package top.literpan.app.ui.files

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.ui.common.EmptyState
import top.literpan.app.ui.common.formatBytes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileScreen(
    container: AppContainer,
    onPlay: (entry: DirEntryEntity) -> Unit,
    vm: FileViewModel = viewModel(
        viewModelStoreOwner = LocalContext.current as androidx.activity.ComponentActivity,
    ) { FileViewModel(container) },
) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val crumbs by vm.crumbs.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val offline by vm.offlineHint.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    val libraries by vm.libraries.collectAsStateWithLifecycle()
    val pendingImport by vm.pendingImport.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var playingId by remember { mutableStateOf<String?>(null) }

    // 系统返回键：在子目录里按返回应回到上级，而不是直接退出 App
    BackHandler(enabled = crumbs.size > 1) { vm.goUp() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    // 选择入库目标影视库
    pendingImport?.let { file ->
        AlertDialog(
            onDismissRequest = { vm.cancelImport() },
            title = { Text("加入哪个影视库？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        file.name,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    libraries.forEach { lib ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.importInto(lib, file) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.VideoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                lib.name,
                                fontSize = 15.sp,
                                modifier = Modifier.padding(start = 10.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.cancelImport() }) { Text("取消") }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    if (crumbs.size > 1) {
                        IconButton(onClick = { vm.goUp() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "返回上级")
                        }
                    }
                },
                title = {
                    Text(
                        crumbs.lastOrNull()?.name ?: "文件",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }, enabled = !refreshing) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbar)
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (refreshing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            if (offline) {
                Text(
                    "当前为离线数据，来自本地已有记录",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            when {
                account == null -> EmptyState(
                    title = "未添加账号",
                    hint = "请先在设置页完成 115 账号授权。",
                )

                loading && entries.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                entries.isEmpty() -> if (loadError != null) {
                    EmptyState(
                        title = "加载失败",
                        hint = "$loadError\n\n可能是以下原因：\n· 账号授权已失效 —— 到设置页重新授权\n· 目录 ID 不正确\n· 115 风控限流，稍后点右上角刷新重试",
                    )
                } else {
                    EmptyState(
                        title = "空目录",
                        hint = "这个目录下没有文件。点右上角刷新可重新拉取。",
                    )
                }

                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(entries, key = { it.itemId }) { item ->
                        val media = vm.isMedia(item)
                        FileRow(
                            item = item,
                            isMedia = media,
                            playing = playingId == item.itemId,
                            onClick = {
                                when {
                                    item.isDir -> vm.enterDirectory(item)
                                    media -> {
                                        playingId = item.itemId
                                        onPlay(item)
                                    }
                                    else -> scope.launch {
                                        snackbar.showSnackbar("不是可播放的媒体文件")
                                    }
                                }
                            },
                            onPlayClick = {
                                playingId = item.itemId
                                onPlay(item)
                            },
                            onImportClick = { vm.requestImport(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileRow(
    item: DirEntryEntity,
    isMedia: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    onPlayClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (item.isDir) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (item.isDir) Icons.Default.Folder else Icons.Default.Movie,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (item.isDir) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    item.isDir -> "文件夹"
                    isMedia -> formatBytes(item.size)
                    else -> "${formatBytes(item.size)} · 不支持播放"
                },
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (isMedia) {
            // 加入影视库：单个文件直接入库，不用进「添加视频」那套选目录流程
            IconButton(onClick = onImportClick) {
                Icon(
                    Icons.Default.PlaylistAdd,
                    contentDescription = "加入影视库",
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onPlayClick) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "播放",
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            )
        }
    }
}
