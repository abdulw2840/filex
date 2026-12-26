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
     * is in place (it's put back if that fails). False = nothing changed. A folder is never replaced.
     * Throws [FsException] when the swap happened (or half happened) but the old file couldn't be cleaned up
     * or put back: nothing is lost, the message says where the old file is.
     */
    fun replace(from: String, to: String): Boolean {
        val target = stat(to) ?: return rename(from, to)
        // A folder in the way: moving it aside and then failing to delete it would hide the whole folder.
        if (target.isDirectory && !target.isSymlink) return false
        val dir = PathUtils.parent(to) ?: "/"
        // Short and unique: a name built from the file's own name could pass 255 bytes or meet an old leftover.
        var aside = ""
        for (i in 0 until 5) {
            val c = PathUtils.join(dir, ".fx-" + java.util.UUID.randomUUID().toString().take(8) + ".old")
            if (!exists(c)) { aside = c; break }
        }
        if (aside.isEmpty()) return false
        if (!rename(to, aside)) return false
        val moved = try {
            rename(from, to)
        } catch (e: FsException) {
            // The connection may have dropped after it was done: look before deciding.
            val there = runCatching { exists(to) }.getOrDefault(false)
            if (!there && !runCatching { rename(aside, to) }.getOrDefault(false)) {
                throw FsException("Couldn't replace \"${PathUtils.name(to)}\" (${e.message}); the original is safe at ${PathUtils.name(aside)}")
            }
            if (!there) throw e
            true
        }
        if (moved) {
            val gone = runCatching { deleteSingle(aside) }.isSuccess && !exists(aside)
            if (!gone) throw FsException("\"${PathUtils.name(to)}\" was replaced, but its old version couldn't be removed: it's still at ${PathUtils.name(aside)}")
            return true
        }
        if (!rename(aside, to)) throw FsException("Couldn't replace \"${PathUtils.name(to)}\"; the original is safe at ${PathUtils.name(aside)}")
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
