package top.literpan.app.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import android.graphics.Bitmap
import top.literpan.app.data.player.Crop
import top.literpan.app.data.player.SurfaceCapture
import top.literpan.app.domain.PosterCrop
import top.literpan.app.domain.PlaybackProgress
import top.literpan.app.domain.PlayerGesture

/**
 * 播放页。全屏黑底，内置 ExoPlayer。
 *
 * 内置播放器一律走本地代理（docs/requirements.md 2.3.7）：
 * 代理负责 5 分钟过期换链与 UA 注入，ExoPlayer 只认 127.0.0.1。
 *
 * ## 触摸事件交给 View 层，不用 Compose 手势层
 *
 * 之前用 Compose `pointerInput` 盖一层手势区，结果 PlayerView 自带的控制器
 * 完全收不到点击 —— 点画面中间不出进度条和播放/暂停键。
 * 这是 Compose 覆盖 AndroidView 时的固有行为：覆盖层会截走事件流。
 *
 * 现在改为给 PlayerView 挂 `setOnTouchListener`，自己区分「点按」和「拖动」：
 * - 点按 → 返回 false，事件继续传给 PlayerView → 控制器正常显示/隐藏
 * - 拖动 → 返回 true，消费事件 → 走亮度/音量/进度
 *
 * ## 手势分区
 * - 左侧 1/3 上下滑 → 屏幕亮度
 * - 右侧 1/3 上下滑 → 音量
 * - 中间左右滑 → 播放进度
 *
 * ## 沉浸模式
 * 播放期间隐藏状态栏和导航栏，否则底部会留一条系统栏背景（看起来是一条白边）。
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
    /**
     * 请求截取当前画面做海报。
     *
     * 传当前播放位置和视频地址，由上层负责「解码 → 裁剪 → 存本地 → 上传网盘」。
     * 播放页只管发起，不碰文件系统与网络 —— 那属于数据层的事。
     */
    /**
     * 请求截取当前画面做海报。
     *
     * 抓帧和裁剪在播放页内部完成 —— 画面就在屏幕上，
     * 用 PixelCopy 直接读像素即可，不需要再发网络请求或重新解码。
     *
     * 回调只负责「存盘 + 上传」，不碰视频源。
     */
    onCapturePoster: ((
        portrait: Bitmap,
        landscape: Bitmap,
        onResult: (String) -> Unit,
    ) -> Unit)? = null,
    /** 请求进小窗（画中画）。为 null 表示当前环境不支持 */
    onEnterPip: (() -> Unit)? = null,
    /** 当前处于小窗。所有自定义覆盖层都要隐藏，只留画面 */
    pipMode: Boolean = false,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var buffering by remember { mutableStateOf(true) }

    // ---- 倍速
    var speed by remember { mutableFloatStateOf(1.0f) }
    var speedMenuOpen by remember { mutableStateOf(false) }

    // ---- 音量 / 亮度
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var currentVolume by remember { mutableIntStateOf(0) }
    var currentBrightness by remember { mutableFloatStateOf(0.5f) }

    // 手势提示
    var gestureHint by remember { mutableStateOf<GestureHint?>(null) }

    // 顶部栏跟随 PlayerView 控制器一起显示/隐藏
    var controlsVisible by remember { mutableStateOf(true) }

    // 留着抓帧用：截图就是读这个 View 当前显示的像素
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    val captureScope = rememberCoroutineScope()

    // 截图中，避免重复点击
    var capturing by remember { mutableStateOf(false) }
    // 截图后的提示
    var captureMessage by remember { mutableStateOf<String?>(null) }

    /** 手势锁定：锁定后左右/上下滑动都不生效，防误触 */
    var gestureLocked by remember { mutableStateOf(false) }

    /** 小窗播放状态。进 PiP 后播放器由系统接管渲染，这里只记状态 */
    var inPip by remember { mutableStateOf(false) }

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

    // View 层的 onTouch 闭包里必须读这个，否则锁定状态读不到最新值
    val lockedState = rememberUpdatedState(gestureLocked)

    // 系统返回键：只退出播放，不退出应用
    BackHandler { onExit() }

    // 播放期间：横屏 + 沉浸模式 + 常亮
    DisposableEffect(Unit) {
        val window = activity?.window
        val originalOrientation = activity?.requestedOrientation
        val originalBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        if (window != null) {
            // 沉浸：隐藏状态栏和导航栏，用户从边缘滑入可临时唤出
            WindowCompat.getInsetsController(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            // 播放时不锁屏
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        currentBrightness = run {
            val attr = window?.attributes?.screenBrightness ?: -1f
            if (attr >= 0f) attr else 0.5f
        }
        currentVolume = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(0)

        onDispose {
            if (activity != null && window != null) {
                activity.requestedOrientation =
                    originalOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                // 恢复系统栏，否则回到列表页也没有状态栏
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // 恢复原来的亮度，不改用户系统设置
                val attrs = window.attributes
                attrs.screenBrightness = originalBrightness
                window.attributes = attrs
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

        // 每秒记一次进度，防止被系统杀掉时丢失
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
                        playerViewRef = this
                        this.player = exo
                        useController = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        // 控制器 3.5 秒后自动隐藏，跟主流播放器一致
                        controllerShowTimeoutMs = 3500

                        // 顶部栏跟着控制器一起显隐
                        setControllerVisibilityListener(
                            PlayerView.ControllerVisibilityListener { visibility ->
                                controlsVisible = visibility == View.VISIBLE
                            }
                        )

                        // ===== 手势：View 层处理，点按不消费让给控制器 =====
                        setOnTouchListener(object : View.OnTouchListener {
                            private var downX = 0f
                            private var downY = 0f
                            private var dragging = false

                            // 每次手势开始时快照的基准值
                            private var startBrightness = 0f
                            private var startVolume = 0
                            private var startPosition = 0L
                            private var zone = PlayerGesture.Zone.SEEK
                            private var preview = 0L

                            override fun onTouch(v: View, event: MotionEvent): Boolean {
                                // 锁定时完全不响应手势：点按照常开关控制器，
                                // 但不允许拖动改亮度/音量/进度。
                                // 用 rememberUpdatedState 包过的值：
                                // onTouch 是 View 层闭包，直接读 Compose state 可能拿到旧值
                                if (lockedState.value) return false
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        downX = event.x
                                        downY = event.y
                                        dragging = false
                                        zone = PlayerGesture.zoneOf(event.x, v.width.toFloat())
                                        startBrightness = currentBrightness
                                        startVolume = currentVolume
                                        startPosition = exo.currentPosition
                                        preview = exo.currentPosition
                                    }

                                    MotionEvent.ACTION_MOVE -> {
                                        val dx = event.x - downX
                                        val dy = event.y - downY

                                        if (!dragging) {
                                            // 超过阈值才算拖动，否则当作点按
                                            if (kotlin.math.abs(dx) > TOUCH_SLOP ||
                                                kotlin.math.abs(dy) > TOUCH_SLOP
                                            ) {
                                                dragging = true
                                            }
                                        }

                                        if (dragging) {
                                            when (zone) {
                                                PlayerGesture.Zone.BRIGHTNESS -> {
                                                    val delta = PlayerGesture.brightnessDelta(
                                                        dy, v.height.toFloat(),
                                                    )
                                                    currentBrightness =
                                                        PlayerGesture.clampBrightness(
                                                            startBrightness + delta
                                                        )
                                                    activity?.window?.let { w ->
                                                        val attrs = w.attributes
                                                        attrs.screenBrightness = currentBrightness
                                                        w.attributes = attrs
                                                    }
                                                    gestureHint =
                                                        GestureHint.Brightness(currentBrightness)
                                                }

                                                PlayerGesture.Zone.VOLUME -> {
                                                    val delta = PlayerGesture.volumeDelta(
                                                        dy, v.height.toFloat(), maxVolume,
                                                    )
                                                    val target = PlayerGesture.clampVolume(
                                                        startVolume + delta, maxVolume
                                                    )
                                                    if (target != currentVolume) {
                                                        currentVolume = target
                                                        runCatching {
                                                            audioManager.setStreamVolume(
                                                                AudioManager.STREAM_MUSIC,
                                                                target, 0,
                                                            )
                                                        }
                                                    }
                                                    gestureHint = GestureHint.Volume(
                                                        currentVolume, maxVolume
                                                    )
                                                }

                                                PlayerGesture.Zone.SEEK -> {
                                                    val duration = exo.duration
                                                    if (duration > 0) {
                                                        val delta = PlayerGesture.seekDelta(
                                                            dx, v.width.toFloat(), duration,
                                                        )
                                                        preview = PlayerGesture.clampSeek(
                                                            startPosition + delta, duration
                                                        )
                                                        gestureHint = GestureHint.Seek(
                                                            preview, duration
                                                        )
                                                    }
                                                }
                                            }
                                            return true
                                        }
                                    }

                                    MotionEvent.ACTION_UP -> {
                                        if (dragging) {
                                            if (zone == PlayerGesture.Zone.SEEK) {
                                                exo.seekTo(preview)
                                            }
                                            dragging = false
                                            // 提示留 800ms 再消失，让用户看清最终数值
                                            hintScope.launch {
                                                kotlinx.coroutines.delay(800)
                                                gestureHint = null
                                            }
                                            return true
                                        }
                                        // 点按：返回 false，让 PlayerView 切换控制器
                                    }

                                    MotionEvent.ACTION_CANCEL -> {
                                        if (dragging) {
                                            dragging = false
                                            gestureHint = null
                                            return true
                                        }
                                    }
                                }
                                return false
                            }
                        })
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

        // 截图结果提示
        captureMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(msg, color = Color.White, fontSize = 14.sp)
            }
            // 只有「结果类」提示才自动消失。
            // 「正在截取…」这种中间状态不能定时清掉 ——
            // 一旦超时没返回，提示消失、又没出图，就成了「等会没反应」。
            LaunchedEffect(msg) {
                if (msg.endsWith("…")) return@LaunchedEffect
                kotlinx.coroutines.delay(3000)
                captureMessage = null
            }
        }

        // 手势调节提示
        gestureHint?.let { hint ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                val text = when (hint) {
                    is GestureHint.Brightness -> "亮度 ${(hint.value * 100).toInt()}%"
                    is GestureHint.Volume -> "音量 ${hint.value} / ${hint.max}"
                    is GestureHint.Seek ->
                        "${PlaybackProgress.format(hint.positionMs)} / " +
                            PlaybackProgress.format(hint.durationMs)
                }
                Text(
                    text,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 顶部栏：跟控制器一起显隐
        AnimatedVisibility(
            visible = controlsVisible && !pipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            Row(
                modifier = Modifier.padding(8.dp),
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
                    modifier = Modifier.width(200.dp),
                )
                if (onCapturePoster != null && player != null) {
                    TextButton(
                        onClick = {
                            if (capturing) return@TextButton
                            capturing = true
                            captureMessage = "正在截取…"
                            captureScope.launch {
                                val view = playerViewRef
                                if (view == null) {
                                    captureMessage = "播放器未就绪"
                                    capturing = false
                                    return@launch
                                }
                                val frame = SurfaceCapture.capture(view)
                                if (frame == null) {
                                    captureMessage = "画面抓取失败，请稍后再试"
                                    capturing = false
                                    return@launch
                                }
                                // 裁两种版式：竖版 2:3、横版 16:9
                                val portrait = Crop.crop(frame, PosterCrop.Style.PORTRAIT)
                                val landscape = Crop.crop(frame, PosterCrop.Style.LANDSCAPE)
                                frame.recycle()
                                if (portrait == null || landscape == null) {
                                    captureMessage = "裁剪失败"
                                    capturing = false
                                    return@launch
                                }
                                onCapturePoster(portrait, landscape) { message ->
                                    captureMessage = message
                                    capturing = false
                                }
                            }
                        },
                    ) {
                        Text(
                            if (capturing) "截图中" else "截图",
                            color = if (capturing) Color(0xFF999999) else Color(0xFFCCCCCC),
                            fontSize = 13.sp,
                        )
                    }
                }
                TextButton(onClick = { gestureLocked = !gestureLocked }) {
                    Text(
                        if (gestureLocked) "已锁定" else "锁定",
                        color = if (gestureLocked) Color(0xFFFFD54F) else Color(0xFFCCCCCC),
                        fontSize = 13.sp,
                    )
                }
                if (onEnterPip != null) {
                    TextButton(
                        onClick = {
                            if (!inPip) {
                                onEnterPip()
                                inPip = true
                            }
                        },
                        enabled = !inPip,
                    ) {
                        Text(
                            if (inPip) "小窗中" else "小窗",
                            color = if (inPip) Color(0xFF999999) else Color(0xFFCCCCCC),
                            fontSize = 13.sp,
                        )
                    }
                }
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
}

/** 拖动判定阈值：小于这个位移算点按 */
private const val TOUCH_SLOP = 24f

/** 倍速档位 */
private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

private fun formatSpeed(v: Float): String =
    if (v % 1.0f == 0.0f) v.toInt().toString() else v.toString()

/** 手势调节中的提示内容 */
private sealed interface GestureHint {
    data class Brightness(val value: Float) : GestureHint
    data class Volume(val value: Int, val max: Int) : GestureHint
    data class Seek(val positionMs: Long, val durationMs: Long) : GestureHint
}
