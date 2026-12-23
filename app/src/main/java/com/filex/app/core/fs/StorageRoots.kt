package com.filex.app.core.fs

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

data class StorageRoot(
    val path: String,
    val label: String,
    val removable: Boolean,
    val free: Long,
    val total: Long,
)

object StorageRoots {
    val internal: String get() = Environment.getExternalStorageDirectory().absolutePath

    /** How a folder is named on screen: the storage root is "Internal storage", not its folder name "0". */
    fun friendlyName(path: String): String {
        val p = path.trimEnd('/').ifEmpty { "/" }
        return if (p == internal) "Internal storage" else PathUtils.name(p).ifEmpty { p }
    }

    fun list(context: Context): List<StorageRoot> {
        val out = LinkedHashMap<String, StorageRoot>()
        val sm = context.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sm != null) {
            for (v in sm.storageVolumes) {
                val dir = v.directory ?: continue
                // The phone's own storage is called the same everywhere in filex ("Internal shared storage" didn't fit).
                out[dir.absolutePath] = root(dir, if (v.isPrimary && !v.isRemovable) "Internal storage" else v.getDescription(context), v.isRemovable)
            }
        } else {
            // API 26-29: derive volume roots from the app-specific dirs (…/Android/data/<pkg>/files).
            context.getExternalFilesDirs(null).filterNotNull().forEachIndexed { i, f ->
                val p = f.absolutePath.substringBefore("/Android/")
                val dir = File(p)
                out[p] = root(dir, if (i == 0) "Internal storage" else dir.name, i != 0)
            }
        }
        if (internal !in out) out[internal] = root(File(internal), "Internal storage", false)
        return out.values.toList()
    }

    private fun root(dir: File, label: String, removable: Boolean) = StorageRoot(
        path = dir.absolutePath,
        label = label,
        removable = removable,
        free = runCatching { dir.usableSpace }.getOrDefault(0L),
        total = runCatching { dir.totalSpace }.getOrDefault(0L),
    )

    /** The volume root that contains [path], or null (e.g. "/system"). */
    fun rootOf(path: String, roots: List<StorageRoot>): StorageRoot? =
        roots.filter { path == it.path || path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
}
