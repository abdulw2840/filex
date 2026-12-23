package com.filex.app.core.media

import android.content.Context
import org.json.JSONArray
import java.io.File

/** Files made with Media tools, newest first (for the Recent gallery). */
/** [category]: "media" (Media tools) or "pdf" (PDF tools). */
object RecentEdits {
    private const val MAX = 300

    @Synchronized
    fun add(context: Context, path: String, category: String = "media") {
        val p = prefs(context, category)
        val list = listOf(path) + read(context, category).filter { it != path }
        p.edit().putString("list", JSONArray(list.take(MAX)).toString()).apply()
    }

    @Synchronized
    fun remove(context: Context, path: String, category: String = "media") {
        val p = prefs(context, category)
        p.edit().putString("list", JSONArray(read(context, category).filter { it != path }).toString()).apply()
    }

    /** Only files that still exist, each once (the gallery needs one tile per path). */
    fun list(context: Context, category: String = "media"): List<String> = read(context, category).distinct().filter { File(it).exists() }

    private fun prefs(context: Context, category: String) =
        context.getSharedPreferences(if (category == "media") "media_recent" else "${category}_recent", Context.MODE_PRIVATE)

    private fun read(context: Context, category: String): List<String> {
        val s = prefs(context, category).getString("list", null) ?: return emptyList()
        return runCatching { JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
    }
}
