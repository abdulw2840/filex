package com.filex.app.core.apps

import com.topjohnwu.superuser.Shell

/** Thin libsu wrapper for one-shot root commands (pm/am/cmd). Blocking: call from IO. */
object RootShell {
    fun available(): Boolean = runCatching { Shell.getShell().isRoot }.getOrDefault(false)

    data class Result(val ok: Boolean, val out: List<String>, val err: List<String>) {
        val message: String get() = (err + out).firstOrNull { it.isNotBlank() } ?: if (ok) "OK" else "Failed"
    }

    fun run(vararg cmd: String): Result {
        if (!available()) return Result(false, emptyList(), listOf("Root access not granted"))
        val out = ArrayList<String>()
        val err = ArrayList<String>()
        val r = Shell.cmd(*cmd).to(out, err).exec()
        return Result(r.isSuccess, out, err)
    }

    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
