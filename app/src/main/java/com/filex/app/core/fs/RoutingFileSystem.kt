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
    /** Fallback for phones without root: the ADB-level shell user, enough for Android/data and hidden storage folders. */
    private val shizuku: RootFileSystem? = null,
) : FileSystem {

    /** Which helper opens what Android hides from apps: root first (it can do everything), else Shizuku. */
    private fun helper(): RootFileSystem? = when {
        rootEnabled() && (root as? RootFileSystem)?.isAvailable() != false -> root as? RootFileSystem
        shizuku?.isAvailable() == true -> shizuku
        else -> null
    }
    private fun usesRoot(h: RootFileSystem) = h !== shizuku

    /** Root reads app folders at their real place (/data/media); Shizuku's shell user goes through /storage as is. */
    private fun real(h: RootFileSystem, p: String) = if (usesRoot(h)) toReal(p) else p
    private fun FileItem.shownFrom(h: RootFileSystem) = if (usesRoot(h)) shown() else this

    private fun isShared(p: String) =
        p.startsWith("/storage/") || p == "/storage" || p.startsWith("/sdcard")

    /** Android/data and Android/obb on internal storage and on SD cards / USB drives (/storage/<id>/…). */
    private val appFolders = Regex("^(?:/storage/emulated/\\d+|/sdcard|/storage/(?!emulated/|self/)[^/]+)/Android/(?:data|obb)(?:/|$)")

    /** Android/data or Android/obb: handled by root or Shizuku when one is available. */
    private fun special(p: String): RootFileSystem? =
        if (!ArchivePaths.isInside(p) && appFolders.containsMatchIn(p)) helper() else null

    /** Where root really finds a storage path: /data/media/<user>/… inside, /mnt/media_rw/<id>/… for SD cards and USB. */
    private fun toReal(p: String): String {
        Regex("^/storage/emulated/(\\d+)/").find(p)?.let { m -> return "/data/media/${m.groupValues[1]}/" + p.substring(m.value.length) }
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.removePrefix("/sdcard/")
        Regex("^/storage/(?!emulated/|self/)([^/]+)/").find(p)?.let { m -> return "/mnt/media_rw/${m.groupValues[1]}/" + p.substring(m.value.length) }
        return p
    }

    private fun fromReal(p: String): String {
        Regex("^/data/media/(\\d+)/").find(p)?.let { m -> return "/storage/emulated/${m.groupValues[1]}/" + p.substring(m.value.length) }
        Regex("^/mnt/media_rw/([^/]+)/").find(p)?.let { m -> return "/storage/${m.groupValues[1]}/" + p.substring(m.value.length) }
        return p
    }

    /** The disk a real path is on; a rename can't cross disks (that would be a slow, uncancellable copy). */
    private fun diskOf(real: String) = Regex("^(/data/media/\\d+|/mnt/media_rw/[^/]+)(?:/|$)").find(real)?.groupValues?.get(1) ?: "/"

    /**
     * Root writes straight to the disk, past Android's storage layer, so a new file would belong to root and
     * the app owning that Android/data folder couldn't open it. Give it the folder's owner and label, like MT Manager.
     */
    private fun owned(h: RootFileSystem, path: String) { if (usesRoot(h)) h.inheritOwner(real(h, path)) }

    private fun FileItem.shown() = copy(path = fromReal(path))

    /** filex's own folders (its cache, downloaded previews): always readable the plain way. */
    private val ownData = Regex("^/data/(?:user/\\d+|data)/" + Regex.escape(com.filex.app.BuildConfig.APPLICATION_ID) + "(?:/|$)")

    private fun pick(path: String): FileSystem = when {
        ArchivePaths.isInside(path) -> archive
        !rootEnabled() || isShared(path) || ownData.containsMatchIn(path) -> local
        // "Root" is switched on in Settings but this phone has none (or it was denied): the plain way, not an error.
        (root as? RootFileSystem)?.isAvailable() == false -> local
        else -> root
    }

    /**
     * Storage folders Android hides from apps even with All files access (/storage, /storage/emulated,
     * /storage/self…): with root on, root lists them, like MT Manager.
     */
    private fun guarded(p: String) = p == "/storage" || p.trimEnd('/') == "/storage/emulated" || p.startsWith("/storage/self") || p == "/mnt" || p.startsWith("/mnt/")

    override fun list(dir: String): List<FileItem> {
        special(dir)?.let { h -> return h.list(real(h, dir)).map { it.shownFrom(h) } }
        val fs = pick(dir)
        if (fs !== local) return fs.list(dir)
        val h = if (guarded(dir)) helper() else null
        if (h != null) return runCatching { h.list(dir) }.getOrElse { local.list(dir) }
        // The normal way is refused: ask root / Shizuku instead of showing "Access denied".
        return try { local.list(dir) } catch (e: FsException) {
            val fallback = helper() ?: throw e
            runCatching { fallback.list(dir) }.getOrElse { throw e }
        }
    }

    override fun stat(path: String): FileItem? {
        special(path)?.let { h -> return h.stat(real(h, path))?.shownFrom(h) }
        val fs = pick(path)
        val found = fs.stat(path)
        if (found != null || fs !== local) return found
        // Only where Android hides the folder from apps; a plain "doesn't exist yet" (checked for every file
        // a copy writes) must not cost a root or Shizuku command each time.
        val hidden = guarded(path) || java.io.File(path).parentFile?.canRead() == false
        val h = if (hidden) helper() else null
        return h?.let { runCatching { it.stat(path) }.getOrNull() }
    }

    override fun exists(path: String) = special(path)?.let { h -> h.exists(real(h, path)) } ?: pick(path).exists(path)
    override fun mkdirs(path: String) = special(path)?.let { h -> h.mkdirs(real(h, path)); owned(h, path) } ?: pick(path).mkdirs(path)
    override fun createFile(path: String) = special(path)?.let { h -> h.createFile(real(h, path)); owned(h, path) } ?: pick(path).createFile(path)
    override fun deleteSingle(path: String) = special(path)?.let { h -> h.deleteSingle(real(h, path)) } ?: pick(path).deleteSingle(path)

    override fun rename(from: String, to: String): Boolean {
        val h = special(from) ?: special(to)
        if (h != null) {
            // The helper sees all of storage, so moves between Android/data and the rest work too.
            if (!(special(from) != null || isShared(from)) || !(special(to) != null || isShared(to))) return false
            if (usesRoot(h) && diskOf(real(h, from)) != diskOf(real(h, to))) return false
            val ok = h.rename(real(h, from), real(h, to))
            if (ok && special(to) != null) owned(h, to)
            return ok
        }
        val a = pick(from)
        return if (a === pick(to)) a.rename(from, to) else false
    }

    override fun replace(from: String, to: String): Boolean {
        val h = special(from) ?: special(to)
        if (h != null) {
            val ok = h.replace(real(h, from), real(h, to))
            // Like rename / openWrite: the result belongs to the app that owns the folder, not to root.
            if (ok && special(to) != null) owned(h, to)
            return ok
        }
        val a = pick(from)
        return if (a === pick(to)) a.replace(from, to) else false
    }

    override fun readRange(path: String, offset: Long, length: Int): ByteArray? =
        special(path)?.let { h -> h.readRange(real(h, path), offset, length) } ?: pick(path).readRange(path, offset, length)

    override fun openRead(path: String): InputStream = special(path)?.let { h -> h.openRead(real(h, path)) } ?: pick(path).openRead(path)
    override fun openWrite(path: String): OutputStream = special(path)?.let { h ->
        val out = h.openWrite(real(h, path))
        if (!usesRoot(h)) out
        else object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() { try { super.close() } finally { runCatching { owned(h, path) } } }
        }
    } ?: pick(path).openWrite(path)
    override fun setLastModified(path: String, time: Long) {
        special(path)?.let { h -> h.setLastModified(real(h, path), time); return }
        pick(path).setLastModified(path, time)
    }
    override fun childCount(path: String) = special(path)?.let { h -> h.childCount(real(h, path)) } ?: pick(path).childCount(path)
    override fun freeSpace(path: String) = pick(path).freeSpace(path)
    override fun totalSpace(path: String) = pick(path).totalSpace(path)
}
