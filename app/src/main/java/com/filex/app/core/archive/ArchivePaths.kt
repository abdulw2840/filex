package com.filex.app.core.archive

/**
 * Archive contents are addressed with a "!" after the archive file:
 *   /sdcard/a.zip!           -> root of the archive
 *   /sdcard/a.zip!/dir/f.txt -> an entry
 * The normal path helpers (parent/join/name) keep working on these strings,
 * and the parent of "/sdcard/a.zip!" is "/sdcard", so ".." leaves the archive.
 */
object ArchivePaths {
    enum class Format { ZIP, SEVEN_Z, RAR, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, TAR_LZMA, TAR_LZ4, GZ, BZ2, XZ, PAYLOAD }

    private val zipLike = listOf(".zip", ".jar", ".apk", ".apks", ".apkm", ".xapk", ".aab")

    fun formatOf(name: String): Format? {
        val n = name.lowercase()
        // A bare dotfile like ".zip" has no base name: not an archive.
        val exts = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.lzma", ".tar.lz4") + zipLike + listOf(".7z", ".7z.001", ".rar", ".tar", ".tgz", ".tbz2", ".tbz", ".txz", ".tlz", ".gz", ".bz2", ".xz", ".bin")
        val ext = exts.firstOrNull { n.endsWith(it) } ?: return null
        if (n.length <= ext.length) return null
        return when {
            zipLike.any { n.endsWith(it) } -> Format.ZIP
            n.endsWith(".7z") || n.endsWith(".7z.001") -> Format.SEVEN_Z
            n.endsWith(".rar") -> Format.RAR
            n.endsWith(".tar") -> Format.TAR
            n.endsWith(".tar.gz") || n.endsWith(".tgz") -> Format.TAR_GZ
            n.endsWith(".tar.bz2") || n.endsWith(".tbz2") || n.endsWith(".tbz") -> Format.TAR_BZ2
            n.endsWith(".tar.xz") || n.endsWith(".txz") -> Format.TAR_XZ
            n.endsWith(".tar.lzma") || n.endsWith(".tlz") -> Format.TAR_LZMA
            n.endsWith(".tar.lz4") -> Format.TAR_LZ4
            n.endsWith(".gz") -> Format.GZ
            n.endsWith(".bz2") -> Format.BZ2
            n.endsWith(".xz") -> Format.XZ
            // An Android update package (payload.bin) opens like a zip of partition images. Other .bin files are
            // only treated like this after a look at their first bytes (see BrowserViewModel.open).
            n.endsWith(".bin") -> Format.PAYLOAD
            else -> null
        }
    }

    fun isArchive(name: String) = formatOf(name) != null

    /** Splits "/x/a.zip!/d/f" into ("/x/a.zip", "d/f"); null for normal paths. */
    fun split(path: String): Pair<String, String>? {
        // On a server a "!" is just part of a name; archives there are downloaded before they're opened.
        if (com.filex.app.core.fs.RemotePaths.isInside(path)) return null
        var i = path.indexOf('!')
        while (i > 0) {
            val archive = path.substring(0, i)
            val rest = path.substring(i + 1)
            if ((rest.isEmpty() || rest.startsWith("/")) && isArchive(archive.substringAfterLast('/'))) {
                return archive to rest.trim('/')
            }
            i = path.indexOf('!', i + 1)
        }
        return null
    }

    fun isInside(path: String) = split(path) != null
    fun root(archive: String) = "$archive!"
}
