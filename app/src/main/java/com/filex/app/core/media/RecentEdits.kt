package com.filex.app.core.media

import android.content.Context
import org.json.JSONArray
import java.io.File

/** Files made with Media tools, newest first (for the Recent gallery). */
object RecentEdits {
    private const val MAX = 300

    @Synchronized
    fun add(context: Context, path: String) {
        val p = context.getSharedPreferences("media_recent", Context.MODE_PRIVATE)
        val list = listOf(path) + read(context).filter { it != path }
        p.edit().putString("list", JSONArray(list.take(MAX)).toString()).apply()
    }

    @Synchronized
    fun remove(context: Context, path: String) {
        val p = context.getSharedPreferences("media_recent", Context.MODE_PRIVATE)
        p.edit().putString("list", JSONArray(read(context).filter { it != path }).toString()).apply()
    }

    /** Only files that still exist. */
    fun list(context: Context): List<String> = read(context).filter { File(it).isFile }

    private fun read(context: Context): List<String> {
        val s = context.getSharedPreferences("media_recent", Context.MODE_PRIVATE).getString("list", null) ?: return emptyList()
        return runCatching { JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
    }
}
