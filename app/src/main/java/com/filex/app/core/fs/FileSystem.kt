package com.filex.app.core.fs

import java.io.InputStream
import java.io.OutputStream

/**
 * Low-level primitives only. Recursive work (copy trees, delete trees, sizes)
 * lives in [com.filex.app.core.ops.OperationManager] so that every backend
 * (local, root via libsu, Shizuku, archives, cloud) only has to implement this.
 *
 * All functions are blocking and must be called from an IO dispatcher.
 * Failures throw [FsException] with a user-readable message.
 */
interface FileSystem {
    fun list(dir: String): List<FileItem>
    fun stat(path: String): FileItem?
    fun exists(path: String): Boolean = stat(path) != null

    fun mkdirs(path: String)
    fun createFile(path: String)

    /** Deletes a single file, symlink or EMPTY directory. */
    fun deleteSingle(path: String)

    /** Fast same-volume move. Returns false when not possible (caller falls back to copy+delete). */
    fun rename(from: String, to: String): Boolean

    /**
     * Puts the finished file [from] in place of the existing [to] (same folder). Backends do it in one
     * step where they can; this fallback moves the old file aside and only deletes it once the new one
     * is in place (it's put back if that fails). False = nothing changed.
     */
    fun replace(from: String, to: String): Boolean {
        if (!exists(to)) return rename(from, to)
        val aside = PathUtils.join(PathUtils.parent(to) ?: "/", ".${PathUtils.name(to)}.filex-old")
        if (!rename(to, aside)) return false
        if (rename(from, to)) { runCatching { deleteSingle(aside) }; return true }
        rename(aside, to)
        return false
    }

    fun openRead(path: String): InputStream

    /**
     * Up to [length] bytes starting at [offset] (fewer at the end of the file), or null if they can't be read.
     * Previews of big files (a video's frame) read only the parts they need. The default reads through [openRead];
     * backends that can jump straight to the spot override it.
     */
    fun readRange(path: String, offset: Long, length: Int): ByteArray? = runCatching {
        openRead(path).use { input ->
            var left = offset
            while (left > 0) {
                val n = input.skip(left)
                if (n > 0) left -= n else if (input.read() < 0) return@runCatching null else left--
            }
            val buf = ByteArray(length)
            var got = 0
            while (got < length) {
                val n = input.read(buf, got, length - got)
                if (n < 0) break
                got += n
            }
            if (got == length) buf else buf.copyOf(got)
        }
    }.getOrNull()
    fun openWrite(path: String): OutputStream
    fun setLastModified(path: String, time: Long)

    /** Number of entries in a folder (for "N items"), or -1 if unknown. Called after the list is shown. */
    fun childCount(path: String): Int = -1

    fun freeSpace(path: String): Long
    fun totalSpace(path: String): Long
}
