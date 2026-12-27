package com.filex.app.core.net.share

import android.content.Context
import com.filex.app.core.fs.StorageRoots
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Share this phone": its settings (kept in filex's private folder, the password sealed by the Keystore) and its
 * state while on. The servers run inside [ShareService], so they keep going with the screen off and stop from the
 * notification.
 */
class Share(private val context: Context) {
    data class State(
        val running: Boolean = false,
        val starting: Boolean = false,
        val ftpPort: Int? = null,
        val sftpPort: Int? = null,
        /** This phone's addresses on its Wi-Fi / hotspot networks. */
        val addresses: List<String> = emptyList(),
        val error: String? = null,
        /** Newest first. */
        val events: List<String> = emptyList(),
    )

    private val dir = File(context.filesDir, "net")
    private val file = File(dir, "share.json")
    val hostKeyFile = File(dir, "share_host_key")

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "filex-share-save").apply { isDaemon = true } }
    private val _config = MutableStateFlow(load())
    val config: StateFlow<ShareConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var ftp: FtpShare? = null
    private var sftp: SftpShare? = null

    /** The SFTP identity other devices see ("SHA256:…"); made on first start. */
    val fingerprint: String? get() = SftpShare.fingerprintOf(hostKeyFile)

    fun update(c: ShareConfig) {
        _config.value = c
        // Encrypting and writing on every typed letter would make typing stutter; the last one wins.
        writer.execute { if (_config.value === c) save(c) }
    }

    /** Asks the service to start the servers with the current settings. */
    fun start(): String? {
        _config.value.checks()?.let { return it }
        if (!File(_config.value.folder).isDirectory) return "The shared folder doesn't exist"
        _state.update { it.copy(starting = true, error = null) }
        if (!ShareService.start(context)) {
            val m = "Android didn't let filex start sharing just now. Try again."
            _state.update { it.copy(starting = false, error = m) }
            return m
        }
        return null
    }

    /** The service couldn't go to the foreground (Android refused): nothing runs, and the screen says so. */
    internal fun startFailed(message: String) {
        _state.update { it.copy(running = false, starting = false, error = message) }
    }

    fun stop() = ShareService.stop(context)

    /** The servers are being closed (that can take a moment): the screen already shows it's off. */
    internal fun stopping() { _state.update { it.copy(running = false, starting = false) } }

    /** Run by the service (off the main thread). */
    @Synchronized
    internal fun startServers() {
        // Started twice in a row (or right after stopping): the old servers free their ports first.
        stopServers()
        _state.update { it.copy(starting = true) }
        val c = _config.value
        val event: (String) -> Unit = { e -> log(e) }
        try {
            val logins = LoginGuard()
            val f = if (c.ftp) FtpShare(c, logins, event) else null
            ftp = f
            val s = if (c.sftp) SftpShare(c, hostKeyFile, logins, event) else null
            sftp = s
            _state.update { it.copy(running = true, starting = false, ftpPort = f?.port, sftpPort = s?.port, addresses = addresses(), error = null) }
            log("Sharing ${c.folder}" + if (c.readOnly) " (read-only)" else "")
        } catch (e: Exception) {
            stopServers()
            _state.update { it.copy(running = false, starting = false, error = e.message ?: "Couldn't start") }
            throw e
        }
    }

    @Synchronized
    internal fun stopServers() {
        val was = ftp != null || sftp != null
        runCatching { ftp?.close() }
        runCatching { sftp?.close() }
        ftp = null
        sftp = null
        _state.update { it.copy(running = false, starting = false, ftpPort = null, sftpPort = null) }
        if (was) log("Stopped sharing")
    }

    /** Networks change (Wi-Fi joined, hotspot on): the addresses shown follow. */
    fun refreshAddresses() { _state.update { it.copy(addresses = addresses()) } }

    fun clearEvents() { _state.update { it.copy(events = emptyList()) } }

    private var second = 0L
    private var inSecond = 0

    /** One line per event. File names come from other devices: kept to one line; and a flood of them is counted, not shown. */
    @Synchronized
    private fun log(e: String) {
        val now = System.nanoTime() / 1_000_000_000L
        if (now != second) {
            val more = inSecond - MAX_PER_SECOND
            second = now
            inSecond = 0
            if (more > 0) add("…and $more more")
        }
        if (++inSecond <= MAX_PER_SECOND) add(com.filex.app.util.PlainText.line(e, 200))
    }

    private fun add(e: String) {
        val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        _state.update { it.copy(events = (listOf("$t  $e") + it.events).take(100)) }
    }

    private companion object { const val MAX_PER_SECOND = 20 }

    /** IPv4 addresses on Wi-Fi, hotspot, Ethernet or USB tethering (not mobile data: nobody there can reach it). */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && !n.isVirtual && ShareNetworks.isNearby(n)
        }.sortedBy { n -> when { n.name.startsWith("wlan0") -> 0; n.name.startsWith("wlan") || n.name.startsWith("ap") || n.name.startsWith("swlan") -> 1; else -> 2 } }
            .flatMap { n -> n.inetAddresses.toList().filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress } }
            .distinct()
    }.getOrDefault(emptyList())

    private fun load(): ShareConfig {
        // SFTP only to start with: FTP sends the password and files unencrypted, so it's turned on by choice.
        val fresh = ShareConfig(folder = runCatching { StorageRoots.internal }.getOrDefault("/storage/emulated/0"), password = ShareConfig.newPassword(), ftp = false)
        return runCatching {
            if (!file.isFile) return@runCatching null
            val o = JSONObject(file.readText())
            val saved = com.filex.app.core.net.Secrets.open(o.optString("password"))?.takeIf { it.isNotEmpty() }
            ShareConfig(
                folder = o.optString("folder").ifEmpty { fresh.folder },
                user = o.optString("user").ifEmpty { "filex" },
                password = saved ?: fresh.password,
                readOnly = o.optBoolean("readOnly", false),
                anonymous = o.optBoolean("anonymous", false),
                ftp = o.optBoolean("ftp", false),
                ftpPort = o.optInt("ftpPort", 2121),
                sftp = o.optBoolean("sftp", true),
                sftpPort = o.optInt("sftpPort", 2222),
                // The saved password can't be read any more (the phone's key store was reset): the new one is kept, not made anew each time.
            ).also { if (saved == null) save(it) }
        }.getOrNull() ?: fresh.also { save(it) }
    }

    private fun save(c: ShareConfig) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "share.json.new")
            tmp.writeText(JSONObject().apply {
                put("folder", c.folder); put("user", c.user); put("password", com.filex.app.core.net.Secrets.seal(c.password))
                put("readOnly", c.readOnly); put("anonymous", c.anonymous)
                put("ftp", c.ftp); put("ftpPort", c.ftpPort); put("sftp", c.sftp); put("sftpPort", c.sftpPort)
            }.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
