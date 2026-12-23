package com.filex.app.core.terminal

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.filex.app.core.fs.StorageRoots
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import java.io.File

/** One open terminal tab. */
class Term(val id: Int, val root: Boolean, val label: String) {
    lateinit var session: TerminalSession
    /** Exit code once the shell/script ended, else null. */
    val exit = mutableStateOf<Int?>(null)
    val title = mutableStateOf(label)
}

/**
 * Terminal sessions (Termux's terminal emulator, Apache-2.0). They live as long as filex's process,
 * so leaving the terminal screen doesn't kill a running command. Shells run with the phone's own
 * tools (/system/bin: toybox, sh…); root tabs go through su.
 */
class Terminals(context: Context) {
    private val app = context.applicationContext
    val sessions = mutableStateListOf<Term>()

    /**
     * The terminal's native part (libtermux.so) loads on this phone. Without this check a failure (a broken
     * install missing it) would surface inside the terminal view's layout and close filex.
     */
    val nativeReady: Boolean by lazy {
        runCatching { Class.forName("com.termux.terminal.JNI", true, javaClass.classLoader); true }
            .onFailure { android.util.Log.w("filex", "The terminal library didn't load", it) }
            .getOrDefault(false)
    }
    private var next = 1
    /** The terminal view currently on screen gets redraw / bell events. */
    var view: TerminalSessionClient? = null

    val home: File get() = File(app.filesDir, "home").apply { mkdirs() }

    /** Sets a live mksh prompt (Android's sh ignores bash's \w) and makes `clear` wipe scrollback too (toybox clear omits 3J). */
    private fun shrc(): File = File(home, ".filex_shrc").apply {
        val body = "PS1='\${PWD:-?} \$ '\nclear() { printf '\\033[3J\\033[2J\\033[H'; }\n"
        if (!isFile || runCatching { readText() != body }.getOrDefault(true)) runCatching { writeText(body) }
    }

    /** The inherited PATH first, then the usual folders (root managers keep `su` in /sbin, /debug_ramdisk, /data/adb/…). */
    private fun path(): String {
        val extra = listOf(
            "/sbin", "/debug_ramdisk", "/system_ext/bin", "/product/bin", "/vendor/bin", "/system/xbin", "/system/bin",
            "/apex/com.android.runtime/bin", "/odm/bin", "/vendor/xbin", "/data/adb/ksu/bin", "/data/adb/ap/bin",
        )
        val inherited = System.getenv("PATH").orEmpty().split(':').filter { it.isNotEmpty() }
        return (inherited + extra).distinct().joinToString(":")
    }

    private fun env(root: Boolean): Array<String> = arrayOf(
        "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=en_US.UTF-8",
        // Root tabs must not drop root-owned files or temp files in filex's own private folders.
        "HOME=${if (root) "/data/local/tmp" else home.path}",
        "TMPDIR=${if (root) "/data/local/tmp" else app.cacheDir.path}",
        "PATH=${path()}",
        "ANDROID_DATA=/data", "ANDROID_ROOT=/system", "EXTERNAL_STORAGE=${StorageRoots.internal}",
        "SHELL=/system/bin/sh", "PS1=\${PWD:-?} ${if (root) "#" else "$"} ",
    ) + (if (!root) arrayOf("ENV=${shrc().path}") else emptyArray()) + listOfNotNull(System.getenv("BOOTCLASSPATH")?.let { "BOOTCLASSPATH=$it" }, System.getenv("ANDROID_ART_ROOT")?.let { "ANDROID_ART_ROOT=$it" },
        System.getenv("ANDROID_I18N_ROOT")?.let { "ANDROID_I18N_ROOT=$it" }, System.getenv("ANDROID_TZDATA_ROOT")?.let { "ANDROID_TZDATA_ROOT=$it" })

    /**
     * Opens a tab. [script]: runs that file (with sh) instead of an interactive shell, and the tab
     * stays open afterwards so you can read the output.
     */
    fun open(cwd: String?, root: Boolean, script: String? = null): Term {
        val localDir = cwd?.takeIf { File(it).isDirectory }
        val dir = localDir ?: StorageRoots.internal
        // A root tab keeps a folder only root can see (the app itself can't stat it); the shell does the cd.
        val rootDir = if (root) cwd?.takeIf { localDir == null && it.startsWith("/") } else null
        val q = { s: String -> "'" + s.replace("'", "'\\''") + "'" }
        val label = when {
            script != null -> File(script).name
            root -> "root"
            else -> "sh"
        } + " ${next}"
        val t = Term(next++, root, label)
        val args = when {
            script != null && root -> arrayOf("sh", "-c", "su -c ${q("cd ${q(rootDir ?: dir)} && sh ${q(script)}")}")
            script != null -> arrayOf("sh", script)
            root && rootDir != null -> arrayOf("sh", "-c", "exec su -c ${q("cd ${q(rootDir)} 2>/dev/null; exec env PS1='\${PWD:-?} # ' sh -i")}")
            root -> arrayOf("sh", "-c", "exec su")
            else -> arrayOf("-sh")
        }
        t.session = TerminalSession("/system/bin/sh", dir, args, env(root), 3000, client(t))
        sessions += t
        return t
    }

    /** Clears both visible screen and scrollback history for [t]. */
    fun clearScreen(t: Term) {
        val seq = "\u001b[3J\u001b[2J\u001b[H".toByteArray(Charsets.US_ASCII)
        runCatching { t.session.emulator?.append(seq, seq.size) }
        view?.onTextChanged(t.session)
    }

    fun close(t: Term) {
        runCatching { t.session.finishIfRunning() }
        sessions.remove(t)
    }

    private fun client(t: Term) = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) { view?.onTextChanged(changedSession) }
        override fun onTitleChanged(changedSession: TerminalSession) { changedSession.title?.takeIf { it.isNotBlank() }?.let { t.title.value = it } }
        override fun onSessionFinished(finishedSession: TerminalSession) { t.exit.value = finishedSession.exitStatus; view?.onSessionFinished(finishedSession) }
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) { view?.onCopyTextToClipboard(session, text) }
        override fun onPasteTextFromClipboard(session: TerminalSession?) { view?.onPasteTextFromClipboard(session) }
        override fun onBell(session: TerminalSession) { view?.onBell(session) }
        override fun onColorsChanged(session: TerminalSession) { view?.onColorsChanged(session) }
        override fun onTerminalCursorStateChange(state: Boolean) { view?.onTerminalCursorStateChange(state) }
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) { android.util.Log.e(tag ?: "filex.terminal", message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { android.util.Log.w(tag ?: "filex.terminal", message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { android.util.Log.e(tag ?: "filex.terminal", message.orEmpty(), e) }
        override fun logStackTrace(tag: String?, e: Exception?) { android.util.Log.e(tag ?: "filex.terminal", "terminal error", e) }
    }
}
