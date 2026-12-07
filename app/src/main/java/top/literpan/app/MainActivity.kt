package top.literpan.app

import android.app.PictureInPictureParams
import android.util.Rational
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.literpan.app.data.CaptureResult
import top.literpan.app.domain.PlaybackProgress
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.ui.files.FileScreen
import top.literpan.app.ui.history.HistoryScreen
import top.literpan.app.ui.library.LibraryScreen
import top.literpan.app.ui.player.PlayerScreen
import top.literpan.app.ui.settings.SettingsScreen
import top.literpan.app.ui.task.TaskBar
import top.literpan.app.ui.task.TaskScreen
import top.literpan.app.ui.theme.LiterpanTheme

class MainActivity : ComponentActivity() {

    /** 是否处于画中画（小窗）。进小窗要隐藏自定义覆盖层 */
    private val pipMode = androidx.compose.runtime.mutableStateOf(false)

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipMode.value = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as LiterpanApp).container
        val host = this
        setContent {
            LiterpanTheme {
                // 在 Composable 里读 state.value 才会订阅变化
                AppRoot(container, pipMode, host)
            }
        }
    }
}

sealed class Tab(val label: String) {
    data object Library : Tab("影视库")
    data object History : Tab("历史")
    data object Files : Tab("文件")
    data object Tasks : Tab("任务")
    data object Settings : Tab("设置")
}

private val tabs = listOf(Tab.Library, Tab.History, Tab.Files, Tab.Tasks, Tab.Settings)

/** 当前正在播放的内容。url 为空时由 resolving 异步解析 */
private data class PlayingState(
    val title: String,
    val entryId: String? = null,
    val accountId: String? = null,
    val fileItem: DirEntryEntity? = null,
    val url: String? = null,
    /** 从哪个位置开始播（毫秒）。0 表示从头 */
    val startPositionMs: Long = 0L,
    val resolving: (suspend () -> String?)? = null,
)

/** 要不要问用户「继续观看」 */
private data class ResumePrompt(
    val entryId: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
)

@Composable
private fun AppRoot(
    container: AppContainer,
    pipState: androidx.compose.runtime.MutableState<Boolean>,
    activity: MainActivity,
) {
    val isPip = pipState.value
    // 只有三个固定 Tab，不需要返回栈。
    // 之前用 NavHost + saveState/restoreState，每次切换都要保存/恢复整个
    // 返回栈状态，且 currentBackStackEntryAsState 在过渡期持续触发重组 ——
    // 这是底部导航卡顿的主因。改为直接持有当前 Tab 状态即可。
    var currentTab by remember { mutableStateOf<Tab>(Tab.Library) }
    var playing by remember { mutableStateOf<PlayingState?>(null) }
    var resumePrompt by remember { mutableStateOf<ResumePrompt?>(null) }
    val scope = rememberCoroutineScope()

    // 播放时全屏接管，不显示底部栏
    playing?.let { state ->
        // 捕获为非空局部变量，lambda 里不再需要 !!
        val captureEntryId = state.entryId
        var resolvedUrl by remember(state) { mutableStateOf(state.url) }
        LaunchedEffect(state) {
            if (resolvedUrl == null && state.resolving != null) {
                resolvedUrl = state.resolving.invoke()
            }
        }
        PlayerScreen(
            container = container,
            playUrl = resolvedUrl,
            title = state.title,
            startPositionMs = state.startPositionMs,
            /// 小窗模式下隐藏所有自定义覆盖层，只留画面
            pipMode = isPip,
            onProgress = { positionMs, durationMs ->
                // 只在有 entryId 时落库（文件页直接播的没有对应条目）
                state.entryId?.let { id ->
                    scope.launch {
                        container.libraryRepository.savePlayback(id, positionMs, durationMs)
                    }
                }
            },
            onCapturePoster = if (captureEntryId != null) {
                { portrait, landscape, onResult ->
                    scope.launch {
                        val result = container.libraryRepository.saveCapturedPosters(
                            entryId = captureEntryId,
                            portrait = portrait,
                            landscape = landscape,
                            // 同时上传到视频同目录
                            uploadToCloud = true,
                        )
                        onResult(
                            when (result) {
                                is CaptureResult.Success ->
                                    "海报已保存" + (result.uploadNote?.let { "，$it" } ?: "")
                                is CaptureResult.Failure ->
                                    "保存失败：${result.reason}"
                            }
                        )
                    }
                }
            } else null,
            onEnterPip = {
                // 进画中画：系统会把 Activity 缩成小窗，播放器继续播
                runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        activity.enterPictureInPictureMode(
                            PictureInPictureParams.Builder()
                                .setAspectRatio(Rational(16, 9))
                                .build()
                        )
                    }
                }
            },
            onExit = { playing = null },
        )
        return
    }

    // 「继续观看」询问框
    resumePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { resumePrompt = null },
            title = { Text("继续播放？") },
            text = {
                Column {
                    Text(prompt.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "上次看到 ${PlaybackProgress.format(prompt.positionMs)}" +
                            if (prompt.durationMs > 0) {
                                " / ${PlaybackProgress.format(prompt.durationMs)}"
                            } else "",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    playing = PlayingState(
                        title = prompt.title,
                        entryId = prompt.entryId,
                        startPositionMs = prompt.positionMs,
                        resolving = {
                            container.playbackController.internalUrl(prompt.entryId)
                        },
                    )
                    resumePrompt = null
                }) { Text("继续") }
            },
            dismissButton = {
                TextButton(onClick = {
                    playing = PlayingState(
                        title = prompt.title,
                        entryId = prompt.entryId,
                        startPositionMs = 0L,
                        resolving = {
                            container.playbackController.internalUrl(prompt.entryId)
                        },
                    )
                    resumePrompt = null
                }) { Text("从头播放") }
            },
        )
    }

    Scaffold(
        bottomBar = {
            Column {
                // 任务栏：有后台任务时出现在导航栏上方
                TaskBar(
                    manager = container.taskManager,
                    onOpenTasks = { currentTab = Tab.Tasks },
                )
                NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { if (currentTab != tab) currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = when (tab) {
                                    Tab.Library -> Icons.Default.VideoLibrary
                                    Tab.History -> Icons.Default.History
                                    Tab.Files -> Icons.Default.Folder
                                    Tab.Tasks -> Icons.Default.List
                                    Tab.Settings -> Icons.Default.Settings
                                },
                                contentDescription = tab.label,
                            )
                        },
                        label = { Text(tab.label, fontSize = 11.sp, maxLines = 1) },
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (currentTab) {
                Tab.Library -> LibraryScreen(
                    container = container,
                    onPlayEntry = { entryId, title ->
                        // 先查有没有上次的进度，有就弹窗让用户选
                        scope.launch {
                            val prev = container.libraryRepository.entry(entryId)
                            val pos = prev?.playPositionMs ?: 0L
                            val dur = prev?.durationMs ?: 0L
                            val done = prev?.playedToEnd ?: false
                            if (PlaybackProgress.shouldResume(pos, dur, done)) {
                                resumePrompt = ResumePrompt(entryId, title, pos, dur)
                            } else {
                                playing = PlayingState(
                                    title = title,
                                    entryId = entryId,
                                    url = null,
                                    resolving = {
                                        container.playbackController.internalUrl(entryId)
                                    },
                                )
                            }
                        }
                    },
                )

                Tab.History -> HistoryScreen(
                    container = container,
                    onPlayEntry = { entryId, title ->
                        scope.launch {
                            val prev = container.libraryRepository.entry(entryId)
                            val pos = prev?.playPositionMs ?: 0L
                            val dur = prev?.durationMs ?: 0L
                            val done = prev?.playedToEnd ?: false
                            if (PlaybackProgress.shouldResume(pos, dur, done)) {
                                resumePrompt = ResumePrompt(entryId, title, pos, dur)
                            } else {
                                playing = PlayingState(
                                    title = title,
                                    entryId = entryId,
                                    resolving = {
                                        container.playbackController.internalUrl(entryId)
                                    },
                                )
                            }
                        }
                    },
                )

                Tab.Files -> FileScreen(
                    container = container,
                    onPlay = { item ->
                        playing = PlayingState(
                            title = item.name,
                            fileItem = item,
                            url = null,
                            resolving = {
                                val acc = container.accountRepository.defaultAccount()
                                if (acc != null) {
                                    container.playbackController.internalUrlForFile(acc.id, item)
                                } else {
                                    null
                                }
                            },
                        )
                    },
                )

                Tab.Tasks -> TaskScreen(container = container)

                Tab.Settings -> SettingsScreen(container = container)
            }
        }
    }
}
