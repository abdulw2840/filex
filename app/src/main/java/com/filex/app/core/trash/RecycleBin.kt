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
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** Exists, even as a link pointing nowhere (File.exists() says false for those). */
private fun File.present(): Boolean = Files.exists(toPath(), LinkOption.NOFOLLOW_LINKS)

/** A folder itself, not a link to one. */
private fun File.isRealDir(): Boolean = Files.isDirectory(toPath(), LinkOption.NOFOLLOW_LINKS)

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

    private fun normalize(path: String): String = normalizePath(path)

    /** The volume [path] lives on, or null (system folders, archives…: not binnable). */
    fun volumeOf(path: String): String? = volumeIn(normalize(path), volumes())

    fun canBin(path: String): Boolean = enabled == true && binnable(path, volumes())

    /** [paths] for the bin, and those it can't take. Asks Android for the drives once, not for every file. */
    fun split(paths: List<String>): Pair<List<String>, List<String>> {
        if (enabled != true) return emptyList<String>() to paths
        val drives = volumes()
        return paths.partition { binnable(it, drives) }
    }

    companion object {
        const val DIR = ".filex_trash"
        /** 1 January 2025: filex is younger than that, so any earlier date is a clock that wasn't set. */
        private const val SANE = 1_735_689_600_000L
        fun binDir(volume: String) = File(volume, DIR)

        /** filex's own hidden folders, never listed in the browser. */
        val HIDDEN_ROOT_DIRS = setOf(DIR, ".filex_vault")

        /**
         * "/sdcard/x/" → "/storage/emulated/0/x": one spelling for the checks below. "//", "/./" and ".." are resolved
         * first, so "Download/../Android/data/x" or "Android//data/x" can't slip past the Android/data check.
         */
        fun normalizePath(path: String): String {
            val parts = ArrayList<String>()
            for (part in path.split('/')) when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += part
            }
            var p = "/" + parts.joinToString("/")
            if (p == "/sdcard" || p.startsWith("/sdcard/")) p = "/storage/emulated/0" + p.removePrefix("/sdcard")
            if (p == "/storage/self/primary" || p.startsWith("/storage/self/primary/")) p = "/storage/emulated/0" + p.removePrefix("/storage/self/primary")
            Regex("^/data/media/(\\d+)(/|$)").find(p)?.let { m ->
                p = "/storage/emulated/${m.groupValues[1]}" + p.substring(m.value.length).let { if (it.isEmpty()) "" else "/$it" }
            }
            return p
        }

        private fun volumeIn(p: String, volumes: List<String>): String? =
            volumes.filter { PathUtils.isSameOrInside(p, it.trimEnd('/')) && p != it.trimEnd('/') }.maxByOrNull { it.length }

        /**
         * Android/data and Android/obb (right below a volume root): apps can't rename things in there, so those are
         * deleted for good (through root or Shizuku). The volume's own Android folder is never binned either.
         */
        private val protectedFolders = Regex("^Android(/(data|obb)(/.*)?)?$", RegexOption.IGNORE_CASE)

        /** Whether [path] may go to the bin of one of [volumes] (the "bin is on" setting aside). */
        fun binnable(path: String, volumes: List<String>): Boolean {
            if (com.filex.app.core.archive.ArchivePaths.isInside(path) || path.contains("!/")) return false
            val p = normalizePath(path)
            val vol = volumeIn(p, volumes) ?: return false
            val rel = p.removePrefix(vol.trimEnd('/')).trimStart('/')
            if (rel.isEmpty() || protectedFolders.matches(rel)) return false
            return !rel.split('/').contains(DIR)
        }
    }

    // ------------------------------------------------------------------ index (one per volume)

    private fun indexFile(volume: String) = File(binDir(volume), ".index.json")

    private fun parse(f: File, volume: String): MutableList<TrashEntry>? = if (!f.isFile) null else runCatching {
        val arr = JSONArray(f.readText())
        MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TrashEntry(o.getString("id"), o.getString("name"), o.getString("origin"), o.getLong("at"), o.optLong("size"), o.optBoolean("dir"), volume)
        }
    }.getOrNull()

    @Synchronized
    private fun read(volume: String): MutableList<TrashEntry> {
        val f = indexFile(volume)
        parse(f, volume)?.let { return it }
        val dir = binDir(volume)
        // Killed between the two renames in write(): the previous list is still in the .bak.
        val bak = parse(File(dir, ".index.json.bak"), volume)
        val orphans = dir.listFiles()?.filter { !it.name.startsWith(".") } ?: emptyList()
        if (bak == null && !f.exists() && orphans.isEmpty()) return ArrayList()
        // Unreadable (or missing) list with files in the bin: keep the broken copy, and list every file actually in
        // the bin, so the next save can't overwrite the list with a short one and leave files unlisted for good.
        if (f.exists()) runCatching { f.copyTo(File(dir, ".index.json.broken-${System.currentTimeMillis()}"), overwrite = false) }
        val list = bak ?: ArrayList()
        val known = list.mapTo(HashSet()) { it.id }
        val now = System.currentTimeMillis()
        for (o in orphans) if (o.name !in known) {
            // Where it came from is lost: it goes back to "Restored from recycle bin" on its volume. Dated now,
            // so the retention clock starts again rather than deleting it at once.
            val realDir = java.nio.file.Files.isDirectory(o.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            list += TrashEntry(o.name, o.name, File(File(volume, "Restored from recycle bin"), o.name).path, now,
                if (realDir) 0L else o.length(), realDir, volume)
        }
        runCatching { write(volume, list) }
        return list
    }

    @Synchronized
    private fun write(volume: String, list: List<TrashEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("origin", it.origin).put("at", it.deletedAt).put("size", it.size).put("dir", it.isDir)) }
        val dir = binDir(volume).apply { mkdirs() }
        runCatching { File(dir, ".nomedia").takeIf { !it.exists() }?.createNewFile() }
        val tmp = File(dir, ".index.json.tmp")
        // On the disk before it replaces the old list: a power cut can't leave an empty index.
        java.io.FileOutputStream(tmp).use { out ->
            out.write(arr.toString().toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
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

    /** Some storage says a rename failed although it went through: what counts is where the file is now. */
    private fun move(src: File, to: File): Boolean = src.renameTo(to) || (!src.present() && to.present())

    /** Moves one file/folder into the bin; false if it couldn't be. */
    fun moveOne(p: String): Boolean {
        val src = File(p)
        val vol = volumeOf(p) ?: return false
        val size = com.filex.app.util.FileTrees.size(src)
        val e = TrashEntry(UUID.randomUUID().toString(), src.name, src.path, System.currentTimeMillis(), size, src.isRealDir(), vol)
        binDir(vol).mkdirs()
        // Listed first, then moved (see moveIn): a crash in between can't leave an unlisted file in the bin.
        synchronized(this) { write(vol, read(vol).apply { add(e) }) }
        if (move(src, e.file)) return true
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
                    com.filex.app.util.FileTrees.size(src), src.isRealDir(), vol)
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
                val moved = move(src, e.file)
                if (moved) task.touched(src.parent ?: "/")
                else {
                    failed += e.id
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
            // Deleted while the phone's clock was wrong (1970 after an empty battery): its time starts now, instead of
            // being over the moment the clock is right again.
            if (now > SANE) synchronized(this) {
                val l = read(v)
                if (l.any { it.deletedAt < SANE }) runCatching { write(v, l.map { if (it.deletedAt < SANE) it.copy(deletedAt = now) else it }) }
            }
            val (expired, alive) = synchronized(this) {
                // A missing file is only dropped after a while: entries are written just before their file moves in.
                read(v).partition { (keepMs > 0 && now - it.deletedAt > keepMs) || (now - it.deletedAt > 10 * 60_000L && !it.file.present()) }
            }
            // An entry leaves the list only once its file is really gone.
            val gone = HashSet<String>()
            for (e in expired) {
                if (!e.file.present() || runCatching { com.filex.app.util.FileTrees.delete(e.file) }.getOrDefault(false)) gone += e.id
                else out += e
            }
            // Read-prune-write as one step: a move into the bin running at the same time can't be lost.
            if (gone.isNotEmpty()) synchronized(this) { runCatching { write(v, read(v).filterNot { it.id in gone }) } }
            out += alive.filter { it.file.present() }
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
                val parent = orig.parentFile
                if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                    task.warn("${e.name}: couldn't restore, can't create the folder ${parent.path}")
                    task.step(e.name)
                    continue
                }
                var target = orig
                var i = 1
                // ".bashrc" has no extension: its copy is ".bashrc (1)", not " (1).bashrc".
                val dot = if (e.isDir) -1 else orig.name.lastIndexOf('.')
                val base = if (dot > 0) orig.name.substring(0, dot) else orig.name
                val ext = if (dot > 0) orig.name.substring(dot) else ""
                // A link pointing nowhere still occupies the name: rename would silently replace it.
                while (target.present()) target = File(parent, "$base (${i++})$ext")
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
            try {
                for (e in group) {
                    currentCoroutineContext().ensureActive()
                    if (com.filex.app.util.FileTrees.delete(e.file)) ids += e.id else task.warn("${e.name}: couldn't delete")
                    task.step(e.name)
                }
            } finally {
                // Also on cancel: what was deleted leaves the list.
                if (ids.isNotEmpty()) synchronized(this) { write(vol, read(vol).filterNot { it.id in ids }) }
            }
        }
    }

}
