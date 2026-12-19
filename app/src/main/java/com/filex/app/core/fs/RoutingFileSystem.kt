package com.filex.app.core.fs

import com.filex.app.core.archive.ArchivePaths
import java.io.InputStream
import java.io.OutputStream

/**
 * Picks a backend per path: shared storage (/storage, /sdcard, /mnt/media_rw) uses the fast local
 * backend; everything else goes through root when root mode is on.
 * Paths inside archives ("a.zip!/…") go to the archive backend.
 *
 * Exception: Android/data and Android/obb. Since Android 11 no app can read those through shared
 * storage (they look empty or "access denied"), not even with All files access. With root on they
 * are read where they really live, /data/media/<user>/Android/…, like MT Manager does; paths shown
 * to the rest of the app stay /storage/emulated/<user>/….
 */
class RoutingFileSystem(
    private val local: FileSystem,
    private val root: FileSystem,
    private val archive: FileSystem,
    private val rootEnabled: () -> Boolean,
) : FileSystem {

    private fun isShared(p: String) =
        p.startsWith("/storage/") || p == "/storage" || p.startsWith("/sdcard")

    private val appFolders = Regex("^(?:/storage/emulated/\\d+|/sdcard)/Android/(?:data|obb)(?:/|$)")

    /** Android/data or Android/obb with root on: handled through root at the real location. */
    private fun viaRoot(p: String) = rootEnabled() && !ArchivePaths.isInside(p) && appFolders.containsMatchIn(p)

    private fun toReal(p: String): String {
        val m = Regex("^/storage/emulated/(\\d+)/").find(p)
        return when {
            m != null -> "/data/media/${m.groupValues[1]}/" + p.substring(m.value.length)
            p.startsWith("/sdcard/") -> "/data/media/0/" + p.removePrefix("/sdcard/")
            else -> p
        }
    }

    private fun fromReal(p: String): String {
        val m = Regex("^/data/media/(\\d+)/").find(p) ?: return p
        return "/storage/emulated/${m.groupValues[1]}/" + p.substring(m.value.length)
    }

    private fun FileItem.shown() = copy(path = fromReal(path))

    private fun pick(path: String): FileSystem = when {
        ArchivePaths.isInside(path) -> archive
        !rootEnabled() || isShared(path) -> local
        else -> root
    }

    /**
     * Storage folders Android hides from apps even with All files access (/storage, /storage/emulated,
     * /storage/self…): with root on, root lists them, like MT Manager.
     */
    private fun guarded(p: String) = p == "/storage" || p.trimEnd('/') == "/storage/emulated" || p.startsWith("/storage/self") || p == "/mnt" || p.startsWith("/mnt/")

    override fun list(dir: String): List<FileItem> {
        if (viaRoot(dir)) return root.list(toReal(dir)).map { it.shown() }
        val fs = pick(dir)
        if (fs !== local || !rootEnabled()) return fs.list(dir)
        if (guarded(dir)) return runCatching { root.list(dir) }.getOrElse { local.list(dir) }
        // Root on and the normal way is refused: ask root instead of showing "Access denied".
        return try { local.list(dir) } catch (e: FsException) { runCatching { root.list(dir) }.getOrElse { throw e } }
    }

    override fun stat(path: String): FileItem? {
        if (viaRoot(path)) return root.stat(toReal(path))?.shown()
        val fs = pick(path)
        val found = fs.stat(path)
        if (found != null || fs !== local || !rootEnabled()) return found
        // Only where Android hides the folder from apps; a plain "doesn't exist yet" (checked for every file
        // a copy writes) must not cost a root command each time.
        val hidden = guarded(path) || java.io.File(path).parentFile?.canRead() == false
        return if (hidden) runCatching { root.stat(path) }.getOrNull() else null
    }

    override fun exists(path: String) = if (viaRoot(path)) root.exists(toReal(path)) else pick(path).exists(path)
    override fun mkdirs(path: String) = if (viaRoot(path)) root.mkdirs(toReal(path)) else pick(path).mkdirs(path)
    override fun createFile(path: String) = if (viaRoot(path)) root.createFile(toReal(path)) else pick(path).createFile(path)
    override fun deleteSingle(path: String) = if (viaRoot(path)) root.deleteSingle(toReal(path)) else pick(path).deleteSingle(path)

    override fun rename(from: String, to: String): Boolean {
        if (viaRoot(from) || viaRoot(to)) {
            // Root sees the whole of /data/media, so moves between Android/data and the rest of storage work too.
            if (!(viaRoot(from) || isShared(from)) || !(viaRoot(to) || isShared(to))) return false
            return root.rename(toReal(from), toReal(to))
        }
        val a = pick(from)
        return if (a === pick(to)) a.rename(from, to) else false
    }

    override fun replace(from: String, to: String): Boolean {
        if (viaRoot(from) || viaRoot(to)) return root.replace(toReal(from), toReal(to))
        val a = pick(from)
        return if (a === pick(to)) a.replace(from, to) else false
    }

    override fun openRead(path: String): InputStream = if (viaRoot(path)) root.openRead(toReal(path)) else pick(path).openRead(path)
    override fun openWrite(path: String): OutputStream = if (viaRoot(path)) root.openWrite(toReal(path)) else pick(path).openWrite(path)
    override fun setLastModified(path: String, time: Long) =
        if (viaRoot(path)) root.setLastModified(toReal(path), time) else pick(path).setLastModified(path, time)
    override fun childCount(path: String) = if (viaRoot(path)) root.childCount(toReal(path)) else pick(path).childCount(path)
    override fun freeSpace(path: String) = pick(path).freeSpace(path)
    override fun totalSpace(path: String) = pick(path).totalSpace(path)
}
