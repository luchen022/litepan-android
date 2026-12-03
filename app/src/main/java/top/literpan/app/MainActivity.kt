package top.literpan.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.ui.files.FileScreen
import top.literpan.app.ui.library.LibraryScreen
import top.literpan.app.ui.player.PlayerScreen
import top.literpan.app.ui.settings.SettingsScreen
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

sealed class Tab(val route: String, val label: String) {
    data object Library : Tab("library", "影视库")
    data object Files : Tab("files", "文件")
    data object Settings : Tab("settings", "设置")
}

private val tabs = listOf(Tab.Library, Tab.Files, Tab.Settings)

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
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val scope = rememberCoroutineScope()

    var playing by remember { mutableStateOf<PlayingState?>(null) }

    // 播放时直接全屏接管，不进入 NavHost，避免返回栈与底部栏干扰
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
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            if (current != tab.route) {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = when (tab) {
                                    Tab.Library -> Icons.Default.VideoLibrary
                                    Tab.Files -> Icons.Default.Folder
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
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            NavHost(
                navController = navController,
                startDestination = Tab.Library.route,
            ) {
                composable(Tab.Library.route) {
                    LibraryScreen(
                        container = container,
                        onPlayEntry = { entryId, title ->
                            // 先进播放页（黑屏 + loading），URL 在播放页内异步解析，
                            // 避免点了按钮后界面长时间没反应
                            playing = PlayingState(
                                title = title,
                                entryId = entryId,
                                url = null,
                                resolving = { container.playbackController.internalUrl(entryId) },
                            )
                        },
                    )
                }
                composable(Tab.Files.route) {
                    FileScreen(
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
                }
                composable(Tab.Settings.route) {
                    SettingsScreen(container = container)
                }
            }
        }
    }
}
