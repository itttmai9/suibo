package app.shipinbofangqi.player

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃安全网：未捕获异常先写进私有目录 crash.log，再交给系统默认处理。
 * 用户可在 设置 → 关于 → 崩溃日志 里查看/复制，发给开发者定位。
 */
object CrashLog {
    private const val FILE_NAME = "crash.log"
    private const val MAX_CHARS = 60_000

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(appContext, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        val text = buildString {
            append("随播崩溃日志\n")
            append("时间：").append(time).append('\n')
            append("线程：").append(thread.name).append('\n')
            append("系统：Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
            append("设备：").append(android.os.Build.MANUFACTURER).append(' ')
                .append(android.os.Build.MODEL).append("\n\n")
            append(sw.toString())
        }
        file(context).writeText(text.take(MAX_CHARS))
    }

    /** 追加一条诊断记录（播放出错等），和崩溃日志放一起，用户可复制发回。 */
    fun appendNote(context: Context, note: String) {
        runCatching {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
            val f = file(context)
            val old = if (f.exists()) f.readText() else ""
            f.writeText((old + "\n[$time] " + note + "\n").takeLast(MAX_CHARS))
        }
    }

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    fun read(context: Context): String? = runCatching {
        file(context).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
