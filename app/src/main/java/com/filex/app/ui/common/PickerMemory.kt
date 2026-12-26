package com.filex.app.ui.common

import android.content.Context
import com.filex.app.core.fs.FileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Remembers the last folder used in each in-app picker (per [key]), across launches. */
object PickerMemory {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("pickers", Context.MODE_PRIVATE)
    /** Off the main thread; the folder check goes through [fs], so root/Shizuku-only folders are remembered too. */
    suspend fun get(c: Context, key: String?, fs: FileSystem): String? = withContext(Dispatchers.IO) {
        key?.let { prefs(c).getString(it, null) }
            // A folder on a server isn't reopened by itself (checking it would connect, maybe ask for a password).
            ?.takeIf { !com.filex.app.core.fs.RemotePaths.isInside(it) && runCatching { fs.stat(it)?.isDirectory == true }.getOrDefault(false) }
    }
    fun set(c: Context, key: String?, dir: String) {
        if (key != null && !com.filex.app.core.fs.RemotePaths.isInside(dir)) prefs(c).edit().putString(key, dir).apply()
    }
}
