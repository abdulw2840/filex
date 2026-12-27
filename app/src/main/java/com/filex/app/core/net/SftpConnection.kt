package com.filex.app.core.net

import org.apache.sshd.client.SshClient
import org.apache.sshd.client.auth.keyboard.UserInteraction
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver
import org.apache.sshd.client.keyverifier.ServerKeyVerifier
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.common.NamedResource
import org.apache.sshd.common.config.keys.FilePasswordProvider
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.apache.sshd.common.keyprovider.KeyIdentityProvider
import org.apache.sshd.common.util.security.SecurityUtils
import org.apache.sshd.core.CoreModuleProperties
import org.apache.sshd.sftp.client.SftpClient
import org.apache.sshd.sftp.client.SftpClientFactory
import org.apache.sshd.sftp.client.extensions.openssh.OpenSSHPosixRenameExtension
import org.apache.sshd.sftp.client.extensions.openssh.OpenSSHStatPathExtension
import org.apache.sshd.sftp.common.SftpConstants
import org.apache.sshd.sftp.common.SftpException
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.attribute.FileTime
import java.security.KeyPair
import java.time.Duration

/**
 * An SFTP server (SSH). One SSH connection per server, with a few SFTP channels on it: one per open file, plus one
 * for listings, so browsing stays quick while files are copied.
 *
 * The server's host key must be the one the user confirmed (first connection: [UntrustedServerException], the user
 * decides; a different key later: the same, marked as changed, which can mean someone is in between).
 */
class SftpConnection(
    private val server: RemoteServer,
    /** The password ("" = none: key only). */
    private val password: String,
    /** The private key file's bytes (OpenSSH or PEM), or null. */
    private val key: ByteArray?,
    /** Asks the user a server question that isn't the password (a one-time code); null = cancelled. */
    private val question: ((prompt: String, echo: Boolean) -> String?)? = null,
) : RemoteSession {

    @Volatile private var ask: TrustAsk? = null
    @Volatile private var questionCancelled = false
    @Volatile private var asking = false

    private val client: SshClient = SshClient.setUpDefaultClient().apply {
        // Nothing from a ~/.ssh folder: only what this server's settings say.
        hostConfigEntryResolver = HostConfigEntryResolver.EMPTY
        keyIdentityProvider = KeyIdentityProvider.EMPTY_KEYS_PROVIDER
        serverKeyVerifier = ServerKeyVerifier { _, _, serverKey ->
            val fp = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)
            val pinned = server.trusted
            if (pinned != null && sameFingerprint(pinned, fp)) {
                true
            } else {
                ask = TrustAsk(
                    serverId = server.id,
                    serverName = server.title,
                    host = server.host,
                    kind = TrustAsk.Kind.HOST_KEY,
                    fingerprint = fp,
                    detail = keyName(serverKey),
                    changed = pinned != null,
                    before = pinned,
                )
                false
            }
        }
        userInteraction = Interaction()
        CoreModuleProperties.NIO_WORKERS.set(this, 2)
        // Keeps the connection alive through routers that forget quiet connections, and notices a dead one.
        CoreModuleProperties.HEARTBEAT_INTERVAL.set(this, Duration.ofSeconds(30))
        CoreModuleProperties.HEARTBEAT_NO_REPLY_MAX.set(this, 4)
        CoreModuleProperties.IDLE_TIMEOUT.set(this, Duration.ofHours(1))
        // Long enough for the user to look up a one-time code; how long the server may take is watched below.
        CoreModuleProperties.AUTH_TIMEOUT.set(this, Duration.ofMinutes(5))
        CoreModuleProperties.PASSWORD_PROMPTS.set(this, 1)
        start()
    }

    private val session: ClientSession
    private val pool: ClientPool<SftpClient>
    private val home: String

    init {
        try {
            session = try {
                client.connect(server.user, server.host, server.port).verify(Duration.ofSeconds(15)).session
            } catch (e: IOException) {
                throw IOException("Couldn't reach ${server.host}:${server.port}: ${plain(e)}", e)
            }
            if (password.isNotEmpty()) session.addPasswordIdentity(password)
            if (key != null) for (kp in loadKey(key, server.keyPassphrase)) session.addPublicKeyIdentity(kp)
            try {
                val login = session.auth()
                // A minute for the server. The time the user takes to answer its question doesn't count.
                var waited = 0
                while (!login.await(Duration.ofSeconds(1))) if (!asking && ++waited > 60) throw IOException("the server didn't answer")
                login.verify(Duration.ofSeconds(1))
            } catch (e: IOException) {
                ask?.let { throw UntrustedServerException(it) }
                // The one-time code was cancelled: that isn't a wrong password, and asking for one again helps nobody.
                if (questionCancelled) throw RemoteLoginCancelled("Not connected: the server's question wasn't answered")
                val m = e.message.orEmpty()
                if (m.contains("authentication", ignoreCase = true) || m.contains("auth fail", ignoreCase = true)) {
                    throw RemoteAuthException(if (key != null) "The server didn't accept the key or the password" else "Wrong user name or password")
                }
                throw IOException("Couldn't log in: ${plain(e)}", e)
            }
            pool = ClientPool(
                max = 4,
                open = { SftpClientFactory.instance().createSftpClient(session) },
                healthy = { c, _ -> c.isOpen && session.isOpen },
                dispose = { c, _ -> runCatching { c.close() } },
            )
            home = pool.use { c -> c.canonicalPath(".") }.trimEnd('/').ifEmpty { "/" }
        } catch (t: Throwable) {
            runCatching { client.stop() }
            ask?.let { if (t !is UntrustedServerException) throw UntrustedServerException(it) }
            throw t
        }
    }

    override val isOpen: Boolean get() = session.isOpen && !pool.isClosed
    override val busy: Boolean get() = pool.busy

    override fun home() = home

    // ---------------------------------------------------------------- listing

    override fun list(dir: String): List<RemoteEntry> = sftp { c ->
        c.readDir(dir).mapNotNull { e ->
            val name = e.filename ?: return@mapNotNull null
            if (name.isEmpty() || name == "." || name == ".." || '/' in name) return@mapNotNull null
            entry(c, FtpConnection.join(dir, name), name, e.attributes)
        }
    }

    override fun stat(path: String): RemoteEntry? = sftp { c ->
        val a = try {
            c.lstat(path)
        } catch (e: SftpException) {
            if (e.status in missing) return null
            throw e
        }
        entry(c, path, if (path == "/") "/" else path.substringAfterLast('/'), a)
    }

    /** A link is shown as what it points to (a folder can be opened); a broken one stays a small file. */
    private fun entry(c: SftpClient, path: String, name: String, a: SftpClient.Attributes): RemoteEntry {
        var attrs = a
        if (a.isSymbolicLink) runCatching { c.stat(path) }.getOrNull()?.let { attrs = it }
        val isDir = attrs.isDirectory
        return RemoteEntry(
            name = name,
            path = path,
            isDirectory = isDir,
            size = if (isDir) 0 else attrs.size.coerceAtLeast(0),
            modified = attrs.modifyTime?.toMillis() ?: 0L,
            isLink = a.isSymbolicLink,
            mode = attrs.permissions.takeIf { it != 0 }?.and(0xFFF),
        )
    }

    // ---------------------------------------------------------------- changing things

    override fun mkdir(path: String) = sftp { c -> c.mkdir(path) }
    override fun deleteFile(path: String) = sftp { c -> c.remove(path) }
    override fun rmdir(path: String) = sftp { c -> c.rmdir(path) }

    override fun rename(from: String, to: String): Boolean = sftp { c ->
        try {
            c.rename(from, to)
            true
        } catch (e: SftpException) {
            // The target exists (or the server won't say why): not possible this way.
            if (e.status == SftpConstants.SSH_FX_FILE_ALREADY_EXISTS || e.status == SftpConstants.SSH_FX_FAILURE) false else throw e
        }
    }

    /**
     * Puts [from] in place of [to] in one step where the server offers it (OpenSSH's posix-rename): there's never a
     * moment without the file. False when it can't (the caller then swaps the safe way).
     */
    fun posixReplace(from: String, to: String): Boolean = sftp { c ->
        val ext = c.getExtension(OpenSSHPosixRenameExtension::class.java)
        if (ext == null || !ext.isSupported) return false
        ext.posixRename(from, to)
        true
    }

    override fun setModified(path: String, time: Long) {
        sftp { c ->
            val t = FileTime.fromMillis(time)
            c.setStat(path, SftpClient.Attributes().modifyTime(t).accessTime(t))
        }
    }

    override fun chmod(path: String, mode: Int): Boolean = try {
        sftp { c -> c.setStat(path, SftpClient.Attributes().perms(mode and 0xFFF)) }
        true
    } catch (e: ServerRefusal) {
        false
    }

    override fun space(path: String): Pair<Long, Long>? = runCatching {
        sftp { c ->
            val ext = c.getExtension(OpenSSHStatPathExtension::class.java)
            if (ext == null || !ext.isSupported) return@sftp null
            val info = ext.stat(path)
            val unit = if (info.f_frsize > 0) info.f_frsize else info.f_bsize
            (info.f_bavail * unit) to (info.f_blocks * unit)
        }
    }.getOrNull()

    // ---------------------------------------------------------------- transfers

    override fun read(path: String, offset: Long): InputStream {
        val c = pool.borrow()
        try {
            val input = c.read(path, BUFFER)
            if (offset > 0) try {
                var left = offset
                while (left > 0) {
                    val n = input.skip(left)
                    if (n <= 0) { if (input.read() < 0) break else left-- } else left -= n
                }
            } catch (t: Throwable) {
                // The file stays open on the server otherwise.
                runCatching { input.close() }
                throw t
            }
            return object : FilterInputStream(input) {
                private var closed = false
                override fun read(): Int = try { super.read() } catch (e: SftpException) { throw refusal(e) }
                override fun read(b: ByteArray, off: Int, len: Int): Int = try { super.read(b, off, len) } catch (e: SftpException) { throw refusal(e) }
                override fun close() {
                    if (closed) return
                    closed = true
                    var ok = false
                    try { input.close(); ok = true } catch (_: IOException) { } finally { pool.giveBack(c, ok && c.isOpen) }
                }
            }
        } catch (e: SftpException) {
            pool.giveBack(c, c.isOpen)
            throw refusal(e)
        } catch (t: Throwable) {
            pool.giveBack(c, false)
            throw t
        }
    }

    override fun write(path: String): OutputStream {
        val c = pool.borrow()
        try {
            val out = c.write(path, BUFFER)
            return object : FilterOutputStream(out), com.filex.app.core.fs.Abortable {
                private var closed = false
                private var broken = false
                override fun abort() { broken = true }
                override fun flush() = try { out.flush() } catch (e: SftpException) { throw refusal(e) }
                override fun write(b: Int) = try { out.write(b) } catch (e: SftpException) { throw refusal(e) }
                override fun write(b: ByteArray, off: Int, len: Int) = try { out.write(b, off, len) } catch (e: SftpException) { throw refusal(e) }
                override fun close() {
                    if (closed) return
                    closed = true
                    // Not the whole file: the channel goes, without waiting for blocks nobody needs any more.
                    if (broken) { pool.giveBack(c, false); return }
                    var ok = false
                    try {
                        // Waits for the server to confirm every block: an error in any of them surfaces here.
                        out.close()
                        ok = true
                    } catch (e: SftpException) {
                        ok = c.isOpen
                        throw refusal(e)
                    } finally {
                        pool.giveBack(c, ok && c.isOpen)
                    }
                }
            }
        } catch (e: SftpException) {
            pool.giveBack(c, c.isOpen)
            throw refusal(e)
        } catch (t: Throwable) {
            pool.giveBack(c, false)
            throw t
        }
    }

    /** Makes an empty file, only where there's nothing yet: the server itself checks, so nothing can come in between. */
    override fun create(path: String) = sftp { c ->
        c.open(path, SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Exclusive).close()
    }

    override fun close() {
        runCatching { pool.close() }
        runCatching { session.close(true) }
        runCatching { client.stop() }
    }

    // ---------------------------------------------------------------- helpers

    /** On a pooled channel; the server's "no" becomes a [ServerRefusal] (the channel stays usable). */
    private inline fun <R> sftp(block: (SftpClient) -> R): R = pool.use { c ->
        try {
            block(c)
        } catch (e: SftpException) {
            throw refusal(e)
        }
    }

    /** Answers the server's questions: the password once, anything else (a one-time code) by asking the user. */
    private inner class Interaction : UserInteraction {
        private var gavePassword = false
        override fun isInteractionAllowed(session: ClientSession?) = true
        override fun interactive(
            session: ClientSession?, name: String?, instruction: String?, lang: String?,
            prompt: Array<out String>?, echo: BooleanArray?,
        ): Array<String>? {
            val prompts = prompt ?: return emptyArray()
            val answers = ArrayList<String>(prompts.size)
            for (i in prompts.indices) {
                val p = prompts[i]
                val shown = echo?.getOrNull(i) ?: false
                if (!shown && !gavePassword && password.isNotEmpty() && asksForPassword(p)) {
                    gavePassword = true
                    answers += password
                } else {
                    // With what the server says about it: "Enter the code from your app" is often there, not in the question.
                    val about = listOf(name, instruction, p).mapNotNull { t -> t?.let { com.filex.app.util.PlainText.line(it, 300) }?.takeIf { it.isNotEmpty() } }.distinct()
                    asking = true
                    val a = try { question?.invoke(about.joinToString("\n").ifEmpty { "Answer" }, shown) } finally { asking = false }
                    answers += a ?: run { questionCancelled = true; return null }
                }
            }
            return answers.toTypedArray()
        }
        override fun getUpdatedPassword(session: ClientSession?, prompt: String?, lang: String?): String? = null
    }

    companion object {
        private const val BUFFER = 128 * 1024

        /**
         * Is this the question for the account's password? Only the usual ways of asking count. "One-time password:", a
         * "password token" or a new password is something else, and the saved password isn't sent there: the user is asked.
         */
        internal fun asksForPassword(prompt: String): Boolean =
            prompt.trim().trimEnd(':', '：', ' ').matches(plainPassword)

        private val plainPassword = Regex(
            "(?:\\([^()]*\\) ?)?(?:(?:enter |type )?(?:your |the )?)?(?:\\S+'s |unix |linux |ssh |sftp |login |account |user |ldap |ad |windows )?password(?: for \\S+)?",
            RegexOption.IGNORE_CASE,
        )

        private val missing = setOf(SftpConstants.SSH_FX_NO_SUCH_FILE, SftpConstants.SSH_FX_NO_SUCH_PATH)

        internal fun refusal(e: SftpException): ServerRefusal = ServerRefusal(
            when (e.status) {
                SftpConstants.SSH_FX_NO_SUCH_FILE, SftpConstants.SSH_FX_NO_SUCH_PATH -> "Not found"
                SftpConstants.SSH_FX_PERMISSION_DENIED -> "Permission denied"
                SftpConstants.SSH_FX_FILE_ALREADY_EXISTS -> "Already exists"
                SftpConstants.SSH_FX_DIR_NOT_EMPTY -> "The folder isn't empty"
                SftpConstants.SSH_FX_NOT_A_DIRECTORY -> "Not a folder"
                SftpConstants.SSH_FX_OP_UNSUPPORTED -> "The server can't do this"
                14, 15 -> "No space left on the server"
                else -> e.message?.takeIf { it.isNotBlank() && !it.equals("failure", ignoreCase = true) } ?: "The server couldn't do it"
            },
        )

        private fun plain(e: Throwable): String {
            var t: Throwable? = e
            var msg: String? = null
            while (t != null) { if (!t.message.isNullOrBlank()) msg = t.message; t = t.cause.takeIf { it !== t } }
            return msg ?: e.javaClass.simpleName
        }

        private fun keyName(k: java.security.PublicKey): String = when (val type = runCatching { KeyUtils.getKeyType(k) }.getOrNull()) {
            null -> k.algorithm + " key"
            else -> "$type key"
        }

        /** OpenSSH and PEM private keys (RSA, ECDSA, Ed25519), with their passphrase if they have one. */
        internal fun loadKey(bytes: ByteArray, passphrase: String): List<KeyPair> {
            val head = String(bytes, 0, minOf(bytes.size, 64), Charsets.ISO_8859_1)
            if (head.startsWith("PuTTY-User-Key-File")) {
                throw RemoteKeyException("This key is in .ppk format. Export it in OpenSSH format with the program that made it, then choose that file.")
            }
            val keys = try {
                SecurityUtils.loadKeyPairIdentities(null, NamedResource.ofName("key"), ByteArrayInputStream(bytes), FilePasswordProvider.of(passphrase.ifEmpty { null }))
                    ?.toList().orEmpty()
            } catch (e: Exception) {
                val m = e.message.orEmpty()
                // PKCS#8 with a passphrase needs a crypto library Android doesn't have.
                if (String(bytes, Charsets.ISO_8859_1).contains("BEGIN ENCRYPTED PRIVATE KEY") && passphrase.isNotEmpty()) {
                    throw RemoteKeyException("This way of protecting a key isn't supported. Convert it to an OpenSSH key (ssh-keygen -p -f key), then choose it again.")
                }
                throw RemoteKeyException(
                    if (passphrase.isEmpty() && (m.contains("password", true) || m.contains("passphrase", true) || m.contains("encrypted", true))) "The key is protected: enter its passphrase"
                    else if (m.contains("password", true) || m.contains("passphrase", true) || m.contains("decrypt", true) || m.contains("pad", true)) "Couldn't unlock the key: wrong passphrase?"
                    else "Couldn't read the key file: ${m.ifEmpty { e.javaClass.simpleName }}",
                )
            }
            if (keys.isEmpty()) throw RemoteKeyException("No private key found in that file")
            return keys
        }
    }
}
