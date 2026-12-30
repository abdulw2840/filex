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
import com.filex.app.util.PlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

/** A file offered to us. */
data class OfferFile(val id: String, val name: String, val size: Long, val mime: String?, val preview: String?)

/**
 * Someone wants to send us files: the app asks the user (or a notification does), the server waits for the answer.
 * [doubtful]: it uses the fingerprint of a device this phone knows, but didn't prove that it is that device.
 */
class Offer(val sender: Peer, val files: List<OfferFile>, val doubtful: Boolean = false) {
    val id: String = UUID.randomUUID().toString()
    val answer = CompletableDeferred<Boolean>()
    /** Only text messages: shown, nothing to download. */
    val isText get() = files.isNotEmpty() && files.all { it.mime?.startsWith("text/") == true && it.preview != null }
}

/** The question that's open right now, if any. Apart from [LocalSend], so any screen can watch it without setting LocalSend up. */
object Offers {
    internal val current = MutableStateFlow<Offer?>(null)
    val open: StateFlow<Offer?> = current.asStateFlow()
    /** filex is on the screen: its dialog asks. Otherwise a notification does (see [LocalSendService]). */
    val onScreen = MutableStateFlow(false)
    fun answer(offer: Offer, accept: Boolean) { offer.answer.complete(accept); current.compareAndSet(offer, null) }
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
    @Volatile private var scope = newScope()
    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "LocalSend failed", e) })

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()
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
    /** Connections being answered right now: turning receiving off closes them too. */
    private val sockets: MutableSet<Socket> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    @Volatile private var tls: Pair<SSLContext, String>? = null
    @Volatile private var keyManager: X509ExtendedKeyManager? = null
    private val tlsLock = Any()
    /** Whether the running server encrypts; null while it's off. What other devices are told is what it really does. */
    @Volatile private var serving: Boolean? = null
    private val _encrypted = MutableStateFlow(true)
    /** False: this phone couldn't set up encryption, so whatever it receives travels in the clear. */
    val encrypted: StateFlow<Boolean> = _encrypted.asStateFlow()
    private val _identity = MutableStateFlow(prefs.getString("cert", null).orEmpty())
    /** This phone's fingerprint as other devices see it; "" until it's known (made on the first start). */
    val identity: StateFlow<String> = _identity.asStateFlow()

    /** The encryption set-up, made once. Off the main thread: the first time, the phone's key store makes a key. */
    private fun ensureTls(): Pair<SSLContext, String>? = synchronized(tlsLock) {
        tls ?: runCatching { tlsContext() }.getOrNull()?.also {
            tls = it
            _identity.value = it.second
            prefs.edit().putString("cert", it.second).apply()
        }
    }

    private val https get() = serving ?: (tls != null)
    /** The certificate's fingerprint, or (without encryption) a made-up one that stays the same. */
    private val fingerprint: String get() = (if (https) tls?.second else null)
        ?: prefs.getString("fp", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("fp", it).apply() }

    var settings: Settings
        get() = Settings(
            prefs.getString("alias", null) ?: defaultAlias(),
            prefs.getString("dir", null) ?: File(StorageRoots.internal, "Download").path,
            prefs.getString("auto", "ask")!!, prefs.getString("pin", "")!!,
            prefs.getStringSet("fav", emptySet())!!.map(Fingerprints::norm).toSet(),
        )
        set(s) {
            prefs.edit().putString("alias", s.alias).putString("dir", s.dir).putString("auto", s.autoAccept).putString("pin", s.pin)
                .putStringSet("fav", s.favorites.map(Fingerprints::norm).toSet()).apply()
        }

    private fun defaultAlias() = "filex · " + (Build.MODEL ?: "Android")

    // ------------------------------------------------------------------ lifecycle

    @Synchronized
    fun start() {
        if (_running.value) return
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        lock = runCatching { wifi.createMulticastLock("filex-localsend").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        _status.value = null
        _running.value = true
        val mine = newScope()
        scope = mine
        mine.launch {
            // Making the key on the first run must stay off the main thread.
            val t = ensureTls()
            synchronized(this@LocalSend) {
                if (!mine.isActive || !_running.value) return@launch
                serving = t != null
            }
            _encrypted.value = t != null
            if (t == null) _status.value = "This phone couldn't set up encryption, so files travel unencrypted. Use a network you trust."
            launch { serve(t?.first) }
            launch { listenMulticast() }
            launch {
                // Announce now, again shortly, then every 20 s so devices that join later find us.
                sendMulticast(info(true)); delay(1500); sendMulticast(info(true))
                while (currentCoroutineContext().isActive) { delay(20_000); listenEverywhere(); sendMulticast(info(true)) }
            }
        }
    }

    /** Off means off: nobody is answered, nothing half-received stays, and the next start begins clean. */
    @Synchronized
    fun stop() {
        _running.value = false
        serving = null
        runCatching { server?.close() }; server = null
        runCatching { multicast?.close() }; multicast = null
        runCatching { lock?.release() }; lock = null
        Offers.current.value?.answer?.complete(false)
        Offers.current.value = null
        active?.let { end(it, "Receiving was turned off") }
        preparing.set(null)
        scope.cancel()
        // Looking for devices and sending also work with receiving off.
        scope = newScope()
        // After the scope: a connection accepted a moment ago is either here or sees that it's cancelled.
        sockets.forEach { runCatching { it.close() } }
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

    /** True when [a] is on one of this phone's own local networks (and isn't the phone itself). */
    private fun nearby(a: InetAddress): Boolean = a is Inet4Address && lanInterfaces().flatMap { it.interfaceAddresses }.any { own ->
        own.address is Inet4Address && own.address != a && sameNetwork(own.address.address, a.address, own.networkPrefixLength.toInt())
    }

    // ------------------------------------------------------------------ device info

    private fun info(announce: Boolean? = null) = JSONObject()
        .put("alias", settings.alias).put("version", "2.1").put("deviceModel", Build.MODEL ?: "Android")
        .put("deviceType", "mobile").put("fingerprint", fingerprint).put("port", PORT)
        .put("protocol", if (https) "https" else "http").put("download", false)
        .apply { if (announce != null) { put("announce", announce); put("announcement", announce) } } // v2.1 + older apps

    private fun peerFrom(o: JSONObject, ip: String) = Peer(
        ip, o.optInt("port", PORT), o.optString("protocol", "https") == "https", PlainText.line(o.optString("alias"), 60).ifEmpty { ip },
        PlainText.line(o.optString("deviceModel"), 40).ifEmpty { null }, o.optString("deviceType").ifBlank { null }, o.optString("fingerprint").trim().take(128),
    )

    private val book = PeerBook(::known)

    /** Puts [p] in the list; false when it isn't believed (see [PeerBook]). */
    private fun add(p: Peer): Boolean {
        if (Fingerprints.same(p.fingerprint, fingerprint)) return false
        var taken = false
        _peers.update { l -> val n = book.add(l, p); taken = n != null; n ?: l }
        // While the real one is there, somebody else using its name is no reason to forget what it proved.
        if (!taken && known(p.fingerprint)) { if (_peers.value.none { it.verified && Fingerprints.same(it.fingerprint, p.fingerprint) }) _refused.value = p }
        else if (p.verified && Fingerprints.same(_refused.value?.fingerprint, p.fingerprint)) _refused.value = null
        return taken
    }

    private val _refused = MutableStateFlow<Peer?>(null)
    /** Something that uses the fingerprint of a device filex knows, without proving it: not in the list, and the screen says why. */
    val refused: StateFlow<Peer?> = _refused.asStateFlow()

    /** The user says [p] is all right (encryption turned off there, say): what filex knew about it is forgotten. */
    @Synchronized
    fun forget(p: Peer) {
        val f = Fingerprints.norm(p.fingerprint)
        prefs.edit().putStringSet("proven", proven().filterNot { Fingerprints.norm(it) == f }.toSet()).apply()
        settings = settings.let { it.copy(favorites = it.favorites - f) }
        _refused.value = null
        scope.launch { ask(p) }
    }

    /** Devices that always have to show their own certificate: favourites, and those used before with one that matched. */
    private fun known(fp: String): Boolean = Fingerprints.holds(proven(), fp) || Fingerprints.holds(settings.favorites, fp)

    private fun proven(): Set<String> = prefs.getStringSet("proven", emptySet()).orEmpty()

    /**
     * Files went to or came from the device with this certificate: from now on it always has to show it. Only then, not
     * for every device that says hello, or somebody could fill the list with made-up ones.
     */
    @Synchronized
    private fun nowProven(fp: String) {
        val f = Fingerprints.norm(fp)
        val known = proven()
        if (f !in known) prefs.edit().putStringSet("proven", (known.toList().takeLast(499) + f).toSet()).apply()
    }

    // ------------------------------------------------------------------ discovery

    /** Announcements that get an answer, and how many devices are called at the same time because of them. */
    private val gate = ReplyGate()
    private val calls = Semaphore(6)

    /** Hears announcements on every network there is now: Wi-Fi or the hotspot may have come on after filex started listening. False: there's none. */
    private fun listenEverywhere(): Boolean {
        val s = multicast ?: return false
        val nets = lanInterfaces()
        val group = InetSocketAddress(InetAddress.getByName(GROUP), PORT)
        // Where it listens already this fails, and nothing changes.
        nets.forEach { n -> runCatching { s.joinGroup(group, n) } }
        return nets.isNotEmpty()
    }

    private suspend fun listenMulticast() {
        try {
            val s = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
            if (!taken { multicast = s }) { s.close(); return }
            // Join the group on every local network, not just the default one.
            if (!listenEverywhere()) runCatching { s.joinGroup(InetAddress.getByName(GROUP)) }
            val buf = ByteArray(8192)
            val here = CoroutineScope(currentCoroutineContext())
            while (here.isActive) {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val ip = p.address.hostAddress ?: continue
                val o = runCatching { JSONObject(String(p.data, 0, p.length)) }.getOrNull() ?: continue
                val peer = peerFrom(o, ip)
                if (Fingerprints.same(peer.fingerprint, fingerprint)) continue
                // Anyone can write any sender on a packet: only this phone's own networks count, never an address elsewhere.
                if (peer.port !in 1024..65535 || !nearby(p.address)) continue
                add(peer)
                // Answer announcements so they see us too: directly, else with an announcement of our own.
                if ((o.optBoolean("announce", false) || o.optBoolean("announcement", false)) && gate.allow(ip)) here.launch {
                    calls.withPermit { if (!ask(peer)) sendMulticast(info(false)) }
                }
            }
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive && _running.value) _status.value = "Discovery stopped: ${e.message}"
        }
    }

    /** Runs [keep] unless receiving was turned off meanwhile (then nobody would close what's just been opened). */
    private suspend fun taken(keep: () -> Unit): Boolean {
        val on = currentCoroutineContext()
        return synchronized(this) { if (on.isActive && _running.value) { keep(); true } else false }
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
    fun announce() { scope.launch { ensureTls(); sendMulticast(info(true)) } }

    /** Also asks every address of the local /24 network directly (works where multicast is blocked). */
    fun scan() {
        announce()
        if (!_scanning.compareAndSet(false, true)) return
        val job = scope.launch {
            val mine = localIps()
            mine.flatMap { ip -> val base = ip.substringBeforeLast('.'); (1..254).map { n -> "$base.$n" } }.filter { it !in mine }.distinct().chunked(48).forEach { batch ->
                batch.map { host ->
                    launch {
                        // Encrypted first; a device with encryption turned off only answers without, and is shown as such.
                        for (https in listOf(true, false)) {
                            val answered = runCatching { hello(Peer(host, PORT, https, host, null, null, ""), 700)?.let(::add) }.isSuccess
                            if (answered) break
                        }
                    }
                }.forEach { it.join() }
            }
        }
        // Also when it never got to run (receiving turned off at that moment).
        job.invokeOnCompletion { _scanning.value = false }
    }

    /** Adds a device by its IP (for networks where discovery doesn't work). Throws with the reason when it can't. */
    suspend fun addByIp(ip: String): Peer = withContext(Dispatchers.IO) {
        val parts = ip.split('.')
        if (parts.size != 4 || parts.any { p -> p.toIntOrNull()?.takeIf { it in 0..255 && p.length <= 3 } == null }) throw java.io.IOException("That's not an IP address")
        for (https in listOf(true, false)) {
            val found = runCatching { hello(Peer(ip, PORT, https, ip, null, null, ""), 2500) }.getOrNull() ?: continue
            if (add(found)) return@withContext found
            throw java.io.IOException(
                if (Fingerprints.same(found.fingerprint, fingerprint)) "That's this phone"
                else "The device at $ip says it's one you know, but couldn't prove it, so it wasn't added",
            )
        }
        throw java.io.IOException("No LocalSend found at $ip")
    }

    /** Introduces this phone to [p] and takes its answer into the list; false when nobody (or somebody else) answers there. */
    private fun ask(p: Peer): Boolean = runCatching { hello(p, 3000)?.let { add(it); true } }.getOrNull() == true

    /**
     * Introduces this phone to [p] and returns what it says about itself, with the certificate it showed; null when it
     * isn't LocalSend. The connection is always closed.
     */
    private fun hello(p: Peer, timeout: Int): Peer? {
        ensureTls()
        var cert: String? = null
        val c = connection(p, "/api/localsend/v2/register", timeout) { cert = it }
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(info().toString().toByteArray()) }
            if (c.responseCode != 200) return null
            // Where and how it answered is certain; the rest is what it says.
            return peerFrom(JSONObject(c.smallBody()), p.ip).copy(port = p.port, https = p.https, cert = cert, answered = true)
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------ HTTP(S) client

    /** The encryption of one transfer: every file after the first goes on with it, instead of both phones agreeing on it all over. */
    private class Line { @Volatile var tls: javax.net.ssl.SSLSocketFactory? = null }

    private fun connection(p: Peer, path: String, timeout: Int, line: Line? = null, shown: (String) -> Unit = {}): HttpURLConnection {
        // Never quietly without encryption to a device that has it.
        if (!p.https && known(p.fingerprint)) throw java.io.IOException("${p.alias} normally uses encryption, but not now: that may be another device. Nothing was sent.")
        val c = URL("${if (p.https) "https" else "http"}://${p.ip}:${p.port}$path").openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = maxOf(timeout, 5000)
        // Another device can't send this phone (and the files) on to somewhere else.
        c.instanceFollowRedirects = false
        val going = line?.tls
        if (c is HttpsURLConnection && going != null) {
            c.sslSocketFactory = going
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        } else if (c is HttpsURLConnection) {
            // LocalSend devices use self-signed certificates; we check the fingerprint instead.
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                    val fp = chain?.firstOrNull()?.encoded?.let(::sha256) ?: throw java.security.cert.CertificateException("the device showed no certificate")
                    // Some LocalSend versions announce another kind of fingerprint, so one that never matched can't be
                    // held against a device. One that did match before, or a favourite, has to: this is somebody else.
                    if (!Fingerprints.same(fp, p.fingerprint) && known(p.fingerprint)) {
                        throw java.security.cert.CertificateException("this isn't the ${p.alias} filex knows: another device answers in its place")
                    }
                    // The same device that was found in the list, not one that took over its address since.
                    if (p.cert != null && !Fingerprints.same(fp, p.cert)) {
                        throw java.security.cert.CertificateException("another device answers at ${p.ip} now: refresh the list and try again")
                    }
                    shown(fp)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            // Official LocalSend asks for our certificate too (it identifies the sender by its fingerprint).
            ensureTls()
            val sc = SSLContext.getInstance("TLS").apply { init(keyManager?.let { arrayOf<KeyManager>(it) }, arrayOf<TrustManager>(trust), SecureRandom()) }
            c.sslSocketFactory = sc.socketFactory.also { line?.tls = it }
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        return c
    }

    /** Runs [block] and always closes the connection. Cancelling closes it at once, also while the other device is still deciding. */
    private suspend fun <T> HttpURLConnection.during(block: suspend () -> T): T = try {
        coroutineScope {
            val watch = launch(Dispatchers.IO) { try { awaitCancellation() } finally { runCatching { disconnect() } } }
            try {
                block()
            } catch (e: java.io.IOException) {
                currentCoroutineContext().ensureActive() // closed because of the cancel: that's what is reported
                throw e
            } finally { watch.cancel() }
        }
    } finally { runCatching { disconnect() } }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    class PinRequired : Exception("PIN required")

    /** A message typed in "Send text" (cached as "Message …txt") that is short enough to travel as a message. */
    private fun isShortMessage(f: File) =
        f.isFile && f.extension == "txt" && f.name.startsWith("Message ") && f.parentFile?.name == "localsend" && f.length() in 1..MESSAGE_MAX_BYTES

    /** What a send really came to. [pin]: the receiver wants a PIN. [error]: nothing was sent, and why. */
    data class SendResult(val sent: Int = 0, val failed: Int = 0, val skipped: Int = 0, val pin: Boolean = false, val error: String? = null)

    /**
     * Sends files and folders to [p] as a task. [pin] if the receiver set one. [onDone] is called once (on the task's
     * thread) with what became of it, also when a PIN is needed or was wrong.
     */
    fun send(p: Peer, files: List<File>, pin: String? = null, onDone: (SendResult) -> Unit = {}): Long {
        val title = if (files.size == 1) files[0].name else "${files.size} items"
        return ops.custom(OpKind.SEND, "$title to ${p.alias}", p.alias, origin = "localsend") {
            var told = false
            fun tell(r: SendResult) { if (!told) { told = true; onDone(r) } }
            try {
                // Looking through the folders belongs to the task: a big one takes a while.
                val all = files.flatMap { f ->
                    if (f.isDirectory) com.filex.app.util.FileTrees.walk(f).filter { it.isFile }.map { it to "${f.name}/${it.relativeTo(f).path}" } else listOf(f to f.name)
                }
                val (list, gone) = all.partition { it.first.isFile && it.first.canRead() }
                if (list.isEmpty()) throw java.io.IOException(if (gone.isEmpty()) "there are no files in it" else "the files can't be read (moved or deleted?)")
                gone.forEach { warn("${it.second}: can't be read, not sent") }
                keepingWifi { sendTo(this, p, list, gone.size, pin, ::tell) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The screen that's waiting for an answer gets one, whatever went wrong.
                val why = generateSequence<Throwable>(e) { it.cause }.take(10).firstOrNull { it is java.security.cert.CertificateException }?.message ?: e.message ?: "couldn't send"
                tell(SendResult(error = why))
                throw if (why == e.message) e else java.io.IOException(why, e)
            }
        }
    }

    private suspend fun sendTo(task: TaskContext, p: Peer, list: List<Pair<File, String>>, unreadable: Int, pin: String?, onDone: (SendResult) -> Unit) = with(task) {
        run {
            setTotals(list.size, list.sumOf { it.first.length() })
            status("Waiting for ${p.alias} to accept…")
            ensureTls()
            val ids = list.map { UUID.randomUUID().toString() }
            val filesJson = JSONObject()
            // A short typed message goes as a message (the receiver shows it with a Copy button); only a long one travels as a .txt file.
            val asMessage = list.all { (f, _) -> isShortMessage(f) }
            val texts = if (asMessage) list.map { it.first.readText() } else emptyList()
            // The size told is the size sent, also when a file grows meanwhile.
            val sizes = list.map { it.first.length() }
            list.forEachIndexed { i, (f, name) ->
                val o = JSONObject().put("id", ids[i]).put("fileName", name).put("size", sizes[i])
                    .put("fileType", MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream")
                if (asMessage) o.put("preview", texts[i])
                filesJson.put(ids[i], o)
            }
            val body = JSONObject().put("info", info()).put("files", filesJson).toString().toByteArray()
            var cert: String? = null
            val c = connection(p, "/api/localsend/v2/prepare-upload" + (pin?.let { "?pin=" + enc(it) } ?: ""), 5000) { cert = it }
            c.readTimeout = 120_000 // they have up to two minutes to tap Accept
            val (code, resp) = c.during {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body) }
                c.responseCode to runCatching { c.smallBody() }.getOrNull()
            }
            if (code == 200 || code == 204) cert?.let { if (Fingerprints.same(it, p.fingerprint)) nowProven(it) }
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
                403 -> throw java.io.IOException("${p.alias} declined")
                409 -> throw java.io.IOException("${p.alias} is busy with another transfer")
                429 -> throw java.io.IOException("too many requests, try again in a few minutes")
                else -> throw java.io.IOException("${p.alias} answered $code")
            }
            val json = runCatching { JSONObject(resp ?: "") }.getOrNull()
            val session = json?.optString("sessionId").orEmpty()
            val tokens = json?.optJSONObject("files")
            if (session.isEmpty() || tokens == null) throw java.io.IOException("${p.alias} gave an answer filex doesn't understand")
            var sent = 0; var failed = unreadable; var skipped = 0
            var inARow = 0
            val line = Line()
            try {
                for ((i, entry) in list.withIndex()) {
                    val (f, name) = entry
                    currentCoroutineContext().ensureActive()
                    val token = tokens.optString(ids[i])
                    if (token.isEmpty()) { skipped++; step(name); continue } // they skipped it
                    status(name)
                    try {
                        val u = connection(p, "/api/localsend/v2/upload?sessionId=${enc(session)}&fileId=${enc(ids[i])}&token=${enc(token)}", 5000, line)
                        u.readTimeout = 60_000
                        val uc = u.during {
                            u.requestMethod = "POST"; u.doOutput = true
                            u.setFixedLengthStreamingMode(sizes[i])
                            u.setRequestProperty("Content-Type", "application/octet-stream")
                            u.outputStream.use { out ->
                                f.inputStream().use { input ->
                                    val buf = ByteArray(256 * 1024)
                                    var left = sizes[i]
                                    while (left > 0) {
                                        currentCoroutineContext().ensureActive()
                                        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                        if (n < 0) throw java.io.IOException("the file got shorter while it was sent")
                                        out.write(buf, 0, n); left -= n; progressBytes(n.toLong())
                                    }
                                }
                            }
                            u.responseCode
                        }
                        if (uc in 200..299) {
                            sent++; inARow = 0
                            addHistory(HistoryItem(name, f.path, sizes[i], p.alias, false, System.currentTimeMillis()))
                        } else { failed++; warn("$name: ${p.alias} answered $uc") }
                    } catch (e: java.io.IOException) {
                        if (generateSequence<Throwable>(e) { it.cause }.take(10).any { it is java.security.cert.CertificateException }) throw e
                        failed++
                        warn("$name: ${e.message ?: "the connection was lost"}")
                        // Gone, not just one bad file: the others aren't each tried for seconds.
                        if (++inARow >= 2) {
                            val rest = list.size - i - 1
                            if (rest > 0) { failed += rest; warn("${p.alias} can't be reached any more: $rest more not sent") }
                            step(name)
                            break
                        }
                    }
                    step(name)
                }
                if (inARow > 0) hangUp(p, session)
                onDone(SendResult(sent, failed, skipped))
            } catch (e: Exception) {
                // Cancelled here, or not the device it was: the other side doesn't keep waiting.
                hangUp(p, session)
                throw e
            }
        }
    }

    /** Tells [p] that nothing more comes in this session. */
    private fun hangUp(p: Peer, session: String) {
        runCatching {
            val c = connection(p, "/api/localsend/v2/cancel?sessionId=${enc(session)}", 2000)
            try { c.requestMethod = "POST"; c.responseCode } finally { c.disconnect() }
        }
    }

    /** Wi-Fi stays at full speed during a transfer, also with the screen off (the task itself keeps the processor awake). */
    private suspend fun <T> keepingWifi(block: suspend () -> T): T {
        val l = runCatching {
            val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wm.createWifiLock(mode, "filex:localsend").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        try { return block() } finally { runCatching { l?.release() } }
    }

    // ------------------------------------------------------------------ server

    private class Receive(val id: String, val sender: Peer, val files: Map<String, OfferFile>, val tokens: Map<String, String>, val dir: File) {
        val done = HashSet<String>()
        /** Files whose upload has begun: each token works once, so a repeated request can't write a file again. */
        private val begun = HashSet<String>()
        fun begin(fileId: String): Boolean = synchronized(this) { begun.add(fileId) }
        /** Bytes still to come for the files being written right now: files arriving side by side share the free space. */
        val coming = java.util.concurrent.atomic.AtomicLong()
        @Volatile var task: TaskContext? = null
        val ready = CompletableDeferred<Unit>()
        /** When something last arrived. */
        @Volatile var alive = android.os.SystemClock.elapsedRealtime()
        val finished = CompletableDeferred<Unit>()
        /** Why it ended early; null while it's fine. */
        @Volatile var cancelled: String? = null
    }

    @Volatile private var active: Receive? = null
    /** One offer at a time, from the first question until its transfer is set up: the request that's being handled. */
    private val preparing = java.util.concurrent.atomic.AtomicReference<Any?>(null)
    private val pinGuard = com.filex.app.core.net.share.LoginGuard()
    private val saveLock = Any()

    /** Ends [session] early and makes room for the next one. Files that aren't complete are deleted by their own uploads. */
    private fun end(session: Receive, why: String) {
        if (session.cancelled == null) session.cancelled = why
        session.finished.complete(Unit)
        if (active === session) active = null
    }

    private suspend fun serve(tls: SSLContext?) {
        try {
            val s = tls?.serverSocketFactory?.createServerSocket() ?: ServerSocket()
            s.reuseAddress = true
            // Ask senders for their certificate (official LocalSend sends one): it proves who a "favourite" really is.
            (s as? javax.net.ssl.SSLServerSocket)?.wantClientAuth = true
            s.bind(InetSocketAddress(PORT))
            if (!taken { server = s }) { s.close(); return }
            // Its own children: turned off, nothing accepted a moment ago is still answered.
            val here = CoroutineScope(currentCoroutineContext())
            while (here.isActive) {
                val sock = s.accept()
                // Enough for several devices at once; a flood can't use up the phone's memory and threads, nor can one device take every place.
                if (sockets.size >= 32 || sockets.count { it.inetAddress == sock.inetAddress } >= 12) { runCatching { sock.close() }; continue }
                sockets += sock
                here.launch { runCatching { handle(sock) } }.invokeOnCompletion { sockets -= sock; runCatching { sock.close() } }
            }
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive && _running.value) _status.value = "Can't receive: ${e.message} (is another LocalSend app open?)"
        }
    }

    private fun respond(out: OutputStream, code: Int, json: JSONObject? = null) {
        val text = json?.toString()?.toByteArray() ?: ByteArray(0)
        val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 409 -> "Conflict"; 429 -> "Too Many Requests"; else -> "Error" }
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(text); out.flush()
    }

    private suspend fun handle(sock: Socket) = coroutineScope {
        // Only over Wi-Fi, the hotspot, Ethernet or USB: anything arriving over mobile data or a VPN is hung up on.
        if (!com.filex.app.core.net.share.ShareNetworks.accepts(sock.localAddress)) return@coroutineScope
        sock.soTimeout = 10_000
        // Setting up encryption and asking for something takes a moment, not minutes: a silent caller doesn't keep its place.
        val late = launch { delay(20_000); runCatching { sock.close() } }
        val r = try {
            if (sock is SSLSocket) sock.startHandshake()
            HttpRequest.read(BufferedInputStream(sock.getInputStream(), 64 * 1024))
        } catch (e: BadRequest) {
            respond(sock.getOutputStream(), 400)
            null
        } finally { late.cancel() }
        if (r == null) return@coroutineScope
        val out = sock.getOutputStream()
        val from = sock.inetAddress
        val ip = from.hostAddress ?: ""
        // The fingerprint of the certificate the sender actually proved it holds (not the one it claims in JSON).
        val proven = (sock as? SSLSocket)?.let { s -> runCatching { sha256(s.session.peerCertificates[0].encoded) }.getOrNull() }
        try {
            when (r.path.replace("/v1/", "/v2/").takeIf { r.method == "POST" || it.endsWith("/info") }) {
                "/api/localsend/v2/info" -> respond(out, 200, info())
                "/api/localsend/v2/register" -> {
                    runCatching { heard(peerFrom(JSONObject(r.text(64 * 1024)), ip).copy(cert = proven), from) }
                    respond(out, 200, info())
                }
                "/api/localsend/v2/prepare-upload" -> prepare(r, from, out, proven)
                "/api/localsend/v2/upload" -> { sock.soTimeout = 60_000; upload(r, out) }
                "/api/localsend/v2/cancel" -> {
                    val id = r.query["sessionId"]
                    active?.let { a -> if (id == a.id) end(a, "${a.sender.alias} cancelled the transfer") }
                    // Given up before it was accepted: there's no session yet, only the question on this screen.
                    if (id.isNullOrEmpty()) Offers.current.value?.let { if (it.sender.ip == ip) it.answer.complete(false) }
                    respond(out, 200)
                }
                else -> respond(out, 400)
            }
        } catch (e: BadRequest) {
            respond(out, 400)
        } catch (e: org.json.JSONException) {
            respond(out, 400)
        }
    }

    /** A device introduced itself. One that didn't prove who it is gets asked back once, at its own address. */
    private fun heard(p: Peer, from: InetAddress) {
        add(p)
        if (p.verified || p.port !in 1024..65535 || !nearby(from)) return
        if (_peers.value.any { it.ip == p.ip && it.answered && Fingerprints.same(it.fingerprint, p.fingerprint) }) return
        if (gate.allow(p.ip)) scope.launch { calls.withPermit { ask(p) } }
    }

    private suspend fun prepare(r: HttpRequest, from: InetAddress, out: OutputStream, proven: String?) {
        val s = settings
        if (s.pin.isNotEmpty()) {
            val given = r.query["pin"]
            // After a few wrong ones this device waits, right PIN or not: four digits are guessed in no time otherwise.
            // Asking without a PIN is how a sender finds out that one is needed.
            val code = when {
                pinGuard.locked(from) -> 429
                given.isNullOrEmpty() -> 401
                else -> when (pinGuard.attempt(from) { com.filex.app.core.net.share.sameSecret(given, s.pin) }) {
                    com.filex.app.core.net.share.LoginGuard.Verdict.OK -> 0
                    com.filex.app.core.net.share.LoginGuard.Verdict.WRONG -> 401
                    com.filex.app.core.net.share.LoginGuard.Verdict.LOCKED -> 429
                }
            }
            if (code != 0) { r.text(); respond(out, code); return }
        }
        val me = Any()
        if (active != null || !preparing.compareAndSet(null, me)) { r.text(); respond(out, 409); return }
        try { receive(r, from.hostAddress ?: "", out, proven, s) } finally { preparing.compareAndSet(me, null) }
    }

    private suspend fun receive(r: HttpRequest, ip: String, out: OutputStream, proven: String?, s: Settings) {
        val json = JSONObject(r.text())
        val sender = peerFrom(json.getJSONObject("info"), ip).copy(cert = proven)
        add(sender)
        val fj = json.getJSONObject("files")
        // Kept by the name each has in the list, which can't be there twice.
        val files = fj.keys().asSequence().map { k ->
            val o = fj.getJSONObject(k)
            OfferFile(k, o.optString("fileName", k), o.optLong("size").coerceIn(0L, 1L shl 50), o.optString("fileType").ifBlank { null }, o.optString("preview").ifBlank { null })
        }.toList()
        if (files.isEmpty()) throw BadRequest("No files")
        val offer = Offer(sender, files, doubtful = !sender.verified && known(sender.fingerprint))
        // A favourite is only trusted when its certificate matches; anyone can type a fingerprint into a request.
        val auto = s.autoAccept == "all" || (s.autoAccept == "favorites" && sender.verified && Fingerprints.holds(s.favorites, sender.fingerprint))
        val accepted = if (auto && !offer.isText) true else {
            Offers.current.value = offer
            try { withTimeoutOrNull(110_000) { offer.answer.await() } ?: false } finally { Offers.current.compareAndSet(offer, null) }
        }
        if (!accepted) { respond(out, 403); return }
        if (sender.verified) nowProven(sender.fingerprint)
        if (offer.isText) { respond(out, 204); return } // the message was shown; nothing to download
        val session = Receive(UUID.randomUUID().toString(), sender, files.associateBy { it.id }, files.associate { it.id to UUID.randomUUID().toString() }, File(s.dir))
        if (!taken { active = session }) { respond(out, 403); return }
        // The whole incoming transfer is one filex task (progress, notification, cancel).
        val id = try {
            ops.custom(OpKind.RECEIVE, "${files.size} file${if (files.size == 1) "" else "s"} from ${sender.alias}", s.dir, origin = "localsend") {
                setTotals(files.size, files.sumOf { it.size })
                session.task = this
                session.ready.complete(Unit)
                try {
                    // A sender that left without a word would keep this phone "busy" for good.
                    keepingWifi {
                        while (withTimeoutOrNull(5_000) { session.finished.await() } == null) {
                            if (android.os.SystemClock.elapsedRealtime() - session.alive > 120_000) end(session, "${sender.alias} stopped sending")
                        }
                    }
                } catch (e: CancellationException) {
                    end(session, "Cancelled")
                    throw e
                } finally {
                    // Whatever happened, the next sender doesn't find this phone "busy".
                    if (active === session) active = null
                    touched(s.dir)
                }
                session.cancelled?.let { throw java.io.IOException(it) }
            }
        } catch (e: Exception) { end(session, "Couldn't start"); throw e }
        // Also when the task was cancelled before it ran at all.
        scope.launch { ops.awaitEnd(id); end(session, "Cancelled") }
        // The files may start coming the moment this is answered: their task has to be there by then.
        withTimeoutOrNull(5_000) { session.ready.await() }
        if (session.cancelled != null) { respond(out, 403); return }
        respond(out, 200, JSONObject().put("sessionId", session.id).put("files", JSONObject(session.tokens)))
    }

    private fun upload(r: HttpRequest, out: OutputStream) {
        val a = active
        val fileId = r.query["fileId"]
        val token = fileId?.let { a?.tokens?.get(it) }
        if (a == null || fileId == null || token == null || !com.filex.app.core.net.share.sameSecret(r.query["sessionId"], a.id) ||
            !com.filex.app.core.net.share.sameSecret(r.query["token"], token)) { respond(out, 403); return }
        val f = a.files[fileId] ?: run { respond(out, 403); return }
        if (a.cancelled != null || !a.begin(fileId)) { respond(out, 409); return }
        a.alive = android.os.SystemClock.elapsedRealtime()
        // The folder this transfer started with: changing it in the settings meanwhile counts for the next one.
        val dir = a.dir.apply { mkdirs() }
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
        var written = 0L
        // What this file still needs of the free space, counted together with the files arriving next to it.
        var mine = f.size
        val others = a.coming.getAndAdd(mine)
        try {
            // Official LocalSend streams files "chunked" (no length up front). Reading that raw used to save the
            // chunk markers inside the file, which is what broke received pictures and PDFs.
            val chunked = r.chunked
            val src = r.stream()
            var left = if (chunked) Long.MAX_VALUE else r.length ?: f.size
            val room = parent.usableSpace
            if (room > 0 && f.size + others > room - com.filex.app.core.fs.SpaceGuard.RESERVE) {
                throw java.io.IOException("Not enough space: needs ${com.filex.app.util.Format.size(f.size + others)}, only ${com.filex.app.util.Format.size(room)} free")
            }
            // Other apps write too, and not every sender says a size: it stops before the storage is full.
            val guard = com.filex.app.core.fs.SpaceGuard { parent.usableSpace }
            FileOutputStream(part).use { o ->
                val buf = ByteArray(256 * 1024)
                while (left > 0) {
                    a.cancelled?.let { throw java.io.IOException(it) }
                    val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    // Never more than announced: the rest could only fill this phone.
                    if (f.size > 0 && written + n > f.size) throw java.io.IOException("The other device sent more than it announced")
                    o.write(buf, 0, n); left -= n; written += n
                    if (f.size > 0) { mine -= n; a.coming.addAndGet(-n.toLong()) }
                    a.alive = android.os.SystemClock.elapsedRealtime()
                    a.task?.progressBytes(n.toLong())
                    guard.wrote(n.toLong())
                }
                if (!chunked && left > 0) throw java.io.IOException("Connection lost")
                if (f.size > 0 && written != f.size) throw java.io.IOException("Incomplete: got ${written} of ${f.size} bytes")
                o.fd.sync()
            }
            // The free name is chosen and taken in one go, and not any more once the transfer was cancelled.
            val target = synchronized(saveLock) {
                a.cancelled?.let { throw java.io.IOException(it) }
                DriveTasks.freeName(parent, name).also { if (!part.renameTo(it)) throw java.io.IOException("Couldn't save ${it.name}") }
            }
            android.media.MediaScannerConnection.scanFile(app, arrayOf(target.path), null, null)
            // The bytes really received (for a chunked upload the length is only an "unlimited" placeholder).
            addHistory(HistoryItem(target.name, target.path, written, a.sender.alias, true, System.currentTimeMillis()))
            a.task?.step(target.name)
            // It's saved: a sender that has already hung up doesn't make it a failure.
            runCatching { respond(out, 200) }
        } catch (e: Exception) {
            part.delete()
            // Cancelled is said once, for the transfer; not again for every file.
            if (a.cancelled == null) a.task?.warn("$name: ${e.message}")
            runCatching { respond(out, 500) }
        } finally {
            a.coming.addAndGet(-mine)
            synchronized(a) {
                a.done += fileId
                a.alive = android.os.SystemClock.elapsedRealtime()
                if (a.done.size >= a.files.size) a.finished.complete(Unit)
            }
        }
    }

    // ------------------------------------------------------------------ history

    private fun addHistory(h: HistoryItem) { saveHistory(_history.updateAndGet { (listOf(h) + it).take(200) }) }
    fun clearHistory() { _history.value = emptyList(); saveHistory(emptyList()) }
    fun removeHistory(h: HistoryItem) { saveHistory(_history.updateAndGet { it - h }) }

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
