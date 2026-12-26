package com.filex.app.core.net

/**
 * A server address taken apart: "sftp://me@nas:2222/home/me" (what "Copy path" gives, or one typed or pasted).
 * Schemes: sftp:// (also ssh://), ftp://, ftpes:// (FTP with TLS switched on after connecting) and ftps:// (TLS from
 * the first byte, usually port 990).
 */
data class ServerUrl(
    val protocol: RemoteProtocol,
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
    /** The folder on the server, "" for none. */
    val path: String,
) {
    /** Never with the password: this ends up in logs and crash reports. */
    override fun toString() = "ServerUrl(${protocol.scheme}://$host:$port$path)"

    /** The saved server this address points at: same kind, host (any letter case) and port, and the user when named. */
    fun matches(s: RemoteServer): Boolean =
        s.protocol == protocol && s.host.equals(host, ignoreCase = true) && s.port == port &&
            (user.isEmpty() || s.user == user || (s.anonymous && user.equals("anonymous", true)))

    companion object {
        private val scheme = Regex("^(sftp|ssh|ftp|ftps|ftpes)://", RegexOption.IGNORE_CASE)

        fun looksLikeOne(text: String) = scheme.containsMatchIn(text.trim())

        fun parse(text: String): ServerUrl? {
            val t = text.trim()
            val m = scheme.find(t) ?: return null
            val protocol = when (m.groupValues[1].lowercase()) {
                "sftp", "ssh" -> RemoteProtocol.SFTP
                "ftp" -> RemoteProtocol.FTP
                "ftpes" -> RemoteProtocol.FTPS
                else -> RemoteProtocol.FTPS_IMPLICIT
            }
            val rest = t.substring(m.value.length)
            val authority = rest.substringBefore('/')
            val rawPath = rest.substring(authority.length)
            val userInfo = if ('@' in authority) authority.substringBeforeLast('@') else ""
            val hostPort = if ('@' in authority) authority.substringAfterLast('@') else authority
            val user = decode(userInfo.substringBefore(':'))
            val password = if (':' in userInfo) decode(userInfo.substringAfter(':')) else ""
            val host: String
            val port: Int
            when {
                // [fd00::1]:22
                hostPort.startsWith("[") -> {
                    val end = hostPort.indexOf(']')
                    if (end < 0) return null
                    host = hostPort.substring(1, end)
                    val p = hostPort.substring(end + 1).removePrefix(":")
                    port = if (p.isEmpty()) protocol.defaultPort else p.toIntOrNull() ?: return null
                }
                hostPort.count { it == ':' } == 1 -> {
                    host = hostPort.substringBefore(':')
                    port = hostPort.substringAfter(':').let { if (it.isEmpty()) protocol.defaultPort else it.toIntOrNull() ?: return null }
                }
                // A plain name, or an IPv6 address written without brackets (it has several ':').
                else -> { host = hostPort; port = protocol.defaultPort }
            }
            if (host.isBlank() || host.any { it.isWhitespace() } || port !in 1..65535) return null
            val path = rawPath.split('/').joinToString("/") { decode(it) }.trimEnd('/')
            // %0d%0a would smuggle extra commands into the login.
            if ((user + password + path + host).any { it.isISOControl() }) return null
            return ServerUrl(protocol, host, port, user, password, path)
        }

        /** %20 and friends; a "+" stays a "+" (it's a space only in web forms). */
        private fun decode(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
