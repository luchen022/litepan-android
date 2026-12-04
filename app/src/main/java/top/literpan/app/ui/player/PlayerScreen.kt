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
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    /** 起始位置（毫秒）。0 表示从头播；用户选「继续观看」时传上次的位置 */
    startPositionMs: Long = 0L,
    /** 每次退出/暂停时回调当前进度，用于持久化 */
    onProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var buffering by remember { mutableStateOf(true) }

    /**
     * 记录最新进度。
     *
     * 用可变引用而不是 state：这个值要能在 onDispose 里读到，
     * 而 onDispose 不是 Composable 上下文，读不到 compose state 的当前值。
     */
    val progressRef = remember { longArrayOf(0L, 0L) } // [position, duration]
    val tickerScope = rememberCoroutineScope()
    var tickerJob by remember { mutableStateOf<Job?>(null) }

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
            // 从上次位置继续。seek 必须在 prepare 之后才不会丢
            if (startPositionMs > 0) seekTo(startPositionMs)
            prepare()
            playWhenReady = true
        }
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    // 播完停在最后，不自动退出，用户手动关
                    buffering = false
                    progressRef[0] = exo.currentPosition.coerceAtLeast(0L)
                    val d = exo.duration
                    if (d > 0) progressRef[1] = d
                }
            }

            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                buffering = false
                error = "播放失败：${e.errorCodeName}\n${e.message.orEmpty().take(120)}"
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 暂停时立刻记一次，保证马上落库
                if (!isPlaying) {
                    progressRef[0] = exo.currentPosition.coerceAtLeast(0L)
                    val d = exo.duration
                    if (d > 0) progressRef[1] = d
                }
            }
        })

        // 每秒记一次进度，保证意外被系统杀掉时也有一份较新的数据。
        // 挂在 tickerScope 上，Composable 离开时自动取消，不会泄漏。
        tickerJob = tickerScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1000)
                runCatching {
                    if (exo.playbackState != Player.STATE_IDLE) {
                        progressRef[0] = exo.currentPosition.coerceAtLeast(0L)
                        val d = exo.duration
                        if (d > 0) progressRef[1] = d
                    }
                }
            }
        }
        player = exo
    }

    DisposableEffect(Unit) {
        onDispose {
            tickerJob?.cancel()
            // 退出前把最后的进度交出去。player 可能已为 null（没成功启动）
            player?.let { exo ->
                runCatching {
                    onProgress(
                        progressRef[0].takeIf { it > 0 } ?: exo.currentPosition.coerceAtLeast(0L),
                        progressRef[1].takeIf { it > 0 } ?: exo.duration.coerceAtLeast(0L),
                    )
                }
            }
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
