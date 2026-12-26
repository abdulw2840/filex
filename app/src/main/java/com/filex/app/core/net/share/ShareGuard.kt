package com.filex.app.core.net.share

import java.io.File

/**
 * What a device connected to "Share this phone" may reach: only what is really inside the shared folder (a link
 * pointing out of it is refused), and never filex's own private places: the vault, the recycle bin and filex's
 * folders under Android/. Checked on the real path, so a link or "..", or a different spelling can't get around it.
 */
internal class ShareGuard(folder: String) {
    private val root: String = File(folder).canonicalPath.trimEnd('/').ifEmpty { "/" }

    /** Folder names that are filex's own wherever they appear. */
    private val privateNames = setOf(".filex_vault", ".filex_trash")
    private val privateApp = Regex("(^|/)Android/(data|obb|media)/com\\.filex\\.app(/|$)")

    /** True when [file] may be served. A missing file is judged by its real parent (it may be about to be created). */
    fun allowed(file: File): Boolean {
        val real = runCatching { real(file) }.getOrNull() ?: return false
        if (real != root && !real.startsWith(if (root == "/") "/" else "$root/")) return false
        if (real.split('/').any { it in privateNames }) return false
        if (privateApp.containsMatchIn(real)) return false
        return true
    }

    private fun real(f: File): String {
        var cur = f.absoluteFile
        val tail = ArrayList<String>()
        // Walk up to the nearest part that exists, resolve that (links included), then add back the rest.
        while (!cur.exists() && cur.parentFile != null) { tail.add(0, cur.name); cur = cur.parentFile!! }
        val base = cur.canonicalPath.trimEnd('/')
        for (t in tail) if (t == ".." || t == ".") throw SecurityException("bad path")
        return (listOf(base) + tail).joinToString("/").ifEmpty { "/" }
    }
}
