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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import top.literpan.app.ui.files.FileScreen
import top.literpan.app.ui.library.LibraryScreen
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

/** 底部三个 Tab —— 影视库（默认）/ 文件 / 设置 */
sealed class Tab(val route: String, val label: String) {
    data object Library : Tab("library", "影视库")
    data object Files : Tab("files", "文件")
    data object Settings : Tab("settings", "设置")
}

private val tabs = listOf(Tab.Library, Tab.Files, Tab.Settings)

@Composable
private fun AppRoot(container: AppContainer) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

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
                        label = { Text(tab.label) },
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
                composable(Tab.Library.route) { LibraryScreen(container) }
                composable(Tab.Files.route) { FileScreen(container) }
                composable(Tab.Settings.route) { SettingsScreen(container) }
            }
        }
    }
}
