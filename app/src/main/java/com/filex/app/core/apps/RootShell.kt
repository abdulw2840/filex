package com.filex.app.core.apps

import android.content.pm.PackageManager
import com.topjohnwu.superuser.Shell
import rikka.shizuku.Shizuku

/**
 * One-shot privileged commands (pm / am / cmd) through root (libsu) or, without root, Shizuku.
 * Blocking: call from IO.
 *
 * Shizuku runs commands as the shell user (adb level): enough for freezing, hiding, clearing data
 * and uninstalling for the current user. Things that need real root (reading /data) still check
 * [available], which means root only.
 */
object RootShell {
    enum class Mode { ROOT, SHIZUKU, NONE }

    /** Real root (needed to touch /data). */
    fun available(): Boolean = runCatching { Shell.getShell().isRoot }.getOrDefault(false)

    /** Shizuku is installed, running and has granted filex access. */
    fun hasShizuku(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Shizuku was started with root (not through adb): it can do what root can. */
    fun shizukuIsRoot(): Boolean = hasShizuku() && runCatching { Shizuku.getUid() == 0 }.getOrDefault(false)

    /** Shizuku is running but filex hasn't been allowed yet. */
    fun shizukuNeedsPermission(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Shows Shizuku's "Allow filex?" prompt. */
    fun requestShizuku() { runCatching { Shizuku.requestPermission(SHIZUKU_REQUEST) } }

    fun mode(): Mode = when {
        available() -> Mode.ROOT
        hasShizuku() -> Mode.SHIZUKU
        else -> Mode.NONE
    }

    /** Root or Shizuku: enough for package-manager actions. */
    fun privileged(): Boolean = mode() != Mode.NONE

    data class Result(val ok: Boolean, val out: List<String>, val err: List<String>) {
        val message: String get() = (err + out).firstOrNull { it.isNotBlank() } ?: if (ok) "OK" else "Failed"
    }

    fun run(vararg cmd: String): Result = when (mode()) {
        Mode.ROOT -> {
            val out = ArrayList<String>()
            val err = ArrayList<String>()
            val r = Shell.cmd(*cmd).to(out, err).exec()
            Result(r.isSuccess && !printsFailure(out + err), out, err)
        }
        Mode.SHIZUKU -> runShizuku(cmd.joinToString("\n"))
        Mode.NONE -> Result(false, emptyList(), listOf("Needs root or Shizuku"))
    }

    private fun runShizuku(script: String): Result = try {
        // Shizuku.newProcess is hidden in API 13 but remains the simple way to run a shell command.
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", script), null, null) as Process
        // stderr is read on its own thread: a full pipe (64 KB) would otherwise block the process while we wait on stdout.
        val err = java.util.Collections.synchronizedList(ArrayList<String>())
        val errReader = Thread { runCatching { p.errorStream.bufferedReader().forEachLine { err += it } } }.apply { start() }
        val out = p.inputStream.bufferedReader().readLines()
        val code = p.waitFor()
        errReader.join(2000)
        val errLines = synchronized(err) { ArrayList(err) }
        // pm prints "Failure [...]" or an exception with exit code 0 on some versions.
        val failed = code != 0 || printsFailure(out + errLines)
        Result(!failed, out, errLines)
    } catch (e: Throwable) {
        Result(false, emptyList(), listOf("Shizuku: ${e.cause?.message ?: e.message ?: e.javaClass.simpleName}"))
    }

    /** pm / am / cmd print "Failure [...]", "Error: ..." or a Java exception even when the exit code is 0. */
    private fun printsFailure(lines: List<String>) = lines.any {
        it.startsWith("Failure") || it.startsWith("Error") || it.startsWith("Exception occurred") ||
            it.startsWith("Exception in") || it.startsWith("java.lang.") || it.startsWith("android.os.")
    }

    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** A shell process through Shizuku (file streams), or null when Shizuku isn't usable. */
    fun shizukuProcess(script: String): Process? = runCatching {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        m.invoke(null, arrayOf("sh", "-c", script), null, null) as Process
    }.getOrNull()

    /** Runs a script through Shizuku; success = exit code 0 (file names in the output can't fake a failure). */
    fun shizukuExec(script: String): com.filex.app.core.fs.ShellOut {
        val p = shizukuProcess(script) ?: return com.filex.app.core.fs.ShellOut(false, emptyList(), listOf("Shizuku isn't available"))
        // stderr is read on its own thread; the list is shared with it, so it's synchronized and copied at the end.
        val err = java.util.Collections.synchronizedList(ArrayList<String>())
        try {
            runCatching { p.outputStream.close() } // nothing is sent on stdin
            val errReader = Thread { runCatching { p.errorStream.bufferedReader().forEachLine { err += it } } }.apply { isDaemon = true; start() }
            val out = runCatching { p.inputStream.bufferedReader().readLines() }.getOrDefault(emptyList())
            val code = runCatching { p.waitFor() }.getOrDefault(1)
            runCatching { errReader.join(2000) }
            val errLines = synchronized(err) { ArrayList(err) }
            return com.filex.app.core.fs.ShellOut(code == 0, out, errLines, code)
        } finally {
            runCatching { p.inputStream.close() }
            runCatching { p.errorStream.close() }
            runCatching { p.destroy() }
        }
    }

    const val SHIZUKU_REQUEST = 4711
}
