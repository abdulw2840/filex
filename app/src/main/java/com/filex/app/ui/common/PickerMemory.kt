package com.filex.app.ui.common

import android.content.Context
import java.io.File

/** Remembers the last folder used in each in-app picker (per [key]), across launches. */
object PickerMemory {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("pickers", Context.MODE_PRIVATE)
    fun get(c: Context, key: String?): String? =
        key?.let { prefs(c).getString(it, null) }?.takeIf { File(it).isDirectory }
    fun set(c: Context, key: String?, dir: String) { if (key != null) prefs(c).edit().putString(key, dir).apply() }
}
