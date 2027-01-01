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
    val usb: Boolean = false,
)

object StorageRoots {
    val internal: String get() = Environment.getExternalStorageDirectory().absolutePath

    /** How a folder is named on screen: the storage root is "Internal storage", not its folder name "0". */
    fun friendlyName(path: String): String {
        val p = path.trimEnd('/').ifEmpty { "/" }
        return if (p == internal) "Internal storage" else driveOf(p)?.takeIf { it.first == p }?.second ?: PathUtils.name(p).ifEmpty { p }
    }

    /** What the SD cards and USB drives are called, by their folder's name ("1A2B-3C4D"). Filled by [list]. */
    @Volatile private var names: Map<String, String> = emptyMap()

    /** Android has the same drive at /storage/ID and, for the system, at /mnt/media_rw/ID; many USB drives only at the second. */
    private val onDrive = Regex("^/(?:mnt/media_rw|storage)/(?!emulated(?:/|$)|self(?:/|$))([^/]+)")

    /** The top folder of the SD card or USB drive [path] is on, and what that drive is called. Null for any other place. */
    fun driveOf(path: String): Pair<String, String>? = onDrive.find(path)?.let { m ->
        m.value to (names[m.groupValues[1]] ?: if (m.value.startsWith("/mnt")) "USB drive" else "SD card")
    }

    /** Both on the same card or drive, whichever way the two paths are written. */
    fun sameDrive(a: String, b: String): Boolean {
        val x = onDrive.find(a)?.groupValues?.get(1) ?: return false
        return x == onDrive.find(b)?.groupValues?.get(1)
    }

    /** [path] as it's shown to people: from the name of the storage on ("Internal storage/Movies", "SanDisk/Movies"), a server by its address. */
    fun shown(path: String): String {
        if (RemotePaths.isInside(path)) return RemotePaths.shown(path)
        if (PathUtils.isSameOrInside(path, internal)) return "Internal storage" + path.removePrefix(internal).trimEnd('/')
        return driveOf(path)?.let { (root, name) -> name + path.removePrefix(root).trimEnd('/') } ?: path
    }

    fun list(context: Context): List<StorageRoot> {
        val out = LinkedHashMap<String, StorageRoot>()
        val sm = context.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sm != null) {
            for (v in sm.storageVolumes) {
                val dir = v.directory ?: continue
                // The phone's own storage is called the same everywhere in filex ("Internal shared storage" didn't fit).
                out[dir.absolutePath] = root(dir, if (v.isPrimary && !v.isRemovable) "Internal storage" else v.getDescription(context).trim().ifEmpty { dir.name }, v.isRemovable)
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
        val all = out.values.toList()
        // Two drives of the same name are told apart by their id.
        val told = all.map { r -> if (r.removable && all.count { it.label == r.label } > 1) r.copy(label = "${r.label} (${PathUtils.name(r.path)})") else r }
        names = told.filter { it.path != internal }.associate { PathUtils.name(it.path) to it.label }
        return told
    }

    private fun root(dir: File, label: String, removable: Boolean) = StorageRoot(
        path = dir.absolutePath,
        label = label,
        removable = removable,
        free = runCatching { dir.usableSpace }.getOrDefault(0L),
        total = runCatching { dir.totalSpace }.getOrDefault(0L),
        // Android mounts USB drives where only the system (and apps with access to all files) looks.
        usb = removable && (dir.path.startsWith("/mnt/") || label.contains("usb", ignoreCase = true)),
    )

    /** The volume root that contains [path], or null (e.g. "/system"). */
    fun rootOf(path: String, roots: List<StorageRoot>): StorageRoot? =
        roots.filter { path == it.path || path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
}
