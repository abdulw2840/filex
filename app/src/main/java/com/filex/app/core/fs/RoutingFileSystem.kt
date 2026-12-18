package com.filex.app.core.fs

import com.filex.app.core.archive.ArchivePaths
import java.io.InputStream
import java.io.OutputStream

/**
 * Picks a backend per path: shared storage (/storage, /sdcard, /mnt/media_rw) always uses the
 * fast local backend; everything else goes through root when root mode is on.
 * Paths inside archives ("a.zip!/…") go to the archive backend.
 * Cross-backend copies work because OperationManager only uses streams + primitives.
 */
class RoutingFileSystem(
    private val local: FileSystem,
    private val root: FileSystem,
    private val archive: FileSystem,
    private val rootEnabled: () -> Boolean,
) : FileSystem {

    private fun isShared(p: String) =
        p.startsWith("/storage/") || p == "/storage" || p.startsWith("/sdcard")

    private fun pick(path: String): FileSystem = when {
        ArchivePaths.isInside(path) -> archive
        !rootEnabled() || isShared(path) -> local
        else -> root
    }

    override fun list(dir: String) = pick(dir).list(dir)
    override fun stat(path: String) = pick(path).stat(path)
    override fun exists(path: String) = pick(path).exists(path)
    override fun mkdirs(path: String) = pick(path).mkdirs(path)
    override fun createFile(path: String) = pick(path).createFile(path)
    override fun deleteSingle(path: String) = pick(path).deleteSingle(path)

    override fun rename(from: String, to: String): Boolean {
        val a = pick(from)
        return if (a === pick(to)) a.rename(from, to) else false
    }

    override fun replace(from: String, to: String): Boolean {
        val a = pick(from)
        return if (a === pick(to)) a.replace(from, to) else false
    }

    override fun openRead(path: String): InputStream = pick(path).openRead(path)
    override fun openWrite(path: String): OutputStream = pick(path).openWrite(path)
    override fun setLastModified(path: String, time: Long) = pick(path).setLastModified(path, time)
    override fun childCount(path: String) = pick(path).childCount(path)
    override fun freeSpace(path: String) = pick(path).freeSpace(path)
    override fun totalSpace(path: String) = pick(path).totalSpace(path)
}
