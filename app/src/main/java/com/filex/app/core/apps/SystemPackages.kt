package com.filex.app.core.apps

import java.util.concurrent.TimeUnit

/**
 * The packages Android's own `pm` tool lists. Some systems leave certain apps (sandboxed or hidden ones) out of the
 * list they give to apps; they're installed all the same, and must never be taken for removed ones. Blocking.
 */
object SystemPackages {
    private const val LIST = "pm list packages -f -u"

    /** Package → its APK. Empty when it can't be asked. */
    fun listed(): Map<String, String> {
        val own = parse(ask(LIST))
        return if (RootShell.privileged()) own + parse(RootShell.run(LIST).out) else own
    }

    /** Those that are part of the system. */
    fun ofSystem(): Set<String> = names(RootShell.run("pm list packages -s -u").out)

    /** "package:/data/app/~~x==/com.a-y==/base.apk=com.a": the name is after the last "=". */
    internal fun parse(lines: List<String>): Map<String, String> = lines.mapNotNull { l ->
        val s = l.trim().takeIf { it.startsWith("package:") }?.removePrefix("package:") ?: return@mapNotNull null
        val name = s.substringAfterLast('=', "")
        if (name.isEmpty() || '/' in name) null else name to s.substringBeforeLast('=')
    }.toMap()

    internal fun names(lines: List<String>): Set<String> =
        lines.mapNotNullTo(HashSet()) { l -> l.trim().takeIf { it.startsWith("package:") }?.removePrefix("package:")?.takeIf { it.isNotEmpty() } }

    /** Runs [cmd] as filex itself: this list doesn't need any rights. */
    private fun ask(cmd: String): List<String> = runCatching {
        val p = ProcessBuilder("/system/bin/sh", "-c", "$cmd 2>/dev/null").start()
        try {
            p.outputStream.close()
            // Nothing waits forever for a system that doesn't answer.
            Thread { runCatching { if (!p.waitFor(8, TimeUnit.SECONDS)) p.destroy() } }.apply { isDaemon = true; start() }
            p.inputStream.bufferedReader().readLines()
        } finally { p.destroy() }
    }.getOrDefault(emptyList())
}
