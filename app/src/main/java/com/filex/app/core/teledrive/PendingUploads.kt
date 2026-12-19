package com.filex.app.core.teledrive

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remembers which files a TeleDrive upload still has to send. Each file is crossed off once it's
 * uploaded (or has failed with a message the task already showed). If Android kills filex halfway —
 * swiped away from recents on phones that do that — whatever is left is offered again on the next start.
 */
object PendingUploads {
    /** [path] null: a file shared from another app; filex lost access to it and it has to be shared again. */
    /** [msg]: Telegram's id for the message while it was being sent (0 = not started). */
    data class Item(val task: Long, val name: String, val path: String?, val folder: String, val msg: Long = 0)

    private const val PREFS = "pending_uploads"
    private const val KEY = "items"
    private val lock = Any()

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Journal ids of uploads running in this process (empty after a restart, so everything stored is left over). */
    private val live = HashSet<Long>()
    private var lastId = 0L

    fun all(c: Context): List<Item> = synchronized(lock) { read(c) }

    fun begin(): Long = synchronized(lock) {
        val id = maxOf(System.currentTimeMillis(), lastId + 1)
        lastId = id
        live += id
        id
    }

    fun add(c: Context, items: List<Item>) = synchronized(lock) { if (items.isNotEmpty()) write(c, read(c) + items) }

    /** One file of upload [task] is through. [path] null = the next file that came from another app. */
    fun done(c: Context, task: Long, path: String?) = synchronized(lock) {
        val list = read(c)
        val i = list.indexOfFirst { it.task == task && it.path == path }
        if (i >= 0) write(c, list.toMutableList().apply { removeAt(i) })
    }

    /** Telegram accepted the file for sending as message [msg]: noted so a Retry can tell if Telegram resumed it. */
    fun sending(c: Context, task: Long, path: String, msg: Long) = synchronized(lock) {
        val list = read(c)
        val i = list.indexOfFirst { it.task == task && it.path == path }
        if (i >= 0) write(c, list.toMutableList().apply { this[i] = this[i].copy(msg = msg) })
    }

    /** The task ended on its own (finished, failed or cancelled): nothing of it is "left over". */
    fun finish(c: Context, task: Long) = synchronized(lock) {
        live -= task
        val list = read(c)
        if (list.any { it.task == task }) write(c, list.filter { it.task != task })
    }

    /** Left over from an earlier run (killed before it could finish). */
    fun leftOver(c: Context): List<Item> = synchronized(lock) { read(c).filter { it.task !in live } }

    fun forget(c: Context, items: Collection<Item>) = synchronized(lock) { write(c, read(c).filter { it !in items }) }

    private fun read(c: Context): List<Item> = runCatching {
        val arr = JSONArray(prefs(c).getString(KEY, "[]"))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Item(o.getLong("t"), o.getString("n"), o.optString("p").takeIf { it.isNotEmpty() }, o.getString("f"), o.optLong("m"))
        }
    }.getOrDefault(emptyList())

    private fun write(c: Context, items: List<Item>) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("t", it.task).put("n", it.name).put("p", it.path ?: "").put("f", it.folder).put("m", it.msg)) }
        // commit(): the whole point is surviving a sudden kill right after this line.
        prefs(c).edit().putString(KEY, arr.toString()).commit()
    }
}
