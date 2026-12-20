package com.filex.app.core.fs

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/** Plain java.io / NIO backend. Works anywhere the app has "All files access". */
class LocalFileSystem : FileSystem {

    override fun list(dir: String): List<FileItem> {
        val f = File(dir)
        if (!f.exists()) throw FsException("Folder does not exist")
        if (!f.isDirectory) throw FsException("Not a folder")
        val names = f.list() ?: throw FsException("Access denied")
        // One attribute read per entry (instead of ~6 separate checks); folder sizes come later via childCount.
        return names.map { quickItem(File(f, it)) }
    }

    override fun stat(path: String): FileItem? {
        val f = File(path)
        return if (f.exists() || isSymlink(f)) f.toItem(countChildren = false) else null
    }

    override fun mkdirs(path: String) {
        val f = File(path)
        if (f.isDirectory) return
        if (f.exists()) throw FsException("A file named \"${f.name}\" already exists")
        if (!f.mkdirs()) throw FsException("Cannot create folder \"${f.name}\"")
    }

    override fun createFile(path: String) {
        val f = File(path)
        if (f.exists()) throw FsException("\"${f.name}\" already exists")
        try {
            if (!f.createNewFile()) throw FsException("Cannot create \"${f.name}\"")
        } catch (e: java.io.IOException) {
            throw FsException("Cannot create \"${f.name}\": ${e.message}", e)
        }
    }

    override fun deleteSingle(path: String) {
        val f = File(path)
        if (!f.delete() && (f.exists() || isSymlink(f))) {
            throw FsException("Cannot delete \"${f.name}\"")
        }
    }

    override fun rename(from: String, to: String): Boolean {
        val src = File(from)
        val dst = File(to)
        // "a.txt" -> "A.txt" on storage that ignores case: both names are one file, so two steps via a temporary name.
        if (from != to && from.equals(to, ignoreCase = true) && dst.exists() &&
            runCatching { Files.isSameFile(src.toPath(), dst.toPath()) }.getOrDefault(false)
        ) {
            val x = File(dst.parentFile, ".fx-" + java.util.UUID.randomUUID().toString().take(8) + ".ren")
            if (x.exists() || !src.renameTo(x)) return false
            if (x.renameTo(dst)) return true
            x.renameTo(src)
            return false
        }
        // A broken link doesn't "exist" for File.exists(), yet rename(2) would silently replace it.
        if (dst.exists() || Files.exists(dst.toPath(), LinkOption.NOFOLLOW_LINKS)) return false
        return src.renameTo(dst)
    }

    /**
     * rename(2) swaps the new file in atomically: the old one is never missing or half-written.
     * A folder is never replaced (it would be lost or hidden); the slower fallback only runs where the
     * atomic rename isn't supported at all.
     */
    override fun replace(from: String, to: String): Boolean {
        val dst = File(to).toPath()
        if (Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)) return false
        if (Files.isDirectory(File(from).toPath(), LinkOption.NOFOLLOW_LINKS)) return false
        return try {
            Files.move(
                File(from).toPath(), dst,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
            true
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            super.replace(from, to)
        } catch (e: Exception) {
            false
        }
    }

    override fun readRange(path: String, offset: Long, length: Int): ByteArray? = runCatching {
        java.io.RandomAccessFile(path, "r").use { raf ->
            raf.seek(offset)
            val buf = ByteArray(length)
            var got = 0
            while (got < length) { val n = raf.read(buf, got, length - got); if (n < 0) break; got += n }
            if (got == length) buf else buf.copyOf(got)
        }
    }.getOrNull()

    override fun openRead(path: String): InputStream = try {
        FileInputStream(path)
    } catch (e: Exception) {
        throw FsException("Cannot read \"${File(path).name}\": ${e.message}", e)
    }

    override fun openWrite(path: String): OutputStream = try {
        FileOutputStream(path)
    } catch (e: Exception) {
        throw FsException("Cannot write \"${File(path).name}\": ${e.message}", e)
    }

    override fun setLastModified(path: String, time: Long) {
        runCatching { File(path).setLastModified(time) }
    }

    override fun childCount(path: String): Int = runCatching { File(path).list()?.size }.getOrNull() ?: -1

    private fun quickItem(file: File): FileItem {
        val p = file.toPath()
        val a = runCatching { Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
            ?: return file.toItem(countChildren = false)
        if (a.isSymbolicLink) {
            // Links show what they point to (folder or file); a broken link keeps its own date.
            val t = runCatching { Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes::class.java) }.getOrNull()
            return FileItem(
                path = file.absolutePath, name = file.name, isDirectory = t?.isDirectory == true,
                size = if (t?.isDirectory == true) 0L else t?.size() ?: 0L,
                lastModified = (t ?: a).lastModifiedTime().toMillis(), isSymlink = true,
            )
        }
        return FileItem(
            path = file.absolutePath, name = file.name, isDirectory = a.isDirectory,
            size = if (a.isDirectory) 0L else a.size(), lastModified = a.lastModifiedTime().toMillis(),
        )
    }

    override fun freeSpace(path: String): Long = runCatching { File(path).usableSpace }.getOrDefault(0L)
    override fun totalSpace(path: String): Long = runCatching { File(path).totalSpace }.getOrDefault(0L)

    private fun isSymlink(f: File): Boolean =
        runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)

    private fun File.toItem(countChildren: Boolean): FileItem {
        val link = isSymlink(this)
        val dir = isDirectory
        val count = if (dir && countChildren) (runCatching { list()?.size }.getOrNull() ?: -1) else -1
        return FileItem(
            path = absolutePath,
            name = name.ifEmpty { absolutePath },
            isDirectory = dir,
            size = if (dir) 0L else length(),
            lastModified = if (link && !exists()) linkModified(this) else lastModified(),
            isSymlink = link,
            childCount = count,
            canRead = canRead(),
            canWrite = canWrite(),
        )
    }

    private fun linkModified(f: File): Long = runCatching {
        Files.getLastModifiedTime(f.toPath(), LinkOption.NOFOLLOW_LINKS).toMillis()
    }.getOrDefault(0L)
}
