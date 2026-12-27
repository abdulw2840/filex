package com.filex.app.core.net

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.RemotePaths
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Saved FTP, FTPS and SFTP servers as folders under [RemotePaths.ROOT], so browsing, copy, move, rename, delete,
 * the editor and the viewers work on them like on any folder.
 *
 * Connections open on first use (asking for a password or to trust the server when needed) and close after
 * [IDLE_MS] without use. A server that can't be reached is remembered for a few seconds, so a copy of many
 * files fails fast instead of waiting for every file.
 *
 * Plain JVM: saved logins and questions to the user come in through [Directory] and [Asker].
 */
class RemoteFileSystem(
    private val directory: Directory,
    private val asker: Asker,
) : FileSystem {

    interface Directory {
        fun all(): List<RemoteServer>
        fun get(id: String): RemoteServer?
        /** The user trusted this identity (host key or certificate fingerprint) for server [id]. */
        fun trust(id: String, fingerprint: String)
        /** A server that keeps its password got a new one typed in (the old one was refused). */
        fun savePassword(id: String, password: String)
        /**
         * The same, unless [still] says no: asked at the very moment of saving, so a login that was under way can't put
         * its old answers into settings that were changed meanwhile.
         */
        fun trust(id: String, fingerprint: String, still: () -> Boolean) { if (still()) trust(id, fingerprint) }
        fun savePassword(id: String, password: String, still: () -> Boolean) { if (still()) savePassword(id, password) }
        /** The server's private key file (filex's own copy), or null. */
        fun key(server: RemoteServer): ByteArray?
    }

    interface Asker {
        /** Blocks until the user decides; true = trust it from now on. False when nobody can be asked. */
        fun trust(ask: TrustAsk): Boolean
        /** Blocks until the user answers; null = cancelled. [wrong]: the last one was refused. */
        fun password(server: RemoteServer, wrong: Boolean): String?
        /** Another question from the server (a one-time code); null = cancelled. */
        fun question(server: RemoteServer, prompt: String, echo: Boolean): String?
    }

    private class Live(val session: RemoteSession) {
        private var used = System.currentTimeMillis()
        private var retired = false

        /** Marks it used just now; false when it's already being closed for having been idle. */
        @Synchronized fun take(): Boolean { if (!retired) used = System.currentTimeMillis(); return !retired }

        /** True, once and for good, when nobody has used it for [idleMs]: whoever comes next gets a new connection. */
        @Synchronized fun retire(idleMs: Long): Boolean {
            if (session.isOpen && (session.busy || System.currentTimeMillis() - used <= idleMs)) return false
            retired = true
            return true
        }
    }

    private class Failure(val error: FsException, val until: Long)

    private val live = ConcurrentHashMap<String, Live>()
    private val locks = ConcurrentHashMap<String, Any>()
    /** Passwords typed for servers that don't keep theirs: until filex closes. */
    private val typed = ConcurrentHashMap<String, String>()
    private val failures = ConcurrentHashMap<String, Failure>()
    private val spaceCache = ConcurrentHashMap<String, Pair<Long, Pair<Long, Long>?>>()

    /** Goes up whenever a server's connection must go: a login still under way for the old settings is dropped. */
    private val epochs = ConcurrentHashMap<String, Int>()
    private fun epoch(id: String) = epochs[id] ?: 0

    /**
     * Servers the user disconnected: nothing logs in to them again by itself (a list being refreshed, the next file of
     * a running copy), only [open] does.
     */
    private val left: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile private var reaper: ScheduledExecutorService? = null

    // ---------------------------------------------------------------- connections

    /** Connected right now. */
    fun connected(): Set<String> = live.filterValues { it.session.isOpen }.keys

    /**
     * Connects (forgetting an earlier failure or cancelled password) and returns the browser path to open:
     * the server's start folder, or the folder it puts you in.
     */
    fun open(id: String): String {
        left.remove(id)
        failures.remove(id)
        val server = directory.get(id) ?: throw FsException("This server isn't saved any more")
        val s = session(id)
        val start = server.startPath.trim().let { p -> if (p.isEmpty()) s.home() else if (p.startsWith("/")) p.trimEnd('/').ifEmpty { "/" } else "/" + p.trimEnd('/') }
        return RemotePaths.of(id, start)
    }

    /** The user's "Disconnect": closed, and it stays closed until the server is opened again. */
    fun leave(id: String) {
        left += id
        disconnect(id)
    }

    /**
     * Has the connection to [id] dropped (the server stopped, the Wi-Fi changed)? May wait for the server's answer.
     * [closedToo]: also true when there simply is no connection now (closed after a while without use).
     */
    fun lost(id: String, closedToo: Boolean): Boolean {
        val l = live[id] ?: return closedToo
        if (l.session.isOpen && l.session.alive()) return false
        // In use or replaced meanwhile: whoever uses it finds out.
        if (!live.remove(id, l)) return false
        runCatching { l.session.close() }
        return true
    }

    /** Closes the connection to [id] (its settings changed, it was removed, or the user asked). */
    fun disconnect(id: String) {
        epochs.merge(id, 1) { a, b -> a + b }
        live.remove(id)?.let { runCatching { it.session.close() } }
        failures.remove(id)
        spaceCache.keys.removeIf { RemotePaths.split(it)?.first == id }
        typed.remove(id)
    }

    /** The user gave up on a login that's still under way: it's dropped when it comes through. Instant; an open connection stays. */
    fun cancelLogin(id: String) { epochs.merge(id, 1) { a, b -> a + b } }

    fun disconnectAll() { for (id in live.keys.toList()) disconnect(id) }

    /**
     * Tries a server's settings without saving or keeping anything: the "Test" button.
     * Returns the folder it logs into. Throws [UntrustedServerException] (show the fingerprint and let the user
     * confirm it), [RemoteAuthException], or [FsException] with what went wrong.
     */
    fun test(server: RemoteServer, password: String, key: ByteArray?): String {
        val s = try {
            open(server, password, key)
        } catch (e: UntrustedServerException) {
            throw e
        } catch (e: RemoteAuthException) {
            throw e
        } catch (e: Exception) {
            throw shown(server, e)
        }
        return try { s.home() } finally { runCatching { s.close() } }
    }

    private fun session(id: String): RemoteSession {
        current(id)?.let { return it }
        val lock = locks.getOrPut(id) { Any() }
        synchronized(lock) {
            current(id)?.let { return it }
            if (id in left) throw FsException("Disconnected from ${RemotePaths.label(id)}")
            failures[id]?.let { f -> if (System.currentTimeMillis() < f.until) throw f.error else failures.remove(id) }
            val started = epoch(id)
            val server = directory.get(id) ?: throw FsException("This server isn't saved any more")
            val s = try {
                connect(server) { epoch(id) == started }
            } catch (e: Exception) {
                // Cancelled, or its settings changed: nothing to remember about the settings it has now.
                if (epoch(id) != started) throw FsException("Not connected", e)
                val shown = shown(server, e)
                // Long enough that the files of one copy don't each try again; short enough to retry by hand.
                val wait = if (e is Cancelled || e is RemoteAuthException) 20_000L else 6_000L
                failures[id] = Failure(shown, System.currentTimeMillis() + wait)
                throw shown
            }
            val l = Live(s)
            live[id] = l
            // Checked after it's in the list, so a disconnect either finds it there or is seen here.
            if (epoch(id) != started) {
                live.remove(id, l)
                runCatching { s.close() }
                throw FsException("Not connected")
            }
            startReaper()
            return s
        }
    }

    private fun current(id: String): RemoteSession? {
        val l = live[id] ?: return null
        if (l.session.isOpen && l.take()) return l.session
        live.remove(id, l)
        runCatching { l.session.close() }
        return null
    }

    private class Cancelled(message: String) : Exception(message)

    /** [wanted]: false once this login was cancelled or the server's settings changed; nothing is asked or saved then. */
    private fun connect(first: RemoteServer, wanted: () -> Boolean): RemoteSession {
        var server = first
        val anonymous = server.protocol.isFtp && server.anonymous
        var pass: String? = when {
            anonymous -> ""
            !server.savePassword -> typed[server.id]
            server.password.isEmpty() && server.keyFile == null -> null
            else -> server.password
        }
        var wrong = false
        var trustRounds = 0
        var authRounds = 0
        while (true) {
            if (!wanted()) throw Cancelled("Not connected")
            val p = pass ?: asker.password(server, wrong) ?: throw Cancelled("Not connected: no password entered")
            if (!wanted()) throw Cancelled("Not connected")
            try {
                val s = open(server, p, directory.key(server))
                if (!anonymous) {
                    if (!server.savePassword) {
                        typed[server.id] = p
                        // Disconnecting forgets it, after saying so: either that finds it, or it's seen here.
                        if (!wanted()) typed.remove(server.id, p)
                    } else if (p.isNotEmpty() && p != server.password) runCatching { directory.savePassword(server.id, p, wanted) }
                }
                return s
            } catch (e: UntrustedServerException) {
                if (++trustRounds > 2) throw e
                if (!wanted()) throw Cancelled("Not connected")
                if (!asker.trust(e.ask)) {
                    throw Cancelled(if (e.ask.changed) "Not connected: the server's identity changed and you didn't accept it" else "Not connected: the server wasn't trusted")
                }
                if (!wanted()) throw Cancelled("Not connected")
                directory.trust(server.id, e.ask.fingerprint, wanted)
                server = server.copy(trusted = e.ask.fingerprint)
                pass = p
            } catch (e: RemoteAuthException) {
                if (anonymous) throw RemoteAuthException("The server doesn't accept anonymous logins")
                if (e is RemoteKeyException || e is RemoteLoginCancelled || ++authRounds > 3) throw e
                typed.remove(server.id)
                pass = null
                wrong = true
            }
        }
    }

    private fun open(server: RemoteServer, password: String, key: ByteArray?): RemoteSession = when (server.protocol) {
        RemoteProtocol.SFTP -> SftpConnection(server, password, key) { prompt, echo -> asker.question(server, prompt, echo) }
        else -> FtpConnection(server, password)
    }

    /** A message a person understands, as the file layer's error type. */
    private fun shown(server: RemoteServer, e: Exception): FsException {
        if (e is FsException) return e
        val where = "${server.host}:${server.port}"
        var root: Throwable = e
        while (root.cause != null && root.cause !== root && root !is UnknownHostException && root !is ConnectException &&
            root !is SocketTimeoutException && root !is NoRouteToHostException && root !is javax.net.ssl.SSLException) root = root.cause!!
        val msg = when {
            e is Cancelled || e is RemoteAuthException -> e.message ?: "Not connected"
            e is UntrustedServerException -> e.message ?: "The server's identity wasn't confirmed"
            root is UnknownHostException -> "Couldn't find \"${server.host}\": check the address"
            root is ConnectException -> "$where refused the connection: is the server running, on that port?"
            root is SocketTimeoutException -> "${server.host} didn't answer: check the address and that you're on the same network"
            root is NoRouteToHostException -> "Can't reach ${server.host} from this network"
            root is javax.net.ssl.SSLException -> "The secure connection failed: ${root.message ?: "the server's encryption isn't compatible"}"
            else -> "Couldn't connect to ${server.title}: ${e.message ?: e.javaClass.simpleName}"
        }
        return FsException(msg, e)
    }

    private fun startReaper() {
        if (reaper != null) return
        synchronized(this) {
            if (reaper != null) return
            reaper = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "filex-servers").apply { isDaemon = true } }.also { ex ->
                ex.scheduleWithFixedDelay({
                    for ((id, l) in live.entries.toList()) {
                        if (l.retire(IDLE_MS) && live.remove(id, l)) runCatching { l.session.close() }
                    }
                }, 60, 60, TimeUnit.SECONDS)
            }
        }
    }

    /**
     * Runs [block] with the session for [path]. The server's "no" becomes an [FsException]; a dropped connection is
     * reconnected once when [repeatable] (reading, listing, opening a file to write from the start).
     */
    private inline fun <R> on(path: String, repeatable: Boolean, block: (RemoteSession, String) -> R): R {
        val (id, remote) = RemotePaths.split(path) ?: throw FsException("Not a server folder: $path")
        var again = repeatable
        while (true) {
            val s = session(id)
            try {
                return block(s, remote)
            } catch (e: ServerRefusal) {
                throw FsException(e.message ?: "The server refused", e)
            } catch (e: UntrustedDataException) {
                live[id]?.takeIf { it.session === s }?.let { if (live.remove(id, it)) runCatching { s.close() } }
                throw FsException(e.message ?: "The server's identity wasn't confirmed", e)
            } catch (e: IOException) {
                // The connection itself failed: it's not used again.
                live[id]?.takeIf { it.session === s }?.let { if (live.remove(id, it)) runCatching { s.close() } }
                if (again) { again = false; continue }
                throw FsException("Lost the connection to ${RemotePaths.label(id)}: ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                live[id]?.take()
            }
        }
    }

    // ---------------------------------------------------------------- the file layer

    private fun serverItem(s: RemoteServer) =
        FileItem(path = RemotePaths.ROOT + "/" + s.id, name = s.title, isDirectory = true, size = 0, lastModified = 0)

    private fun RemoteEntry.item(id: String) = FileItem(
        path = RemotePaths.of(id, path),
        name = name,
        isDirectory = isDirectory,
        size = size,
        lastModified = modified,
        isSymlink = isLink,
    )

    private fun idOf(path: String) = RemotePaths.split(path)?.first ?: throw FsException("Not a server folder: $path")

    override fun list(dir: String): List<FileItem> {
        if (RemotePaths.isServerList(dir)) return directory.all().map(::serverItem)
        val id = idOf(dir)
        return on(dir, true) { s, remote -> s.list(remote) }.map { it.item(id) }
    }

    override fun stat(path: String): FileItem? {
        if (RemotePaths.isServerList(path)) return FileItem(RemotePaths.ROOT, "Servers", true, 0, 0)
        val (id, remote) = RemotePaths.split(path) ?: return null
        val server = directory.get(id) ?: return null
        // A server's top folder is there without connecting (listing it connects).
        if (remote == "/") return serverItem(server)
        return on(path, true) { s, r -> s.stat(r) }?.item(id)
    }

    override fun mkdirs(path: String) {
        guardServerList(path, "Add servers in Tools → FTP & SFTP")
        // A server's top folder is there already; a name in the list that isn't a saved server can't be made.
        RemotePaths.split(path)?.let { (id, remote) ->
            if (remote == "/") { if (directory.get(id) == null) throw FsException("Add servers in Tools → FTP & SFTP"); return }
        }
        on(path, false) { s, remote ->
            val missing = ArrayList<String>()
            var p = remote
            while (p != "/") {
                val st = s.stat(p)
                if (st != null) {
                    if (!st.isDirectory) throw FsException("\"${p.substringAfterLast('/')}\" is a file, not a folder")
                    break
                }
                missing += p
                p = p.substringBeforeLast('/').ifEmpty { "/" }
            }
            for (m in missing.asReversed()) {
                try {
                    s.mkdir(m)
                } catch (e: ServerRefusal) {
                    // Made meanwhile by someone else: fine.
                    if (s.stat(m)?.isDirectory != true) throw e
                }
            }
        }
    }

    override fun createFile(path: String) {
        guardServerList(path, "Open a server first")
        if (RemotePaths.isServerRoot(path)) throw FsException("Give the file a name")
        on(path, false) { s, r ->
            if (s.stat(r) != null) throw FsException("\"${r.substringAfterLast('/')}\" already exists")
            s.create(r)
        }
    }

    override fun deleteSingle(path: String) {
        guardServerList(path, "To remove a saved server, open Tools → FTP & SFTP")
        if (RemotePaths.isServerRoot(path)) throw FsException("To remove a saved server, open Tools → FTP & SFTP")
        on(path, false) { s, r ->
            val st = s.stat(r) ?: return@on
            // A link is removed as a link, never as the folder it points to.
            when {
                st.isDirectory && !st.isLink -> s.rmdir(r)
                !st.isDirectory -> s.deleteFile(r)
                // Maybe a link, maybe a folder the server didn't explain. Removing it as a folder only works when it's empty.
                else -> try { s.deleteFile(r) } catch (e: ServerRefusal) { runCatching { s.rmdir(r) }.onFailure { throw e } }
            }
        }
    }

    override fun rename(from: String, to: String): Boolean {
        val a = RemotePaths.split(from) ?: return false
        val b = RemotePaths.split(to) ?: return false
        // Another server: copied and deleted instead.
        if (a.first != b.first || a.second == "/" || b.second == "/") return false
        return on(from, false) { s, r -> s.rename(r, b.second) }
    }

    override fun replace(from: String, to: String): Boolean {
        val a = RemotePaths.split(from) ?: return false
        val b = RemotePaths.split(to) ?: return false
        // Another server: nothing can be swapped there, so the old file isn't touched.
        if (a.first != b.first || a.second == "/" || b.second == "/") return false
        // The new file keeps the old one's permissions (a script stays runnable), where the server can say and set them.
        // Set before the swap, on filex's own new file: the old name never has the wrong ones, not even for a moment.
        val swapped = try {
            on(from, false) { s, r ->
                val target = s.stat(b.second)
                if (target != null && target.isDirectory && !target.isLink) return false
                val m = target?.takeIf { !it.isLink }?.mode
                if (m != null) s.stat(r)?.let { new -> if (!new.isLink && new.mode != m) s.chmod(r, m) }
                (s as? SftpConnection)?.posixReplace(r, b.second) ?: false
            }
        } catch (e: FsException) {
            // The server said no to this way: there's the careful one below, which says what goes wrong.
            if (e.cause is ServerRefusal) false
            // The connection dropped: it may have been done all the same. Looked up, never guessed; if the server can't
            // be reached at all, nothing else is tried on it.
            else if (stat(from) == null && stat(to) != null) true
            else throw e
        }
        if (swapped) return true
        return super.replace(from, to)
    }

    override fun openRead(path: String): InputStream = on(path, true) { s, r -> s.read(r, 0) }

    override fun readRange(path: String, offset: Long, length: Int): ByteArray? = runCatching {
        on(path, true) { s, r -> s.read(r, offset) }.use { input ->
            val buf = ByteArray(length)
            var got = 0
            while (got < length) {
                val n = input.read(buf, got, length - got)
                if (n < 0) break
                got += n
            }
            if (got == length) buf else buf.copyOf(got)
        }
    }.getOrNull()

    override fun openWrite(path: String): OutputStream {
        guardServerList(path, "Open a server first, then paste")
        if (RemotePaths.isServerRoot(path)) throw FsException("Open the server first, then paste")
        return on(path, true) { s, r -> s.write(r) }
    }

    override fun setLastModified(path: String, time: Long) {
        if (time <= 0) return
        // Not every server can set a file's time; the copy itself is complete either way.
        runCatching { on(path, false) { s, r -> s.setModified(r, time) } }
    }

    override fun childCount(path: String): Int = -1

    override fun freeSpace(path: String): Long = space(path)?.first ?: 0L
    override fun totalSpace(path: String): Long = space(path)?.second ?: 0L

    private fun space(path: String): Pair<Long, Long>? {
        val (id, _) = RemotePaths.split(path) ?: return null
        if (live[id] == null) return null
        val now = System.currentTimeMillis()
        // A server can have several drives: remembered per top folder, not for the whole server.
        val place = path.split('/').take(6).joinToString("/")
        spaceCache[place]?.let { (at, v) -> if (now - at < 20_000) return v }
        val v = runCatching { on(path, false) { s, r -> s.space(r) } }.getOrNull()
        if (spaceCache.size > 200) spaceCache.clear()
        spaceCache[place] = now to v
        return v
    }

    /** Unix permissions of a file on a server, when the server says (from its listing when a plain look doesn't). */
    fun mode(path: String): Int? = runCatching {
        on(path, true) { s, r ->
            s.stat(r)?.mode ?: s.list(r.substringBeforeLast('/').ifEmpty { "/" }).firstOrNull { it.path == r }?.mode
        }
    }.getOrNull()

    /** Changes a file's Unix permissions on the server; false when the server can't. */
    fun chmod(path: String, mode: Int): Boolean = runCatching { on(path, false) { s, r -> s.chmod(r, mode) } }.getOrDefault(false)

    /** The list of servers isn't a folder anything can be made in. */
    private fun guardServerList(path: String, message: String) {
        if (RemotePaths.isServerList(path)) throw FsException(message)
    }

    companion object {
        const val IDLE_MS = 5 * 60_000L
    }
}

/** The private key couldn't be read or unlocked: asking for the password again wouldn't help. */
class RemoteKeyException(message: String) : RemoteAuthException(message)

/** The user didn't answer the server's question (a one-time code): not a wrong password. */
class RemoteLoginCancelled(message: String) : RemoteAuthException(message)
