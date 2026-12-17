package com.filex.app.core.trash

import android.content.Context
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class TrashEntry(
    val id: String,
    val name: String,
    val origin: String,
    val deletedAt: Long,
    val size: Long,
    val isDir: Boolean,
    /** Volume root whose bin holds it. */
    val volume: String,
) {
    val file: File get() = File(RecycleBin.binDir(volume), id)
}

/**
 * Recycle bin. Each storage volume has its own hidden bin at its root (".filex_trash"), so moving
 * a file there is an instant rename on the same disk — no copying, even for huge videos. filex
 * never lists that folder; deleted files only show up on the Recycle bin screen.
 */
class RecycleBin(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("trash", Context.MODE_PRIVATE)

    /** null = never asked yet (first start asks). */
    var enabled: Boolean?
        get() = if (prefs.contains("enabled")) prefs.getBoolean("enabled", true) else null
        set(v) { if (v == null) prefs.edit().remove("enabled").apply() else prefs.edit().putBoolean("enabled", v).apply() }

    /** Days items stay before being deleted for good; 0 = forever. */
    var retentionDays: Int
        // Only 1 / 3 / 7 / 30 are offered; anything older (90, "forever") becomes 30.
        get() = prefs.getInt("days", 30).let { if (it in setOf(1, 3, 7, 30)) it else 30 }
        set(v) = prefs.edit().putInt("days", v).apply()

    private fun volumes(): List<String> = StorageRoots.list(app).map { it.path }

    /** The volume [path] lives on, or null (system folders, archives…: not binnable). */
    fun volumeOf(path: String): String? = volumes().filter { PathUtils.isSameOrInside(path, it) && path != it }.maxByOrNull { it.length }

    fun canBin(path: String) = enabled == true && volumeOf(path) != null && !path.contains("!/") &&
        !File(path).let { it.path.contains("/$DIR/") || it.name == DIR }

    // ------------------------------------------------------------------ index (one per volume)

    private fun indexFile(volume: String) = File(binDir(volume), ".index.json")

    @Synchronized
    private fun read(volume: String): MutableList<TrashEntry> {
        val f = indexFile(volume)
        if (!f.isFile) return ArrayList()
        return runCatching {
            val arr = JSONArray(f.readText())
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                TrashEntry(o.getString("id"), o.getString("name"), o.getString("origin"), o.getLong("at"), o.optLong("size"), o.optBoolean("dir"), volume)
            }
        }.getOrElse { ArrayList() }
    }

    @Synchronized
    private fun write(volume: String, list: List<TrashEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("origin", it.origin).put("at", it.deletedAt).put("size", it.size).put("dir", it.isDir)) }
        val dir = binDir(volume).apply { mkdirs() }
        File(dir, ".nomedia").takeIf { !it.exists() }?.createNewFile()
        val tmp = File(dir, ".index.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(indexFile(volume))) { indexFile(volume).delete(); tmp.renameTo(indexFile(volume)) }
    }

    // ------------------------------------------------------------------ operations

    /** Moves one file/folder into the bin; false if it couldn't be. */
    fun moveOne(p: String): Boolean {
        val src = File(p)
        val vol = volumeOf(p) ?: return false
        val size = if (src.isDirectory) runCatching { src.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0) else src.length()
        val e = TrashEntry(UUID.randomUUID().toString(), src.name, src.path, System.currentTimeMillis(), size, src.isDirectory, vol)
        binDir(vol).mkdirs()
        if (!src.renameTo(e.file)) return false
        write(vol, read(vol).apply { add(e) })
        return true
    }

    /** Moves [paths] into the bin. Items that can't be binned are deleted for good (returned as warnings by the caller). */
    suspend fun moveIn(paths: List<String>, task: TaskContext) {
        task.setTotals(paths.size, 0)
        for (p in paths) {
            currentCoroutineContext().ensureActive()
            val src = File(p)
            val vol = volumeOf(p)
            if (vol == null) { task.warn("${src.name}: not on phone storage, can't go to the recycle bin"); task.step(src.name); continue }
            val size = if (src.isDirectory) runCatching { src.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0) else src.length()
            val e = TrashEntry(UUID.randomUUID().toString(), src.name, src.path, System.currentTimeMillis(), size, src.isDirectory, vol)
            binDir(vol).mkdirs()
            val moved = src.renameTo(e.file) || runCatching {
                // Different disk (shouldn't happen inside one volume): copy, then remove.
                src.copyRecursively(e.file, overwrite = false) && src.deleteRecursively()
            }.getOrDefault(false)
            if (moved) {
                write(vol, read(vol).apply { add(e) })
                task.touched(src.parent ?: "/")
            } else {
                runCatching { e.file.deleteRecursively() }
                task.warn("${src.name}: couldn't move it to the recycle bin")
            }
            task.step(src.name)
        }
    }

    /** Everything in all bins, newest first. Also drops items past the retention time. */
    fun list(): List<TrashEntry> {
        val now = System.currentTimeMillis()
        val keepMs = retentionDays * 86_400_000L
        val out = ArrayList<TrashEntry>()
        for (v in volumes()) {
            if (!binDir(v).isDirectory) continue
            val all = read(v)
            val (expired, alive) = all.partition { (keepMs > 0 && now - it.deletedAt > keepMs) || !it.file.exists() }
            if (expired.isNotEmpty()) {
                expired.forEach { runCatching { it.file.deleteRecursively() } }
                write(v, alive)
            }
            out += alive
        }
        return out.sortedByDescending { it.deletedAt }
    }

    /** Puts entries back where they were (with " (1)" if that name is taken again). */
    suspend fun restore(entries: List<TrashEntry>, task: TaskContext) {
        task.setTotals(entries.size, 0)
        for (e in entries) {
            currentCoroutineContext().ensureActive()
            val orig = File(e.origin)
            orig.parentFile?.mkdirs()
            var target = orig
            var i = 1
            val base = orig.name.substringBeforeLast('.', orig.name)
            val ext = if (!e.isDir && orig.name.contains('.')) "." + orig.name.substringAfterLast('.') else ""
            while (target.exists()) target = File(orig.parentFile, "$base (${i++})$ext")
            if (e.file.renameTo(target)) {
                write(e.volume, read(e.volume).filterNot { it.id == e.id })
                task.touched(target.parent ?: "/")
            } else task.warn("${e.name}: couldn't restore")
            task.step(e.name)
        }
    }

    suspend fun deleteForever(entries: List<TrashEntry>, task: TaskContext) {
        task.setTotals(entries.size, 0)
        for ((vol, group) in entries.groupBy { it.volume }) {
            val ids = HashSet<String>()
            for (e in group) {
                currentCoroutineContext().ensureActive()
                if (e.file.deleteRecursively() || !e.file.exists()) ids += e.id else task.warn("${e.name}: couldn't delete")
                task.step(e.name)
            }
            write(vol, read(vol).filterNot { it.id in ids })
        }
    }

    companion object {
        const val DIR = ".filex_trash"
        fun binDir(volume: String) = File(volume, DIR)

        /** filex's own hidden folders, never listed in the browser. */
        val HIDDEN_ROOT_DIRS = setOf(DIR, ".filex_vault")
    }
}
