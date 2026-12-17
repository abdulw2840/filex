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
    private var next = 1
    /** The terminal view currently on screen gets redraw / bell events. */
    var view: TerminalSessionClient? = null

    val home: File get() = File(app.filesDir, "home").apply { mkdirs() }

    private fun env(): Array<String> = arrayOf(
        "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=en_US.UTF-8",
        "HOME=${home.path}", "TMPDIR=${app.cacheDir.path}",
        "PATH=/system/bin:/system/xbin:/product/bin:/apex/com.android.runtime/bin:/odm/bin:/vendor/bin:/vendor/xbin",
        "ANDROID_DATA=/data", "ANDROID_ROOT=/system", "EXTERNAL_STORAGE=${StorageRoots.internal}",
        "SHELL=/system/bin/sh", "PS1=\\w \\$ ",
    ) + listOfNotNull(System.getenv("BOOTCLASSPATH")?.let { "BOOTCLASSPATH=$it" }, System.getenv("ANDROID_ART_ROOT")?.let { "ANDROID_ART_ROOT=$it" },
        System.getenv("ANDROID_I18N_ROOT")?.let { "ANDROID_I18N_ROOT=$it" }, System.getenv("ANDROID_TZDATA_ROOT")?.let { "ANDROID_TZDATA_ROOT=$it" })

    /**
     * Opens a tab. [script]: runs that file (with sh) instead of an interactive shell, and the tab
     * stays open afterwards so you can read the output.
     */
    fun open(cwd: String?, root: Boolean, script: String? = null): Term {
        val dir = cwd?.takeIf { File(it).isDirectory } ?: StorageRoots.internal
        val q = { s: String -> "'" + s.replace("'", "'\\''") + "'" }
        val label = when {
            script != null -> File(script).name
            root -> "root"
            else -> "sh"
        } + " ${next}"
        val t = Term(next++, root, label)
        val args = when {
            script != null && root -> arrayOf("sh", "-c", "su -c ${q("cd ${q(dir)} && sh ${q(script)}")}")
            script != null -> arrayOf("sh", script)
            root -> arrayOf("sh", "-c", "exec su")
            else -> arrayOf("-sh")
        }
        t.session = TerminalSession("/system/bin/sh", dir, args, env(), 3000, client(t))
        sessions += t
        return t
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
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }
}
