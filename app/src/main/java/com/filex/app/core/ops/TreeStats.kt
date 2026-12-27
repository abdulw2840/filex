package com.filex.app.core.ops

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/** [unread]: folders that couldn't be read (no access, or the server went away): what's in them isn't in the totals. */
data class TreeStats(val files: Int = 0, val folders: Int = 0, val bytes: Long = 0, val unread: Int = 0)

object TreeMeasure {
    /** Android/data and Android/obb: only root/Shizuku (through [FileSystem]) see their real contents. */
    private val appFolder = Regex("/Android/(data|obb)(/|$)")

    /** Walks [items] (not following folder symlinks). [onProgress] gets running totals. */
    suspend fun measure(fs: FileSystem, items: List<FileItem>, onProgress: (TreeStats) -> Unit): TreeStats =
        withContext(Dispatchers.IO) {
            if (items.isNotEmpty() && items.all { !it.path.contains("!/") && !appFolder.containsMatchIn(it.path) && java.io.File(it.path).let { f -> f.canRead() && (!f.isDirectory || f.list() != null) } }) {
                return@withContext fastMeasure(items, onProgress)
            }
            var files = 0; var folders = 0; var bytes = 0L; var unread = 0
            var last = 0L
            suspend fun walk(item: FileItem) {
                currentCoroutineContext().ensureActive()
                if (item.isDirectory) {
                    folders++
                    if (!item.isSymlink) {
                        val children = try { fs.list(item.path) } catch (e: FsException) { unread++; emptyList() }
                        children.forEach { walk(it) }
                    }
                } else {
                    files++; bytes += item.size
                }
                val now = System.currentTimeMillis()
                if (now - last > 150) { last = now; onProgress(TreeStats(files, folders, bytes, unread)) }
            }
            items.forEach { walk(it) }
            TreeStats(files, folders, bytes, unread).also(onProgress)
        }

    /** Local folders: a parallel walk with java.nio (no per-file objects), like MT Manager's quick size. */
    private suspend fun fastMeasure(items: List<FileItem>, onProgress: (TreeStats) -> Unit): TreeStats = kotlinx.coroutines.coroutineScope {
        val files = java.util.concurrent.atomic.AtomicInteger()
        val folders = java.util.concurrent.atomic.AtomicInteger()
        val bytes = java.util.concurrent.atomic.AtomicLong()
        val unread = java.util.concurrent.atomic.AtomicInteger()
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        fun walk(root: java.nio.file.Path) {
            java.nio.file.Files.walkFileTree(root, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun preVisitDirectory(dir: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    if (job?.isActive == false) return java.nio.file.FileVisitResult.TERMINATE
                    folders.incrementAndGet(); return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    if (job?.isActive == false) return java.nio.file.FileVisitResult.TERMINATE
                    if (attrs.isDirectory) folders.incrementAndGet()
                    else if (attrs.isSymbolicLink) files.incrementAndGet() // a link counts as one item, never its size
                    else { files.incrementAndGet(); bytes.addAndGet(attrs.size()) }
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                    // A file deleted meanwhile isn't missing from the totals; a folder that can't be opened is.
                    if (java.nio.file.Files.isDirectory(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { folders.incrementAndGet(); unread.incrementAndGet() }
                    return java.nio.file.FileVisitResult.CONTINUE
                }
            })
        }
        // Spread the work: each top-level subfolder is its own task.
        val roots = ArrayList<java.nio.file.Path>()
        for (it in items) {
            val f = java.io.File(it.path)
            if (f.isDirectory && !it.isSymlink) {
                folders.incrementAndGet()
                f.listFiles()?.forEach { c ->
                    if (java.nio.file.Files.isSymbolicLink(c.toPath())) files.incrementAndGet()
                    else if (c.isDirectory) roots.add(c.toPath())
                    else { files.incrementAndGet(); bytes.addAndGet(c.length()) }
                }
            } else if (f.isDirectory) folders.incrementAndGet()
            else { files.incrementAndGet(); bytes.addAndGet(f.length()) }
        }
        val ticker = launch {
            while (true) { onProgress(TreeStats(files.get(), folders.get(), bytes.get(), unread.get())); kotlinx.coroutines.delay(150) }
        }
        roots.map { r -> async(Dispatchers.IO) { runCatching { walk(r) } } }.forEach { it.await() }
        // Joined, so a late tick can't overwrite the final totals below.
        ticker.cancelAndJoin()
        currentCoroutineContext().ensureActive()
        TreeStats(files.get(), folders.get(), bytes.get(), unread.get()).also(onProgress)
    }
}
