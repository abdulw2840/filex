package com.filex.app.core.net.share

import org.apache.ftpserver.ConnectionConfigFactory
import org.apache.ftpserver.DataConnectionConfigurationFactory
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.filesystem.nativefs.NativeFileSystemFactory
import org.apache.ftpserver.ftplet.Authentication
import org.apache.ftpserver.ftplet.AuthenticationFailedException
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.ftplet.DefaultFtplet
import org.apache.ftpserver.ftplet.FtpException
import org.apache.ftpserver.ftplet.FtpRequest
import org.apache.ftpserver.ftplet.FtpSession
import org.apache.ftpserver.ftplet.FtpletResult
import org.apache.ftpserver.ftplet.User
import org.apache.ftpserver.ftplet.UserManager
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.AnonymousAuthentication
import org.apache.ftpserver.usermanager.UsernamePasswordAuthentication
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission
import org.apache.ftpserver.usermanager.impl.TransferRatePermission
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.Closeable
import java.io.IOException

/**
 * The FTP half of "Share this phone": [ShareConfig.folder] as the top folder (nothing above it can be reached),
 * one user, read-only when asked. FTP isn't encrypted: the screen says so and offers SFTP next to it.
 */
class FtpShare(private val config: ShareConfig, private val event: (String) -> Unit) : Closeable {
    private val server: FtpServer
    /** The port it really listens on (the configured one; a free one when that was 0, in tests). */
    val port: Int

    init {
        val listener = ListenerFactory().apply {
            port = config.ftpPort
            idleTimeout = 600
            dataConnectionConfiguration = DataConnectionConfigurationFactory().apply {
                // Passive data connections only: the other device connects to the phone, never the other way.
                isActiveEnabled = false
                isPassiveIpCheck = true
                idleTime = 300
            }.createDataConnectionConfiguration()
        }.createListener()
        val factory = FtpServerFactory().apply {
            addListener("default", listener)
            connectionConfig = ConnectionConfigFactory().apply {
                maxLogins = 20
                isAnonymousLoginEnabled = config.guestsAllowed
                maxAnonymousLogins = 10
                maxLoginFailures = 3
                loginFailureDelay = 1500
                maxThreads = 0
            }.createConnectionConfig()
            userManager = Users(config)
            fileSystem = NativeFileSystemFactory().apply { isCreateHome = false; isCaseInsensitive = false }
            ftplets = mapOf<String, org.apache.ftpserver.ftplet.Ftplet>("filex" to Events(event, ShareGuard(config.folder)))
        }
        server = factory.createServer()
        try {
            server.start()
        } catch (e: Exception) {
            runCatching { server.stop() }
            throw IOException(
                if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.BindException }) "Port ${config.ftpPort} is already in use: pick another one"
                else "FTP couldn't start: ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
        port = listener.port
    }

    override fun close() { runCatching { server.stop() } }

    /** The single user (and, when allowed, read-only guests). */
    private class Users(private val config: ShareConfig) : UserManager {
        private val guard = LoginGuard()

        private fun user(name: String, write: Boolean): User = BaseUser().apply {
            this.name = name
            homeDirectory = config.folder
            enabled = true
            maxIdleTime = 600
            authorities = buildList<Authority> {
                if (write) add(WritePermission())
                add(ConcurrentLoginPermission(10, 10))
                add(TransferRatePermission(0, 0))
            }
        }

        override fun getUserByName(username: String?): User? = when {
            username == null -> null
            username == UserManager.ANONYMOUS && config.guestsAllowed -> user(UserManager.ANONYMOUS, false)
            username == config.user -> user(config.user, !config.readOnly)
            else -> null
        }

        override fun authenticate(a: Authentication?): User {
            when (a) {
                is UsernamePasswordAuthentication -> {
                    val from = a.userMetadata?.inetAddress
                    if (guard.locked(from)) throw AuthenticationFailedException("Too many wrong passwords; try again in a few minutes")
                    if (a.username == config.user && sameSecret(a.password, config.password)) {
                        guard.succeeded(from)
                        return user(config.user, !config.readOnly)
                    }
                    guard.failed(from)
                    throw AuthenticationFailedException("Wrong user name or password")
                }
                is AnonymousAuthentication -> {
                    if (config.guestsAllowed) return user(UserManager.ANONYMOUS, false)
                    throw AuthenticationFailedException("Guests aren't allowed")
                }
                else -> throw AuthenticationFailedException("Not supported")
            }
        }

        override fun getAllUserNames(): Array<String> = if (config.guestsAllowed) arrayOf(config.user, UserManager.ANONYMOUS) else arrayOf(config.user)
        override fun doesExist(username: String?) = getUserByName(username) != null
        override fun delete(username: String?) = throw FtpException("Not allowed")
        override fun save(user: User?) = throw FtpException("Not allowed")
        override fun getAdminName(): String = "\u0000no-admin"
        override fun isAdmin(username: String?) = false
    }

    /** What the share screen's activity list shows: only what really happened (the server's answer was a success). */
    private class Events(private val event: (String) -> Unit, private val guard: ShareGuard) : DefaultFtplet() {
        private val pathCommands = setOf(
            "RETR", "STOR", "STOU", "APPE", "DELE", "RMD", "XRMD", "MKD", "XMKD", "RNFR", "RNTO", "CWD", "XCWD",
            "LIST", "NLST", "MLSD", "MLST", "SIZE", "MDTM", "MFMT", "STAT", "REST",
        )

        /** Links out of the folder and filex's private places are refused before the server acts on them. */
        override fun beforeCommand(session: FtpSession, request: FtpRequest): FtpletResult? {
            val cmd = request.command?.uppercase() ?: return FtpletResult.DEFAULT
            if (cmd !in pathCommands || cmd == "REST") return FtpletResult.DEFAULT
            // LIST -la: the options aren't a path.
            var arg = request.argument?.trim().orEmpty()
            if (cmd in setOf("LIST", "NLST", "STAT")) arg = arg.split(' ').filterNot { it.startsWith("-") }.joinToString(" ")
            if (cmd == "MFMT") arg = arg.substringAfter(' ', "")
            val view = session.fileSystemView ?: return FtpletResult.DEFAULT
            val f = runCatching { if (arg.isEmpty()) view.workingDirectory else view.getFile(arg) }.getOrNull()
            val physical = (f as? org.apache.ftpserver.filesystem.nativefs.impl.NativeFtpFile)?.physicalFile as? java.io.File
            if (physical == null || !guard.allowed(physical)) {
                session.write(org.apache.ftpserver.ftplet.DefaultFtpReply(550, "Not available"))
                return FtpletResult.SKIP
            }
            return FtpletResult.DEFAULT
        }

        private fun who(s: FtpSession) = s.clientAddress?.address?.hostAddress ?: "?"
        private fun name(r: FtpRequest) = r.argument?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { r.argument } ?: ""

        override fun afterCommand(session: FtpSession, request: FtpRequest, reply: org.apache.ftpserver.ftplet.FtpReply?): FtpletResult? {
            val code = reply?.code ?: return FtpletResult.DEFAULT
            if (code !in 200..299) return FtpletResult.DEFAULT
            when (request.command?.uppercase()) {
                "PASS" -> event("${who(session)} signed in over FTP")
                "STOR", "STOU", "APPE" -> event("${who(session)} uploaded ${name(request)}")
                "RETR" -> event("${who(session)} downloaded ${name(request)}")
                "DELE" -> event("${who(session)} deleted ${name(request)}")
                "RMD", "XRMD" -> event("${who(session)} deleted the folder ${name(request)}")
                "MKD", "XMKD" -> event("${who(session)} created the folder ${name(request)}")
                "RNTO" -> event("${who(session)} renamed something to ${name(request)}")
            }
            return FtpletResult.DEFAULT
        }

        override fun onDisconnect(session: FtpSession): FtpletResult? {
            if (session.user != null) event("${who(session)} disconnected (FTP)")
            return FtpletResult.DEFAULT
        }
    }
}
