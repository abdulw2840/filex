package com.filex.app.core.ops

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class TreeStats(val files: Int = 0, val folders: Int = 0, val bytes: Long = 0)

object TreeMeasure {
    /** Walks [items] (not following folder symlinks). [onProgress] gets running totals. */
    suspend fun measure(fs: FileSystem, items: List<FileItem>, onProgress: (TreeStats) -> Unit): TreeStats =
        withContext(Dispatchers.IO) {
            var files = 0; var folders = 0; var bytes = 0L
            var last = 0L
            suspend fun walk(item: FileItem) {
                currentCoroutineContext().ensureActive()
                if (item.isDirectory) {
                    folders++
                    if (!item.isSymlink) {
                        val children = try { fs.list(item.path) } catch (e: FsException) { emptyList() }
                        children.forEach { walk(it) }
                    }
                } else {
                    files++; bytes += item.size
                }
                val now = System.currentTimeMillis()
                if (now - last > 150) { last = now; onProgress(TreeStats(files, folders, bytes)) }
            }
            items.forEach { walk(it) }
            TreeStats(files, folders, bytes).also(onProgress)
        }
}
