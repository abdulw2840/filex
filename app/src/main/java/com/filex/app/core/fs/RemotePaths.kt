package com.filex.app.core.fs

/**
 * Servers (FTP, FTPS, SFTP) appear inside one virtual folder, so the browser, copy, move and the viewers can treat
 * them like any other folder:
 *
 *   /~servers                 every saved server, one folder each
 *   /~servers/<id>            that server's top folder ("/" on the server)
 *   /~servers/<id>/home/me    "/home/me" on the server
 *
 * <id> is the saved server's short id (names can change, ids don't). No real folder on Android is called "~servers"
 * at the top of the file system, so these paths can't be mistaken for local ones.
 */
object RemotePaths {
    const val ROOT = "/~servers"

    fun isInside(path: String): Boolean = path == ROOT || path.startsWith("$ROOT/")

    /** The list of saved servers. */
    fun isServerList(path: String): Boolean = path.trimEnd('/') == ROOT

    /** A server's own top folder ("/~servers/<id>"). */
    fun isServerRoot(path: String): Boolean = split(path)?.second == "/" && path.trimEnd('/').count { it == '/' } == 2

    /** (server id, path on the server). The path on the server always starts with "/" and has no trailing "/". */
    fun split(path: String): Pair<String, String>? {
        if (!path.startsWith("$ROOT/")) return null
        val rest = path.substring(ROOT.length + 1)
        val id = rest.substringBefore('/')
        if (id.isEmpty()) return null
        val inner = rest.substring(id.length).trimEnd('/')
        return id to inner.ifEmpty { "/" }
    }

    /** The browser path for [remote] on server [id]. */
    fun of(id: String, remote: String): String {
        val r = remote.trim().let { if (it.startsWith("/")) it else "/$it" }.trimEnd('/')
        return "$ROOT/$id" + r
    }

    fun serverRoot(path: String): String? = split(path)?.first?.let { "$ROOT/$it" }

    /** Names and addresses of the saved servers, kept current by the server list (read by the path bar and titles). */
    @Volatile var names: Map<String, String> = emptyMap()
    @Volatile var urls: Map<String, String> = emptyMap()

    fun label(id: String): String = names[id] ?: "Server"

    /** "sftp://me@host:22/home/me" for a path on a server (what "Copy path" gives), or null. */
    fun url(path: String): String? {
        val (id, remote) = split(path) ?: return null
        val base = urls[id] ?: return null
        return base + remote.split('/').joinToString("/") { seg ->
            java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
    }

    /** What the browser shows as a folder's title. */
    fun title(path: String): String? = when {
        isServerList(path) -> "Servers"
        isServerRoot(path) -> split(path)?.first?.let(::label)
        else -> null
    }
}
