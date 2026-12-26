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
import java.nio.channels.SeekableByteChannel
import java.nio.file.AccessDeniedException
import java.nio.file.CopyOption
import java.nio.file.LinkOption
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
class SftpShare(private val config: ShareConfig, hostKeyFile: File, private val event: (String) -> Unit) : Closeable {
    private val sshd = SshServer.setUpDefaultServer()
    val port: Int
    val fingerprint: String

    init {
        val key = hostKey(hostKeyFile)
        fingerprint = KeyUtils.getFingerPrint(BuiltinDigests.sha256, key.public)
        val guard = LoginGuard()
        sshd.port = config.sftpPort
        sshd.keyPairProvider = KeyPairProvider.wrap(key)
        sshd.passwordAuthenticator = PasswordAuthenticator { user, password, session ->
            val from = (session.clientAddress as? InetSocketAddress)?.address
            when {
                guard.locked(from) -> false
                user == config.user && sameSecret(password, config.password) -> { guard.succeeded(from); true }
                else -> { guard.failed(from); false }
            }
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
            override fun sessionEvent(session: Session, e: SessionListener.Event) {
                if (e == SessionListener.Event.Authenticated) event("${who(session)} signed in over SFTP")
            }
            override fun sessionClosed(session: Session) {
                if ((session as? ServerSession)?.isAuthenticated == true) event("${who(session)} disconnected (SFTP)")
            }
        })
        CoreModuleProperties.IDLE_TIMEOUT.set(sshd, Duration.ofMinutes(15))
        CoreModuleProperties.AUTH_TIMEOUT.set(sshd, Duration.ofMinutes(1))
        CoreModuleProperties.MAX_AUTH_REQUESTS.set(sshd, 4)
        CoreModuleProperties.NIO_WORKERS.set(sshd, 4)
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
     * Every path is checked on the real file system (links out of the folder and filex's private places refused).
     * Read-only: every way SFTP can change something is refused; reading and listing work as usual.
     */
    private class Guarded(private val guard: ShareGuard, private val folder: String, private val readOnly: Boolean) : SftpFileSystemAccessor {
        override fun resolveLocalFilePath(subsystem: SftpSubsystemProxy?, rootDir: Path?, remotePath: String?): Path {
            val p = super.resolveLocalFilePath(subsystem, rootDir, remotePath)
            val inside = p.toAbsolutePath().normalize().toString().trimStart('/')
            if (!guard.allowed(File(folder, inside))) throw AccessDeniedException(remotePath ?: "", null, "Not available")
            return p
        }
        private fun no(path: Path?): Nothing = throw AccessDeniedException(path?.toString() ?: "", null, "This share is read-only")
        private val writes = setOf(
            StandardOpenOption.WRITE, StandardOpenOption.APPEND, StandardOpenOption.CREATE, StandardOpenOption.CREATE_NEW,
            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.DELETE_ON_CLOSE,
        )

        override fun openFile(
            subsystem: SftpSubsystemProxy?, fileHandle: FileHandle?, file: Path?, handle: String?,
            options: MutableSet<out OpenOption>?, vararg attrs: FileAttribute<*>?,
        ): SeekableByteChannel {
            if (readOnly && options.orEmpty().any { it in writes }) no(file)
            return super.openFile(subsystem, fileHandle, file, handle, options, *attrs)
        }
        override fun setFileAttribute(subsystem: SftpSubsystemProxy?, file: Path?, view: String?, attribute: String?, value: Any?, vararg options: LinkOption?) = if (readOnly) no(file) else super.setFileAttribute(subsystem, file, view, attribute, value, *options)
        override fun setFileOwner(subsystem: SftpSubsystemProxy?, file: Path?, value: java.security.Principal?, vararg options: LinkOption?) = if (readOnly) no(file) else super.setFileOwner(subsystem, file, value, *options)
        override fun setGroupOwner(subsystem: SftpSubsystemProxy?, file: Path?, value: java.security.Principal?, vararg options: LinkOption?) = if (readOnly) no(file) else super.setGroupOwner(subsystem, file, value, *options)
        override fun setFilePermissions(subsystem: SftpSubsystemProxy?, file: Path?, perms: MutableSet<PosixFilePermission>?, vararg options: LinkOption?) = if (readOnly) no(file) else super.setFilePermissions(subsystem, file, perms, *options)
        override fun setFileAccessControl(subsystem: SftpSubsystemProxy?, file: Path?, acl: MutableList<AclEntry>?, vararg options: LinkOption?) = if (readOnly) no(file) else super.setFileAccessControl(subsystem, file, acl, *options)
        override fun createDirectory(subsystem: SftpSubsystemProxy?, path: Path?) = if (readOnly) no(path) else super.createDirectory(subsystem, path)
        override fun createLink(subsystem: SftpSubsystemProxy?, link: Path?, existing: Path?, symLink: Boolean) = if (readOnly) no(link) else super.createLink(subsystem, link, existing, symLink)
        override fun renameFile(subsystem: SftpSubsystemProxy?, oldPath: Path?, newPath: Path?, opts: MutableCollection<CopyOption>?) = if (readOnly) no(oldPath) else super.renameFile(subsystem, oldPath, newPath, opts)
        override fun copyFile(subsystem: SftpSubsystemProxy?, src: Path?, dst: Path?, opts: MutableCollection<CopyOption>?) = if (readOnly) no(dst) else super.copyFile(subsystem, src, dst, opts)
        override fun removeFile(subsystem: SftpSubsystemProxy?, path: Path?, isDirectory: Boolean) = if (readOnly) no(path) else super.removeFile(subsystem, path, isDirectory)
    }

    companion object {
        /** The phone's SFTP identity: made once (ECDSA P-256), kept in filex's private folder. */
        fun hostKey(file: File): KeyPair {
            runCatching {
                val lines = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.size >= 2) {
                    val kf = KeyFactory.getInstance("EC")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(lines[0])))
                    val pub = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(lines[1])))
                    return KeyPair(pub, priv)
                }
            }
            val g = KeyPairGenerator.getInstance("EC")
            g.initialize(ECGenParameterSpec("secp256r1"))
            val kp = g.generateKeyPair()
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".new")
            tmp.writeText(Base64.getEncoder().encodeToString(kp.private.encoded) + "\n" + Base64.getEncoder().encodeToString(kp.public.encoded) + "\n")
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            return kp
        }

        fun fingerprintOf(file: File): String? = runCatching {
            if (!file.exists()) null else KeyUtils.getFingerPrint(BuiltinDigests.sha256, hostKey(file).public)
        }.getOrNull()
    }
}
