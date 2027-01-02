package com.filex.app.data

import android.content.Context
import android.net.Uri
import com.filex.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Settings → Backup: filex's choices in one small JSON file, to keep before a reset or take to a new phone.
 *
 * Only a fixed list of plain choices is saved and restored. Never in a backup: the vault (keys, PIN, files),
 * TeleDrive's Telegram login, the LocalSend PIN, device identity, auto-accept and trusted devices, passwords,
 * browser history and tabs, the recycle bin's contents, the background picture, and whether root is switched on.
 * A backup file can come from anyone, so security choices are never taken from one: a shared "my setup" file
 * used to be able to make LocalSend accept files from every phone nearby. A file that claims more is ignored
 * beyond that list, every value is type-checked, numbers must be in range, and folders must be on phone storage.
 */
object SettingsBackup {
    private const val APP = "com.filex.app"
    private const val FORMAT = 1
    private const val MAX_BYTES = 1L * 1024 * 1024

    /** Per store: key → type (b = on/off, i = whole number, s = text, S = list of texts). */
    private val PREFS: Map<String, Map<String, Char>> = mapOf(
        "zip" to mapOf("format" to 's', "level" to 's', "levelValue" to 'i', "zipEnc" to 's', "solid" to 'b', "splitValue" to 's', "splitUnit" to 's'),
        "trash" to mapOf("enabled" to 'b', "days" to 'i'),
        "drawer" to mapOf("tools" to 's', "toolGroups" to 's', "toolsOpen" to 's', "tilesLive" to 's', "tilesBoard" to 's'),
        "downloader" to mapOf("dir" to 's', "conns" to 'i'),
        "adblock" to mapOf("enabled" to 'b', "auto" to 'b', "allow" to 'S'),
        "recorder" to mapOf("format" to 'i', "quality" to 'i'),
        "epub" to mapOf("zoom" to 'i', "theme" to 's'),
        "localsend" to mapOf("alias" to 's', "dir" to 's'),
        "vault" to mapOf("hardenedDefault" to 'b', "hidden" to 'b'),
        "updates" to mapOf("auto" to 'b'),
    )

    /** Whole numbers with a fixed range (what the settings screens offer); anything else is left out. */
    private val RANGES: Map<String, IntRange> = mapOf(
        "zip/levelValue" to 0..9,
        "trash/days" to 1..30,
        "downloader/conns" to 1..16,
        "recorder/format" to 0..20,
        "recorder/quality" to 0..20,
        "epub/zoom" to 70..200,
    )

    /** Values that name a folder: only restored when it's a plain folder on phone storage. */
    private val FOLDERS = setOf("downloader/dir", "localsend/dir")

    /**
     * [raw] as a folder on phone storage ("/storage/…", "/sdcard/…"), or null: no "." or ".." steps, no control
     * characters, and never filex's own folders (its Android/data, where TeleDrive keeps its files).
     */
    internal fun storageFolder(raw: String, internal: String, ownFolder: (String) -> Boolean): String? {
        val t = raw.trim()
        val p = (if (t == "/sdcard" || t.startsWith("/sdcard/")) internal + t.removePrefix("/sdcard") else t).trimEnd('/')
        if (!p.startsWith("/storage/") || p.length > 1024) return null
        if (p.any { it < ' ' || it == '\u007f' }) return null
        if (p.split('/').drop(1).any { it.isEmpty() || it == "." || it == ".." }) return null
        if (ownFolder(p)) return null
        return p
    }

    /** One restored value after its extra checks, or null when it must be left out. */
    private fun checked(c: Context, store: String, key: String, v: Any): Any? {
        val id = "$store/$key"
        RANGES[id]?.let { r -> return (v as? Int)?.takeIf { it in r } }
        if (id in FOLDERS) return (v as? String)?.let { s ->
            storageFolder(s, com.filex.app.core.fs.StorageRoots.internal) { com.filex.app.util.Intents.isOwnAppFolder(c, it) }
        }
        return v
    }

    class Contents(val version: String, val saved: String, val settings: Map<String, Any>, val prefs: Map<String, Map<String, Any>>) {
        val count get() = settings.size + prefs.values.sumOf { it.size }
    }

    fun suggestedName(): String = "filex-settings-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"

    /** Writes the backup to [uri]; returns how many settings went in. */
    suspend fun export(c: Context, repo: SettingsRepository, uri: Uri): Int = withContext(Dispatchers.IO) {
        val settings = JSONObject()
        var n = 0
        for ((k, v) in repo.backupValues()) { typed(v)?.let { settings.put(k, it); n++ } }
        val prefs = JSONObject()
        for ((store, keys) in PREFS) {
            val sp = c.getSharedPreferences(store, Context.MODE_PRIVATE)
            val all = sp.all
            val out = JSONObject()
            for ((k, type) in keys) {
                val v = all[k] ?: continue
                // Only values of the expected type, so a restore can always read them back.
                val ok = when (type) { 'b' -> v is Boolean; 'i' -> v is Int; 's' -> v is String; 'S' -> v is Set<*>; else -> false }
                if (ok) typed(v)?.let { out.put(k, it); n++ }
            }
            if (out.length() > 0) prefs.put(store, out)
        }
        val root = JSONObject()
            .put("app", APP).put("format", FORMAT).put("version", BuildConfig.VERSION_NAME)
            .put("saved", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date()))
            .put("settings", settings).put("prefs", prefs)
        // "wt" empties an existing file first; some storage providers only know "w" (the file is new anyway).
        val out = runCatching { c.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: c.contentResolver.openOutputStream(uri, "w") ?: error("Couldn't open the file for writing")
        out.use { it.write(root.toString(2).toByteArray(Charsets.UTF_8)) }
        n
    }

    /** Reads and checks a backup without changing anything. Throws with a plain message if it isn't one. */
    suspend fun read(c: Context, uri: Uri): Contents = withContext(Dispatchers.IO) {
        val bytes = c.contentResolver.openInputStream(uri)?.use { input ->
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val k = input.read(chunk)
                if (k < 0) break
                buf.write(chunk, 0, k)
                if (buf.size() > MAX_BYTES) error("This file is too large to be a filex settings backup")
            }
            buf.toByteArray()
        } ?: error("Couldn't open the file")
        val root = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrElse { error("This isn't a filex settings backup") }
        if (root.optString("app") != APP) error("This isn't a filex settings backup")
        if (root.optInt("format", -1) != FORMAT) error("This backup comes from a different filex version and can't be read")
        val settings = LinkedHashMap<String, Any>()
        root.optJSONObject("settings")?.let { o ->
            for (k in o.keys()) {
                val type = SettingsRepository.BACKUP_TYPES[k] ?: continue
                untyped(o.optJSONObject(k), type)?.let { settings[k] = it }
            }
        }
        val prefs = LinkedHashMap<String, Map<String, Any>>()
        root.optJSONObject("prefs")?.let { o ->
            for ((store, keys) in PREFS) {
                val so = o.optJSONObject(store) ?: continue
                val m = LinkedHashMap<String, Any>()
                for ((k, type) in keys) untyped(so.optJSONObject(k), type)?.let { v -> checked(c, store, k, v)?.let { m[k] = it } }
                if (m.isNotEmpty()) prefs[store] = m
            }
        }
        Contents(root.optString("version").take(40), root.optString("saved").take(40), settings, prefs)
    }

    /** Applies a checked backup; returns how many settings were really written. */
    suspend fun restore(c: Context, repo: SettingsRepository, contents: Contents): Int = withContext(Dispatchers.IO) {
        var n = repo.restoreValues(contents.settings)
        for ((store, values) in contents.prefs) {
            val e = c.getSharedPreferences(store, Context.MODE_PRIVATE).edit()
            for ((k, v) in values) {
                when (v) {
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is String -> e.putString(k, v)
                    is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                    else -> continue
                }
                n++
            }
            if (!e.commit()) error("Couldn't save the restored settings")
        }
        n
    }

    private fun typed(v: Any?): JSONObject? = when (v) {
        is Boolean -> JSONObject().put("t", "b").put("v", v)
        is Int -> JSONObject().put("t", "i").put("v", v)
        is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
        is String -> JSONObject().put("t", "s").put("v", v)
        is Set<*> -> JSONObject().put("t", "S").put("v", JSONArray(v.filterIsInstance<String>()))
        else -> null
    }

    /** The value if it has exactly the expected type and a sane size, else null. */
    private fun untyped(o: JSONObject?, type: Char): Any? {
        if (o == null || o.optString("t") != type.toString() || !o.has("v")) return null
        return when (type) {
            'b' -> o.opt("v") as? Boolean
            'i' -> (o.opt("v") as? Number)?.toInt()
            'f' -> (o.opt("v") as? Number)?.toFloat()?.takeIf { it.isFinite() }
            's' -> (o.opt("v") as? String)?.takeIf { it.length <= 8192 }
            'S' -> (o.opt("v") as? JSONArray)?.takeIf { it.length() <= 1000 }?.let { a ->
                (0 until a.length()).mapNotNull { a.opt(it) as? String }.filter { it.length <= 4096 }.toSet()
            }
            else -> null
        }
    }
}
