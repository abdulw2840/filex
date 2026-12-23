package com.filex.app.util

import android.content.Context
import android.os.Build
import com.filex.app.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves the stack trace of a crash so the next launch can show it (copy / share for bug reports).
 * Chains to the previous handler, so the system still shows its normal crash behaviour.
 */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "last_crash.txt")
    /** A copy that stays after the one-time dialog, for Settings → About → Report a problem. */
    private fun kept(c: Context) = File(c.filesDir, "crash_kept.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val report = "filex ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                    "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) + " · thread ${thread.name}\n\n" + sw
                file(app).writeText(clip(report))
                kept(app).writeText(clip(report))
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** A huge report (an exception quoting a whole file) is cut in the middle: the cause is at the end. */
    private fun clip(s: String) = if (s.length <= 60_000) s else s.take(40_000) + "\n\n… cut …\n\n" + s.takeLast(20_000)

    /** The last crash report, or null. Never throws: an unreadable report is dropped so it can't block the next start. */
    fun pending(c: Context): String? = runCatching { file(c).takeIf { it.exists() }?.readText()?.let(::clip) }
        .getOrElse { runCatching { file(c).delete() }; null }
    fun clear(c: Context) { file(c).delete() }

    /** The last crash, kept until the next one replaces it or the user forgets it. */
    fun lastKept(c: Context): String? = runCatching { kept(c).takeIf { it.exists() }?.readText()?.let(::clip) }.getOrNull()
    fun forget(c: Context) { kept(c).delete(); file(c).delete() }
}
