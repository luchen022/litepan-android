package top.literpan.app.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import top.literpan.app.AppContainer

/**
 * 播放页。全屏黑底，内置 ExoPlayer。
 *
 * 内置播放器一律走本地代理（docs/requirements.md 2.3.7）：
 * 代理负责 5 分钟过期换链与 UA 注入，ExoPlayer 只认 127.0.0.1。
 */
@UnstableApi
@Composable
fun PlayerScreen(
    container: AppContainer,
    /** 播放地址（由调用方解析好，避免在这里做网络请求） */
    playUrl: String?,
    title: String,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var buffering by remember { mutableStateOf(true) }

    // 播放期间保持横屏，退出恢复
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val original = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (activity != null) {
                activity.requestedOrientation =
                    original ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // playUrl 为 null 表示调用方仍在解析；超时兜底避免无限转圈
    LaunchedEffect(playUrl) {
        if (playUrl == null) {
            buffering = true
            kotlinx.coroutines.delay(20_000)
            if (error == null) {
                error = "解析播放地址超时\n可能是账号授权失效或网络不可达"
                buffering = false
            }
            return@LaunchedEffect
        }
        error = null
        val exo = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(playUrl))
            prepare()
            playWhenReady = true
        }
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    // 播完停在最后，不自动退出，用户手动关
                    buffering = false
                }
            }

            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                buffering = false
                error = "播放失败：${e.errorCodeName}\n${e.message.orEmpty().take(120)}"
            }
        })
        player = exo
    }

    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val exo = player
        if (exo != null && error == null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = exo
                        useController = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                    }
                },
            )
        }

        if (buffering && error == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White,
            )
        }

        if (error != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    error!!,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    fontSize = 15.sp,
                )
                Text(
                    "请返回重试，或到设置页检查账号授权",
                    color = Color(0xFF9AA0A6),
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                )
            }
        }

        // 顶部标题 + 关闭
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
        ) {
            IconButton(onClick = onExit) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "关闭",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Text(
            title,
            color = Color.White,
            fontSize = 14.sp,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp, start = 56.dp, end = 56.dp),
        )
    }
}
