package com.filex.app.core.net

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.time.Duration
import java.util.Calendar
import java.util.TimeZone
import javax.net.ssl.SSLContext

/** The connection for a file didn't belong to the server the user trusted. */
class UntrustedDataException(message: String) : IOException(message)

/**
 * An FTP or FTPS server. A small pool of logged-in connections: FTP does one thing at a time per connection, so a
 * folder listing while a copy runs needs a second one. Paths are always absolute; the working folder is never relied on.
 */
class FtpConnection(
    private val server: RemoteServer,
    /** The password to log in with ("" for none); ignored for anonymous logins. */
    private val password: String,
) : RemoteSession {

    private val pool = ClientPool(
        max = 3,
        open = ::login,
        healthy = { c, idleMs -> usable(c) && (idleMs < 20_000 || runCatching { c.sendNoOp() }.getOrDefault(false)) },
        dispose = { c, politely ->
            // A goodbye has to be answered: only where nothing is wrong, and not for long.
            if (politely) runCatching { c.soTimeout = 2_000; if (c.isConnected) c.logout() } else (c as? Cuttable)?.cut()
            runCatching { c.disconnect() }
        },
        intact = ::usable,
    )

    /** 421 is the server saying goodbye, also when it came as the answer to something that doesn't matter. */
    private fun usable(c: FTPClient) = c.isConnected && c.replyCode != FTPReply.SERVICE_NOT_AVAILABLE

    /** The first connection is made right away: a wrong password or an untrusted server is reported now. */
    private val home: String

    init {
        val c = login()
        home = try {
            c.printWorkingDirectory()?.takeIf { it.startsWith("/") }?.trimEnd('/')?.ifEmpty { "/" } ?: "/"
        } catch (e: Throwable) {
            runCatching { c.disconnect() }
            throw e
        }
        pool.adopt(c)
    }

    override val isOpen: Boolean get() = !pool.isClosed
    override val busy: Boolean get() = pool.busy
    override fun alive(): Boolean = pool.probe { c -> c.isConnected && c.noop() > 0 } // any answer will do: it's there

    override fun home(): String = home

    // ---------------------------------------------------------------- connecting

    private fun login(): FTPClient {
        val trust = if (server.protocol.isTls) TlsTrust(server) else null
        val ctx = trust?.let { t -> SSLContext.getInstance("TLS").apply { init(null, arrayOf(t), null) } }
        val c: FTPClient = when (server.protocol) {
            RemoteProtocol.FTPS -> TlsClient(false, ctx!!, trust)
            RemoteProtocol.FTPS_IMPLICIT -> TlsClient(true, ctx!!, trust)
            else -> PlainClient()
        }
        // TLS 1.0 and 1.1 are broken; Android 8 and 9 would still offer them.
        if (c is FTPSClient) runCatching {
            val good = ctx!!.supportedSSLParameters.protocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
            if (good.isNotEmpty()) c.setEnabledProtocols(good.toTypedArray())
        }
        c.connectTimeout = 15_000
        c.defaultTimeout = 30_000
        c.setDataTimeout(Duration.ofSeconds(60))
        c.controlEncoding = server.encoding.ifBlank { "UTF-8" }
        // "UTF-8" (the default) also follows a server that says it speaks UTF-8; another choice is used as is.
        c.setAutodetectUTF8(server.encoding.isBlank() || server.encoding.equals("UTF-8", ignoreCase = true))
        c.setListHiddenFiles(true)
        c.bufferSize = 256 * 1024
        try {
            try {
                c.connect(server.host, server.port)
            } catch (e: IOException) {
                trust?.ask?.let { throw UntrustedServerException(it) }
                throw e
            }
            if (!FTPReply.isPositiveCompletion(c.replyCode)) throw ServerRefusal("The server refused the connection: ${reply(c)}")
            val user = if (server.anonymous) "anonymous" else server.user
            val pass = if (server.anonymous) "anonymous@" else password
            if ((user + pass).any { it == '\r' || it == '\n' || it == '\u0000' }) throw RemoteAuthException("The user name or password has a line break in it")
            if (!c.login(user, pass)) {
                val code = c.replyCode
                throw if (code == 530 || code == 331 || code == 332 || code == 430) RemoteAuthException("Wrong user name or password")
                else ServerRefusal("Couldn't log in: ${reply(c)}")
            }
            if (c is FTPSClient) {
                // Encrypt file transfers too, not only the login.
                c.execPBSZ(0)
                c.execPROT("P")
                // Data connections resume the login's TLS session; most FTPS servers refuse them otherwise.
                c.setSocketFactory(ResumingTlsSocketFactory(ctx!!.socketFactory, server.host, server.port))
                c.setServerSocketFactory(ResumingTlsServerSocketFactory(ctx.socketFactory, server.host, server.port))
            }
            if (!c.setFileType(FTP.BINARY_FILE_TYPE)) throw ServerRefusal("The server refused binary transfers: ${reply(c)}")
            if (server.passive) c.enterLocalPassiveMode() else c.enterLocalActiveMode()
            // Some servers only switch to UTF-8 names when asked; harmless for the rest.
            if (c.controlEncoding.equals("UTF-8", ignoreCase = true)) runCatching { if (c.hasFeature("UTF8")) c.sendCommand("OPTS UTF8 ON") }
            return c
        } catch (t: Throwable) {
            runCatching { c.disconnect() }
            // A TLS problem caused by our own check (not trusted yet, or changed): ask the user instead.
            if (t !is UntrustedServerException) trust?.ask?.let { throw UntrustedServerException(it) }
            throw t
        }
    }

    // ---------------------------------------------------------------- listing

    override fun list(dir: String): List<RemoteEntry> = pool.use { c ->
        safe(dir)
        val raw: Array<FTPFile> = if (supports(c, "MLST")) {
            val got = c.mlistDir(dir) ?: emptyArray()
            if (got.isEmpty() && !FTPReply.isPositiveCompletion(c.replyCode) && !isEmptyReply(c)) throw refusal(c, "Couldn't open the folder")
            got
        } else {
            listPlain(c, dir)
        }
        // Entries whose kind the short listing doesn't say (often links) are looked up in the long one, once.
        val plain by lazy { runCatching { listPlain(c, dir) }.getOrNull().orEmpty().associateBy(::nameOf) }
        raw.mapNotNull { f -> entry(c, dir, f) { plain[it] } }
    }

    private fun nameOf(f: FTPFile): String = f.name?.trimEnd('/')?.substringAfterLast('/').orEmpty()

    /** LIST, with hidden files where the server takes "-a"; again without it where it doesn't. */
    private fun listPlain(c: FTPClient, dir: String): Array<FTPFile> {
        val first = listOnce(c, dir)
        if (FTPReply.isPositiveCompletion(c.replyCode)) return first
        if (isEmptyReply(c)) return emptyArray()
        c.setListHiddenFiles(false)
        try {
            val again = listOnce(c, dir)
            if (FTPReply.isPositiveCompletion(c.replyCode)) return again
            if (isEmptyReply(c)) return emptyArray()
            throw refusal(c, "Couldn't open the folder")
        } finally {
            c.setListHiddenFiles(true)
        }
    }

    private fun listOnce(c: FTPClient, dir: String): Array<FTPFile> = try {
        c.listFiles(dir) ?: emptyArray()
    } catch (e: IOException) {
        // The server won't say what it is (SYST): read its listings the Unix way, by far the most common.
        if (e.message?.contains("system type", ignoreCase = true) != true) throw e
        c.configure(org.apache.commons.net.ftp.FTPClientConfig(org.apache.commons.net.ftp.FTPClientConfig.SYST_UNIX))
        c.listFiles(dir) ?: emptyArray()
    }

    /** Some servers answer an empty folder with "550 No files found" instead of an empty list. */
    private fun isEmptyReply(c: FTPClient) = reply(c).contains("no files", ignoreCase = true)

    private fun entry(c: FTPClient, dir: String, f: FTPFile, lookUp: (String) -> FTPFile?): RemoteEntry? {
        // The facts come first; the name after the space may say anything.
        val raw = f.rawListing?.lowercase().orEmpty().substringBefore(' ')
        // MLSD also lists the folder itself and its parent.
        if ("type=cdir" in raw || "type=pdir" in raw) return null
        val name = nameOf(f)
        if (name.isEmpty() || name == "." || name == "..") return null
        // A name with a line break would split into two FTP commands: such entries are left out.
        if (name.any { it == '\r' || it == '\n' || it == '\u0000' }) return null
        val path = join(dir, name)
        val known = if (f.type == FTPFile.UNKNOWN_TYPE) lookUp(name) ?: f else f
        var isDir = known.isDirectory
        val link = known.isSymbolicLink || known.type == FTPFile.UNKNOWN_TYPE
        // A link (or something the listing doesn't explain): it's a folder if the server lets us go into it.
        if (link && !isDir) isDir = runCatching { c.changeWorkingDirectory(path) }.getOrDefault(false)
        return RemoteEntry(
            name = name,
            path = path,
            isDirectory = isDir,
            size = if (isDir) 0 else f.size.coerceAtLeast(0),
            modified = f.timestamp?.timeInMillis ?: 0L,
            // Something no listing explains counts as a link: deleting it never walks into whatever it points to.
            isLink = link,
            mode = modeOf(f),
        )
    }

    private fun modeOf(f: FTPFile): Int? {
        var mode = 0
        var any = false
        val who = intArrayOf(FTPFile.USER_ACCESS, FTPFile.GROUP_ACCESS, FTPFile.WORLD_ACCESS)
        val what = intArrayOf(FTPFile.READ_PERMISSION, FTPFile.WRITE_PERMISSION, FTPFile.EXECUTE_PERMISSION)
        for (i in who.indices) for (j in what.indices) {
            if (f.hasPermission(who[i], what[j])) { mode = mode or (1 shl (8 - i * 3 - j)); any = true }
        }
        return if (any) mode else null
    }

    override fun stat(path: String): RemoteEntry? = pool.use { c ->
        safe(path)
        statWith(c, path)
    }

    private fun statWith(c: FTPClient, path: String): RemoteEntry? {
        if (path == "/") return RemoteEntry("/", "/", true, 0, 0)
        val name = path.substringAfterLast('/')
        if (supports(c, "MLST")) {
            val f = c.mlistFile(path)
            if (f != null) {
                val known = if (f.type == FTPFile.UNKNOWN_TYPE) inParent(c, path) ?: f else f
                val link = known.isSymbolicLink || known.type == FTPFile.UNKNOWN_TYPE
                var isDir = known.isDirectory
                if (link && !isDir) isDir = runCatching { c.changeWorkingDirectory(path) }.getOrDefault(false)
                return RemoteEntry(name, path, isDir, if (isDir) 0 else f.size.coerceAtLeast(0), f.timestamp?.timeInMillis ?: 0L, link, modeOf(f))
            }
            // 550: nothing there. Anything else: the server's MLST is unreliable; ask the other ways.
            if (c.replyCode == 550 && !supports(c, "SIZE")) return null
        }
        // A folder can be entered (asked first: a few servers give folders a size too); a file has a size.
        if (c.changeWorkingDirectory(path)) {
            // A link to a folder can be entered just the same. Only its line in the listing tells them apart, and it
            // matters: deleting a link must never empty the folder behind it. Not sure = a link.
            val l = inParent(c, path)
            val link = l == null || l.isSymbolicLink || l.type == FTPFile.UNKNOWN_TYPE
            return RemoteEntry(name, path, true, 0, modified(c, path), isLink = link, mode = l?.let(::modeOf))
        }
        if (supports(c, "SIZE") || !supports(c, "MLST")) {
            val size = c.getSize(path)?.trim()?.toLongOrNull()
            if (size != null) return RemoteEntry(name, path, false, size, modified(c, path), mode = null)
        }
        if (supports(c, "SIZE")) return null
        // An old server without SIZE: look for it in its folder's listing.
        val found = inParent(c, path) ?: return null
        return entry(c, path.substringBeforeLast('/').ifEmpty { "/" }, found) { null }
    }

    /** [path]'s own line in the long listing of the folder it's in. */
    private fun inParent(c: FTPClient, path: String): FTPFile? {
        val name = path.substringAfterLast('/')
        return runCatching { listPlain(c, path.substringBeforeLast('/').ifEmpty { "/" }) }.getOrNull()?.firstOrNull { nameOf(it) == name }
    }

    private fun modified(c: FTPClient, path: String): Long = runCatching {
        if (!supports(c, "MDTM")) return@runCatching 0L
        parseTime(c.getModificationTime(path))
    }.getOrDefault(0L)

    // ---------------------------------------------------------------- changing things

    override fun mkdir(path: String) = pool.use { c ->
        safe(path)
        if (!c.makeDirectory(path)) throw refusal(c, "Couldn't create the folder")
    }

    override fun deleteFile(path: String) = pool.use { c ->
        safe(path)
        if (!c.deleteFile(path)) throw refusal(c, "Couldn't delete")
    }

    override fun rmdir(path: String) = pool.use { c ->
        safe(path)
        if (!c.removeDirectory(path)) throw refusal(c, "Couldn't delete the folder")
    }

    override fun rename(from: String, to: String): Boolean = pool.use { c ->
        safe(from); safe(to)
        c.rename(from, to)
    }

    override fun setModified(path: String, time: Long) {
        safe(path)
        pool.use { c ->
            if (!supports(c, "MFMT")) return
            c.setModificationTime(path, formatTime(time))
        }
    }

    override fun chmod(path: String, mode: Int): Boolean = pool.use { c ->
        safe(path)
        c.sendSiteCommand("CHMOD " + Integer.toOctalString(mode and 0xFFF) + " " + path)
    }

    override fun space(path: String): Pair<Long, Long>? = pool.use { c ->
        safe(path)
        // AVBL (free bytes) is only offered by some servers; total size is never known over FTP.
        if (!supports(c, "AVBL")) return null
        val code = c.sendCommand("AVBL", path)
        if (!FTPReply.isPositiveCompletion(code)) return null
        val free = c.replyString.trim().substringAfter(' ').trim().toLongOrNull() ?: return null
        free to 0L
    }

    // ---------------------------------------------------------------- transfers

    override fun read(path: String, offset: Long): InputStream {
        safe(path)
        val c = pool.borrow()
        try {
            if (offset > 0) c.restartOffset = offset
            val input = try {
                c.retrieveFileStream(path)
            } finally {
                c.restartOffset = 0
            }
            if (input == null) {
                val e = refusal(c, "Couldn't open the file")
                pool.giveBack(c, true)
                throw e
            }
            return object : FilterInputStream(input) {
                private var ended = false
                private var closed = false
                override fun read(): Int = super.read().also { if (it < 0) ended = true }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) ended = true }
                override fun close() {
                    if (closed) return
                    closed = true
                    var reusable = false
                    var failed: String? = null
                    try {
                        if (!ended) (c as? Cuttable)?.cut()
                        runCatching { input.close() }
                        // Read to the end: the server's last word says whether that really was all of it.
                        // Stopped early: the connection is closed rather than resynchronised.
                        if (ended) {
                            val ok = c.completePendingCommand()
                            reusable = true
                            if (!ok) failed = reply(c)
                        }
                    } catch (e: IOException) {
                        // The connection broke while the server was confirming: the file may be cut short.
                        if (ended) failed = e.message ?: "the connection was lost"
                    } finally {
                        pool.giveBack(c, reusable)
                    }
                    if (failed != null) throw IOException("The download didn't finish: $failed")
                }
            }
        } catch (t: Throwable) {
            if (t !is ServerRefusal) pool.giveBack(c, false)
            throw t
        }
    }

    override fun write(path: String): OutputStream {
        safe(path)
        val c = pool.borrow()
        try {
            val out = c.storeFileStream(path)
            if (out == null) {
                val e = refusal(c, "Couldn't upload")
                pool.giveBack(c, true)
                throw e
            }
            return object : OutputStream(), com.filex.app.core.fs.Abortable {
                private var broken = false
                private var closed = false
                /** To an FTP server the end of the data is the end of the file: only a cut connection says that it isn't. */
                override fun abort() { broken = true; if (!closed) (c as? Cuttable)?.cut() }
                override fun write(b: Int) = guard { out.write(b) }
                override fun write(b: ByteArray, off: Int, len: Int) = guard { out.write(b, off, len) }
                override fun flush() = guard { out.flush() }
                private inline fun guard(block: () -> Unit) {
                    try { block() } catch (e: IOException) { broken = true; throw e }
                }
                override fun close() {
                    if (closed) return
                    closed = true
                    var reusable = false
                    try {
                        if (broken) { (c as? Cuttable)?.cut(); runCatching { out.close() }; return }
                        // Closing the data connection is what tells the server the file is complete.
                        out.close()
                        val ok = c.completePendingCommand()
                        reusable = true
                        if (!ok) throw IOException("The server didn't accept the upload: ${reply(c)}")
                    } finally {
                        pool.giveBack(c, reusable)
                    }
                }
            }
        } catch (t: Throwable) {
            if (t !is ServerRefusal) pool.giveBack(c, false)
            throw t
        }
    }

    override fun close() = pool.close()

    // ---------------------------------------------------------------- helpers

    /** FTP commands end at a line break: a path with one (or a NUL) could smuggle in another command. */
    private fun safe(p: String) {
        if (p.any { it == '\r' || it == '\n' || it == '\u0000' }) throw ServerRefusal("Names with line breaks can't be used over FTP")
    }

    private fun supports(c: FTPClient, feature: String): Boolean = runCatching { c.hasFeature(feature) }.getOrDefault(false)

    private fun refusal(c: FTPClient, what: String) = ServerRefusal("$what: ${reply(c)}")

    /** A connection that can be cut off in the middle of a transfer, from any thread. */
    private interface Cuttable { fun cut() }

    private class PlainClient : FTPClient(), Cuttable {
        @Volatile private var data: Socket? = null
        override fun _openDataConnection_(command: String?, arg: String?): Socket? = super._openDataConnection_(command, arg).also { data = it }
        override fun cut() = cutOff(data)
    }

    private class TlsClient(implicit: Boolean, ctx: SSLContext, private val trust: TlsTrust?) : FTPSClient(implicit, ctx), Cuttable {
        @Volatile private var data: Socket? = null
        override fun _openDataConnection_(command: String?, arg: String?): Socket? = try {
            super._openDataConnection_(command, arg).also { data = it }
        } catch (e: IOException) {
            // The login showed the right certificate and the connection for the files another one. Trusting that one instead
            // would only make the next login fail, so it isn't offered: something in between answers for the server.
            if (trust?.ask != null) throw UntrustedDataException("The server shows a different certificate for files than for the login, so nothing was transferred. Something may be answering in its place.")
            throw e
        }
        override fun cut() = cutOff(data)
    }

    companion object {
        private fun cutOff(s: Socket?) {
            when (s) {
                null -> Unit
                is LateTlsSocket -> s.cut()
                else -> { runCatching { s.setSoLinger(true, 0) }; runCatching { s.close() } }
            }
        }

        /** The server's last answer without its number ("550 Permission denied." → "Permission denied."). */
        internal fun reply(c: FTPClient): String {
            val s = c.replyString?.trim().orEmpty()
            val text = s.lines().lastOrNull { it.isNotBlank() }?.replace(Regex("^\\d{3}[ -]?"), "")?.trim().orEmpty()
            return text.ifEmpty { "error ${c.replyCode}" }
        }

        internal fun join(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"

        /** "20240131235959" or "20240131235959.123" (UTC) → ms; 0 when it can't be read. */
        internal fun parseTime(s: String?): Long {
            val t = s?.trim()?.substringAfterLast(' ') ?: return 0L
            if (t.length < 14 || !t.substring(0, 14).all { it.isDigit() }) return 0L
            val cal = java.util.GregorianCalendar(TimeZone.getTimeZone("UTC"), java.util.Locale.US)
            cal.clear()
            cal.set(t.substring(0, 4).toInt(), t.substring(4, 6).toInt() - 1, t.substring(6, 8).toInt(),
                t.substring(8, 10).toInt(), t.substring(10, 12).toInt(), t.substring(12, 14).toInt())
            val ms = t.substringAfter('.', "").take(3).padEnd(3, '0').toIntOrNull() ?: 0
            return cal.timeInMillis + ms
        }

        internal fun formatTime(ms: Long): String {
            val cal = java.util.GregorianCalendar(TimeZone.getTimeZone("UTC"), java.util.Locale.US)
            cal.timeInMillis = ms
            // Not in the phone's language: Arabic or Persian digits mean nothing to a server.
            return String.format(
                java.util.Locale.US, "%04d%02d%02d%02d%02d%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND),
            )
        }
    }
}
