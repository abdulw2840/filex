package com.filex.app.core.net.share

import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.session.SessionListener
import org.apache.sshd.core.CoreModuleProperties
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.keyboard.KeyboardInteractiveAuthenticator
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.RejectAllPublickeyAuthenticator
import org.apache.sshd.server.forward.RejectAllForwardingFilter
import org.apache.sshd.server.session.ServerSession
import org.apache.sshd.sftp.SftpModuleProperties
import org.apache.sshd.sftp.common.SftpConstants
import org.apache.sshd.sftp.server.DirectoryHandle
import org.apache.sshd.sftp.server.FileHandle
import org.apache.sshd.sftp.server.Handle
import org.apache.sshd.sftp.server.SftpEventListener
import org.apache.sshd.sftp.server.SftpFileSystemAccessor
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.apache.sshd.sftp.server.SftpSubsystemProxy
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.channels.Channel
import java.nio.channels.FileLock
import java.nio.channels.SeekableByteChannel
import java.nio.file.AccessDeniedException
import java.nio.file.CopyOption
import java.nio.file.DirectoryStream
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.PosixFilePermission
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.util.Base64

/**
 * The SFTP half of "Share this phone" (encrypted, like SSH). Only SFTP: no shell, no commands, no tunnels. The
 * folder is the top: nothing above it is reachable. Read-only means read-only for every way of changing a file.
 *
 * The phone keeps one host key ([hostKeyFile]); its fingerprint is shown, so the other device can check it's
 * really talking to this phone the first time it connects.
 */
class SftpShare internal constructor(
    private val config: ShareConfig,
    hostKeyFile: File,
    guard: LoginGuard,
    private val event: (String) -> Unit,
) : Closeable {
    constructor(config: ShareConfig, hostKeyFile: File, event: (String) -> Unit) : this(config, hostKeyFile, LoginGuard(), event)

    private val sshd = SshServer.setUpDefaultServer()
    val port: Int
    val fingerprint: String

    init {
        val key = hostKey(hostKeyFile)
        fingerprint = KeyUtils.getFingerPrint(BuiltinDigests.sha256, key.public)
        sshd.port = config.sftpPort
        sshd.keyPairProvider = KeyPairProvider.wrap(key)
        sshd.passwordAuthenticator = PasswordAuthenticator { user, password, session ->
            val from = (session.clientAddress as? InetSocketAddress)?.address
            guard.attempt(from) { user == config.user && sameSecret(password, config.password) } == LoginGuard.Verdict.OK
        }
        sshd.publickeyAuthenticator = RejectAllPublickeyAuthenticator.INSTANCE
        sshd.keyboardInteractiveAuthenticator = KeyboardInteractiveAuthenticator.NONE
        sshd.forwardingFilter = RejectAllForwardingFilter.INSTANCE
        sshd.shellFactory = null
        sshd.commandFactory = null
        sshd.fileSystemFactory = VirtualFileSystemFactory(Paths.get(config.folder))
        val factory = SftpSubsystemFactory.Builder()
            .withFileSystemAccessor(Guarded(ShareGuard(config.folder), config.folder, config.readOnly))
            .build()
        factory.addSftpEventListener(Events())
        sshd.subsystemFactories = listOf(factory)
        sshd.addSessionListener(object : SessionListener {
            /** Only over Wi-Fi, the hotspot, Ethernet or USB: anything arriving over mobile data or a VPN is hung up on. */
            override fun sessionCreated(session: Session) {
                val at = (runCatching { session.ioSession?.localAddress }.getOrNull() as? InetSocketAddress)?.address
                if (!ShareNetworks.accepts(at)) session.close(true)
            }
            override fun sessionEvent(session: Session, e: SessionListener.Event) {
                if (e == SessionListener.Event.Authenticated) event("${who(session)} signed in over SFTP")
            }
            override fun sessionClosed(session: Session) {
                if ((session as? ServerSession)?.isAuthenticated == true) event("${who(session)} disconnected (SFTP)")
            }
        })
        // Version 3 is what every client speaks (OpenSSH has no other). Version 6 can put a path together from parts
        // on the server, past the check every path goes through here.
        SftpModuleProperties.SFTP_VERSION.set(sshd, SftpConstants.SFTP_V3)
        CoreModuleProperties.IDLE_TIMEOUT.set(sshd, Duration.ofMinutes(15))
        CoreModuleProperties.AUTH_TIMEOUT.set(sshd, Duration.ofMinutes(1))
        CoreModuleProperties.MAX_AUTH_REQUESTS.set(sshd, 4)
        CoreModuleProperties.NIO_WORKERS.set(sshd, 4)
        CoreModuleProperties.MAX_CONCURRENT_SESSIONS.set(sshd, 10)
        try {
            sshd.start()
        } catch (e: Exception) {
            runCatching { sshd.stop(true) }
            throw IOException(
                if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.BindException }) "Port ${config.sftpPort} is already in use: pick another one"
                else "SFTP couldn't start: ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
        port = sshd.port
    }

    override fun close() { runCatching { sshd.stop(true) } }

    private fun who(s: Session) = (runCatching { s.ioSession?.remoteAddress }.getOrNull() as? InetSocketAddress)?.address?.hostAddress ?: "?"

    private inner class Events : SftpEventListener {
        override fun closed(session: ServerSession, remoteHandle: String?, localHandle: Handle?, thrown: Throwable?) {
            val h = localHandle as? FileHandle ?: return
            if (thrown != null) return
            val opts = h.openOptions
            val name = h.file?.fileName?.toString() ?: return
            if (StandardOpenOption.WRITE in opts || StandardOpenOption.APPEND in opts) event("${who(session)} uploaded $name")
            else event("${who(session)} opened $name")
        }
        override fun removed(session: ServerSession, path: Path?, isDirectory: Boolean, thrown: Throwable?) {
            if (thrown == null) event("${who(session)} deleted ${path?.fileName}")
        }
        override fun moved(session: ServerSession, srcPath: Path?, dstPath: Path?, opts: MutableCollection<CopyOption>?, thrown: Throwable?) {
            if (thrown == null) event("${who(session)} renamed ${srcPath?.fileName} to ${dstPath?.fileName}")
        }
        override fun created(session: ServerSession, path: Path?, attrs: MutableMap<String, *>?, thrown: Throwable?) {
            if (thrown == null) event("${who(session)} created the folder ${path?.fileName}")
        }
    }

    /**
     * Every use of a file is checked by [ShareGuard], here and not only where the path arrives: SFTP builds some paths
     * itself. Refused files look like they don't exist, and listings leave them out.
     *
     * No links are made for other devices, whatever they point to. Read-only: every way SFTP can change something is
     * refused; reading and listing work as usual.
     */
    private class Guarded(private val guard: ShareGuard, private val folder: String, private val readOnly: Boolean) : SftpFileSystemAccessor {
        /** The file on this phone behind the share's "/a/b". */
        private fun real(p: Path) = File(folder, p.toAbsolutePath().toString().trimStart('/'))
        /** The entry this thread listed last, and when: its attributes are read right after. */
        private val justListed = ThreadLocal<Pair<String, Long>?>()
        private fun gone(p: Path?): Nothing = throw NoSuchFileException(p?.toString() ?: "")
        private fun free(p: Path?) = { p?.let { real(it).absoluteFile.parentFile?.usableSpace } ?: 0L }
        private fun see(p: Path?): Path = if (p != null && guard.allowed(real(p))) p else gone(p)
        private fun change(p: Path?): Path {
            see(p)
            if (readOnly) throw AccessDeniedException(p.toString(), null, "This share is read-only")
            return p!!
        }
        private fun remove(p: Path?): Path {
            change(p)
            if (!guard.removable(real(p!!))) throw AccessDeniedException(p.toString(), null, "This folder can't be moved or deleted")
            return p
        }

        /** ".." is resolved here, by name. Left to the system it would be resolved after following links, out of the folder. */
        override fun resolveLocalFilePath(subsystem: SftpSubsystemProxy?, rootDir: Path?, remotePath: String?): Path =
            see(super.resolveLocalFilePath(subsystem, rootDir, remotePath).toAbsolutePath().normalize())

        override fun openFile(
            subsystem: SftpSubsystemProxy?, fileHandle: FileHandle?, file: Path?, handle: String?,
            options: MutableSet<out OpenOption>?, vararg attrs: FileAttribute<*>?,
        ): SeekableByteChannel {
            if (options.orEmpty().all { it == StandardOpenOption.READ || it is LinkOption }) {
                see(file)
                return super.openFile(subsystem, fileHandle, file, handle, options, *attrs)
            }
            change(file)
            Roomy.need(0, free(file))
            return Roomy.Channel(super.openFile(subsystem, fileHandle, file, handle, options, *attrs), free(file))
        }
        /** The file itself, for what only works on that (saving to disk, locking). */
        private fun plain(channel: Channel?) = (channel as? Roomy.Channel)?.file ?: channel
        override fun syncFileData(subsystem: SftpSubsystemProxy?, fileHandle: FileHandle?, file: Path?, handle: String?, channel: Channel?) =
            super.syncFileData(subsystem, fileHandle, file, handle, plain(channel))
        override fun tryLock(
            subsystem: SftpSubsystemProxy?, fileHandle: FileHandle?, file: Path?, handle: String?, channel: Channel?, position: Long, size: Long, shared: Boolean,
        ): FileLock = super.tryLock(subsystem, fileHandle, file, handle, plain(channel), position, size, shared)
        override fun closeFile(subsystem: SftpSubsystemProxy?, fileHandle: FileHandle?, file: Path?, handle: String?, channel: Channel?, options: MutableSet<out OpenOption>?) =
            super.closeFile(subsystem, fileHandle, file, handle, plain(channel), options)
        override fun openDirectory(subsystem: SftpSubsystemProxy?, dirHandle: DirectoryHandle?, dir: Path?, handle: String?, vararg options: LinkOption?): DirectoryStream<Path> {
            see(dir)
            val all = super.openDirectory(subsystem, dirHandle, dir, handle, *options)
            return object : DirectoryStream<Path> {
                override fun iterator(): MutableIterator<Path> {
                    val ok = guard.entriesOf(real(dir!!))
                    val seen = all.asSequence().filter { ok(real(it)) }.iterator()
                    return object : MutableIterator<Path> {
                        override fun hasNext() = seen.hasNext()
                        override fun next() = seen.next().also { justListed.set(it.toString() to System.nanoTime()) }
                        override fun remove() = throw UnsupportedOperationException()
                    }
                }
                override fun close() = all.close()
            }
        }
        override fun readFileAttributes(subsystem: SftpSubsystemProxy?, file: Path?, view: String?, vararg options: LinkOption?): MutableMap<String, *> {
            // Right after listing it, on the same thread: it has just been checked. A mark left behind (the listing failed
            // in between) is soon too old to count.
            val last = justListed.get()
            justListed.remove()
            if (file == null || last == null || last.first != file.toString() || System.nanoTime() - last.second > 1_000_000_000L) see(file)
            return super.readFileAttributes(subsystem, file, view, *options)
        }
        override fun resolveLinkTarget(subsystem: SftpSubsystemProxy?, link: Path?): String { see(link); return super.resolveLinkTarget(subsystem, link) }
        override fun setFileAttribute(subsystem: SftpSubsystemProxy?, file: Path?, view: String?, attribute: String?, value: Any?, vararg options: LinkOption?) { change(file); super.setFileAttribute(subsystem, file, view, attribute, value, *options) }
        override fun setFileOwner(subsystem: SftpSubsystemProxy?, file: Path?, value: java.security.Principal?, vararg options: LinkOption?) { change(file); super.setFileOwner(subsystem, file, value, *options) }
        override fun setGroupOwner(subsystem: SftpSubsystemProxy?, file: Path?, value: java.security.Principal?, vararg options: LinkOption?) { change(file); super.setGroupOwner(subsystem, file, value, *options) }
        override fun setFilePermissions(subsystem: SftpSubsystemProxy?, file: Path?, perms: MutableSet<PosixFilePermission>?, vararg options: LinkOption?) { change(file); super.setFilePermissions(subsystem, file, perms, *options) }
        override fun setFileAccessControl(subsystem: SftpSubsystemProxy?, file: Path?, acl: MutableList<AclEntry>?, vararg options: LinkOption?) { change(file); super.setFileAccessControl(subsystem, file, acl, *options) }
        override fun applyExtensionFileAttributes(subsystem: SftpSubsystemProxy?, file: Path?, extensions: MutableMap<String, ByteArray>?, vararg options: LinkOption?) { change(file); super.applyExtensionFileAttributes(subsystem, file, extensions, *options) }
        override fun createDirectory(subsystem: SftpSubsystemProxy?, path: Path?) { change(path); super.createDirectory(subsystem, path) }
        override fun createLink(subsystem: SftpSubsystemProxy?, link: Path?, existing: Path?, symLink: Boolean): Unit =
            throw AccessDeniedException(link?.toString() ?: "", null, "Links can't be made on this share")
        override fun renameFile(subsystem: SftpSubsystemProxy?, oldPath: Path?, newPath: Path?, opts: MutableCollection<CopyOption>?) { remove(oldPath); change(newPath); super.renameFile(subsystem, oldPath, newPath, opts) }
        override fun copyFile(subsystem: SftpSubsystemProxy?, src: Path?, dst: Path?, opts: MutableCollection<CopyOption>?) {
            see(src); change(dst)
            Roomy.need(real(src!!).length(), free(dst))
            super.copyFile(subsystem, src, dst, opts)
        }
        override fun removeFile(subsystem: SftpSubsystemProxy?, path: Path?, isDirectory: Boolean) { remove(path); super.removeFile(subsystem, path, isDirectory) }
    }

    companion object {
        /**
         * The phone's SFTP identity: made once (ECDSA P-256), kept in filex's private folder. Every device that connected
         * before checks it, so it's only made anew when there is none or the file is damaged, never because reading it
         * failed this once.
         */
        @Synchronized
        fun hostKey(file: File): KeyPair {
            if (file.exists()) {
                val text = try { file.readText() } catch (e: IOException) {
                    throw IOException("This phone's SFTP identity couldn't be read just now: try again", e)
                }
                runCatching {
                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val kf = KeyFactory.getInstance("EC")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(lines[0])))
                    val pub = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(lines[1])))
                    return KeyPair(pub, priv)
                }
                // Not a key any more: set aside, not lost.
                file.renameTo(File(file.parentFile, file.name + ".damaged"))
            }
            val g = KeyPairGenerator.getInstance("EC")
            g.initialize(ECGenParameterSpec("secp256r1"))
            val kp = g.generateKeyPair()
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".new")
            tmp.writeText(Base64.getEncoder().encodeToString(kp.private.encoded) + "\n" + Base64.getEncoder().encodeToString(kp.public.encoded) + "\n")
            if (!tmp.renameTo(file)) throw IOException("This phone's SFTP identity couldn't be saved")
            return kp
        }

        fun fingerprintOf(file: File): String? = runCatching {
            if (!file.exists()) null else KeyUtils.getFingerPrint(BuiltinDigests.sha256, hostKey(file).public)
        }.getOrNull()
    }
}
