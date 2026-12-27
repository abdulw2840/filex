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
    /** From a QR code of a shared phone: the fingerprint of its SFTP key, and what to call it. "" when not said. */
    val key: String = "",
    val name: String = "",
) {
    /** Everything in one line, for a QR code. Holds the password: only for showing on purpose. */
    fun toLink(): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val who = if (user.isEmpty()) "" else enc(user) + (if (password.isEmpty()) "" else ":" + enc(password)) + "@"
        val h = if (':' in host && !host.startsWith("[")) "[$host]" else host
        val more = listOfNotNull(key.takeIf { it.isNotEmpty() }?.let { "key=" + enc(it) }, name.takeIf { it.isNotEmpty() }?.let { "name=" + enc(it) })
        val at = if (path.isEmpty() || path.startsWith("/")) path else "/$path"
        return "${protocol.scheme}://$who$h:$port" + at.split('/').joinToString("/") { enc(it) } + if (more.isEmpty()) "" else "#" + more.joinToString("&")
    }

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
            // "#key=…&name=…" at the very end, written the way [toLink] writes it, is filex's own; any other "#" is part
            // of a password or a name.
            val whole = text.trim()
            val extra = own.find(whole)
            val t = if (extra == null) whole else whole.substring(0, extra.range.first)
            val said = extra?.let { x -> x.value.substring(1).split('&').associate { it.substringBefore('=') to decode(it.substringAfter('=')) } }.orEmpty()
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
                    val p = hostPort.substring(end + 1)
                    if (p.isNotEmpty() && !p.startsWith(":")) return null
                    port = number(p.removePrefix(":"), protocol) ?: return null
                    if (':' !in host) return null
                }
                hostPort.count { it == ':' } == 1 -> {
                    host = hostPort.substringBefore(':')
                    port = number(hostPort.substringAfter(':'), protocol) ?: return null
                }
                // A plain name, or an IPv6 address written without brackets (it has several ':').
                else -> { host = hostPort; port = protocol.defaultPort }
            }
            if (!isHost(host) || port !in 1..65535) return null
            val path = normal(rawPath.split('/').joinToString("/") { decode(it) })
            // %0d%0a would smuggle extra commands into the login.
            if ((user + password + path + host).any { it.isISOControl() }) return null
            return ServerUrl(
                protocol, host, port, user, password, path,
                key = said["key"].orEmpty().takeIf { protocol == RemoteProtocol.SFTP && it.matches(Regex("SHA256:[A-Za-z0-9+/]{43}=?")) }.orEmpty(),
                name = said["name"].orEmpty().filterNot { it.isISOControl() }.trim().take(40),
            )
        }

        private val own = Regex("#(?:key|name)=[A-Za-z0-9%._*+~-]*(?:&(?:key|name)=[A-Za-z0-9%._*+~-]*)*$")

        private fun number(p: String, protocol: RemoteProtocol): Int? =
            if (p.isEmpty()) protocol.defaultPort else p.takeIf { it.length <= 5 && it.all { c -> c in '0'..'9' } }?.toInt()

        /** A name (letters of any language, digits, "-", "_", ".") or an IP address; anything else would be shown as one place and be another. */
        private fun isHost(h: String): Boolean =
            if (':' in h) h.substringBefore('%').all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' } &&
                h.substringAfter('%', "").all { it.isLetterOrDigit() || it in "._-" }
            else h.isNotEmpty() && h.all { it.isLetterOrDigit() || it in "._-" }

        /** "." and ".." resolved, also ones that were written as %2e: what's shown is where it goes. */
        private fun normal(path: String): String {
            val out = ArrayList<String>()
            for (seg in path.split('/')) when (seg) {
                "", "." -> Unit
                ".." -> out.removeLastOrNull()
                else -> out += seg
            }
            return out.joinToString("") { "/$it" }
        }

        /** %20 and friends; a "+" stays a "+" (it's a space only in web forms). */
        private fun decode(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
