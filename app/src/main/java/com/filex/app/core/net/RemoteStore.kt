package com.filex.app.core.net

import android.content.Context
import com.filex.app.core.fs.RemotePaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * The saved servers, in filex's private folder (net/servers.json, written to a new file and then swapped in, so a
 * crash mid-write never loses the list). Passwords and key passphrases are sealed by [Secrets] and only opened when
 * a connection needs them ([get]); the list itself ([servers], [all]) never carries them. Private keys are copied
 * into net/keys/. None of it is part of a settings backup.
 */
class RemoteStore(context: Context) : RemoteFileSystem.Directory {
    private val dir = File(context.filesDir, "net")
    private val file = File(dir, "servers.json")
    private val keys = File(dir, "keys")

    private class Sealed(val password: String, val passphrase: String)

    private val _servers = MutableStateFlow<List<RemoteServer>>(emptyList())
    /** The saved servers, without their passwords. */
    val servers: StateFlow<List<RemoteServer>> = _servers.asStateFlow()
    /** Only changed together with the file, by [write]. */
    private var sealed: Map<String, Sealed> = emptyMap()

    /** A server's settings were changed or it was removed: its open connection must go. */
    @Volatile var onChanged: (String) -> Unit = {}

    init {
        read()
        publish()
    }

    override fun all(): List<RemoteServer> = _servers.value

    /** With its password and key passphrase (opened here: call it off the main thread). */
    @Synchronized
    override fun get(id: String): RemoteServer? {
        val s = _servers.value.firstOrNull { it.id == id } ?: return null
        val x = sealed[id] ?: return s
        // One the Keystore can no longer open is asked for again.
        return s.copy(password = Secrets.open(x.password) ?: "", keyPassphrase = Secrets.open(x.passphrase) ?: "")
    }

    override fun trust(id: String, fingerprint: String) = trust(id, fingerprint) { true }

    /** [save] and [remove] hold the same lock and drop running logins first: [still] can't change its mind in between. */
    @Synchronized
    override fun trust(id: String, fingerprint: String, still: () -> Boolean) {
        if (still()) update(id) { it.copy(trusted = fingerprint) }
    }

    override fun savePassword(id: String, password: String) = savePassword(id, password) { true }

    @Synchronized
    override fun savePassword(id: String, password: String, still: () -> Boolean) {
        val s = _servers.value.firstOrNull { it.id == id } ?: return
        if (!s.savePassword || !still()) return
        write(_servers.value, sealed + (id to Sealed(Secrets.seal(password), sealed[id]?.passphrase ?: "")))
    }

    /** Kept encrypted like the passwords ([Secrets]); one saved before that was so is encrypted on first use. */
    @Synchronized
    override fun key(server: RemoteServer): ByteArray? {
        val f = server.keyFile?.let { File(it) }?.takeIf { it.isFile } ?: return null
        val b = f.readBytes()
        val text = if (b.size > KEY_HEAD.length) String(b, 0, KEY_HEAD.length, Charsets.ISO_8859_1) else ""
        if (text != KEY_HEAD) {
            runCatching { writeKey(f, b) }
            return b
        }
        val open = Secrets.open(String(b, Charsets.ISO_8859_1).substring(KEY_HEAD.length))
            ?: throw RemoteKeyException("The saved key can't be read any more: choose the key file again")
        return android.util.Base64.decode(open, android.util.Base64.NO_WRAP)
    }

    private fun writeKey(to: File, bytes: ByteArray) {
        val sealed = Secrets.seal(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
        val tmp = File(to.path + ".new")
        tmp.writeText(KEY_HEAD + sealed, Charsets.ISO_8859_1)
        if (!tmp.renameTo(to)) throw java.io.IOException("Couldn't save the key")
    }

    fun newId(): String {
        val chars = "abcdefghijkmnpqrstuvwxyz23456789"
        val r = SecureRandom()
        while (true) {
            val id = String(CharArray(8) { chars[r.nextInt(chars.length)] })
            if (_servers.value.none { it.id == id }) return id
        }
    }

    /**
     * Adds or replaces [server], with its password and passphrase as typed. [keyBytes]: a private key the user just
     * picked (copied in); [dropKey]: forget the saved one.
     */
    @Synchronized
    fun save(server: RemoteServer, keyBytes: ByteArray? = null, dropKey: Boolean = false) {
        require(goodId(server.id)) { "Bad server id" }
        var s = server
        val keyFile = File(keys, s.id)
        // Before and after: a login under way for the old settings can't save its password into the new ones.
        onChanged(s.id)
        val noKey = keyBytes == null && (dropKey || s.protocol != RemoteProtocol.SFTP)
        if (noKey) s = s.copy(keyFile = null, keyPassphrase = "")
        if (keyBytes != null) s = s.copy(keyFile = keyFile.path)
        val seals = sealed + (s.id to Sealed(if (s.savePassword) Secrets.seal(s.password) else "", Secrets.seal(s.keyPassphrase)))
        val plain = s.copy(password = "", keyPassphrase = "")
        val list = _servers.value.toMutableList()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = plain else list += plain
        // The new key first, and back to the old one when the list then can't be saved: the two always fit together.
        val before = if (keyBytes != null && keyFile.isFile) keyFile.readBytes() else null
        try {
            if (keyBytes != null) { keys.mkdirs(); writeKey(keyFile, keyBytes) }
            write(list, seals)
        } catch (e: Exception) {
            if (keyBytes != null) runCatching { if (before != null) keyFile.writeBytes(before) else keyFile.delete() }
            throw e
        }
        if (noKey) keyFile.delete()
        onChanged(s.id)
    }

    /** A new name only: the connection stays open (a copy running on it isn't cut off). */
    @Synchronized
    fun rename(id: String, name: String) = update(id) { it.copy(name = name.trim()) }

    @Synchronized
    fun remove(id: String) {
        require(goodId(id)) { "Bad server id" }
        onChanged(id)
        write(_servers.value.filterNot { it.id == id }, sealed - id)
        File(keys, id).delete()
        onChanged(id)
    }

    /** The list in a new order (as arranged by the user). */
    @Synchronized
    fun reorder(ids: List<String>) {
        val byId = _servers.value.associateBy { it.id }
        write(ids.mapNotNull { byId[it] } + _servers.value.filter { it.id !in ids })
    }

    @Synchronized
    private fun update(id: String, change: (RemoteServer) -> RemoteServer) {
        val list = _servers.value.map { if (it.id == id) change(it) else it }
        if (list != _servers.value) write(list)
    }

    /** Saves [list] and [seals]; what filex goes by only changes once they're safely in the file. */
    private fun write(list: List<RemoteServer>, seals: Map<String, Sealed> = sealed) {
        dir.mkdirs()
        val arr = JSONArray()
        for (s in list) arr.put(JSONObject().apply {
            put("id", s.id); put("name", s.name); put("protocol", s.protocol.name)
            put("host", s.host); put("port", s.port); put("user", s.user)
            put("password", seals[s.id]?.password ?: "")
            put("savePassword", s.savePassword); put("anonymous", s.anonymous)
            s.keyFile?.let { put("keyFile", it) }
            put("keyPassphrase", seals[s.id]?.passphrase ?: "")
            put("startPath", s.startPath); put("passive", s.passive); put("encoding", s.encoding)
            s.trusted?.let { put("trusted", it) }
        })
        val tmp = File(dir, "servers.json.new")
        java.io.FileOutputStream(tmp).use { it.write(JSONObject().put("v", 1).put("servers", arr).toString().toByteArray()); it.fd.sync() }
        if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save the server list")
        sealed = seals
        _servers.value = list
        publish()
    }

    private fun read() {
        val list = ArrayList<RemoteServer>()
        val seals = HashMap<String, Sealed>()
        var damaged = false
        runCatching {
            if (!file.isFile) return@runCatching
            val arr = JSONObject(file.readText()).optJSONArray("servers") ?: run { damaged = true; return@runCatching }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                runCatching {
                    require(goodId(o.getString("id"))) { "bad id" }
                    val protocol = RemoteProtocol.valueOf(o.getString("protocol"))
                    val s = RemoteServer(
                        id = o.getString("id"),
                        name = o.optString("name"),
                        protocol = protocol,
                        host = o.getString("host"),
                        port = o.optInt("port", protocol.defaultPort),
                        user = o.optString("user"),
                        savePassword = o.optBoolean("savePassword", true),
                        anonymous = o.optBoolean("anonymous", false),
                        // Always filex's own copy, whatever the file says.
                        keyFile = File(keys, o.getString("id")).path.takeIf { o.optString("keyFile").isNotEmpty() },
                        startPath = o.optString("startPath"),
                        passive = o.optBoolean("passive", true),
                        encoding = o.optString("encoding", "UTF-8").ifEmpty { "UTF-8" },
                        trusted = o.optString("trusted").ifEmpty { null },
                    )
                    seals[s.id] = Sealed(o.optString("password"), o.optString("keyPassphrase"))
                    list += s
                }.onFailure { damaged = true }
            }
        }.onFailure { damaged = true }
        // Something couldn't be read: the file is kept aside, so the next save can't wipe what was in it.
        if (damaged) runCatching { file.copyTo(File(dir, "servers.json.damaged"), overwrite = true) }
        sealed = seals
        _servers.value = list
    }

    private fun goodId(id: String) = id.isNotEmpty() && id.length <= 64 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private companion object { const val KEY_HEAD = "filex-sealed-key:" }

    private fun publish() {
        val list = _servers.value
        RemotePaths.names = list.associate { it.id to it.title }
        RemotePaths.urls = list.associate { it.id to it.baseUrl() }
    }
}
