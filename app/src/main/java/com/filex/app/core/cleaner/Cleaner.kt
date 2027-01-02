package com.filex.app.core.cleaner

import android.content.Context
import android.content.pm.PackageManager
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

enum class CleanCategory(val title: String, val description: String, val selectByDefault: Boolean) {
    APP_CACHE("App caches", "Temporary files apps rebuild by themselves", true),
    JUNK("Junk files", "Logs, temp files, thumbnail caches, LOST.DIR", true),
    EMPTY_DIRS("Empty folders", "Folders with nothing inside", true),
    LEFTOVERS("Leftovers", "Data of apps that are no longer installed", true),
    DUPLICATES("Duplicates", "Identical files. One copy of each is kept unticked", false),
    LARGE("Large files", "Files over 100 MB, for review", false),
}

/** A duplicate as it is now, compared with what the scan saw. */
enum class CopyCheck { SAME, CHANGED, GONE }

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
    /** Shown but never ticked by itself: it may be something you want (LOST.DIR holds files Android rescued). */
    val review: Boolean = false,
)

/**
 * SD-Maid-style scanner. Walks shared storage once (skipping Android/data & obb), and uses root
 * for app caches and per-app leftovers when available. Nothing is deleted here — see [clean].
 */
/** What the storage analyzer shows, collected in the same walk as the cleaner. */
data class Analysis(
    val byKind: Map<com.filex.app.core.fs.FileKind, Long>,
    val countByKind: Map<com.filex.app.core.fs.FileKind, Int>,
    /** Total size of every folder walked. */
    val dirSizes: Map<String, Long>,
    /** Sub-folders of every folder walked. */
    val children: Map<String, List<String>>,
    val largest: List<Pair<String, Long>>,
    /** Biggest files of each type, for the tapped slice of the chart. */
    val largestByKind: Map<com.filex.app.core.fs.FileKind, List<Pair<String, Long>>>,
    val files: Int,
    val root: String,
)

/** [inUse]: files of downloads that aren't finished. */
class Cleaner(private val context: Context, private val inUse: Set<String> = emptySet()) {
    private val byKind = HashMap<com.filex.app.core.fs.FileKind, Long>()
    private val countByKind = HashMap<com.filex.app.core.fs.FileKind, Int>()
    private val dirSizes = HashMap<String, Long>()
    private val childDirs = HashMap<String, MutableList<String>>()
    private val largest = java.util.PriorityQueue<Pair<String, Long>>(compareBy { it.second })
    private var files = 0
    private val largestKind = HashMap<com.filex.app.core.fs.FileKind, java.util.PriorityQueue<Pair<String, Long>>>()

    /** Filled by [scan]. */
    var analysis: Analysis? = null
        private set
    private val home = File(StorageRoots.internal)
    private val protectedTop = setOf(
        "Android", "DCIM", "Download", "Documents", "Pictures", "Music", "Movies", "Alarms", "Notifications",
        "Podcasts", "Ringtones", "Recordings", "Audiobooks",
    )
    private val junkExt = setOf("tmp", "temp", "log", "dmp", "chk")
    private val junkNames = setOf("thumbs.db", ".ds_store", "desktop.ini")

    suspend fun scan(onProgress: (String) -> Unit): Map<CleanCategory, List<CleanItem>> {
        val out = CleanCategory.entries.associateWith { ArrayList<CleanItem>() }
        // Root, or Shizuku (which can reach Android/data but not /data/data): the same commands work through both.
        val root = RootShell.privileged()
        if (root) {
            onProgress("App caches")
            if (RootShell.available()) out.getValue(CleanCategory.APP_CACHE) += appCaches(true)
            else {
                // Shizuku can't reach /data/data, but Android's own "trim caches" clears every app's cache.
                val total = runCatching { com.filex.app.core.apps.AppStorage.shizukuTotalCache() }.getOrNull()
                if (total != null && total >= 64 * 1024) {
                    out.getValue(CleanCategory.APP_CACHE) += CleanItem(TRIM_ALL, total, CleanCategory.APP_CACHE, "All apps' caches", isDir = true, root = true)
                } else out.getValue(CleanCategory.APP_CACHE) += appCaches(false)
            }
        }
        onProgress("Leftovers")
        out.getValue(CleanCategory.LEFTOVERS) += leftovers(root)

        val bySize = HashMap<Long, MutableList<File>>()
        walk(home, 0, out, bySize, onProgress)
        // Android/media and obb aren't cleaned, but they do take space: count them for the analyzer.
        listOf("Android/media", "Android/obb").map { File(home, it) }.filter { it.isDirectory }.forEach { d ->
            val s = dirSize(d)
            dirSizes[d.path] = s
            childDirs.getOrPut(File(home, "Android").path) { ArrayList() } += d.path
            byKind.merge(com.filex.app.core.fs.FileKind.OTHER, s, Long::plus)
        }
        dirSizes[File(home, "Android").path] = childDirs[File(home, "Android").path].orEmpty().sumOf { dirSizes[it] ?: 0 }
        dirSizes[home.path] = (dirSizes[home.path] ?: 0) + (dirSizes[File(home, "Android").path] ?: 0)
        childDirs.getOrPut(home.path) { ArrayList() }.let { if (File(home, "Android").path !in it) it += File(home, "Android").path }
        analysis = Analysis(byKind.toMap(), countByKind.toMap(), dirSizes.toMap(), childDirs.mapValues { it.value.toList() },
            largest.toList().sortedByDescending { it.second },
            largestKind.mapValues { (_, q) -> q.toList().sortedByDescending { it.second } }, files, home.path)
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

    private fun appCaches(realRoot: Boolean): List<CleanItem> =
        // Real root also reaches: other users / work profiles, device-protected storage, and SD cards.
        du((if (realRoot) "/data/data/*/cache /data/data/*/code_cache /data/user/[1-9]*/*/cache /data/user/[1-9]*/*/code_cache /data/user_de/*/*/cache /data/user_de/*/*/code_cache /storage/[0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f]-*/Android/data/*/cache " else "") + "/sdcard/Android/data/*/cache")
            .filter { it.first >= 64 * 1024 }
            .groupBy { pkgOf(it.second) }
            // filex's own cache holds what it's working with right now (open vault files, an install under way). Settings clears it.
            .filterKeys { it != context.packageName }
            .map { (pkg, entries) ->
                // One row per app; path list joined so clean() wipes all of them.
                CleanItem(entries.joinToString("\n") { it.second }, entries.sumOf { it.first }, CleanCategory.APP_CACHE, label(pkg), isDir = true, root = true)
            }

    private val pkgRoots = Regex("^(?:/data/data/|/data/user(?:_de)?/\\d+/|/sdcard/Android/data/|/storage/[^/]+/Android/data/)([^/]+)")
    private fun pkgOf(path: String) = pkgRoots.find(path)?.groupValues?.get(1) ?: path.substringBefore('/')

    @Suppress("DEPRECATION")
    private fun leftovers(root: Boolean): List<CleanItem> {
        val installed = runCatching {
            context.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).mapTo(HashSet()) { it.packageName }
        }.getOrDefault(HashSet())
        // Apps the system hides from filex are still installed: their folders are not leftovers.
        val hidden = com.filex.app.core.apps.SystemPackages.listed().keys
        val result = ArrayList<CleanItem>()
        // A broken or cut-short app list (an error, a hidden-apps restriction) would make every app's data look like
        // a leftover. Only trust it when it clearly is the full list.
        if (context.packageName !in installed || "android" !in installed || installed.size < 30) return result
        installed += hidden
        // Android/media is left out on purpose: it's where apps keep things meant for you that stay after
        // uninstalling (WhatsApp's photos and videos, recordings). Calling that "leftover junk" deleted them.
        for (sub in listOf("Android/obb", "Android/data")) {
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

    private fun dirSize(f: File): Long = runCatching {
        var t = 0L
        java.nio.file.Files.walkFileTree(f.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                if (attrs.isRegularFile) t += attrs.size()
                return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException) = java.nio.file.FileVisitResult.CONTINUE
        })
        t
    }.getOrDefault(0L)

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
        var total = 0L
        val subdirs = ArrayList<String>()
        val emptyKids = ArrayList<File>()
        for (c in children) {
            // One attribute read per entry (type, size, date) instead of four separate checks.
            val a = runCatching {
                java.nio.file.Files.readAttributes(c.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            }.getOrNull()
            if (a == null || a.isSymbolicLink) { empty = false; continue }
            if (a.isDirectory) {
                if (depth == 0 && c.name == "Android") { empty = false; continue }
                // filex's own recycle bin and vault: not junk, not duplicates.
                if (depth == 0 && c.name in com.filex.app.core.trash.RecycleBin.HIDDEN_ROOT_DIRS) { empty = false; continue }
                if (c.name.equals(".thumbnails", true) || (depth == 0 && c.name == "LOST.DIR")) {
                    val size = dirSize(c)
                    if (size > 0) out.getValue(CleanCategory.JUNK) += CleanItem(c.path, size, CleanCategory.JUNK, c.path.removePrefix(home.path + "/"), isDir = true, review = c.name == "LOST.DIR")
                    empty = false
                    continue
                }
                if (walk(c, depth + 1, out, bySize, onProgress)) emptyKids += c else empty = false
                total += dirSizes[c.path] ?: 0
                subdirs += c.path
            } else {
                empty = false
                val n = c.name.lowercase()
                val len = a.size()
                val mod = a.lastModifiedTime().toMillis()
                total += len
                files++
                val kind = com.filex.app.core.fs.FileTypes.kindOf(com.filex.app.core.fs.FileItem(c.path, c.name, false, len, 0))
                byKind.merge(kind, len, Long::plus)
                countByKind.merge(kind, 1, Int::plus)
                // Something filex is still writing takes up space, but it's nothing to delete. What a stopped one left behind is, if the user says so.
                if (unfinished(c.name)) {
                    if (c.path !in inUse && System.currentTimeMillis() - mod > DAY)
                        out.getValue(CleanCategory.JUNK) += CleanItem(c.path, len, CleanCategory.JUNK, c.path.removePrefix(home.path + "/"), modified = mod, review = true)
                    continue
                }
                largest += c.path to len
                if (largest.size > 40) largest.poll()
                largestKind.getOrPut(kind) { java.util.PriorityQueue(compareBy { it.second }) }.let { q -> q += c.path to len; if (q.size > 20) q.poll() }
                when {
                    n in junkNames || n.substringAfterLast('.', "") in junkExt ->
                        out.getValue(CleanCategory.JUNK) += CleanItem(c.path, len, CleanCategory.JUNK, c.path.removePrefix(home.path + "/"), modified = mod)
                    len >= 100L * 1024 * 1024 ->
                        out.getValue(CleanCategory.LARGE) += CleanItem(c.path, len, CleanCategory.LARGE, c.path.removePrefix(home.path + "/"), modified = mod)
                }
                if (len >= 512 * 1024) bySize.getOrPut(len) { ArrayList() } += c
            }
        }
        dirSizes[dir.path] = total
        childDirs[dir.path] = subdirs
        // A fully empty folder is reported once at its top; keep standard top-level folders.
        if (empty && depth > 0) return true
        emptyKids.filterNot { depth == 0 && it.name in protectedTop }.forEach {
            out.getValue(CleanCategory.EMPTY_DIRS) += CleanItem(it.path, 0, CleanCategory.EMPTY_DIRS, it.path.removePrefix(home.path + "/"), isDir = true)
        }
        return false
    }

    /** [on]: false once nobody waits for it any more; a film can take minutes to read. */
    private fun hash(f: File, limit: Long, on: () -> Boolean): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-1")
        FileInputStream(f).use { input ->
            val buf = ByteArray(256 * 1024)
            var left = limit
            while (left > 0) {
                if (!on()) return null
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n); left -= n
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Hash of three 64 KB samples (start, middle, end): files that differ almost always differ here. */
    private fun sampleHash(f: File, size: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-1")
        val buf = ByteArray(64 * 1024)
        java.io.RandomAccessFile(f, "r").use { r ->
            for (pos in listOf(0L, size / 2 - buf.size / 2, size - buf.size)) {
                r.seek(pos.coerceIn(0L, (size - buf.size).coerceAtLeast(0L)))
                val n = r.read(buf)
                if (n > 0) md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private suspend fun duplicates(bySize: Map<Long, List<File>>): List<CleanItem> {
        val out = ArrayList<CleanItem>()
        var group = 0
        // Same-size groups are checked four at a time; reading is the slow part, so this overlaps it.
        val sem = kotlinx.coroutines.sync.Semaphore(4)
        val found = kotlinx.coroutines.coroutineScope {
            bySize.filterValues { it.size > 1 }.map { (size, files) ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    sem.withPermit {
                        val here = currentCoroutineContext()
                        here.ensureActive()
                        // Cheap sampled pass first; full hash only for files that still match.
                        files.groupBy { sampleHash(it, size) }.filterKeys { it != null }.values.filter { it.size > 1 }
                            .flatMap { cands -> cands.groupBy { hash(it, Long.MAX_VALUE) { here.isActive } }.filterKeys { it != null }.values.filter { it.size > 1 } }
                            .map { size to it }
                    }
                }
            }.awaitAll().flatten()
        }
        run {
            for ((size, g) in found) {
                run {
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
        private const val DAY = 24 * 60 * 60 * 1000L

        /** A file filex hasn't finished yet: a download, a copy, an archive or an edited video on its way to its real name. */
        fun unfinished(name: String) = name.startsWith(".") && (name.endsWith(".filex-download") || ".filex-part" in name || name.startsWith(".filex-") && name.endsWith(".tar-part"))

        /** Marker path of the one "clear every app's cache" item (Shizuku). */
        const val TRIM_ALL = "pm:trim-caches"

        /**
         * Duplicates: never the last copy, and never a copy that changed since the scan. Ticking every copy of a set
         * (the kept one too), or a kept copy moved, deleted or edited after the scan, used to delete the last one left.
         * Each set keeps at least one copy that is still the file the scan found; if none of the unticked ones is,
         * one ticked copy stays (the scan's kept copy first). A ticked copy that changed stays too: it may not be a
         * duplicate any more. Copies already gone are simply dropped. Returns what may go, and what was kept back.
         */
        fun keepLastCopies(selected: List<CleanItem>, all: List<CleanItem>, check: (CleanItem) -> CopyCheck): Pair<List<CleanItem>, List<CleanItem>> {
            val ticked = selected.filter { it.category == CleanCategory.DUPLICATES }
            if (ticked.isEmpty()) return selected to emptyList()
            val chosen = ticked.mapTo(HashSet()) { it.path }
            val sets = all.filter { it.category == CleanCategory.DUPLICATES }.groupBy { it.group }
            val drop = HashSet<String>()
            val keptBack = ArrayList<CleanItem>()
            for ((group, inSet) in ticked.groupBy { it.group }) {
                val state = inSet.associateWith(check)
                state.forEach { (item, s) -> if (s != CopyCheck.SAME) drop += item.path }
                keptBack += inSet.filter { state[it] == CopyCheck.CHANGED }
                val stillSame = inSet.filter { state[it] == CopyCheck.SAME }
                if (stillSame.isEmpty()) continue
                val staying = sets[group].orEmpty().filter { it.path !in chosen }
                if (staying.any { check(it) == CopyCheck.SAME }) continue
                val keep = stillSame.sortedWith(compareByDescending<CleanItem> { it.keep }.thenBy { it.path.length }.thenBy { it.path }).first()
                drop += keep.path
                keptBack += keep
            }
            return selected.filter { it.path !in drop } to keptBack
        }

        /** Deletes the chosen items as a task. Root-only paths go through `rm -rf`. */
        /**
         * [onDone]: each item that really went (so the "freed" total only counts those). The second value is true
         * when the item was only moved to the recycle bin (nothing freed yet). A partly cleaned app cache is
         * reported with the size that really went.
         */
        /** Deletes a folder only while there's nothing but empty folders in it. False: something is in it by now (nothing of that is touched). */
        internal fun deleteEmptyTree(dir: File): Boolean {
            if (java.nio.file.Files.isSymbolicLink(dir.toPath())) return false
            val inside = dir.listFiles() ?: return !dir.exists()
            var ok = true
            for (f in inside) if (!f.isDirectory || !deleteEmptyTree(f)) ok = false
            // delete() itself refuses a folder that isn't empty, so a file that appears this instant is safe as well.
            return ok && dir.delete()
        }

        /** [installed]: whether an app is on the phone right now (it may have come back since the scan). */
        suspend fun clean(items: List<CleanItem>, task: TaskContext, bin: com.filex.app.core.trash.RecycleBin? = null, installed: (String) -> Boolean = { false }, onDone: (CleanItem, Boolean) -> Unit = { _, _ -> }) {
            task.setTotals(items.size, items.sumOf { it.size })
            for (item in items) {
                currentCoroutineContext().ensureActive()
                var movedToBin = false
                var doneItem = item
                val ok = when {
                    // Shizuku: Android clears every app's cache. Freed = how much more free space there is afterwards.
                    item.path == TRIM_ALL -> {
                        val st = android.os.StatFs(StorageRoots.internal)
                        val before = st.availableBytes
                        val r = RootShell.run("pm trim-caches 999999999999")
                        st.restat(StorageRoots.internal)
                        val freed = (st.availableBytes - before).coerceAtLeast(0L)
                        doneItem = item.copy(size = freed)
                        when {
                            !r.ok -> { task.warn("${item.label}: ${r.message}"); false }
                            freed == 0L -> { task.warn("${item.label}: nothing was freed (the caches were already small or in use)"); false }
                            else -> true
                        }
                    }
                    // Measured before and after, and unreadable folders are not counted as empty.
                    item.category == CleanCategory.APP_CACHE -> {
                        val dirs = item.path.lines().filter { it.isNotBlank() }
                        val q = dirs.joinToString(" ") { RootShell.q(it) }
                        fun used(): Long = RootShell.run("du -sk $q 2>/dev/null").out.sumOf { line -> (line.substringBefore('\t').trim().toLongOrNull() ?: 0L) * 1024 }
                        val before = used()
                        // A cache folder that is a link is skipped: "rm -rf link/*" would empty whatever it points to.
                        RootShell.run("( " + dirs.joinToString("; ") { "[ -L ${RootShell.q(it)} ] || rm -rf ${RootShell.q(it)}/* ${RootShell.q(it)}/.[!.]* ${RootShell.q(it)}/..?* 2>/dev/null" } + "; exit 0 )")
                        // U: = folder couldn't be read, L: = something is still inside.
                        val checked = RootShell.run(
                            "( for d in $q; do [ -d \"\$d\" ] || continue; l=\$(ls -A \"\$d\" 2>/dev/null); " +
                                "if ! ls -A \"\$d\" >/dev/null 2>&1; then echo \"U:\$d\"; elif [ -n \"\$l\" ]; then echo \"L:\$d\"; fi; done; exit 0 )",
                        )
                        val check = checked.out
                        val unreadable = check.count { it.startsWith("U:") }
                        val left = check.count { it.startsWith("L:") }
                        val freed = (before - used()).coerceIn(0L, item.size)
                        doneItem = item.copy(size = freed)
                        when {
                            // Root or Shizuku is gone: no answer isn't the same as "nothing left".
                            !checked.ok -> { task.warn("${item.label}: ${checked.message}"); false }
                            unreadable > 0 -> { task.warn("${item.label}: couldn't read the cache folder"); false }
                            left == 0 -> true
                            freed > 0 -> { task.warn("${item.label}: partly cleaned (${com.filex.app.util.Format.size(freed)} removed, some files are in use)"); true }
                            else -> false
                        }
                    }
                    item.category == CleanCategory.LEFTOVERS && installed(File(item.path).name) -> {
                        task.warn("${item.label}: the app is installed again, so its data stays")
                        task.step(item.label)
                        continue
                    }
                    item.category == CleanCategory.EMPTY_DIRS -> deleteEmptyTree(File(item.path)).also { if (!it && File(item.path).exists()) task.warn("${item.label}: it isn't empty any more") }
                    item.root -> RootShell.run("rm -rf ${RootShell.q(item.path)} && [ ! -e ${RootShell.q(item.path)} ]").ok
                    // Your own files (duplicates, big files) go to the recycle bin when it's on.
                    // Junk is found by name only (.log, .tmp…), so those files can be brought back too.
                    bin != null && bin.enabled == true && (item.category == CleanCategory.DUPLICATES || item.category == CleanCategory.LARGE || (item.category == CleanCategory.JUNK && (!item.isDir || item.review))) &&
                        bin.canBin(item.path) -> bin.moveOne(item.path).also { movedToBin = it }
                    else -> com.filex.app.util.FileTrees.delete(File(item.path))
                }
                if (!ok) task.warn("${item.label}: could not delete") else onDone(doneItem, movedToBin)
                task.progressBytes(item.size)
                task.step(item.label)
                item.path.lines().firstOrNull()?.let { File(it).parent?.let(task::touched) }
            }
        }
    }
}
