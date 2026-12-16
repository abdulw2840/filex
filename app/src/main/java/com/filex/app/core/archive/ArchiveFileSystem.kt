package com.filex.app.core.archive

import com.filex.app.core.archive.ArchivePaths.Format
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import com.github.junrar.Archive as RarArchive

/** Thrown when an encrypted archive is opened without (or with a wrong) password. */
class ArchivePasswordException(val archive: String, message: String = "Password required") : FsException(message)

/**
 * Read-only view of zip / 7z / rar / tar(.gz/.bz2/.xz) / gz / bz2 / xz files as folders.
 * Entry tables are indexed once per archive (and re-indexed if the file changes).
 * Extraction = normal copy out of the archive through OperationManager.
 */
class ArchiveFileSystem(private val tempDir: () -> File) : FileSystem {

    private class Entry(val inner: String, val isDir: Boolean, val size: Long, val time: Long)

    private class Index(
        val stamp: Long,
        val format: Format,
        val encrypted: Boolean,
        val entries: Map<String, Entry>,
        val children: Map<String, List<Entry>>,
    )

    private val indexes = object : LinkedHashMap<String, Index>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Index>?) = size > 6
    }
    /** archive path -> (password, file stamp). A password is forgotten as soon as the file changes. */
    private val passwords = ConcurrentHashMap<String, Pair<String, Long>>()

    private fun stampOf(file: File) = file.lastModified() xor file.length()

    private fun passwordFor(archive: String, stamp: Long): String? {
        val p = passwords[archive] ?: return null
        if (p.second != stamp) { passwords.remove(archive); return null }
        return p.first
    }

    /** Only call after [checkPassword] returned true. */
    fun setPassword(archive: String, password: String) {
        passwords[archive] = password to stampOf(File(archive))
        synchronized(indexes) { indexes.remove(archive) }
    }

    /** True when the archive (as it is now) can't be read without a password we don't have. Blocking. */
    fun needsPassword(archive: String): Boolean = try {
        index(archive); false
    } catch (e: ArchivePasswordException) {
        true
    } catch (e: Exception) {
        false // unreadable/corrupt: let the extract task report the real error
    }

    /**
     * Verifies [password] by actually decrypting the smallest encrypted entry. Blocking.
     * Never stores anything.
     */
    fun checkPassword(archive: String, password: String): Boolean {
        val file = File(archive)
        val sink = ByteArray(64 * 1024)
        fun drain(input: InputStream) = input.use { while (it.read(sink) >= 0) Unit }
        return try {
            when (ArchivePaths.formatOf(file.name)) {
                Format.ZIP -> ZipFile(file, password.toCharArray()).use { zf ->
                    val h = zf.fileHeaders.filter { it.isEncrypted && !it.isDirectory }.minByOrNull { it.compressedSize }
                        ?: return true
                    drain(zf.getInputStream(h))
                }
                Format.SEVEN_Z -> sevenZ(file, password).use { sz ->
                    var e = sz.nextEntry
                    while (e != null && (e.isDirectory || !e.hasStream())) e = sz.nextEntry
                    if (e != null) while (sz.read(sink) >= 0) Unit
                }
                Format.RAR -> rar(file, password).use { arch ->
                    val h = arch.fileHeaders.filter { !it.isDirectory }.minByOrNull { it.fullUnpackSize } ?: return true
                    arch.extractFile(h, object : OutputStream() {
                        override fun write(b: Int) = Unit
                        override fun write(b: ByteArray, off: Int, len: Int) = Unit
                    })
                }
                else -> Unit
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------ index

    private fun split(path: String) = ArchivePaths.split(path) ?: throw FsException("Not an archive path")

    private fun index(archive: String): Index {
        val file = File(archive)
        if (!file.canRead()) throw FsException("Cannot read archive (copy it to internal storage first)")
        val stamp = stampOf(file)
        synchronized(indexes) { indexes[archive]?.takeIf { it.stamp == stamp }?.let { return it } }
        val format = ArchivePaths.formatOf(file.name) ?: throw FsException("Unsupported archive")
        val raw = ArrayList<Entry>()
        var encrypted = false
        val pw = passwordFor(archive, stamp)
        try {
            when (format) {
                Format.ZIP -> ZipFile(file).use { zf ->
                    for (h in zf.fileHeaders) {
                        if (h.isEncrypted) encrypted = true
                        raw += Entry(h.fileName, h.isDirectory, h.uncompressedSize, h.lastModifiedTimeEpoch)
                    }
                }
                Format.SEVEN_Z -> sevenZ(file, pw).use { sz ->
                    for (e in sz.entries) {
                        if (e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true) encrypted = true
                        raw += Entry(e.name ?: continue, e.isDirectory, e.size, if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0)
                    }
                }
                Format.RAR -> rar(file, pw).use { arch ->
                    if (arch.isEncrypted) encrypted = true
                    for (h in arch.fileHeaders) {
                        if (h.isEncrypted) encrypted = true
                        raw += Entry(h.fileName.replace('\\', '/'), h.isDirectory, h.fullUnpackSize.coerceAtLeast(0), h.mTime?.time ?: 0)
                    }
                }
                Format.TAR, Format.TAR_GZ, Format.TAR_BZ2, Format.TAR_XZ -> tar(file, format).use { t ->
                    while (true) {
                        val e = t.nextEntry ?: break
                        if (e.isSymbolicLink || e.isLink) continue
                        raw += Entry(e.name, e.isDirectory, e.size, e.modTime?.time ?: 0)
                    }
                }
                Format.GZ, Format.BZ2, Format.XZ ->
                    raw += Entry(file.name.substringBeforeLast('.'), false, 0, file.lastModified())
            }
        } catch (e: FsException) {
            throw e
        } catch (e: Exception) {
            throw mapError(archive, e)
        }
        // Encrypted content: ask for the password before showing anything (one prompt, then it just works).
        if (encrypted && pw == null) throw ArchivePasswordException(archive)

        val entries = HashMap<String, Entry>()
        val children = HashMap<String, MutableList<Entry>>()
        fun add(e: Entry) {
            if (e.inner.isEmpty() || entries.containsKey(e.inner)) return
            entries[e.inner] = e
            val parent = e.inner.substringBeforeLast('/', "")
            if (parent.isNotEmpty() && !entries.containsKey(parent)) add(Entry(parent, true, 0, e.time))
            children.getOrPut(parent) { ArrayList() } += e
        }
        for (e in raw) {
            val clean = e.inner.replace('\\', '/').trim('/').removePrefix("./")
                .split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")
            add(Entry(clean, e.isDir, e.size, e.time))
        }
        val idx = Index(stamp, format, encrypted, entries, children)
        synchronized(indexes) { indexes[archive] = idx }
        return idx
    }

    private fun mapError(archive: String, e: Exception): FsException {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            e is ZipException && e.type == ZipException.Type.WRONG_PASSWORD -> ArchivePasswordException(archive, "Wrong password")
            msg.contains("password", true) || e.javaClass.simpleName.contains("Password") ->
                ArchivePasswordException(archive, if (passwords.containsKey(archive)) "Wrong password" else "Password required")
            e.javaClass.simpleName.contains("RarV5") || msg.contains("RAR5", true) || msg.contains("v5", true) ->
                FsException("RAR5 archives aren't supported yet")
            else -> FsException("Cannot read archive: $msg", e)
        }
    }

    private fun sevenZ(file: File, pw: String?): SevenZFile =
        SevenZFile.builder().setFile(file).apply { if (pw != null) setPassword(pw.toCharArray()) }.get()

    private fun rar(file: File, pw: String?): RarArchive = if (pw == null) RarArchive(file) else RarArchive(file, pw)

    private fun decompress(file: File, format: Format): InputStream {
        val raw = BufferedInputStream(FileInputStream(file), 64 * 1024)
        return when (format) {
            Format.TAR_GZ, Format.GZ -> GzipCompressorInputStream(raw, true)
            Format.TAR_BZ2, Format.BZ2 -> BZip2CompressorInputStream(raw, true)
            Format.TAR_XZ, Format.XZ -> XZCompressorInputStream(raw, true)
            else -> raw
        }
    }

    private fun tar(file: File, format: Format): TarArchiveInputStream = TarArchiveInputStream(decompress(file, format))

    // ------------------------------------------------------------------ FileSystem

    private fun item(archive: String, e: Entry, idx: Index) = FileItem(
        path = "${ArchivePaths.root(archive)}/${e.inner}",
        name = e.inner.substringAfterLast('/'),
        isDirectory = e.isDir,
        size = if (e.isDir) 0 else e.size.coerceAtLeast(0),
        lastModified = e.time,
        childCount = if (e.isDir) idx.children[e.inner]?.size ?: 0 else -1,
        canWrite = false,
    )

    override fun list(dir: String): List<FileItem> {
        val (archive, inner) = split(dir)
        val idx = index(archive)
        if (inner.isNotEmpty() && idx.entries[inner]?.isDir != true) throw FsException("Folder not found in archive")
        return idx.children[inner].orEmpty().map { item(archive, it, idx) }
    }

    override fun stat(path: String): FileItem? {
        val (archive, inner) = split(path)
        val idx = try { index(archive) } catch (e: ArchivePasswordException) { throw e } catch (e: FsException) { return null }
        if (inner.isEmpty()) {
            return FileItem(ArchivePaths.root(archive), File(archive).name, true, 0, File(archive).lastModified(),
                childCount = idx.children[""]?.size ?: 0, canWrite = false)
        }
        return idx.entries[inner]?.let { item(archive, it, idx) }
    }

    override fun openRead(path: String): InputStream {
        val (archive, inner) = split(path)
        val idx = index(archive)
        idx.entries[inner]?.takeIf { !it.isDir } ?: throw FsException("File not found in archive")
        val file = File(archive)
        val pw = passwordFor(archive, stampOf(file))
        try {
            return when (idx.format) {
                Format.ZIP -> {
                    val zf = if (pw != null) ZipFile(file, pw.toCharArray()) else ZipFile(file)
                    val h = zf.fileHeaders.firstOrNull { it.fileName.trim('/').removePrefix("./") == inner }
                        ?: zf.fileHeaders.firstOrNull { it.fileName.replace('\\', '/').trim('/') == inner }
                        ?: run { zf.close(); throw FsException("Entry not found") }
                    closing(zf.getInputStream(h), zf)
                }
                Format.SEVEN_Z -> {
                    val sz = sevenZ(file, pw)
                    var e = sz.nextEntry
                    while (e != null && (e.isDirectory || e.name?.trim('/')?.removePrefix("./") != inner)) e = sz.nextEntry
                    if (e == null) { sz.close(); throw FsException("Entry not found") }
                    object : InputStream() {
                        override fun read(): Int { val b = ByteArray(1); return if (sz.read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
                        override fun read(b: ByteArray, off: Int, len: Int) = sz.read(b, off, len)
                        override fun close() = sz.close()
                    }
                }
                Format.RAR -> {
                    // junrar extracts to a stream; stage the entry in cache and delete it on close.
                    val tmp = File(tempDir(), "rar_${System.nanoTime()}")
                    rar(file, pw).use { arch ->
                        val h = arch.fileHeaders.firstOrNull { it.fileName.replace('\\', '/').trim('/') == inner }
                            ?: throw FsException("Entry not found")
                        tmp.outputStream().use { arch.extractFile(h, it) }
                    }
                    object : FilterInputStream(FileInputStream(tmp)) {
                        override fun close() { super.close(); tmp.delete() }
                    }
                }
                Format.TAR, Format.TAR_GZ, Format.TAR_BZ2, Format.TAR_XZ -> {
                    val t = tar(file, idx.format)
                    var e = t.nextEntry
                    while (e != null && (e.isDirectory || e.name.trim('/').removePrefix("./") != inner)) e = t.nextEntry
                    if (e == null) { t.close(); throw FsException("Entry not found") }
                    t // positioned at the entry; reads stop at the entry's end
                }
                Format.GZ, Format.BZ2, Format.XZ -> decompress(file, idx.format)
            }
        } catch (e: FsException) {
            throw e
        } catch (e: Exception) {
            throw mapError(archive, e)
        }
    }

    private fun closing(stream: InputStream, other: AutoCloseable) = object : FilterInputStream(stream) {
        override fun close() { try { super.close() } finally { other.close() } }
    }

    private fun readOnly(): Nothing = throw FsException("Archives are read-only — extract first")
    override fun mkdirs(path: String) = readOnly()
    override fun createFile(path: String) = readOnly()
    override fun deleteSingle(path: String) = readOnly()
    override fun rename(from: String, to: String) = false
    override fun openWrite(path: String): OutputStream = readOnly()
    override fun setLastModified(path: String, time: Long) = Unit
    override fun freeSpace(path: String) = 0L
    override fun totalSpace(path: String) = 0L
}
