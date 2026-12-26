package com.filex.app.core.localsend

import kotlinx.coroutines.flow.updateAndGet
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.webkit.MimeTypeMap
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.teledrive.DriveTasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/** Another LocalSend device on the network. */
data class Peer(
    val ip: String, val port: Int, val https: Boolean, val alias: String, val model: String?, val type: String?, val fingerprint: String,
    val seen: Long = System.currentTimeMillis(),
)

/** A file offered to us. */
data class OfferFile(val id: String, val name: String, val size: Long, val mime: String?, val preview: String?)

/** Someone wants to send us files: the screen asks the user, the server waits for the answer. */
class Offer(val sender: Peer, val files: List<OfferFile>) {
    val answer = CompletableDeferred<Boolean>()
    /** Only text messages: shown, nothing to download. */
    val isText get() = files.all { it.mime?.startsWith("text/") == true && it.preview != null }
}

data class Settings(
    val alias: String,
    val dir: String,
    /** "ask", "favorites", "all" */
    val autoAccept: String = "ask",
    val pin: String = "",
    val favorites: Set<String> = emptySet(),
)

data class HistoryItem(val name: String, val path: String?, val size: Long, val peer: String, val incoming: Boolean, val time: Long)

/**
 * LocalSend (protocol v2) — works with the official LocalSend app on phones and computers.
 *
 *  • Discovery: UDP multicast 224.0.0.167:53317 announcements, plus an HTTP scan of the subnet.
 *  • Receiving: an HTTPS server on 53317 with a self-signed certificate kept in Android Keystore;
 *    its SHA-256 is our fingerprint, so others can recognise this phone.
 *  • Sending: prepare-upload → (they accept) → one upload per file. Transfers are filex tasks.
 */
class LocalSend(context: Context, private val ops: OperationManager) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("localsend", Context.MODE_PRIVATE)
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "LocalSend failed", e) })

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()
    private val _offer = MutableStateFlow<Offer?>(null)
    val offer: StateFlow<Offer?> = _offer.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val historyPrefs by lazy { app.getSharedPreferences("localsend_history", android.content.Context.MODE_PRIVATE) }
    private val _history = MutableStateFlow<List<HistoryItem>>(loadHistory())

    private fun loadHistory(): List<HistoryItem> = runCatching {
        val a = org.json.JSONArray(app.getSharedPreferences("localsend_history", android.content.Context.MODE_PRIVATE).getString("items", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            val path = o.optString("p").ifEmpty { null }
            var size = o.optLong("s")
            // Entries saved by an earlier build for chunked uploads hold an "unlimited" placeholder: use the real file size.
            if (size <= 0L || size >= (1L shl 50)) size = path?.let { File(it) }?.takeIf { it.isFile }?.length() ?: 0L
            HistoryItem(o.getString("n"), path, size, o.optString("f"), o.optBoolean("in"), o.optLong("t"))
        } }
    }.getOrDefault(emptyList())

    private fun saveHistory(l: List<HistoryItem>) {
        val a = org.json.JSONArray()
        l.forEach { h -> a.put(JSONObject().put("n", h.name).put("p", h.path ?: "").put("s", h.size).put("f", h.peer).put("in", h.incoming).put("t", h.time)) }
        historyPrefs.edit().putString("items", a.toString()).apply()
    }
    val history: StateFlow<List<HistoryItem>> = _history.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private var server: ServerSocket? = null
    private var multicast: MulticastSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    private var tls: Pair<SSLContext, String>? = null
    @Volatile private var keyManager: X509ExtendedKeyManager? = null
    val fingerprint: String get() = tls?.second ?: prefs.getString("fp", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("fp", it).apply() }
    private val https get() = tls != null

    var settings: Settings
        get() = Settings(
            prefs.getString("alias", null) ?: defaultAlias(),
            prefs.getString("dir", null) ?: File(StorageRoots.internal, "Download").path,
            prefs.getString("auto", "ask")!!, prefs.getString("pin", "")!!,
            prefs.getStringSet("fav", emptySet())!!.toSet(),
        )
        set(s) { prefs.edit().putString("alias", s.alias).putString("dir", s.dir).putString("auto", s.autoAccept).putString("pin", s.pin).putStringSet("fav", s.favorites).apply() }

    private fun defaultAlias() = "filex · " + (Build.MODEL ?: "Android")

    // ------------------------------------------------------------------ lifecycle

    @Synchronized
    fun start() {
        if (_running.value) return
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "LocalSend failed", e) })
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        lock = wifi.createMulticastLock("filex-localsend").apply { setReferenceCounted(false); acquire() }
        _running.value = true
        scope.launch {
            // Keystore RSA key generation on first run must stay off the main thread.
            if (tls == null) tls = runCatching { tlsContext() }.getOrNull()
            if (tls == null) _status.value = "This phone couldn't set up encryption, so files travel unencrypted. Use a network you trust."
            if (!isActive || !_running.value) return@launch
            launch { serve() }
            launch { listenMulticast() }
            launch {
                // Announce now, again shortly, then every 20 s so devices that join later find us.
                announce(); kotlinx.coroutines.delay(1500); announce()
                while (currentCoroutineContext().isActive) { kotlinx.coroutines.delay(20_000); announce() }
            }
        }
    }

    @Synchronized
    fun stop() {
        _running.value = false
        runCatching { server?.close() }; server = null
        runCatching { multicast?.close() }; multicast = null
        runCatching { lock?.release() }; lock = null
        scope.cancel()
    }

    /**
     * Local networks LocalSend can use: Wi-Fi, this phone's hotspot (ap0 / swlan0 / wlan1…), USB or
     * Ethernet tethering. Mobile data (rmnet, ccmni…) and VPNs are skipped: discovery sent there
     * never reaches the hotspot, which is why devices on our own hotspot weren't found.
     */
    private fun lanInterfaces(): List<NetworkInterface> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && !n.isVirtual &&
                listOf("rmnet", "ccmni", "dummy", "tun", "ppp", "ipsec", "clat", "v4-", "p2p").none { n.name.startsWith(it) } &&
                n.inetAddresses.toList().any { it is Inet4Address && it.isSiteLocalAddress }
        }.sortedBy { n -> when { n.name.startsWith("wlan0") -> 0; n.name.startsWith("wlan") || n.name.startsWith("ap") || n.name.startsWith("swlan") -> 1; else -> 2 } }
    }.getOrDefault(emptyList())

    fun localIp(): String? = lanInterfaces().flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /** All our local IPv4 addresses (one per network), for scanning each subnet. */
    private fun localIps(): List<String> = lanInterfaces().flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress }

    // ------------------------------------------------------------------ device info

    private fun info(announce: Boolean? = null) = JSONObject()
        .put("alias", settings.alias).put("version", "2.1").put("deviceModel", Build.MODEL ?: "Android")
        .put("deviceType", "mobile").put("fingerprint", fingerprint).put("port", PORT)
        .put("protocol", if (https) "https" else "http").put("download", false)
        .apply { if (announce != null) { put("announce", announce); put("announcement", announce) } } // v2.1 + older apps

    private fun peerFrom(o: JSONObject, ip: String) = Peer(
        ip, o.optInt("port", PORT), o.optString("protocol", "https") == "https", o.optString("alias", ip),
        o.optString("deviceModel").ifBlank { null }, o.optString("deviceType").ifBlank { null }, o.optString("fingerprint"),
    )

    private fun upsert(p: Peer) {
        if (p.fingerprint == fingerprint) return
        // A device that proved who it is over an encrypted connection doesn't suddenly go without: somebody is posing as it.
        if (!p.https && p.fingerprint.lowercase() in proven()) return
        _peers.update { l ->
            // Anyone on the network can announce any number of devices: the list has an end.
            (l.filterNot { it.fingerprint == p.fingerprint || it.ip == p.ip }.sortedByDescending { it.seen }.take(99) + p).sortedBy { it.alias.lowercase() }
        }
    }

    /** Fingerprints of devices whose certificate matched at least once: from then on it always has to. */
    private fun proven(): Set<String> = prefs.getStringSet("proven", emptySet()).orEmpty()

    @Synchronized
    private fun nowProven(fp: String) {
        val f = fp.lowercase()
        val known = proven()
        if (f !in known) prefs.edit().putStringSet("proven", (known.toList().takeLast(499) + f).toSet()).apply()
    }

    // ------------------------------------------------------------------ discovery

    private suspend fun listenMulticast() {
        try {
            val s = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
            multicast = s
            // Join the group on every local network, not just the default one.
            val group = InetSocketAddress(InetAddress.getByName(GROUP), PORT)
            val nets = lanInterfaces()
            nets.forEach { n -> runCatching { s.joinGroup(group, n) } }
            if (nets.isEmpty()) runCatching { s.joinGroup(InetAddress.getByName(GROUP)) }
            val buf = ByteArray(8192)
            while (currentCoroutineContext().isActive) {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val ip = p.address.hostAddress ?: continue
                val o = runCatching { JSONObject(String(p.data, 0, p.length)) }.getOrNull() ?: continue
                val peer = peerFrom(o, ip)
                if (peer.fingerprint == fingerprint) continue
                upsert(peer)
                // Answer announcements so they see us too: HTTP register, else a UDP reply.
                if (o.optBoolean("announce", false) || o.optBoolean("announcement", false)) scope.launch {
                    val ok = runCatching { register(peer) }.isSuccess
                    if (!ok) sendMulticast(info(false))
                }
            }
        } catch (e: Exception) {
            if (_running.value) _status.value = "Discovery stopped: ${e.message}"
        }
    }

    /** Sends on every local network (hotspot included), so every LocalSend nearby hears it. */
    private fun sendMulticast(o: JSONObject) {
        val data = o.toString().toByteArray()
        val nets = lanInterfaces()
        if (nets.isEmpty()) runCatching { MulticastSocket().use { it.send(DatagramPacket(data, data.size, InetAddress.getByName(GROUP), PORT)) } }
        nets.forEach { n ->
            runCatching {
                MulticastSocket().use { s ->
                    s.networkInterface = n
                    s.timeToLive = 1
                    s.send(DatagramPacket(data, data.size, InetAddress.getByName(GROUP), PORT))
                }
            }
        }
    }

    /** Says "I'm here" on the network. */
    fun announce() { scope.launch { sendMulticast(info(true)) } }

    /** Also asks every address of the local /24 network directly (works where multicast is blocked). */
    fun scan() {
        announce()
        val mine = localIps()
        if (mine.isEmpty() || _scanning.value) return
        _scanning.value = true
        scope.launch {
          try {
            mine.flatMap { ip -> val base = ip.substringBeforeLast('.'); (1..254).map { n -> "$base.$n" } }.filter { it !in mine }.distinct().chunked(48).forEach { batch ->
                batch.map { host ->
                    launch {
                        for (https in listOf(true, false)) {
                            val ok = runCatching {
                                hello(Peer(host, PORT, https, host, null, null, ""), 700)?.let { upsert(it.copy(https = https)) }
                            }.isSuccess
                            if (ok) break
                        }
                    }
                }.forEach { it.join() }
            }
          } finally { _scanning.value = false }
        }
    }

    /** Adds a device by its IP (for networks where discovery doesn't work). Returns it, or null. */
    suspend fun addByIp(ip: String): Peer? = withContext(Dispatchers.IO) {
        for (https in listOf(true, false)) {
            val found = runCatching { hello(Peer(ip, PORT, https, ip, null, null, ""), 2500)?.copy(https = https) }.getOrNull()
            if (found != null) { upsert(found); return@withContext found }
        }
        null
    }

    private fun register(p: Peer) {
        hello(p, 3000)?.let { upsert(it) } ?: throw java.io.IOException("${p.ip} didn't answer")
    }

    /** Introduces this phone to [p] and returns what it says about itself; null when it isn't LocalSend. The connection is always closed. */
    private fun hello(p: Peer, timeout: Int): Peer? {
        val c = connection(p, "/api/localsend/v2/register", timeout)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(info().toString().toByteArray()) }
            return if (c.responseCode == 200) peerFrom(JSONObject(c.smallBody()), p.ip) else null
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------ HTTP(S) client

    private fun connection(p: Peer, path: String, timeout: Int): HttpURLConnection {
        val c = URL("${if (p.https) "https" else "http"}://${p.ip}:${p.port}$path").openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = maxOf(timeout, 5000)
        // Another device can't send this phone (and the files) on to somewhere else.
        c.instanceFollowRedirects = false
        if (c is HttpsURLConnection) {
            // LocalSend devices use self-signed certificates; we check the fingerprint instead.
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                    val fp = chain?.firstOrNull()?.encoded?.let(::sha256) ?: return
                    if (p.fingerprint.length != 64) return
                    if (fp.equals(p.fingerprint, true)) { nowProven(fp); return }
                    // Some LocalSend versions announce another kind of fingerprint, so one that never matched can't be
                    // held against a device. One that did match before, or a favourite, has to: this is somebody else.
                    if (p.fingerprint.lowercase() in proven() || p.fingerprint in settings.favorites) {
                        throw java.security.cert.CertificateException("this isn't the ${p.alias} filex knows: another device answers in its place")
                    }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            // Official LocalSend asks for our certificate too (it identifies the sender by its fingerprint).
            if (keyManager == null) tls = tls ?: runCatching { tlsContext() }.getOrNull()
            val sc = SSLContext.getInstance("TLS").apply { init(keyManager?.let { arrayOf<KeyManager>(it) }, arrayOf<TrustManager>(trust), SecureRandom()) }
            c.sslSocketFactory = sc.socketFactory
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        return c
    }

    class PinRequired : Exception("PIN required")

    /** A message typed in "Send text" (cached as "Message …txt") that is short enough to travel as a message. */
    private fun isShortMessage(f: File) =
        f.isFile && f.extension == "txt" && f.name.startsWith("Message ") && f.parentFile?.name == "localsend" && f.length() in 1..MESSAGE_MAX_BYTES

    /** What a send really came to. [pin]: the receiver wants a PIN. [error]: nothing was sent, and why. */
    data class SendResult(val sent: Int = 0, val failed: Int = 0, val skipped: Int = 0, val pin: Boolean = false, val error: String? = null)

    /**
     * Sends files to [p] as a task. [pin] if the receiver set one. [onPin] is called (on the task's
     * thread) when a PIN is needed or was wrong; it returns the PIN to try, or null to stop.
     */
    fun send(p: Peer, files: List<File>, pin: String? = null, onDone: (SendResult) -> Unit = {}): Long {
        val list = files.flatMap { f ->
            if (f.isDirectory) com.filex.app.util.FileTrees.walk(f).filter { it.isFile }.map { it to "${f.name}/${it.relativeTo(f).path}" } else listOf(f to f.name)
        }
        val title = if (list.size == 1) list[0].first.name else "${list.size} files"
        return ops.custom(OpKind.SEND, "$title to ${p.alias}", p.alias, origin = "localsend") {
            var told = false
            fun tell(r: SendResult) { if (!told) { told = true; onDone(r) } }
            try { sendTo(this, p, list, pin, ::tell) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // The screen that's waiting for an answer gets one, whatever went wrong.
                val why = generateSequence<Throwable>(e) { it.cause }.firstOrNull { it is java.security.cert.CertificateException }?.message ?: e.message ?: "Couldn't send"
                tell(SendResult(error = why))
                throw if (why == e.message) e else java.io.IOException(why, e)
            }
        }
    }

    private suspend fun sendTo(task: TaskContext, p: Peer, list: List<Pair<File, String>>, pin: String?, onDone: (SendResult) -> Unit) = with(task) {
        run {
            setTotals(list.size, list.sumOf { it.first.length() })
            status("Waiting for ${p.alias} to accept…")
            val ids = list.map { UUID.randomUUID().toString() }
            val filesJson = JSONObject()
            // A short typed message goes as a message (the receiver shows it with a Copy button); only a long one travels as a .txt file.
            val asMessage = list.isNotEmpty() && list.all { (f, _) -> isShortMessage(f) }
            val texts = if (asMessage) list.map { it.first.readText() } else emptyList()
            list.forEachIndexed { i, (f, name) ->
                val o = JSONObject().put("id", ids[i]).put("fileName", name).put("size", f.length())
                    .put("fileType", MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream")
                if (asMessage) o.put("preview", texts[i])
                filesJson.put(ids[i], o)
            }
            val body = JSONObject().put("info", info()).put("files", filesJson).toString().toByteArray()
            val c = connection(p, "/api/localsend/v2/prepare-upload" + (pin?.let { "?pin=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), 5000)
            c.readTimeout = 120_000 // they have up to two minutes to tap Accept
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body) }
            val (code, resp) = try { c.responseCode to runCatching { c.smallBody() }.getOrNull() } finally { c.disconnect() }
            when (code) {
                200 -> Unit
                204 -> {
                    if (asMessage) {
                        list.forEach { (f, name) -> addHistory(HistoryItem(name, f.path, f.length(), p.alias, false, System.currentTimeMillis())); step(name) }
                        onDone(SendResult(sent = list.size))
                    } else onDone(SendResult(error = "The other device didn't accept the files"))
                    return@with
                }
                401 -> { onDone(SendResult(pin = true)); throw PinRequired() }
                403 -> { onDone(SendResult(error = "${p.alias} declined")); throw java.io.IOException("${p.alias} declined") }
                409 -> { onDone(SendResult(error = "${p.alias} is busy with another transfer")); throw java.io.IOException("${p.alias} is busy with another transfer") }
                429 -> throw java.io.IOException("Too many requests, try again shortly")
                else -> throw java.io.IOException("${p.alias} answered $code")
            }
            val json = JSONObject(resp ?: "{}")
            val session = json.getString("sessionId")
            val tokens = json.getJSONObject("files")
            var sent = 0; var failed = 0; var skipped = 0
            try {
                list.forEachIndexed { i, (f, name) ->
                    currentCoroutineContext().ensureActive()
                    val token = tokens.optString(ids[i]).ifEmpty { null } ?: run { skipped++; step(name); return@forEachIndexed } // they skipped it
                    status(name)
                    val u = connection(p, "/api/localsend/v2/upload?sessionId=$session&fileId=${ids[i]}&token=$token", 5000)
                    u.readTimeout = 60_000
                    u.requestMethod = "POST"; u.doOutput = true
                    u.setFixedLengthStreamingMode(f.length())
                    u.setRequestProperty("Content-Type", "application/octet-stream")
                    val uc = try {
                      u.outputStream.use { out ->
                        f.inputStream().use { input ->
                            val buf = ByteArray(256 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); progressBytes(n.toLong())
                            }
                        }
                      }
                      u.responseCode
                    } finally { u.disconnect() }
                    if (uc !in 200..299) { failed++; warn("$name: ${p.alias} answered $uc") }
                    else { sent++; addHistory(HistoryItem(name, f.path, f.length(), p.alias, false, System.currentTimeMillis())) }
                    step(name)
                }
                onDone(SendResult(sent, failed, skipped))
            } catch (e: CancellationException) {
                runCatching { connection(p, "/api/localsend/v2/cancel?sessionId=$session", 2000).apply { requestMethod = "POST"; responseCode; disconnect() } }
                throw e
            }
        }
    }

    // ------------------------------------------------------------------ server

    private class Receive(val id: String, val sender: Peer, val files: Map<String, OfferFile>, val tokens: Map<String, String>) {
        val done = HashSet<String>()
        /** Files whose upload has begun: each token works once, so a repeated request can't write a file again. */
        private val begun = HashSet<String>()
        fun begin(fileId: String): Boolean = synchronized(this) { begun.add(fileId) }
        @Volatile var task: TaskContext? = null
        val ready = CompletableDeferred<Unit>()
        /** When something last arrived. */
        @Volatile var alive = android.os.SystemClock.elapsedRealtime()
        var job: Job? = null
        val finished = CompletableDeferred<Unit>()
        @Volatile var cancelled = false
    }

    @Volatile private var active: Receive? = null
    /** One offer at a time, from the first question until its transfer is set up. */
    private val preparing = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pinGuard = com.filex.app.core.net.share.LoginGuard()
    private val connections = java.util.concurrent.atomic.AtomicInteger(0)
    private val saveLock = Any()

    private suspend fun serve() {
        try {
            val s = tls?.first?.serverSocketFactory?.createServerSocket() ?: ServerSocket()
            s.reuseAddress = true
            // Ask senders for their certificate (official LocalSend sends one): it proves who a "favourite" really is.
            (s as? javax.net.ssl.SSLServerSocket)?.wantClientAuth = true
            s.bind(InetSocketAddress(PORT))
            server = s
            while (currentCoroutineContext().isActive) {
                val sock = s.accept()
                // Enough for several devices at once; a flood can't use up the phone's memory and threads.
                if (connections.incrementAndGet() > 32) { connections.decrementAndGet(); runCatching { sock.close() }; continue }
                scope.launch { try { runCatching { handle(sock) } } finally { connections.decrementAndGet(); runCatching { sock.close() } } }
            }
        } catch (e: Exception) {
            if (_running.value) _status.value = "Can't receive: ${e.message} (is another LocalSend app open?)"
        }
    }

    private class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val input: InputStream)

    private fun readRequest(input: InputStream): Request? {
        val line = readLine(input) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        var count = 0
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            if (++count > 100) return null // no real client sends this many headers
            val i = h.indexOf(':'); if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
        }
        val target = parts[1]
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return Request(parts[0], target.substringBefore('?'), query, headers, input)
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    /** True when the sender streams the body in pieces (official LocalSend does this for files) instead of giving a length. */
    private fun Request.chunked() = headers["transfer-encoding"]?.contains("chunked", true) == true

    /** Decodes a "Transfer-Encoding: chunked" body: hex size line, data, CRLF … ending with a 0 size. */
    private inner class ChunkedInput(private val src: InputStream) : InputStream() {
        private var left = 0L
        private var started = false
        private var eof = false
        private fun ready(): Boolean {
            if (eof) return false
            if (left > 0) return true
            var line = readLine(src) ?: run { eof = true; return false }
            if (started && line.isEmpty()) line = readLine(src) ?: run { eof = true; return false }
            started = true
            left = line.substringBefore(';').trim().toLongOrNull(16) ?: throw java.io.IOException("Bad chunk")
            if (left == 0L) {
                while (true) { val t = readLine(src) ?: break; if (t.isEmpty()) break } // trailers
                eof = true; return false
            }
            return true
        }
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!ready()) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) { eof = true; return -1 }
            left -= n
            return n
        }
    }

    private fun body(r: Request, max: Int = 4 * 1024 * 1024): String {
        if (r.chunked()) {
            // Read at most max + 1 bytes: a device on the network sending an endless body can't fill the memory.
            val input = ChunkedInput(r.input)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) throw java.io.IOException("Too big")
            }
            return out.toString("UTF-8")
        }
        val len = r.headers["content-length"]?.toIntOrNull() ?: 0
        if (len > max) throw java.io.IOException("Too big")
        val b = ByteArray(len); var off = 0
        while (off < len) { val n = r.input.read(b, off, len - off); if (n < 0) break; off += n }
        return String(b, 0, off)
    }

    private fun respond(out: OutputStream, code: Int, json: JSONObject? = null) {
        val text = json?.toString()?.toByteArray() ?: ByteArray(0)
        val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 409 -> "Conflict"; 429 -> "Too Many Requests"; else -> "Error" }
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(text); out.flush()
    }

    private suspend fun handle(sock: Socket) {
        sock.soTimeout = 10_000
        if (sock is SSLSocket) sock.startHandshake()
        val input = BufferedInputStream(sock.getInputStream(), 64 * 1024)
        val out = sock.getOutputStream()
        val r = readRequest(input) ?: return
        sock.soTimeout = 60_000
        val ip = sock.inetAddress.hostAddress ?: ""
        // The fingerprint of the certificate the sender actually proved it holds (not the one it claims in JSON).
        val proven = (sock as? SSLSocket)?.let { s -> runCatching { sha256(s.session.peerCertificates[0].encoded) }.getOrNull() }
        val path = r.path.replace("/v1/", "/v2/")
        when {
            path == "/api/localsend/v2/info" -> respond(out, 200, info())
            path == "/api/localsend/v2/register" && r.method == "POST" -> {
                runCatching { upsert(peerFrom(JSONObject(body(r)), ip)) }
                respond(out, 200, info())
            }
            path == "/api/localsend/v2/prepare-upload" && r.method == "POST" -> prepare(r, ip, out, proven)
            path == "/api/localsend/v2/upload" && r.method == "POST" -> upload(r, out)
            path == "/api/localsend/v2/cancel" && r.method == "POST" -> {
                active?.let { a ->
                    if (r.query["sessionId"] == a.id) { a.cancelled = true; a.finished.complete(Unit); active = null }
                }
                respond(out, 200)
            }
            else -> respond(out, 400)
        }
    }

    private suspend fun prepare(r: Request, ip: String, out: OutputStream, proven: String?) {
        val s = settings
        if (s.pin.isNotEmpty()) {
            val from = runCatching { InetAddress.getByName(ip) }.getOrNull()
            // After a few wrong ones this device waits, right PIN or not: four digits are guessed in no time otherwise.
            if (pinGuard.locked(from)) { body(r); respond(out, 429); return }
            val given = r.query["pin"]
            if (!com.filex.app.core.net.share.sameSecret(given, s.pin)) {
                // Asking without a PIN is how a sender finds out that one is needed.
                if (!given.isNullOrEmpty()) pinGuard.failed(from)
                body(r); respond(out, 401); return
            }
            pinGuard.succeeded(from)
        }
        if (active != null || !preparing.compareAndSet(false, true)) { body(r); respond(out, 409); return }
        try { ask(r, ip, out, proven, s) } finally { preparing.set(false) }
    }

    private suspend fun ask(r: Request, ip: String, out: OutputStream, proven: String?, s: Settings) {
        val json = JSONObject(body(r))
        val sender = peerFrom(json.getJSONObject("info"), ip)
        upsert(sender)
        val fj = json.getJSONObject("files")
        val files = fj.keys().asSequence().map { k ->
            val o = fj.getJSONObject(k)
            OfferFile(o.optString("id", k), o.optString("fileName", k), o.optLong("size").coerceIn(0L, 1L shl 50), o.optString("fileType").ifBlank { null }, o.optString("preview").ifBlank { null })
        }.toList()
        val offer = Offer(sender, files)
        // A favourite is only trusted when its certificate matches; anyone can type a fingerprint into a request.
        val auto = s.autoAccept == "all" || (s.autoAccept == "favorites" && proven != null &&
            proven.equals(sender.fingerprint, true) && sender.fingerprint in s.favorites)
        val accepted = if (auto && !offer.isText) true else {
            _offer.value = offer
            val a = withTimeoutOrNull(110_000) { offer.answer.await() } ?: false
            if (_offer.value === offer) _offer.value = null
            a
        }
        if (!accepted) { respond(out, 403); return }
        if (offer.isText) { respond(out, 204); return } // the message was shown; nothing to download
        val session = Receive(UUID.randomUUID().toString(), sender, files.associateBy { it.id }, files.associate { it.id to UUID.randomUUID().toString() })
        active = session
        // The whole incoming transfer is one filex task (progress, notification, cancel).
        session.job = scope.launch {
            val id = ops.custom(OpKind.RECEIVE, "${files.size} file${if (files.size == 1) "" else "s"} from ${sender.alias}", s.dir, origin = "localsend") {
                setTotals(files.size, files.sumOf { it.size })
                session.task = this
                session.ready.complete(Unit)
                try {
                    // A sender that left without a word would keep this phone "busy" for good.
                    while (withTimeoutOrNull(5_000) { session.finished.await() } == null) {
                        if (android.os.SystemClock.elapsedRealtime() - session.alive > 120_000) {
                            session.cancelled = true
                            throw java.io.IOException("${sender.alias} stopped sending")
                        }
                    }
                } catch (e: CancellationException) { session.cancelled = true; throw e } finally { touched(s.dir) }
                if (session.cancelled) throw java.io.IOException("${sender.alias} cancelled the transfer")
            }
            // Session over (or cancelled): free the slot.
            ops.tasks.collect { l -> if (l.none { it.id == id && it.isActive }) { if (active === session) active = null; this.coroutineContext.cancel() } }
        }
        // The files may start coming the moment this is answered: their task has to be there by then.
        withTimeoutOrNull(5_000) { session.ready.await() }
        respond(out, 200, JSONObject().put("sessionId", session.id).put("files", JSONObject(session.tokens)))
    }

    private fun upload(r: Request, out: OutputStream) {
        val a = active
        val fileId = r.query["fileId"]
        if (a == null || r.query["sessionId"] != a.id || fileId == null || a.tokens[fileId] != r.query["token"]) { respond(out, 403); return }
        val f = a.files[fileId] ?: run { respond(out, 403); return }
        if (a.cancelled || !a.begin(fileId)) { respond(out, 409); return }
        a.alive = android.os.SystemClock.elapsedRealtime()
        val dir = File(settings.dir).apply { mkdirs() }
        // Folders come as "Folder/sub/file.ext": keep the structure, never step outside the folder.
        val rel = f.name.replace('\\', '/').split('/').map { it.filterNot { c -> c.isISOControl() }.trim() }.filter { it.isNotEmpty() && it != ".." && it != "." }
            .map { com.filex.app.util.FileNames.fit(it) } // 255 bytes per name: long Chinese or emoji names are fitted
        val parent = rel.dropLast(1).fold(dir) { d, s -> File(d, s) }
        val name = rel.lastOrNull() ?: "file"
        // Not into the vault or the recycle bin, and not through a link to somewhere else.
        val inside = runCatching {
            val top = dir.canonicalPath
            parent.canonicalPath.let { it == top || it.startsWith("$top/") } && !com.filex.app.core.fs.PrivatePlaces.isPrivate(File(parent.canonicalPath, name).path)
        }.getOrDefault(false)
        if (!inside) {
            a.task?.warn("$name: not saved, it was meant for a folder that's off limits")
            synchronized(a) { a.done += fileId; if (a.done.size >= a.files.size) a.finished.complete(Unit) }
            respond(out, 403)
            return
        }
        parent.mkdirs()
        // Its own temporary name: two files called the same can arrive at once.
        val part = File(parent, ".${com.filex.app.util.FileNames.fit(name, 150)}.${System.nanoTime()}.filex-part")
        // Official LocalSend streams files "chunked" (no length up front). Reading that raw used to save the
        // chunk markers inside the file, which is what broke received pictures and PDFs.
        val chunked = r.chunked()
        val src: InputStream = if (chunked) ChunkedInput(r.input) else r.input
        val len = if (chunked) Long.MAX_VALUE else r.headers["content-length"]?.toLongOrNull() ?: f.size
        var ok = false
        var written = 0L
        try {
            // Room first: the size was announced with the offer.
            val room = parent.usableSpace
            if (f.size > 0 && room > 0 && f.size > room - com.filex.app.core.fs.SpaceGuard.RESERVE) {
                throw java.io.IOException("Not enough space: needs ${com.filex.app.util.Format.size(f.size)}, only ${com.filex.app.util.Format.size(room)} free")
            }
            // No size announced: nothing up front could check the space, so it stops before the storage fills.
            val guard = com.filex.app.core.fs.SpaceGuard { parent.usableSpace }
            FileOutputStream(part).use { o ->
                val buf = ByteArray(256 * 1024)
                var left = len
                while (left > 0) {
                    if (a.cancelled) throw java.io.IOException("Cancelled")
                    val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    o.write(buf, 0, n); left -= n; written += n
                    a.alive = android.os.SystemClock.elapsedRealtime()
                    a.task?.progressBytes(n.toLong())
                    // Never more than announced: the rest could only fill this phone.
                    if (f.size > 0 && written > f.size) throw java.io.IOException("The other device sent more than it announced")
                    if (f.size == 0L) guard.wrote(n.toLong())
                }
                if (!chunked && left > 0) throw java.io.IOException("Connection lost")
                if (f.size > 0 && written != f.size) throw java.io.IOException("Incomplete: got ${written} of ${f.size} bytes")
                o.fd.sync()
            }
            // The free name is chosen and taken in one go.
            val target = synchronized(saveLock) {
                DriveTasks.freeName(parent, name).also { if (!part.renameTo(it)) throw java.io.IOException("Couldn't save ${it.name}") }
            }
            ok = true
            android.media.MediaScannerConnection.scanFile(app, arrayOf(target.path), null, null)
            // The bytes really received (for a chunked upload [len] is only an "unlimited" placeholder).
            addHistory(HistoryItem(target.name, target.path, written, a.sender.alias, true, System.currentTimeMillis()))
            a.task?.step(target.name)
            respond(out, 200)
        } catch (e: Exception) {
            part.delete()
            a.task?.warn("${f.name}: ${e.message}")
            runCatching { respond(out, 500) }
        } finally {
            synchronized(a) {
                a.done += fileId
                a.alive = android.os.SystemClock.elapsedRealtime()
                if (a.done.size >= a.files.size) a.finished.complete(Unit)
            }
            if (!ok && a.cancelled) a.finished.complete(Unit)
        }
    }

    // ------------------------------------------------------------------ history

    private fun addHistory(h: HistoryItem) { saveHistory(_history.updateAndGet { (listOf(h) + it).take(200) }) }
    fun clearHistory() { _history.value = emptyList(); saveHistory(emptyList()) }
    fun removeHistory(h: HistoryItem) { saveHistory(_history.updateAndGet { it - h }) }

    fun answer(offer: Offer, accept: Boolean) { offer.answer.complete(accept); if (_offer.value === offer) _offer.value = null }

    // ------------------------------------------------------------------ certificate

    /** Self-signed RSA certificate in Android Keystore (the private key never leaves it). */
    private fun tlsContext(): Pair<SSLContext, String> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            g.initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(false)
                    .setCertificateSubject(X500Principal("CN=LocalSend User"))
                    .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
                    .setCertificateNotBefore(Date(System.currentTimeMillis() - 86_400_000L))
                    .setCertificateNotAfter(Date(System.currentTimeMillis() + 3650L * 86_400_000L))
                    .build(),
            )
            g.generateKeyPair()
        }
        val cert = ks.getCertificate(ALIAS) as X509Certificate
        val key = ks.getKey(ALIAS, null) as PrivateKey
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?) = ALIAS
            override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) = ALIAS
            override fun getCertificateChain(alias: String?) = arrayOf(cert)
            override fun getPrivateKey(alias: String?) = key
        }
        keyManager = km
        val sc = SSLContext.getInstance("TLS")
        // Senders' certificates are self-signed: accept any (fingerprints are checked where trust matters).
        val anyClient = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        sc.init(arrayOf<KeyManager>(km), arrayOf<javax.net.ssl.TrustManager>(anyClient), SecureRandom())
        return sc to sha256(cert.encoded)
    }

    companion object {
        const val MESSAGE_MAX_BYTES = 16 * 1024L
        const val PORT = 53317
        const val GROUP = "224.0.0.167"
        private const val ALIAS = "filex_localsend_tls"
        /** Replies from other devices are small JSON: never read more than 1 MB from one (a misbehaving one can't fill memory). */
    private fun java.net.HttpURLConnection.smallBody(): String {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        inputStream.use { input ->
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
                if (buf.size() > 1 shl 20) throw java.io.IOException("The other device sent too much")
            }
        }
        return buf.toString("UTF-8")
    }

    fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}
