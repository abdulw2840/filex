package com.filex.app.core.net

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import javax.net.ServerSocketFactory
import javax.net.SocketFactory
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Decides whether an FTPS server's certificate is trusted, like a browser for public servers and like SSH for
 * home ones:
 *  - a certificate a public authority vouches for, issued to this host name: trusted;
 *  - otherwise (self-signed, an address the certificate wasn't made for: a NAS or a PC at home): only the exact
 *    certificate the user confirmed before. A first one, or a different one, is refused and [ask] says what to
 *    show the user.
 */
internal class TlsTrust(private val server: RemoteServer) : X509TrustManager {
    @Volatile var ask: TrustAsk? = null
        private set

    private val system: X509TrustManager? = runCatching {
        val f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        f.init(null as KeyStore?)
        f.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
    }.getOrNull()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("The server sent no certificate")
        val fp = fingerprint(leaf)
        val pinned = server.trusted
        if (pinned != null && sameFingerprint(pinned, fp)) return
        val sys = system
        val publiclyValid = sys != null && runCatching { sys.checkServerTrusted(chain, authType); true }.getOrDefault(false) &&
            hostMatches(leaf, server.host) && runCatching { leaf.checkValidity(); true }.getOrDefault(false)
        if (publiclyValid) return
        ask = TrustAsk(
            serverId = server.id,
            serverName = server.title,
            host = server.host,
            kind = TrustAsk.Kind.CERTIFICATE,
            fingerprint = fp,
            detail = describe(leaf),
            changed = pinned != null,
            before = pinned,
        )
        throw CertificateException(if (pinned != null) "The server's certificate changed" else "The server's certificate isn't trusted yet")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        /** "AB:CD:…" (SHA-256 of the certificate), the way browsers show it. */
        fun fingerprint(cert: X509Certificate): String =
            sha256(cert.encoded).joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

        private fun describe(c: X509Certificate): String {
            val day = SimpleDateFormat("d MMM yyyy", Locale.US)
            fun name(dn: String) = Regex("(?:^|,\\s*)CN=([^,]+)").find(dn)?.groupValues?.get(1) ?: dn
            val to = name(c.subjectX500Principal.name)
            val by = name(c.issuerX500Principal.name)
            return buildString {
                append("Issued to ").append(to)
                append(if (to == by) " (self-signed)" else " by $by")
                append(", valid ").append(day.format(c.notBefore)).append(" to ").append(day.format(c.notAfter))
            }
        }

        /** The certificate names [host] (DNS name, one-level wildcard, or IP address in its alternative names). */
        fun hostMatches(cert: X509Certificate, host: String): Boolean {
            val h = host.trim().trimEnd('.').removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
            val ip = h.contains(':') || h.matches(Regex("^[0-9.]+$"))
            val names = runCatching { cert.subjectAlternativeNames }.getOrNull() ?: return false
            for (n in names) {
                val type = n.getOrNull(0) as? Int ?: continue
                val value = (n.getOrNull(1) as? String)?.lowercase(Locale.ROOT)?.trimEnd('.') ?: continue
                if (ip && type == 7 && sameAddress(value, h)) return true
                if (!ip && type == 2 && dnsMatches(value, h)) return true
            }
            return false
        }

        private fun sameAddress(a: String, b: String) = runCatching {
            InetAddress.getByName(a) == InetAddress.getByName(b)
        }.getOrDefault(false)

        private fun dnsMatches(pattern: String, host: String): Boolean {
            if (!pattern.startsWith("*.")) return pattern == host
            val suffix = pattern.substring(1) // ".example.com"
            if (suffix.count { it == '.' } < 2 || !host.endsWith(suffix)) return false
            val label = host.substring(0, host.length - suffix.length)
            return label.isNotEmpty() && '.' !in label
        }
    }
}

/**
 * Makes FTPS data connections (each file, each listing) resume the TLS session of the login connection. Most FTPS
 * servers (vsftpd, FileZilla Server) refuse data connections that don't, so no file could be listed or copied.
 *
 * The TLS layer is put over the plain connection under the login connection's host and port: Android keeps TLS
 * sessions by host and port, so it offers the login's session again.
 */
internal class ResumingTlsSocketFactory(
    private val tls: SSLSocketFactory,
    private val host: String,
    private val port: Int,
) : SocketFactory() {
    override fun createSocket(): Socket = LateTlsSocket(tls, host, port)
    override fun createSocket(h: String, p: Int): Socket = createSocket().apply { connect(InetSocketAddress(h, p)) }
    override fun createSocket(h: String, p: Int, local: InetAddress?, localPort: Int): Socket =
        createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(h, p)) }
    override fun createSocket(a: InetAddress, p: Int): Socket = createSocket().apply { connect(InetSocketAddress(a, p)) }
    override fun createSocket(a: InetAddress, p: Int, local: InetAddress?, localPort: Int): Socket =
        createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(a, p)) }
}

/** The same for active mode, where the server connects to the phone for every file: those connections resume the session too. */
internal class ResumingTlsServerSocketFactory(
    private val tls: SSLSocketFactory,
    private val host: String,
    private val port: Int,
) : ServerSocketFactory() {
    override fun createServerSocket(p: Int): ServerSocket = createServerSocket(p, 1, null)
    override fun createServerSocket(p: Int, backlog: Int): ServerSocket = createServerSocket(p, backlog, null)
    override fun createServerSocket(p: Int, backlog: Int, at: InetAddress?): ServerSocket = object : ServerSocket(p, backlog, at) {
        override fun accept(): Socket = LateTlsSocket(tls, host, port, super.accept()).apply { begin() }
    }
}

/** A plain socket until it connects, then TLS on top of it (the handshake starts when the FTP code asks for it). */
internal class LateTlsSocket(
    private val factory: SSLSocketFactory,
    private val sessionHost: String,
    private val sessionPort: Int,
    private val plain: Socket = Socket(),
) : SSLSocket() {
    @Volatile private var tls: SSLSocket? = null

    /** TLS goes on top of the connection that's there now. */
    fun begin() { tls = factory.createSocket(plain, sessionHost, sessionPort, true) as SSLSocket }

    /** Cuts the connection under the encryption, without a goodbye: the other side sees a break, not a proper end. */
    fun cut() {
        runCatching { plain.setSoLinger(true, 0) }
        runCatching { plain.close() }
    }

    private fun t(): SSLSocket = tls ?: throw SocketException("Not connected")

    override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        plain.connect(endpoint, timeout)
        begin()
    }
    override fun bind(bindpoint: SocketAddress?) = plain.bind(bindpoint)

    override fun getInputStream(): InputStream = t().inputStream
    override fun getOutputStream(): OutputStream = t().outputStream
    override fun close() { val s = tls; if (s != null) s.close() else plain.close() }
    override fun isConnected() = plain.isConnected
    override fun isBound() = plain.isBound
    override fun isClosed() = plain.isClosed || tls?.isClosed == true
    override fun isInputShutdown() = plain.isInputShutdown
    override fun isOutputShutdown() = plain.isOutputShutdown
    override fun getInetAddress(): InetAddress? = plain.inetAddress
    override fun getPort() = plain.port
    override fun getLocalAddress(): InetAddress? = plain.localAddress
    override fun getLocalPort() = plain.localPort
    override fun getRemoteSocketAddress(): SocketAddress? = plain.remoteSocketAddress
    override fun getLocalSocketAddress(): SocketAddress? = plain.localSocketAddress
    override fun setSoTimeout(timeout: Int) { plain.soTimeout = timeout; tls?.soTimeout = timeout }
    override fun getSoTimeout() = plain.soTimeout
    override fun setReceiveBufferSize(size: Int) { plain.receiveBufferSize = size }
    override fun getReceiveBufferSize() = plain.receiveBufferSize
    override fun setSendBufferSize(size: Int) { plain.sendBufferSize = size }
    override fun getSendBufferSize() = plain.sendBufferSize
    override fun setTcpNoDelay(on: Boolean) { plain.tcpNoDelay = on }
    override fun getTcpNoDelay() = plain.tcpNoDelay
    override fun setKeepAlive(on: Boolean) { plain.keepAlive = on }
    override fun getKeepAlive() = plain.keepAlive
    override fun setSoLinger(on: Boolean, linger: Int) = plain.setSoLinger(on, linger)
    override fun getSoLinger() = plain.soLinger
    override fun toString() = "TLS over $plain"

    override fun getSupportedCipherSuites(): Array<String> = t().supportedCipherSuites
    override fun getEnabledCipherSuites(): Array<String> = t().enabledCipherSuites
    override fun setEnabledCipherSuites(suites: Array<out String>?) { t().enabledCipherSuites = suites }
    override fun getSupportedProtocols(): Array<String> = t().supportedProtocols
    override fun getEnabledProtocols(): Array<String> = t().enabledProtocols
    override fun setEnabledProtocols(protocols: Array<out String>?) { t().enabledProtocols = protocols }
    override fun getSession(): SSLSession = t().session
    override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) = t().addHandshakeCompletedListener(listener)
    override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) = t().removeHandshakeCompletedListener(listener)
    override fun startHandshake() = t().startHandshake()
    override fun setUseClientMode(mode: Boolean) { t().useClientMode = mode }
    override fun getUseClientMode() = t().useClientMode
    override fun setNeedClientAuth(need: Boolean) { t().needClientAuth = need }
    override fun getNeedClientAuth() = t().needClientAuth
    override fun setWantClientAuth(want: Boolean) { t().wantClientAuth = want }
    override fun getWantClientAuth() = t().wantClientAuth
    override fun setEnableSessionCreation(flag: Boolean) { t().enableSessionCreation = flag }
    override fun getEnableSessionCreation() = t().enableSessionCreation
}
