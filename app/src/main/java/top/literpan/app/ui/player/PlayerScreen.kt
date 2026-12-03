package top.literpan.app.ui.player

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.settings.PlayerMode
import top.literpan.app.data.settings.SettingsStore
import kotlinx.coroutines.flow.first

/**
 * 播放页。
 *
 * 内置播放器必须走本地代理（见 docs/requirements.md 2.3.7）：
 * ExoPlayer 请求 127.0.0.1 的代理，由代理负责换链与 UA 注入。
 */
@Composable
fun PlayerScreen(
    container: AppContainer,
    entryId: String,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var playUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(entryId) {
        val mode = container.settingsStore.playerMode.first()
        val ua = container.accountRepository.currentUserAgent()
        if (mode == PlayerMode.INTERNAL) {
            val url = container.playbackController.internalUrl(entryId)
            if (url == null) {
                error = "无法解析播放地址，网盘文件可能已失效"
            } else {
                playUrl = url
            }
        } else {
            val link = container.playbackController.resolveLink(entryId)
            if (link == null) {
                error = "无法解析播放地址"
            } else {
                playUrl = link.url
                // 外部播放器：交给系统，带 headers 交给支持的应用
                runCatching {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                    intent.setDataAndType(
                        android.net.Uri.parse(link.url),
                        "video/*"
                    )
                    intent.putExtra("headers", arrayOf(ua, "Referer", "https://115.com/"))
                    context.startActivity(intent)
                }.onFailure { error = "未找到可用的外部播放器" }
                onFinished()
            }
        }
    }

    LaunchedEffect(playUrl) {
        val url = playUrl ?: return@LaunchedEffect
        val exo = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
        player = exo
        // 记录进度，供续播
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    onFinished()
                }
            }
        })
    }

    DisposableEffect(Unit) {
        onDispose {
            val current = player
            val pos = current?.currentPosition ?: 0L
            if (current != null && pos > 0) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching { container.libraryRepository.updateProgress(entryId, pos) }
                }
            }
            current?.release()
            player = null
        }
    }

    if (error != null) {
        androidx.compose.material3.Text(error!!)
        return
    }

    val exo = player
    if (exo != null) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = exo
                    useController = true
                }
            },
        )
    }
}
