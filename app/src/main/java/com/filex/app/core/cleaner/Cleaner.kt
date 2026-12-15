package com.filex.app.core.cleaner

import android.content.Context
import android.content.pm.PackageManager
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

enum class CleanCategory(val title: String, val description: String, val selectByDefault: Boolean) {
    APP_CACHE("App caches", "Temporary files apps rebuild by themselves", true),
    JUNK("Junk files", "Logs, temp files, thumbnail caches, LOST.DIR", true),
    EMPTY_DIRS("Empty folders", "Folders with nothing inside", true),
    LEFTOVERS("Leftovers", "Data of apps that are no longer installed", true),
    DUPLICATES("Duplicates", "Identical files — one copy of each is kept unticked", false),
    LARGE("Large files", "Files over 100 MB, for review", false),
}

data class CleanItem(
    val path: String,
    val size: Long,
    val category: CleanCategory,
    val label: String = File(path).name,
    val isDir: Boolean = false,
    val modified: Long = 0,
    /** Needs root to delete (app caches, Android/data). */
    val root: Boolean = false,
    /** Duplicates: items with the same group id are identical. */
    val group: Int = 0,
    val keep: Boolean = false,
)

/**
 * SD-Maid-style scanner. Walks shared storage once (skipping Android/data & obb), and uses root
 * for app caches and per-app leftovers when available. Nothing is deleted here — see [clean].
 */
class Cleaner(private val context: Context) {
    private val home = File(StorageRoots.internal)
    private val protectedTop = setOf(
        "Android", "DCIM", "Download", "Documents", "Pictures", "Music", "Movies", "Alarms", "Notifications",
        "Podcasts", "Ringtones", "Recordings", "Audiobooks",
    )
    private val junkExt = setOf("tmp", "temp", "log", "dmp", "chk")
    private val junkNames = setOf("thumbs.db", ".ds_store", "desktop.ini")

    suspend fun scan(onProgress: (String) -> Unit): Map<CleanCategory, List<CleanItem>> {
        val out = CleanCategory.entries.associateWith { ArrayList<CleanItem>() }
        val root = RootShell.available()
        if (root) {
            onProgress("App caches")
            out.getValue(CleanCategory.APP_CACHE) += appCaches()
        }
        onProgress("Leftovers")
        out.getValue(CleanCategory.LEFTOVERS) += leftovers(root)

        val bySize = HashMap<Long, MutableList<File>>()
        walk(home, 0, out, bySize, onProgress)
        onProgress("Duplicates")
        out.getValue(CleanCategory.DUPLICATES) += duplicates(bySize)
        return out.mapValues { (_, v) -> v.sortedByDescending { it.size } }
    }

    private fun du(paths: String): List<Pair<Long, String>> =
        RootShell.run("du -sk $paths 2>/dev/null").out.mapNotNull { line ->
            val kb = line.substringBefore('\t').trim().toLongOrNull() ?: return@mapNotNull null
            kb * 1024 to line.substringAfter('\t').trim()
        }

    private fun label(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrDefault(pkg)

    private fun appCaches(): List<CleanItem> =
        du("/data/data/*/cache /data/data/*/code_cache /sdcard/Android/data/*/cache")
            .filter { it.first >= 64 * 1024 }
            .groupBy { pkgOf(it.second) }
            .map { (pkg, entries) ->
                // One row per app; path list joined so clean() wipes all of them.
                CleanItem(entries.joinToString("\n") { it.second }, entries.sumOf { it.first }, CleanCategory.APP_CACHE, label(pkg), isDir = true, root = true)
            }

    private fun pkgOf(path: String) = path.removePrefix("/data/data/").removePrefix("/sdcard/Android/data/").substringBefore('/')

    @Suppress("DEPRECATION")
    private fun leftovers(root: Boolean): List<CleanItem> {
        val installed = context.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).mapTo(HashSet()) { it.packageName }
        val result = ArrayList<CleanItem>()
        for (sub in listOf("Android/obb", "Android/data", "Android/media")) {
            val base = "${home.path}/$sub"
            val names: List<String> = if (root) RootShell.run("ls -1 ${RootShell.q(base)} 2>/dev/null").out
            else File(base).list()?.toList() ?: emptyList()
            val orphans = names.filter { it.contains('.') && !it.startsWith(".") && it !in installed }
            if (orphans.isEmpty()) continue
            val sizes = if (root) du(orphans.joinToString(" ") { RootShell.q("$base/$it") }).associate { it.second to it.first } else emptyMap()
            orphans.forEach { pkg ->
                val p = "$base/$pkg"
                result += CleanItem(p, sizes[p] ?: dirSize(File(p)), CleanCategory.LEFTOVERS, "$pkg ($sub)", isDir = true, root = root && sub != "Android/media")
            }
        }
        return result
    }

    private fun dirSize(f: File): Long = runCatching { f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)

    /** Returns true when [dir] ended up empty (so a parent can be reported as one empty tree). */
    private suspend fun walk(
        dir: File, depth: Int,
        out: Map<CleanCategory, MutableList<CleanItem>>,
        bySize: MutableMap<Long, MutableList<File>>,
        onProgress: (String) -> Unit,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        if (depth > 40) return false
        if (depth <= 2) onProgress(dir.path.removePrefix(home.path).ifEmpty { "/" })
        val children = dir.listFiles() ?: return false
        var empty = true
        val emptyKids = ArrayList<File>()
        for (c in children) {
            val isLink = runCatching { java.nio.file.Files.isSymbolicLink(c.toPath()) }.getOrDefault(false)
            if (isLink) { empty = false; continue }
            if (c.isDirectory) {
                if (depth == 0 && c.name == "Android") { empty = false; continue }
                if (c.name.equals(".thumbnails", true) || (depth == 0 && c.name == "LOST.DIR")) {
                    val size = dirSize(c)
                    if (size > 0) out.getValue(CleanCategory.JUNK) += CleanItem(c.path, size, CleanCategory.JUNK, c.path.removePrefix(home.path + "/"), isDir = true)
                    empty = false
                    continue
                }
                if (walk(c, depth + 1, out, bySize, onProgress)) emptyKids += c else empty = false
            } else {
                empty = false
                val n = c.name.lowercase()
                val len = c.length()
                when {
                    n in junkNames || n.substringAfterLast('.', "") in junkExt ->
                        out.getValue(CleanCategory.JUNK) += CleanItem(c.path, len, CleanCategory.JUNK, c.path.removePrefix(home.path + "/"), modified = c.lastModified())
                    len >= 100L * 1024 * 1024 ->
                        out.getValue(CleanCategory.LARGE) += CleanItem(c.path, len, CleanCategory.LARGE, c.path.removePrefix(home.path + "/"), modified = c.lastModified())
                }
                if (len >= 512 * 1024) bySize.getOrPut(len) { ArrayList() } += c
            }
        }
        // A fully empty folder is reported once at its top; keep standard top-level folders.
        if (empty && depth > 0) return true
        emptyKids.filterNot { depth == 0 && it.name in protectedTop }.forEach {
            out.getValue(CleanCategory.EMPTY_DIRS) += CleanItem(it.path, 0, CleanCategory.EMPTY_DIRS, it.path.removePrefix(home.path + "/"), isDir = true)
        }
        return false
    }

    private fun hash(f: File, limit: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-1")
        FileInputStream(f).use { input ->
            val buf = ByteArray(64 * 1024)
            var left = limit
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n); left -= n
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private suspend fun duplicates(bySize: Map<Long, List<File>>): List<CleanItem> {
        val out = ArrayList<CleanItem>()
        var group = 0
        for ((size, files) in bySize) {
            if (files.size < 2) continue
            currentCoroutineContext().ensureActive()
            // Cheap pass on the first 64 KB, full hash only for files that still match.
            val sameHead = files.groupBy { hash(it, 64 * 1024) }.filterKeys { it != null }.values.filter { it.size > 1 }
            for (cands in sameHead) {
                val same = cands.groupBy { hash(it, Long.MAX_VALUE) }.filterKeys { it != null }.values.filter { it.size > 1 }
                for (g in same) {
                    group++
                    val keeper = g.minBy { it.path.length }
                    g.forEach { f ->
                        out += CleanItem(f.path, size, CleanCategory.DUPLICATES, f.path.removePrefix(home.path + "/"), modified = f.lastModified(), group = group, keep = f == keeper)
                    }
                }
            }
        }
        return out
    }

    companion object {
        /** Deletes the chosen items as a task. Root-only paths go through `rm -rf`. */
        suspend fun clean(items: List<CleanItem>, task: TaskContext) {
            task.setTotals(items.size, items.sumOf { it.size })
            for (item in items) {
                currentCoroutineContext().ensureActive()
                val ok = when {
                    item.category == CleanCategory.APP_CACHE ->
                        RootShell.run(item.path.lines().joinToString("; ") { "rm -rf ${RootShell.q(it)}/* ${RootShell.q(it)}/.[!.]*" } + "; true").ok
                    item.root -> RootShell.run("rm -rf ${RootShell.q(item.path)}").ok
                    else -> File(item.path).let { f -> if (f.isDirectory) f.deleteRecursively() else f.delete() || !f.exists() }
                }
                if (!ok) task.warn("${item.label}: could not delete")
                task.progressBytes(item.size)
                task.step(item.label)
                item.path.lines().firstOrNull()?.let { File(it).parent?.let(task::touched) }
            }
        }
    }
}
