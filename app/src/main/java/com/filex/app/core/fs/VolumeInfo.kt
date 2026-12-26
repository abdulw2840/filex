package com.filex.app.core.fs

import java.io.File

/**
 * What the filesystem behind a path can store. USB sticks and SD cards are usually FAT32 / exFAT:
 * FAT32 can't hold files of 4 GB or more, and FAT/exFAT/NTFS reject some characters in names.
 * Knowing this up front turns a late, cryptic failure into a clear message (or a safe rename).
 */
data class VolumeInfo(val root: String, val type: String?) {
    val isFat32 get() = type == "vfat" || type == "msdos"
    /** Windows-style filesystems: no  \ : * ? " < > |  in names. */
    val restrictsNames get() = type in setOf("vfat", "msdos", "exfat", "sdfat", "texfat", "ntfs", "ntfs3", "tntfs", "fuseblk")

    companion object {
        const val FAT32_MAX = 4L * 1024 * 1024 * 1024 - 1
        private val bad = Regex("""[\\:*?"<>|\x00-\x1F]""")

        /** Volume root: /storage/emulated/0, /storage/XXXX-XXXX, /mnt/media_rw/XXXX, or "/". */
        fun rootOf(path: String): String {
            // Each server is its own drive (a move between two is a copy and delete, like between phone and SD card).
            if (RemotePaths.isInside(path)) return RemotePaths.serverRoot(path) ?: RemotePaths.ROOT
            val p = path.removeSuffix("/")
            if (p == "/storage/self/primary" || p.startsWith("/storage/self/primary/")) return "/storage/emulated/0"
            Regex("^(/storage/emulated/\\d+|/storage/[^/]+|/mnt/media_rw/[^/]+)").find(p)?.let { return it.value }
            if (p == "/sdcard" || p.startsWith("/sdcard/")) return "/storage/emulated/0"
            return "/"
        }

        fun sameVolume(a: String, b: String) = rootOf(a) == rootOf(b)

        fun of(path: String): VolumeInfo {
            val root = rootOf(path)
            val id = root.substringAfterLast('/')
            val type = runCatching {
                // FUSE hides the real type of /storage/XXXX; the raw mount is /mnt/media_rw/XXXX.
                val mounts = File("/proc/mounts").readLines().map { it.split(' ') }.filter { it.size >= 3 }
                (mounts.firstOrNull { it[1] == "/mnt/media_rw/$id" } ?: mounts.firstOrNull { it[1] == root })?.get(2)
            }.getOrNull()
            return VolumeInfo(root, type)
        }

        /** Replaces characters Windows-style filesystems reject; also trims trailing dots/spaces. */
        fun safeName(name: String): String {
            val s = name.replace(bad, "_").trimEnd('.', ' ')
            return s.ifEmpty { "_" }
        }
    }
}
