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

    /** Android/data and Android/obb: apps can't rename things in there, so those are deleted for good (through root or Shizuku). */
    private val protectedFolders = Regex("/Android/(data|obb)(/|$)")

    fun canBin(path: String) = enabled == true && volumeOf(path) != null && !path.contains("!/") && !protectedFolders.containsMatchIn(path) &&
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
        }.getOrElse {
            // Unreadable index: keep a copy instead of letting the next save overwrite it with one entry
            // (that would leave every earlier file in the bin unlisted and unrestorable).
            runCatching { f.copyTo(File(f.parentFile, ".index.json.broken-${System.currentTimeMillis()}"), overwrite = false) }
            ArrayList()
        }
    }

    @Synchronized
    private fun write(volume: String, list: List<TrashEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("origin", it.origin).put("at", it.deletedAt).put("size", it.size).put("dir", it.isDir)) }
        val dir = binDir(volume).apply { mkdirs() }
        File(dir, ".nomedia").takeIf { !it.exists() }?.createNewFile()
        val tmp = File(dir, ".index.json.tmp")
        tmp.writeText(arr.toString())
        val index = indexFile(volume)
        if (tmp.renameTo(index)) return
        // Old index set aside, not deleted, until the new one is in place; put back if that fails.
        val old = File(dir, ".index.json.bak")
        old.delete()
        val asideOk = !index.exists() || index.renameTo(old)
        if (asideOk && tmp.renameTo(index)) { old.delete(); return }
        if (old.exists() && !index.exists()) old.renameTo(index)
        tmp.delete()
        throw java.io.IOException("Couldn't save the recycle bin list")
    }

    // ------------------------------------------------------------------ operations

    /** Moves one file/folder into the bin; false if it couldn't be. */
    fun moveOne(p: String): Boolean {
        val src = File(p)
        val vol = volumeOf(p) ?: return false
        val size = com.filex.app.util.FileTrees.size(src)
        val e = TrashEntry(UUID.randomUUID().toString(), src.name, src.path, System.currentTimeMillis(), size, src.isDirectory, vol)
        binDir(vol).mkdirs()
        // Listed first, then moved (see moveIn): a crash in between can't leave an unlisted file in the bin.
        synchronized(this) { write(vol, read(vol).apply { add(e) }) }
        if (src.renameTo(e.file)) return true
        synchronized(this) { write(vol, read(vol).filterNot { it.id == e.id }) }
        return false
    }

    /**
     * Moves [paths] into the bin. Items that can't be binned are reported as warnings.
     * Works in batches: the index used to be read and rewritten for every single file (minutes for a few
     * thousand). Entries are written before the files move: if filex dies halfway, an entry whose file never
     * moved is dropped automatically by [list], and nothing that did move goes missing from the bin.
     */
    suspend fun moveIn(paths: List<String>, task: TaskContext) {
        task.setTotals(paths.size, 0)
        for (chunk in paths.chunked(200)) {
            currentCoroutineContext().ensureActive()
            val planned = ArrayList<Pair<File, TrashEntry>>()
            for (p in chunk) {
                val src = File(p)
                val vol = volumeOf(p)
                if (vol == null) { task.warn("${src.name}: not on phone storage, can't go to the recycle bin"); task.step(src.name); continue }
                planned += src to TrashEntry(UUID.randomUUID().toString(), src.name, src.path, System.currentTimeMillis(),
                    com.filex.app.util.FileTrees.size(src), src.isDirectory, vol)
            }
            val byVol = planned.groupBy { it.second.volume }
            for ((vol, items) in byVol) {
                binDir(vol).mkdirs()
                synchronized(this) { write(vol, read(vol).apply { addAll(items.map { it.second }) }) }
            }
            val failed = HashSet<String>()
            for ((src, e) in planned) {
                // The bin is on the same volume, so this is a rename. No copy fallback: copying would follow
                // links inside folders (filling the bin with whatever they point to) before deleting the source.
                val moved = src.renameTo(e.file)
                if (moved) task.touched(src.parent ?: "/")
                else {
                    failed += e.id
                    runCatching { com.filex.app.util.FileTrees.delete(e.file) }
                    task.warn("${src.name}: couldn't move it to the recycle bin")
                }
                task.step(src.name)
            }
            if (failed.isNotEmpty()) for (vol in byVol.keys) synchronized(this) { write(vol, read(vol).filterNot { it.id in failed }) }
        }
    }

    /** Everything in all bins, newest first. Also drops items past the retention time. */
    fun list(): List<TrashEntry> {
        val now = System.currentTimeMillis()
        val keepMs = retentionDays * 86_400_000L
        val out = ArrayList<TrashEntry>()
        for (v in volumes()) {
            if (!binDir(v).isDirectory) continue
            // Read-prune-write as one step: a move into the bin running at the same time can't be lost.
            val (expired, alive) = synchronized(this) {
                // A missing file is only dropped after a while: entries are written just before their file moves in.
                read(v).partition { (keepMs > 0 && now - it.deletedAt > keepMs) || (now - it.deletedAt > 10 * 60_000L && !it.file.exists()) }
                    .also { (gone, keep) -> if (gone.isNotEmpty()) write(v, keep) }
            }
            expired.forEach { runCatching { com.filex.app.util.FileTrees.delete(it.file) } }
            out += alive.filter { it.file.exists() }
        }
        return out.sortedByDescending { it.deletedAt }
    }

    /** Puts entries back where they were (with " (1)" if that name is taken again). The index is written once per bin. */
    suspend fun restore(entries: List<TrashEntry>, task: TaskContext) {
        task.setTotals(entries.size, 0)
        val restored = HashMap<String, HashSet<String>>()
        try {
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
                    restored.getOrPut(e.volume) { HashSet() } += e.id
                    task.touched(target.parent ?: "/")
                } else task.warn("${e.name}: couldn't restore")
                task.step(e.name)
            }
        } finally {
            // (Entries whose file already left the bin would also be dropped by list(); this keeps the index tidy.)
            for ((vol, ids) in restored) synchronized(this) { write(vol, read(vol).filterNot { it.id in ids }) }
        }
    }

    suspend fun deleteForever(entries: List<TrashEntry>, task: TaskContext) {
        task.setTotals(entries.size, 0)
        for ((vol, group) in entries.groupBy { it.volume }) {
            val ids = HashSet<String>()
            for (e in group) {
                currentCoroutineContext().ensureActive()
                if (com.filex.app.util.FileTrees.delete(e.file)) ids += e.id else task.warn("${e.name}: couldn't delete")
                task.step(e.name)
            }
            synchronized(this) { write(vol, read(vol).filterNot { it.id in ids }) }
        }
    }

    companion object {
        const val DIR = ".filex_trash"
        fun binDir(volume: String) = File(volume, DIR)

        /** filex's own hidden folders, never listed in the browser. */
        val HIDDEN_ROOT_DIRS = setOf(DIR, ".filex_vault")
    }
}
