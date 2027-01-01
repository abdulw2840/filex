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
    /** FTP / FTPS / SFTP servers, under [RemotePaths.ROOT]; made the first time a server path is used. */
    remote: (() -> FileSystem)? = null,
) : FileSystem {
    private val remoteFs: FileSystem? by lazy { remote?.invoke() }

    /** Which helper opens what Android hides from apps: root first (it can do everything), else Shizuku. */
    private fun helper(): RootFileSystem? = when {
        rootEnabled() && (root as? RootFileSystem)?.isAvailable() != false -> root as? RootFileSystem
        shizuku?.isAvailable() == true -> shizuku
        else -> null
    }
    private fun usesRoot(h: RootFileSystem) = h !== shizuku

    /** Root reads app folders at their real place (/data/media); Shizuku's shell user goes through /storage as is. */
    private fun real(h: RootFileSystem, p: String) = if (usesRoot(h)) toReal(norm(p)) else norm(p)

    // Made once: these are asked for every file of a folder.
    private val userStorage = Regex("^/storage/emulated/\\d+$")
    private val inEmulated = Regex("^/storage/emulated/(\\d+)(?:/|$)")
    private val inVolume = Regex("^/storage/(?!emulated(?:/|$)|self(?:/|$))([^/]+)(?:/|$)")
    private val inMedia = Regex("^/data/media/(\\d+)/")
    private val inRaw = Regex("^/mnt/media_rw/([^/]+)/")
    private val disk = Regex("^(/data/media/\\d+|/mnt/media_rw/[^/]+|/mnt/expand/[^/]+|/storage/[^/]+|/mnt/[^/]+|/[^/]*)(?:/|$)")

    /** Android/data and Android/obb in any letter case (storage ignores case): spelled the way they really are. */
    private val appCase = Regex("^(/storage/emulated/\\d+|/sdcard|/storage/(?!emulated/|self/)[^/]+)/(?i:android)/(?i:(data|obb))(?=/|$)")

    /**
     * One spelling per folder before deciding whether it's an app folder: "//" and "/./" collapsed, ".." resolved
     * ("Download/../Android/data/x" is an app folder, "Android/data/../Download/x" isn't),
     * /storage/self/primary (a link to the current user's storage) and Android/DATA written out the usual way.
     */
    private fun norm(p: String): String {
        if (ArchivePaths.isInside(p)) return p
        var s = p
        // Nearly every path is written the usual way already; this runs for every single file.
        if (s.startsWith("/") && !s.contains("//") && !s.contains("/.") && (s.length == 1 || !s.endsWith("/"))) Unit
        else if (s.startsWith("/")) {
            val parts = ArrayList<String>()
            for (part in s.split('/')) when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += part
            }
            s = "/" + parts.joinToString("/")
        } else {
            while (s.contains("//")) s = s.replace("//", "/")
            while (s.contains("/./")) s = s.replace("/./", "/")
            if (s.length > 2 && s.endsWith("/.")) s = s.dropLast(2)
        }
        if (s == "/storage/self/primary" || s.startsWith("/storage/self/primary/")) {
            val me = runCatching { StorageRoots.internal }.getOrNull()
            if (me != null && userStorage.matches(me)) s = me + s.removePrefix("/storage/self/primary")
        }
        if (!s.contains("/android/", ignoreCase = true)) return s
        return appCase.replace(s) { m -> m.groupValues[1] + "/Android/" + m.groupValues[2].lowercase() }
    }
    private fun FileItem.shownFrom(h: RootFileSystem) = if (usesRoot(h)) shown() else this

    private fun isShared(p: String) =
        p.startsWith("/storage/") || p == "/storage" || p == "/sdcard" || p.startsWith("/sdcard/")

    /** Android/data and Android/obb on internal storage and on SD cards / USB drives (/storage/<id>/…). */
    private val appFolders = Regex("^(?:/storage/emulated/\\d+|/sdcard|/storage/(?!emulated/|self/)[^/]+)/Android/(?:data|obb)(?:/|$)")

    /** Android/data or Android/obb: handled by root or Shizuku when one is available. */
    private fun special(p: String): RootFileSystem? =
        if (!ArchivePaths.isInside(p) && !RemotePaths.isInside(p) && appFolders.containsMatchIn(norm(p))) helper() else null

    /** Where root really finds a storage path: /data/media/<user>/… inside, /mnt/media_rw/<id>/… for SD cards and USB. */
    private fun toReal(p: String): String {
        inEmulated.find(p)?.let { m ->
            val rest = p.substring(m.value.length)
            return if (rest.isEmpty()) "/data/media/${m.groupValues[1]}" else "/data/media/${m.groupValues[1]}/$rest"
        }
        if (p == "/sdcard") return "/data/media/0"
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.removePrefix("/sdcard/")
        inVolume.find(p)?.let { m ->
            val rest = p.substring(m.value.length)
            return if (rest.isEmpty()) "/mnt/media_rw/${m.groupValues[1]}" else "/mnt/media_rw/${m.groupValues[1]}/$rest"
        }
        return p
    }

    /** Where root reads [path], and the other way round: for checks that have to look at the same file. */
    internal fun placeForRoot(path: String): String = toReal(norm(path))
    internal fun placeShown(real: String): String = fromReal(real)

    private fun fromReal(p: String): String {
        inMedia.find(p)?.let { m -> return "/storage/emulated/${m.groupValues[1]}/" + p.substring(m.value.length) }
        inRaw.find(p)?.let { m -> return "/storage/${m.groupValues[1]}/" + p.substring(m.value.length) }
        return p
    }

    /**
     * The disk a (shown) path is on; a rename can't cross disks (that would be a slow, uncancellable copy).
     * Storage drives by their real place; anything else by its top folder (/data, /system, /cache, /vendor…),
     * so two different mounts are never treated as one. (Root and Shizuku also compare device numbers.)
     */
    private fun diskOf(shown: String): String {
        val r = toReal(norm(shown))
        return disk.find(r)?.groupValues?.get(1) ?: "/"
    }

    /**
     * Root writes straight to the disk, past Android's storage layer, so a new file would belong to root and
     * the app owning that Android/data folder couldn't open it. Give it the folder's owner and label, like MT Manager.
     */
    private fun owned(h: RootFileSystem, path: String) { if (usesRoot(h)) h.inheritOwner(real(h, path)) }

    private fun FileItem.shown() = copy(path = fromReal(path))

    /** filex's own folders (its cache, downloaded previews): always readable the plain way. */
    private val ownData = Regex("^/data/(?:user/\\d+|user_de/\\d+|data)/" + Regex.escape(com.filex.app.BuildConfig.APPLICATION_ID) + "(?:/|$)")

    private fun pick(path: String): FileSystem = when {
        RemotePaths.isInside(path) -> remoteFs ?: throw FsException("Servers aren't available here")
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
    private fun guarded(p: String) = p.trimEnd('/') == "/storage" || p.trimEnd('/') == "/storage/emulated" ||
        p == "/storage/self" || p.startsWith("/storage/self/") || p == "/mnt" || p.startsWith("/mnt/")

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

    // Through stat(): it also asks root / Shizuku where Android hides a folder from the normal way.
    override fun exists(path: String) = special(path)?.let { h -> h.exists(real(h, path)) } ?: (stat(path) != null)
    override fun mkdirs(path: String) {
        val h = special(path) ?: return pick(path).mkdirs(path)
        // mkdir -p makes every missing level as root: each new one gets its owner, top first (each copies its parent).
        val missing = ArrayList<String>()
        var p: String? = norm(path).trimEnd('/')
        while (p != null && p.isNotEmpty() && special(p) != null && !h.exists(real(h, p))) { missing += p; p = PathUtils.parent(p) }
        h.mkdirs(real(h, path))
        for (m in missing.asReversed()) owned(h, m)
    }
    override fun createFile(path: String) = special(path)?.let { h -> h.createFile(real(h, path)); owned(h, path) } ?: pick(path).createFile(path)
    override fun deleteSingle(path: String) = special(path)?.let { h -> h.deleteSingle(real(h, path)) } ?: pick(path).deleteSingle(path)

    override fun rename(from: String, to: String): Boolean {
        val h = special(from) ?: special(to)
        if (h != null) {
            // The helper sees all of storage, so moves between Android/data and the rest work too.
            if (!(special(from) != null || isShared(from)) || !(special(to) != null || isShared(to))) return false
            if (diskOf(from) != diskOf(to)) return false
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
            // The same limits as rename: shared storage or app folders only, never across disks.
            if (!(special(from) != null || isShared(from)) || !(special(to) != null || isShared(to))) return false
            if (diskOf(from) != diskOf(to)) return false
            val before = runCatching { h.stat(real(h, to)) }.getOrNull()
            val ok = h.replace(real(h, from), real(h, to))
            // Like rename / openWrite: a NEW file belongs to the app that owns the folder, not to root. A replaced
            // file already got the old one's owner, mode and label back; resetting them here would undo that.
            if (ok && special(to) != null && (before == null || before.isSymlink)) owned(h, to)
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
    override fun freeSpace(path: String): Long = special(path)?.let { h -> h.freeSpace(real(h, path)) } ?: pick(path).freeSpace(path)
    override fun totalSpace(path: String): Long = special(path)?.let { h -> h.totalSpace(real(h, path)) } ?: pick(path).totalSpace(path)
}
