package top.literpan.app.data

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.literpan.app.BuildConfig

/**
 * 崩溃记录器。
 *
 *  Release 包出事时用户拿不到 logcat，只能靠「闪退」两个字描述问题。
 *  这里把未捕获异常写到私有目录，下次启动可以在设置页查看，
 *  也方便用户把文件发出来定位。
 *
 *  只记录，不吞异常 —— 写完继续走系统默认处理，保持原有崩溃行为。
 */
object CrashLogger {

    private const val FILE_NAME = "crash.log"
    private const val MAX_SIZE = 256 * 1024

    @Volatile
    private var installed = false

    @Volatile
    private var anrInstalled = false

    /** 主线程超过这个时长没心跳就认为卡死（系统 ANR 阈值通常 5 秒） */
    private const val ANR_THRESHOLD_MS = 5000L

    /** 主线程空闲时栈顶会是这几帧之一。命中就说明在等消息，不是 ANR */
    private val IDLE_TOP_FRAMES = setOf(
        "android.os.MessageQueue.nativePollOnce",
        "android.os.MessageQueue.next",
        "android.os.Looper.loopOnce",
        "android.os.Looper.loop",
    )

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { write(appContext, thread, throwable) }
            // 交回系统/原有处理器，不改变崩溃语义
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun write(context: Context, thread: Thread, throwable: Throwable) {
        val dir = File(context.filesDir, "literpan").apply { mkdirs() }
        val file = File(dir, FILE_NAME)

        // 超过上限就滚动，避免无限增长
        if (file.exists() && file.length() > MAX_SIZE) {
            val backup = File(dir, "$FILE_NAME.1")
            runCatching { backup.delete() }
            runCatching { file.renameTo(backup) }
        }

        val sw = StringWriter()
        PrintWriter(sw).use { throwable.printStackTrace(it) }

        // 双写：文件 + SharedPreferences。
        // 万一私有目录写失败，prefs 仍能保住最近一次堆栈。
        runCatching {
            context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
                .edit()
                .putString("last", sw.toString().take(4000))
                .apply()
        }

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val header = buildString {
            append("\n========== $time ==========\n")
            append("thread: ${thread.name}\n")
            append("device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})\n")
            append("app: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        }
        file.appendText(header + sw.toString())
    }

    // ---------------------------------------------------------------- ANR 检测

    /**
     * 主线程卡死检测。
     *
     * 系统因为 ANR 直接杀进程时**不会有任何 exception**，
     * 默认的 UncaughtExceptionHandler 完全抓不到 ——
     * 用户看到的只是「闪退了，也没有日志」。
     *
     * 做法：主线程每 1 秒打一次心跳，另开线程检查心跳年龄。
     * 超过 5 秒没跳动就记一条 ANR 记录（含当时的调用栈快照），
     * 用户下次进来能在设置页看到「卡死在哪个操作」。
     */
    fun installAnrWatchdog(context: Context) {
        if (anrInstalled) return
        anrInstalled = true
        val appContext = context.applicationContext

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        // 不能用 @Volatile 修饰局部变量，用 AtomicLong 保证跨线程可见
        val lastBeat = java.util.concurrent.atomic.AtomicLong(
            android.os.SystemClock.uptimeMillis()
        )

        // 主线程心跳：只要消息循环还活着，这个就会一直排队执行
        val beat = object : Runnable {
            override fun run() {
                lastBeat.set(android.os.SystemClock.uptimeMillis())
                mainHandler.postDelayed(this, 1000)
            }
        }
        mainHandler.post(beat)

        // 监控线程：主线程卡住时它仍在跑，能抓到现场
        Thread {
            while (true) {
                try {
                    Thread.sleep(2000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                val idle = android.os.SystemClock.uptimeMillis() - lastBeat.get()
                if (idle > ANR_THRESHOLD_MS) {
                    // 关键：先确认主线程是真卡住，还是在空闲等待。
                    // 主线程正常空闲时堆栈停在 nativePollOnce / MessageQueue.next，
                    // 这不是 ANR —— 之前没做这个判断，休眠/后台时误报了一堆。
                    if (isMainThreadBusy()) {
                        runCatching { writeAnr(appContext, idle) }
                    }
                    // 记完等一会儿再继续，避免刷满文件
                    try {
                        Thread.sleep(10_000)
                    } catch (e: InterruptedException) {
                        return@Thread
                    }
                }
            }
        }.apply {
            name = "anr-watchdog"
            isDaemon = true
            start()
        }
    }

    /**
     * 主线程是否真的被卡住。
     *
     * 判断依据：看主线程堆栈顶端。
     * - 停在 `MessageQueue.nativePollOnce` / `Looper.loop` → 空闲等消息，正常
     * - 停在业务代码里 → 真的在执行耗时操作，算卡住
     *
     * 只看前几帧就够，卡死时栈顶一定是业务代码。
     */
    private fun isMainThreadBusy(): Boolean {
        val stack = android.os.Looper.getMainLooper().thread.stackTrace
        if (stack.isEmpty()) return false
        // 空闲时栈顶一定是消息循环框架。只要栈顶第一帧是这些之一，
        // 就说明主线程在等消息，不是卡死。
        val first = stack.first()
        val full = "${first.className}.${first.methodName}"
        return full !in IDLE_TOP_FRAMES
    }

    private fun writeAnr(context: Context, idleMs: Long) {
        val dir = File(context.filesDir, "literpan").apply { mkdirs() }
        val file = File(dir, FILE_NAME)

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val header = buildString {
            append("\n========== $time ==========\n")
            append("类型: ANR（主线程卡死 $idleMs 毫秒，系统可能已杀进程）\n")
            append("device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})\n")
            append("app: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        }

        // 主线程堆栈：从当前线程组里找 Looper 线程
        val mainThread = android.os.Looper.getMainLooper().thread
        val stack = mainThread.stackTrace.joinToString("\n") { "    at $it" }
        file.appendText(header + stack + "\n")

        runCatching {
            context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
                .edit()
                .putString("last", header + stack)
                .apply()
        }
    }

    // ---------------------------------------------------------------- 诊断日志

    /**
     * 写一条诊断日志（非崩溃）。
     *
     * release 包拿不到 logcat，上传这类「不影响使用但就是失败」的问题
     * 必须留痕，否则用户只能看到一句「115 API 错误」，无从定位。
     */
    fun log(context: Context, tag: String, message: String) {
        runCatching {
            val dir = File(context.filesDir, "literpan").apply { mkdirs() }
            val file = File(dir, "diagnose.log")
            // 超过 64KB 截断保留后半段，避免无限增长
            if (file.exists() && file.length() > 64 * 1024) {
                val text = file.readText().takeLast(32 * 1024)
                file.writeText(text)
            }
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("[$time] $tag: $message\n")
        }
    }

    /** 读取诊断日志 */
    fun readDiagnose(context: Context): String? {
        val file = File(File(context.filesDir, "literpan"), "diagnose.log")
        return runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 清空诊断日志 */
    fun clearDiagnose(context: Context) {
        runCatching { File(File(context.filesDir, "literpan"), "diagnose.log").delete() }
    }

    /** 读取最近的崩溃记录，没有则返回 null */
    fun read(context: Context): String? {
        val file = File(File(context.filesDir, "literpan"), FILE_NAME)
        val fromFile = runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
        if (fromFile != null) return fromFile
        // 文件没有时读 prefs 兜底
        return runCatching {
            context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
                .getString("last", null)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun clear(context: Context) {
        val dir = File(context.filesDir, "literpan")
        runCatching { File(dir, FILE_NAME).delete() }
        runCatching { File(dir, "$FILE_NAME.1").delete() }
        // **必须一起清 prefs**。read() 在文件为空时会读 prefs 兜底，
        // 只删文件的话清完再看记录又回来了 —— 之前就是这样。
        runCatching {
            context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
                .edit()
                .remove("last")
                .apply()
        }
    }
}
