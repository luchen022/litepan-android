package top.literpan.app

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
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.ui.files.FileScreen
import top.literpan.app.ui.library.LibraryScreen
import top.literpan.app.ui.player.PlayerScreen
import top.literpan.app.ui.settings.SettingsScreen
import top.literpan.app.ui.task.TaskBar
import top.literpan.app.ui.task.TaskScreen
import top.literpan.app.ui.theme.LiterpanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as LiterpanApp).container
        setContent {
            LiterpanTheme {
                AppRoot(container)
            }
        }
    }
}

sealed class Tab(val label: String) {
    data object Library : Tab("影视库")
    data object Files : Tab("文件")
    data object Tasks : Tab("任务")
    data object Settings : Tab("设置")
}

private val tabs = listOf(Tab.Library, Tab.Files, Tab.Tasks, Tab.Settings)

/** 当前正在播放的内容。url 为空时由 resolving 异步解析 */
private data class PlayingState(
    val title: String,
    val entryId: String? = null,
    val accountId: String? = null,
    val fileItem: DirEntryEntity? = null,
    val url: String? = null,
    val resolving: (suspend () -> String?)? = null,
)

@Composable
private fun AppRoot(container: AppContainer) {
    // 只有三个固定 Tab，不需要返回栈。
    // 之前用 NavHost + saveState/restoreState，每次切换都要保存/恢复整个
    // 返回栈状态，且 currentBackStackEntryAsState 在过渡期持续触发重组 ——
    // 这是底部导航卡顿的主因。改为直接持有当前 Tab 状态即可。
    var currentTab by remember { mutableStateOf<Tab>(Tab.Library) }
    var playing by remember { mutableStateOf<PlayingState?>(null) }

    // 播放时全屏接管，不显示底部栏
    playing?.let { state ->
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
            onExit = { playing = null },
        )
        return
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
                                    Tab.Files -> Icons.Default.Folder
                                    Tab.Tasks -> Icons.Default.List
                                    Tab.Settings -> Icons.Default.Settings
                                },
                                contentDescription = tab.label,
                            )
                        },
                        label = { Text(tab.label, fontSize = 12.sp) },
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
                        playing = PlayingState(
                            title = title,
                            entryId = entryId,
                            url = null,
                            resolving = { container.playbackController.internalUrl(entryId) },
                        )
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
