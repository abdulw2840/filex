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

    /** Settings → Root access. Off: root isn't used by anything, and the root manager isn't even asked. */
    @Volatile var allowed: () -> Boolean = { true }

    /** This phone gives filex root, whatever the setting says. Can show the root manager's question. */
    fun present(): Boolean = runCatching { Shell.getShell().isRoot }.getOrDefault(false)

    /** Real root (needed to touch /data), and it's switched on in Settings. */
    fun available(): Boolean = allowed() && present()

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
            // In a sub-shell: a command's "exit", "cd" or "umask" can't end or change the shell every other command shares.
            val r = Shell.cmd("(\n" + cmd.joinToString("\n") + "\n)").to(out, err).exec()
            Result(r.isSuccess && !printsFailure(out + err), out, err)
        }
        Mode.SHIZUKU -> runShizuku(cmd.joinToString("\n"))
        Mode.NONE -> Result(false, emptyList(), listOf(if (allowed()) "Needs root or Shizuku" else "Needs Shizuku, or root (switched off in Settings → Root access)"))
    }

    private fun runShizuku(script: String): Result {
        val r = shizukuExec(script)
        // pm prints "Failure [...]" or an exception with exit code 0 on some versions.
        return Result(r.isSuccess && !printsFailure(r.out + r.err), r.out, r.err)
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

    /** Runs [script] through Shizuku with [input] sent to it: hands over a file the other side can't open itself. */
    fun shizukuFeed(script: String, input: java.io.InputStream): Result {
        val p = shizukuProcess(script) ?: return Result(false, emptyList(), listOf("Shizuku isn't available"))
        val err = java.util.Collections.synchronizedList(ArrayList<String>())
        try {
            val errReader = Thread { runCatching { p.errorStream.bufferedReader().forEachLine { err += it } } }.apply { isDaemon = true; start() }
            val sent = runCatching { p.outputStream.use { o -> input.use { it.copyTo(o, 256 * 1024) } } }
            val out = runCatching { p.inputStream.bufferedReader().readLines() }.getOrDefault(emptyList())
            val code = runCatching { p.waitFor() }.getOrDefault(1)
            runCatching { errReader.join(2000) }
            val errLines = synchronized(err) { ArrayList(err) }
            return Result(sent.isSuccess && code == 0 && !printsFailure(out + errLines), out, errLines)
        } finally {
            runCatching { p.inputStream.close() }
            runCatching { p.errorStream.close() }
            runCatching { p.destroy() }
        }
    }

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
