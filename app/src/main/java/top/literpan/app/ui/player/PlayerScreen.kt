package top.literpan.app.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.domain.PlaybackProgress
import top.literpan.app.domain.PlayerGesture

/**
 * 播放页。全屏黑底，内置 ExoPlayer。
 *
 * 内置播放器一律走本地代理（docs/requirements.md 2.3.7）：
 * 代理负责 5 分钟过期换链与 UA 注入，ExoPlayer 只认 127.0.0.1。
 *
 * 手势分区（参照主流视频播放器）：
 * - 左侧上下滑 → 屏幕亮度
 * - 右侧上下滑 → 音量
 * - 中间左右滑 → 播放进度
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
    val activity = context as? Activity
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var buffering by remember { mutableStateOf(true) }

    // ---- 倍速
    var speed by remember { mutableFloatStateOf(1.0f) }
    var speedMenuOpen by remember { mutableStateOf(false) }

    // ---- 亮度 / 音量手势状态
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var currentVolume by remember { mutableIntStateOf(0) }
    var currentBrightness by remember { mutableFloatStateOf(0.5f) }

    // 手势进行中显示的提示
    var gestureHint by remember { mutableStateOf<GestureHint?>(null) }
    var seekPreviewMs by remember { mutableLongStateOf(0L) }

    // 手势起始快照：按下时记录，滑动过程中按位移差计算，避免累积漂移
    var dragOrigin: DragOrigin by remember { mutableStateOf<DragOrigin>(DragOrigin.TEMP) }

    /**
     * 记录最新进度。
     *
     * 用可变引用而不是 state：这个值要能在 onDispose 里读到，
     * 而 onDispose 不是 Composable 上下文，读不到 compose state 的当前值。
     */
    val progressRef = remember { longArrayOf(0L, 0L) } // [position, duration]
    val tickerScope = rememberCoroutineScope()
    var tickerJob by remember { mutableStateOf<Job?>(null) }
    val hintScope = rememberCoroutineScope()

    // 系统返回键：只退出播放，不退出应用
    BackHandler {
        onExit()
    }

    // 播放期间保持横屏，退出恢复；同时初始化亮度与音量
    DisposableEffect(Unit) {
        val originalOrientation = activity?.requestedOrientation
        val originalBrightness = activity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        // 读当前亮度，没有独立设置时按系统亮度的一半作为起点
        currentBrightness = run {
            val attr = activity?.window?.attributes?.screenBrightness ?: -1f
            if (attr >= 0f) attr else 0.5f
        }
        currentVolume = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(0)

        onDispose {
            if (activity != null) {
                activity.requestedOrientation =
                    originalOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                // 恢复原来的亮度设置，不要把用户系统亮度改掉
                val attrs = activity.window.attributes
                attrs.screenBrightness = originalBrightness
                activity.window.attributes = attrs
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

    // 手势进行中，屏蔽控制器避免误触
    val exo = player
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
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

            // 手势层。
            //
            // 关键：**底部留出控制器高度**。Compose 的 pointerInput 一旦覆盖整个画面，
            // 触摸事件就被它截住，PlayerView 自带的控制条（播放/暂停、进度条）点不动。
            // 所以这块只覆盖上方画面区，底部 72dp 让给原生控制器。
            val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
            val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 72.dp)
                    .pointerInput(exo, screenWidthPx, screenHeightPx) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                // 记录起点快照，之后的位移都相对它计算
                                dragOrigin = when (
                                    PlayerGesture.zoneOf(offset.x, screenWidthPx)
                                ) {
                                    PlayerGesture.Zone.BRIGHTNESS -> DragOrigin.BRIGHTNESS(
                                        start = currentBrightness,
                                    )
                                    PlayerGesture.Zone.VOLUME -> DragOrigin.VOLUME(
                                        start = currentVolume,
                                    )
                                    PlayerGesture.Zone.SEEK -> DragOrigin.SEEK(
                                        startPos = exo.currentPosition,
                                        totalDx = 0f,
                                    )
                                }
                                seekPreviewMs = exo.currentPosition
                            },
                            onDragEnd = {
                                // 松手才真正 seek，拖动过程中只预览
                                if (dragOrigin is DragOrigin.SEEK) {
                                    exo.seekTo(seekPreviewMs)
                                }
                                dragOrigin = DragOrigin.TEMP
                                // 提示留 800ms 再消失，让用户看清最终数值
                                hintScope.launch {
                                    kotlinx.coroutines.delay(800)
                                    gestureHint = null
                                }
                            },
                            onDragCancel = {
                                gestureHint = null
                                dragOrigin = DragOrigin.TEMP
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                when (val origin = dragOrigin) {
                                    is DragOrigin.BRIGHTNESS -> {
                                        val delta = PlayerGesture.brightnessDelta(
                                            dy = dragAmount.y, screenHeight = screenHeightPx,
                                        )
                                        currentBrightness = PlayerGesture.clampBrightness(
                                            origin.start + delta
                                        )
                                        activity?.window?.let { w ->
                                            val attrs = w.attributes
                                            attrs.screenBrightness = currentBrightness
                                            w.attributes = attrs
                                        }
                                        gestureHint = GestureHint.Brightness(currentBrightness)
                                    }

                                    is DragOrigin.VOLUME -> {
                                        val delta = PlayerGesture.volumeDelta(
                                            dy = dragAmount.y, screenHeight = screenHeightPx,
                                            maxVolume = maxVolume,
                                        )
                                        val target = PlayerGesture.clampVolume(
                                            origin.start + delta, maxVolume
                                        )
                                        if (target != currentVolume) {
                                            currentVolume = target
                                            runCatching {
                                                audioManager.setStreamVolume(
                                                    AudioManager.STREAM_MUSIC, target, 0,
                                                )
                                            }
                                        }
                                        gestureHint = GestureHint.Volume(
                                            currentVolume, maxVolume
                                        )
                                    }

                                    is DragOrigin.SEEK -> {
                                        val duration = exo.duration
                                        if (duration > 0) {
                                            val total = origin.totalDx + dragAmount.x
                                            dragOrigin = origin.copy(totalDx = total)
                                            val delta = PlayerGesture.seekDelta(
                                                dx = total, screenWidth = screenWidthPx,
                                                durationMs = duration,
                                            )
                                            seekPreviewMs = PlayerGesture.clampSeek(
                                                origin.startPos + delta, duration
                                            )
                                            gestureHint = GestureHint.Seek(
                                                seekPreviewMs, duration
                                            )
                                        }
                                    }

                                    DragOrigin.TEMP -> Unit
                                }
                            },
                        )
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

        // 手势调节提示：居中浮层
        gestureHint?.let { hint ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                when (hint) {
                    is GestureHint.Brightness -> Text(
                        "亮度 ${(hint.value * 100).toInt()}%",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    is GestureHint.Volume -> Text(
                        "音量 ${hint.value} / ${hint.max}",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    is GestureHint.Seek -> Text(
                        "${PlaybackProgress.format(hint.positionMs)} / " +
                            PlaybackProgress.format(hint.durationMs),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 顶部：关闭 + 标题 + 倍速
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onExit) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "关闭",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                title,
                color = Color.White,
                fontSize = 14.sp,
                maxLines = 1,
                modifier = Modifier.width(220.dp),
            )
            Box {
                TextButton(onClick = { speedMenuOpen = true }) {
                    Text(
                        if (speed == 1.0f) "倍速" else "${formatSpeed(speed)}x",
                        color = if (speed == 1.0f) Color(0xFFCCCCCC) else Color(0xFFFFD54F),
                        fontSize = 13.sp,
                    )
                }
                DropdownMenu(
                    expanded = speedMenuOpen,
                    onDismissRequest = { speedMenuOpen = false },
                ) {
                    SPEED_OPTIONS.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (option == 1.0f) "正常" else "${formatSpeed(option)}x",
                                    color = if (option == speed) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.Unspecified
                                    },
                                )
                            },
                            onClick = {
                                speed = option
                                speedMenuOpen = false
                                player?.playbackParameters = PlaybackParameters(option)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 倍速的可选档位 */
private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

private fun formatSpeed(v: Float): String =
    if (v % 1.0f == 0.0f) v.toInt().toString() else v.toString()

/** 手势开始的基准快照 */
private sealed interface DragOrigin {
    data object TEMP : DragOrigin
    data class BRIGHTNESS(val start: Float) : DragOrigin
    data class VOLUME(val start: Int) : DragOrigin
    data class SEEK(val startPos: Long, val totalDx: Float) : DragOrigin
}

/** 手势调节中的提示内容 */
private sealed interface GestureHint {
    data class Brightness(val value: Float) : GestureHint
    data class Volume(val value: Int, val max: Int) : GestureHint
    data class Seek(val positionMs: Long, val durationMs: Long) : GestureHint
}
