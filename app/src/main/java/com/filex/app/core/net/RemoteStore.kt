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
    private val sealed = HashMap<String, Sealed>()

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

    override fun trust(id: String, fingerprint: String) = update(id) { it.copy(trusted = fingerprint) }

    @Synchronized
    override fun savePassword(id: String, password: String) {
        val s = _servers.value.firstOrNull { it.id == id } ?: return
        if (!s.savePassword) return
        sealed[id] = Sealed(Secrets.seal(password), sealed[id]?.passphrase ?: "")
        write(_servers.value)
    }

    override fun key(server: RemoteServer): ByteArray? = server.keyFile?.let { File(it) }?.takeIf { it.isFile }?.readBytes()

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
        var s = server
        val keyFile = File(keys, s.id)
        when {
            keyBytes != null -> {
                keys.mkdirs()
                val tmp = File(keys, s.id + ".new")
                tmp.writeBytes(keyBytes)
                if (!tmp.renameTo(keyFile)) { keyFile.delete(); tmp.renameTo(keyFile) }
                s = s.copy(keyFile = keyFile.path)
            }
            dropKey || s.protocol != RemoteProtocol.SFTP -> { keyFile.delete(); s = s.copy(keyFile = null, keyPassphrase = "") }
        }
        sealed[s.id] = Sealed(if (s.savePassword) Secrets.seal(s.password) else "", Secrets.seal(s.keyPassphrase))
        val plain = s.copy(password = "", keyPassphrase = "")
        val list = _servers.value.toMutableList()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = plain else list += plain
        write(list)
        onChanged(s.id)
    }

    /** A new name only: the connection stays open (a copy running on it isn't cut off). */
    @Synchronized
    fun rename(id: String, name: String) = update(id) { it.copy(name = name.trim()) }

    @Synchronized
    fun remove(id: String) {
        sealed.remove(id)
        write(_servers.value.filterNot { it.id == id })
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

    private fun write(list: List<RemoteServer>) {
        dir.mkdirs()
        val arr = JSONArray()
        for (s in list) arr.put(JSONObject().apply {
            put("id", s.id); put("name", s.name); put("protocol", s.protocol.name)
            put("host", s.host); put("port", s.port); put("user", s.user)
            put("password", sealed[s.id]?.password ?: "")
            put("savePassword", s.savePassword); put("anonymous", s.anonymous)
            s.keyFile?.let { put("keyFile", it) }
            put("keyPassphrase", sealed[s.id]?.passphrase ?: "")
            put("startPath", s.startPath); put("passive", s.passive); put("encoding", s.encoding)
            s.trusted?.let { put("trusted", it) }
        })
        val tmp = File(dir, "servers.json.new")
        tmp.writeText(JSONObject().put("v", 1).put("servers", arr).toString())
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save the server list") }
        _servers.value = list
        publish()
    }

    private fun read() {
        val list = ArrayList<RemoteServer>()
        runCatching {
            if (!file.isFile) return@runCatching
            val arr = JSONObject(file.readText()).optJSONArray("servers") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                runCatching {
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
                        keyFile = o.optString("keyFile").ifEmpty { null },
                        startPath = o.optString("startPath"),
                        passive = o.optBoolean("passive", true),
                        encoding = o.optString("encoding", "UTF-8").ifEmpty { "UTF-8" },
                        trusted = o.optString("trusted").ifEmpty { null },
                    )
                    sealed[s.id] = Sealed(o.optString("password"), o.optString("keyPassphrase"))
                    list += s
                }
            }
        }
        _servers.value = list
    }

    private fun publish() {
        val list = _servers.value
        RemotePaths.names = list.associate { it.id to it.title }
        RemotePaths.urls = list.associate { it.id to it.baseUrl() }
    }
}
