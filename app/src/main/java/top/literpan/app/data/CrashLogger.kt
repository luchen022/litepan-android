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
    }
}
