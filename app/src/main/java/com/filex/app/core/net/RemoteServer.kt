package com.filex.app.core.net

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

enum class RemoteProtocol(val label: String, val scheme: String, val defaultPort: Int) {
    SFTP("SFTP (SSH)", "sftp", 22),
    FTP("FTP", "ftp", 21),
    /** FTP that switches to TLS right after connecting (AUTH TLS), the usual kind. */
    FTPS("FTPS (explicit TLS)", "ftpes", 21),
    /** FTP inside TLS from the first byte, usually on port 990. */
    FTPS_IMPLICIT("FTPS (implicit TLS)", "ftps", 990),
    ;
    val isFtp get() = this != SFTP
    val isTls get() = this == FTPS || this == FTPS_IMPLICIT
}

/**
 * A saved server. [password] and [keyPassphrase] are kept encrypted on disk and only held in memory while needed.
 * [trusted] is the fingerprint of the server's identity (SSH host key or TLS certificate) the user accepted.
 */
data class RemoteServer(
    val id: String,
    val name: String,
    val protocol: RemoteProtocol,
    val host: String,
    val port: Int,
    val user: String = "",
    val password: String = "",
    /** Off: asked for each time filex connects. */
    val savePassword: Boolean = true,
    /** FTP only: log in as "anonymous". */
    val anonymous: Boolean = false,
    /** SFTP only: a private key (filex's own copy), used instead of or before the password. */
    val keyFile: String? = null,
    val keyPassphrase: String = "",
    /** Folder to open first (empty = the server's home folder). */
    val startPath: String = "",
    /** FTP: passive mode (works through routers and mobile networks); off = active. */
    val passive: Boolean = true,
    /** FTP: how the server writes file names. */
    val encoding: String = "UTF-8",
    val trusted: String? = null,
) {
    val title get() = name.ifBlank { host }
    /** Never with the password: this ends up in logs and crash reports. */
    override fun toString() = "RemoteServer($id, ${protocol.name}, $host:$port)"
    /** "sftp://me@host:2222" (port only when it isn't the usual one). */
    fun baseUrl(): String {
        val who = if (protocol.isFtp && anonymous) "" else if (user.isNotEmpty()) java.net.URLEncoder.encode(user, "UTF-8").replace("+", "%20") + "@" else ""
        val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val p = if (port == protocol.defaultPort) "" else ":$port"
        return "${protocol.scheme}://$who$h$p"
    }
}

/** One entry on a server. [path] is the full path on the server. */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    val isLink: Boolean = false,
    /** Unix permission bits when the server says (SFTP, most FTP servers), else null. */
    val mode: Int? = null,
)

/** A live connection to one server. Every call blocks; callers are on background threads. */
interface RemoteSession : Closeable {
    /** Where the server put us after logging in (the home folder), as a path on the server. */
    fun home(): String
    fun list(dir: String): List<RemoteEntry>
    /** null = nothing there. */
    fun stat(path: String): RemoteEntry?
    fun mkdir(path: String)
    fun deleteFile(path: String)
    /** Removes an EMPTY folder. */
    fun rmdir(path: String)
    /** false = the server refused (e.g. the target exists). */
    fun rename(from: String, to: String): Boolean
    fun read(path: String, offset: Long = 0): InputStream
    /** Creates or replaces the file. The upload is complete once the stream is closed without an error. */
    fun write(path: String): OutputStream
    /** Makes an empty file where there's nothing yet; a [ServerRefusal] when there is something. */
    fun create(path: String) {
        if (stat(path) != null) throw ServerRefusal("\"${path.substringAfterLast('/')}\" already exists")
        write(path).close()
    }
    fun setModified(path: String, time: Long)
    /** Changes the permission bits; false = this server can't. */
    fun chmod(path: String, mode: Int): Boolean
    /** Free and total bytes where [path] is, or null when the server doesn't say. */
    fun space(path: String): Pair<Long, Long>? = null
    /** False once the connection has dropped. */
    val isOpen: Boolean
    /** Asks the server for a sign of life (may wait for it): false = it's gone, though nothing had noticed yet. */
    fun alive(): Boolean = isOpen
    /** True while something is using it (a listing, a transfer): it isn't closed for being idle. */
    val busy: Boolean get() = false
}

/** The server's identity (SSH host key or TLS certificate) isn't the one the user trusted, or nothing was trusted yet. */
data class TrustAsk(
    val serverId: String,
    val serverName: String,
    val host: String,
    val kind: Kind,
    /** "SHA256:…" for SSH keys, the certificate's SHA-256 for TLS. */
    val fingerprint: String,
    /** Key type, or the certificate's subject, issuer and validity. */
    val detail: String,
    /** True when a different identity was trusted before: possibly someone in between. */
    val changed: Boolean,
    /** The fingerprint trusted until now, when it changed. */
    val before: String? = null,
) {
    enum class Kind { HOST_KEY, CERTIFICATE }
}

class UntrustedServerException(val ask: TrustAsk) : IOException(
    if (ask.changed) "The server's identity changed" else "The server's identity hasn't been confirmed yet",
)

/** Wrong user name, password or key. */
open class RemoteAuthException(message: String) : IOException(message)

/** Fingerprints compared without leaking how much of them matched. */
internal fun sameFingerprint(a: String?, b: String?): Boolean =
    a != null && b != null && java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

internal fun base64(bytes: ByteArray): String = java.util.Base64.getEncoder().withoutPadding().encodeToString(bytes)

internal fun sha256(bytes: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
