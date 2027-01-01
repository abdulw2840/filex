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
import com.github.junrar.Archive as RarArchive
import com.github.junrar.rarfile.FileHeader as RarHeader
import net.lingala.zip4j.model.FileHeader as ZipHeader
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry

/** Thrown when an encrypted archive is opened without (or with a wrong) password. */
class ArchivePasswordException(val archive: String, message: String = "Password required") : FsException(message)

/**
 * Read-only view of zip / 7z / rar / tar(.gz/.bz2/.xz) / gz / bz2 / xz files as folders.
 * Entry tables are indexed once per archive (and re-indexed if the file changes).
 * Extraction = normal copy out of the archive through OperationManager.
 */
class ArchiveFileSystem(private val tempDir: () -> File) : FileSystem {
    private companion object {
        const val IDLE_MS = 20_000L
        /** More entries than any real archive has: a crafted one can't fill memory (or hang the listing) with them. */
        const val MAX_ENTRIES = 1_000_000
        /** Archives whose password is remembered (the least recently used is forgotten first). */
        const val MAX_PASSWORDS = 64
    }

    /** Listing stops (with an error) when the job that asked for it was stopped, or the archive is absurdly big. */
    private fun indexGuard(count: Int) {
        if (Thread.currentThread().isInterrupted) throw FsException("Stopped")
        if (count > MAX_ENTRIES) throw FsException("This archive has more than 1,000,000 entries, too many to open")
    }

    /**
     * [order]: position in a tar stream (counting every entry), so reads can continue forward instead of restarting.
     * [source]: the cleaned name of the entry at that position when it isn't this one (a tar hard link's contents).
     */
    private class Entry(val inner: String, val isDir: Boolean, val size: Long, val time: Long, val order: Int = -1, val source: String? = null)

    /** The one way entry names are cleaned (index and reads must agree): "\\", "./", ".." and empty parts dropped. */
    private fun clean(name: String) = name.replace('\\', '/').split('/')
        .filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")

    private class Index(
        val stamp: Long,
        val format: Format,
        val encrypted: Boolean,
        val entries: Map<String, Entry>,
        val children: Map<String, List<Entry>>,
        val payload: PayloadFile? = null,
        /** Links and device files in a tar that can't be shown as files. */
        val leftOut: Int = 0,
    )

    /** How many entries of [archive] filex doesn't show or extract (links in a tar): an archive with any isn't fully extracted. */
    fun leftOut(archive: String): Int = runCatching { index(archive).leftOut }.getOrDefault(0)

    private val indexes = object : LinkedHashMap<String, Index>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Index>?) = size > 6
    }
    /**
     * archive path -> (password, file stamp). A password is forgotten as soon as the file changes. Bounded (LRU):
     * always used under synchronized(passwords).
     */
    private val passwords = object : LinkedHashMap<String, Pair<String, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, Long>>?) = size > MAX_PASSWORDS
    }

    // Not a plain XOR: a change in both time and size could cancel out and leave a stale index / password in use.
    // The other volumes of a split archive (.z01, .part2.rar, .r00) count too: replacing one of them changes the archive.
    private fun stampOf(file: File): Long {
        var s = file.lastModified() * 1_000_003L + file.length()
        for (v in volumesOf(file)) s = s * 31 + v.lastModified() * 1_000_003L + v.length()
        return s
    }

    /** The further volumes of a split zip / rar that exist next to [file] (in order, stopping at the first gap). */
    private fun volumesOf(file: File): List<File> {
        val dir = file.parentFile ?: return emptyList()
        val name = file.name
        val out = ArrayList<File>()
        fun walk(from: Int, nameOf: (Int) -> String) {
            var i = from
            while (i < 1000) { val f = File(dir, nameOf(i)); if (!f.isFile) break; out += f; i++ }
        }
        val part = Regex("^(.*)\\.part(\\d+)\\.rar$", RegexOption.IGNORE_CASE).find(name)
        when {
            name.endsWith(".zip", true) -> {
                val z = if (name.endsWith(".ZIP")) "Z" else "z"
                walk(1) { "${name.dropLast(4)}.$z${it.toString().padStart(2, '0')}" }
            }
            part != null -> {
                val width = part.groupValues[2].length
                val n = part.groupValues[2].toIntOrNull() ?: return emptyList()
                val ext = name.takeLast(4)
                walk(n + 1) { "${part.groupValues[1]}${name.substring(part.groupValues[1].length, part.groupValues[1].length + 5)}${it.toString().padStart(width, '0')}$ext" }
            }
            name.endsWith(".rar", true) -> {
                val r = if (name.endsWith(".RAR")) "R" else "r"
                walk(0) { "${name.dropLast(4)}.$r${it.toString().padStart(2, '0')}" }
            }
        }
        return out
    }

    private fun passwordFor(archive: String, stamp: Long): String? {
        synchronized(passwords) {
            val p = passwords[archive] ?: return null
            if (p.second != stamp) { passwords.remove(archive); return null }
            return p.first
        }
    }

    /** Only call after [checkPassword] returned true. */
    fun setPassword(archive: String, password: String) {
        val stamp = stampOf(File(archive))
        synchronized(passwords) { passwords[archive] = password to stamp }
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
        // Bounded: a crafted (or just huge) entry mustn't be unpacked for minutes just to test a password.
        fun drain(input: InputStream) = input.use {
            var read = 0L
            while (read < 64L * 1024 * 1024) { val n = it.read(sink); if (n < 0) break; read += n }
        }
        return try {
            when (ArchivePaths.formatOf(file.name)) {
                Format.ZIP -> ZipFile(file, password.toCharArray()).use { zf ->
                    val h = zf.fileHeaders.filter { it.isEncrypted && !it.isDirectory }.minByOrNull { it.compressedSize }
                        ?: return true
                    drain(zf.getInputStream(h))
                }
                Format.SEVEN_Z -> sevenZ(file, password).use { sz ->
                    // An entry that is really encrypted (a plain one would accept any password).
                    val all = sz.entries.filter { !it.isDirectory && it.hasStream() }
                    val e = all.firstOrNull { en -> en.contentMethods?.any { it.method == org.apache.commons.compress.archivers.sevenz.SevenZMethod.AES256SHA256 } == true }
                        ?: all.firstOrNull()
                    if (e != null) drain(sz.getInputStream(e))
                }
                Format.RAR -> rar(file, password).use { arch ->
                    val h = arch.fileHeaders.filter { !it.isDirectory && it.isEncrypted }.ifEmpty { arch.fileHeaders.filter { !it.isDirectory } }
                        .minByOrNull { it.fullUnpackSize } ?: return true
                    // The same 64 MB limit as zip / 7z: unpacking stops there (thrown from the sink, caught below).
                    var seen = 0L
                    try {
                        arch.extractFile(h, object : OutputStream() {
                            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                            override fun write(b: ByteArray, off: Int, len: Int) {
                                seen += len
                                if (seen >= 64L * 1024 * 1024) throw EnoughRead()
                            }
                        })
                    } catch (e: Exception) {
                        if (generateSequence(e as Throwable) { it.cause }.none { it is EnoughRead }) throw e
                    }
                }
                else -> Unit
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** checkPassword read as much as it reads for zip / 7z: stop there. */
    private class EnoughRead : java.io.IOException("Enough read")

    // ------------------------------------------------------------------ index

    private fun split(path: String) = ArchivePaths.split(path) ?: throw FsException("Not an archive path")

    private fun index(archive: String): Index {
        val file = File(archive)
        if (!file.canRead()) throw FsException("Cannot read archive (copy it to internal storage first)")
        val stamp = stampOf(file)
        synchronized(indexes) { indexes[archive]?.takeIf { it.stamp == stamp }?.let { return it } }
        val format = ArchivePaths.formatOf(file.name) ?: throw FsException("Unsupported archive")
        val raw = ArrayList<Entry>()
        var payload: PayloadFile? = null
        var encrypted = false
        var leftOut = 0
        val pw = passwordFor(archive, stamp)
        try {
            when (format) {
                Format.ZIP -> ZipFile(file).use { zf ->
                    for (h in zf.fileHeaders) {
                        indexGuard(raw.size)
                        if (h.isEncrypted) encrypted = true
                        raw += Entry(h.fileName, h.isDirectory, h.uncompressedSize, h.lastModifiedTimeEpoch)
                    }
                }
                Format.SEVEN_Z -> sevenZ(file, pw).use { sz ->
                    for (e in sz.entries) {
                        indexGuard(raw.size)
                        if (e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true) encrypted = true
                        raw += Entry(e.name ?: continue, e.isDirectory, e.size, if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0)
                    }
                }
                Format.RAR -> rar(file, pw).use { arch ->
                    if (arch.isEncrypted) encrypted = true
                    for (h in arch.fileHeaders) {
                        indexGuard(raw.size)
                        if (h.isEncrypted) encrypted = true
                        raw += Entry(h.fileName.replace('\\', '/'), h.isDirectory, h.fullUnpackSize.coerceAtLeast(0), h.mTime?.time ?: 0)
                    }
                }
                Format.TAR, Format.TAR_GZ, Format.TAR_BZ2, Format.TAR_XZ, Format.TAR_LZMA, Format.TAR_LZ4 -> tar(file, format).use { t ->
                    var order = -1
                    val files = HashMap<String, Entry>()
                    while (true) {
                        // Counts every entry (links too): a stream of millions of tiny headers is stopped as well.
                        indexGuard(order + 1)
                        val e = t.nextEntry ?: break
                        order++
                        if (e.isSymbolicLink || e.isBlockDevice || e.isCharacterDevice || e.isFIFO) { leftOut++; continue }
                        if (e.isLink) {
                            // A second name for a file that came earlier: same contents, read from there.
                            val same = files[clean(e.linkName.orEmpty())]
                            if (same == null) leftOut++ else raw += Entry(e.name, false, same.size, e.modTime?.time ?: 0, same.order, clean(same.inner))
                            continue
                        }
                        val f = Entry(e.name, e.isDirectory, e.size, e.modTime?.time ?: 0, order)
                        raw += f
                        if (!e.isDirectory) files[clean(e.name)] = f
                    }
                }
                Format.GZ, Format.BZ2, Format.XZ ->
                    raw += Entry(file.name.substringBeforeLast('.'), false, 0, file.lastModified())
                Format.PAYLOAD -> {
                    // Android update package: each partition is a file, rebuilt when you read it.
                    val pf = PayloadFile.open(file)
                    payload = pf
                    pf.partitions.forEach { raw += Entry(it.name + ".img", false, it.size, file.lastModified()) }
                }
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
        for (e in raw) add(Entry(clean(e.inner), e.isDir, e.size, e.time, e.order, e.source))
        val idx = Index(stamp, format, encrypted, entries, children, payload, leftOut)
        synchronized(indexes) { indexes[archive] = idx }
        return idx
    }

    private fun mapError(archive: String, e: Exception): FsException {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            e is ZipException && e.type == ZipException.Type.WRONG_PASSWORD -> ArchivePasswordException(archive, "Wrong password")
            msg.contains("password", true) || e.javaClass.simpleName.contains("Password") ->
                ArchivePasswordException(archive, if (synchronized(passwords) { passwords.containsKey(archive) }) "Wrong password" else "Password required")
            e.javaClass.simpleName.contains("MissingNextVolume") || e.javaClass.simpleName.contains("MissingPreviousVolume") ->
                FsException("This archive is split into parts (.part1.rar, .part2.rar…): keep all parts in the same folder")
            e.javaClass.simpleName.startsWith("UnsupportedRar") || e.javaClass.simpleName.contains("UnsupportedDictionary") ->
                FsException("This RAR uses a method filex can't read yet")
            e is org.apache.commons.compress.MemoryLimitException -> FsException("This archive needs more memory than the phone can give filex")
            e.javaClass.simpleName.contains("CrcError") -> FsException("The archive is damaged (checksum error)")
            else -> FsException("Cannot read archive: $msg", e)
        }
    }

    private fun sevenZ(file: File, pw: String?): SevenZFile {
        // What the phone can't give anyway is refused, instead of filex being ended for asking.
        val b = SevenZFile.builder().setMaxMemoryLimitKb((Runtime.getRuntime().maxMemory() / 1024 / 4 * 3).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .apply { if (pw != null) setPassword(pw.toCharArray()) }
        // name.7z.001, .002 … read as one archive.
        if (file.name.endsWith(".7z.001", true)) {
            val stem = file.name.dropLast(4)
            val parts = generateSequence(1) { it + 1 }.map { File(file.parentFile, "$stem.${it.toString().padStart(3, '0')}") }.takeWhile { it.isFile }.toList()
            val chans = ArrayList<java.nio.channels.SeekableByteChannel>()
            try {
                parts.forEach { chans += java.nio.channels.FileChannel.open(it.toPath(), java.nio.file.StandardOpenOption.READ) }
                return b.setSeekableByteChannel(org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel(chans)).get()
            } catch (e: Throwable) {
                chans.forEach { runCatching { it.close() } }
                throw e
            }
        }
        return b.setFile(file).get()
    }

    private fun rar(file: File, pw: String?): RarArchive = if (pw == null) RarArchive(file) else RarArchive(file, pw)

    private fun decompress(file: File, format: Format): InputStream {
        val raw = BufferedInputStream(FileInputStream(file), 64 * 1024)
        return try {
            when (format) {
                Format.TAR_GZ, Format.GZ -> GzipCompressorInputStream(raw, true)
                Format.TAR_BZ2, Format.BZ2 -> BZip2CompressorInputStream(raw, true)
                // A memory limit, so a crafted header can't ask the decoder for gigabytes.
                Format.TAR_XZ, Format.XZ -> XZCompressorInputStream(raw, true, PayloadFile.XZ_MEMORY_LIMIT_KB)
                Format.TAR_LZMA -> org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream(raw, PayloadFile.XZ_MEMORY_LIMIT_KB)
                Format.TAR_LZ4 -> org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream(raw, true)
                else -> raw
            }
        } catch (e: Throwable) {
            runCatching { raw.close() }
            throw e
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

    // ------------------------------------------------------------------ an update package inside a zip

    /** "payload.bin!/boot.img" -> ("payload.bin", "boot.img"); null when [inner] doesn't go into a package. */
    private fun nestedOf(inner: String): Pair<String, String>? {
        val i = inner.indexOf('!')
        if (i <= 0) return null
        val rest = inner.substring(i + 1)
        if (rest.isNotEmpty() && !rest.startsWith("/")) return null
        return inner.substring(0, i) to rest.trim('/')
    }

    private val nestedCache = object : LinkedHashMap<String, Pair<Long, PayloadFile>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, PayloadFile>>?) = size > 3
    }

    /**
     * The update package stored in the zip [archive] as [entry], read in place: a stored (uncompressed) zip entry is
     * one continuous block of the zip file, so nothing is unpacked first (ROM zips store payload.bin like that).
     */
    private fun nestedPayload(archive: String, entry: String): PayloadFile {
        val file = File(archive)
        val stamp = stampOf(file)
        val key = "$archive!$entry"
        synchronized(nestedCache) { nestedCache[key]?.takeIf { it.first == stamp }?.let { return it.second } }
        if (index(archive).format != Format.ZIP) throw FsException("An update package can only be opened in place inside a zip")
        val offset = ZipFile(file).use { zf ->
            val h = zf.fileHeaders.firstOrNull { clean(it.fileName) == entry } ?: throw FsException("Entry not found")
            if (h.isEncrypted) throw FsException("This zip is password-protected: extract the update package first")
            if (zf.isSplitArchive || h.diskNumberStart != 0) throw FsException("This update package is stored across several parts of a split zip, so it can't be opened in place. Join the zip first.")
            if (h.compressionMethod != net.lingala.zip4j.model.enums.CompressionMethod.STORE) {
                throw FsException("This update package is compressed inside the zip, so it can't be opened in place. Copy it out of the zip first.")
            }
            // The data follows the entry's local header (30 bytes + its name + extra field).
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(h.offsetLocalHeader)
                val lh = ByteArray(30)
                raf.readFully(lh)
                if (lh[0].toInt() != 0x50 || lh[1].toInt() != 0x4b || lh[2].toInt() != 3 || lh[3].toInt() != 4) throw FsException("The zip is damaged")
                val name = (lh[26].toInt() and 0xff) or ((lh[27].toInt() and 0xff) shl 8)
                val extra = (lh[28].toInt() and 0xff) or ((lh[29].toInt() and 0xff) shl 8)
                h.offsetLocalHeader + 30 + name + extra
            }
        }
        val pf = try { PayloadFile.open(file, offset) } catch (e: FsException) { throw e } catch (e: Exception) { throw FsException(e.message ?: "Not an Android update package", e) }
        synchronized(nestedCache) { nestedCache[key] = stamp to pf }
        return pf
    }

    private fun nestedItem(archive: String, entry: String, p: PayloadFile.Partition) = FileItem(
        path = "${ArchivePaths.root(archive)}/$entry!/${p.name}.img", name = "${p.name}.img", isDirectory = false,
        size = p.size, lastModified = File(archive).lastModified(), childCount = -1, canWrite = false,
    )

    override fun list(dir: String): List<FileItem> {
        val (archive, inner) = split(dir)
        nestedOf(inner)?.let { (entry, rest) ->
            if (rest.isNotEmpty()) throw FsException("Folder not found in the update package")
            return nestedPayload(archive, entry).partitions.map { nestedItem(archive, entry, it) }
        }
        val idx = index(archive)
        if (inner.isNotEmpty() && idx.entries[inner]?.isDir != true) throw FsException("Folder not found in archive")
        return idx.children[inner].orEmpty().map { item(archive, it, idx) }
    }

    override fun stat(path: String): FileItem? {
        val (archive, inner) = split(path)
        nestedOf(inner)?.let { (entry, rest) ->
            val pf = try { nestedPayload(archive, entry) } catch (e: FsException) { return null }
            if (rest.isEmpty()) return FileItem(
                "${ArchivePaths.root(archive)}/$entry!", "$entry!", true, 0, File(archive).lastModified(), childCount = pf.partitions.size, canWrite = false,
            )
            return pf.partitions.firstOrNull { it.name + ".img" == rest }?.let { nestedItem(archive, entry, it) }
        }
        val idx = try { index(archive) } catch (e: ArchivePasswordException) { throw e } catch (e: FsException) { return null }
        if (inner.isEmpty()) {
            return FileItem(ArchivePaths.root(archive), File(archive).name, true, 0, File(archive).lastModified(),
                childCount = idx.children[""]?.size ?: 0, canWrite = false)
        }
        return idx.entries[inner]?.let { item(archive, it, idx) }
    }

    override fun openRead(path: String): InputStream {
        val (archive, inner) = split(path)
        nestedOf(inner)?.let { (entry, rest) ->
            val pf = nestedPayload(archive, entry)
            val part = pf.partitions.firstOrNull { it.name + ".img" == rest } ?: throw FsException("File not found in the update package")
            return try { pf.openImage(part) } catch (e: FsException) { throw e } catch (e: Exception) { throw FsException(e.message ?: "Cannot read this update package", e) }
        }
        val idx = index(archive)
        val entry = idx.entries[inner]?.takeIf { !it.isDir } ?: throw FsException("File not found in archive")
        val file = File(archive)
        if (idx.format == Format.GZ || idx.format == Format.BZ2 || idx.format == Format.XZ) {
            return try { decompress(file, idx.format) } catch (e: Exception) { throw mapError(archive, e) }
        }
        if (idx.format == Format.PAYLOAD) {
            val pf = idx.payload ?: throw FsException("Not an Android update package")
            val part = pf.partitions.firstOrNull { it.name + ".img" == inner } ?: throw FsException("Entry not found")
            return try { pf.openImage(part) } catch (e: FsException) { throw e } catch (e: Exception) { throw FsException(e.message ?: "Cannot read this update package", e) }
        }
        val pw = passwordFor(archive, idx.stamp)
        val (cur, shared) = acquire(archive, idx.stamp, pw, idx.format)
        try {
            return when (idx.format) {
                Format.ZIP -> zipRead(cur, shared, file, pw, inner)
                Format.SEVEN_Z -> sevenZRead(cur, shared, file, pw, inner)
                Format.RAR -> rarRead(cur, shared, file, pw, inner)
                else -> tarRead(cur, shared, file, idx.format, entry)
            }
        } catch (e: Throwable) {
            release(cur, shared, broken = true)
            when (e) {
                is FsException -> throw e
                is Exception -> throw mapError(archive, e)
                else -> throw e
            }
        }
    }

    // ------------------------------------------------------------------ open reader

    /**
     * The archive kept open between reads. Extracting asks for the files one by one; reopening the archive
     * for each one meant re-reading a zip's whole file table every time, and for tar.gz / 7z / solid RAR
     * decompressing everything before the wanted file again, so big archives took hours. Reads in
     * archive order now continue where the previous one stopped: the archive is read once.
     */
    private class Cursor(val archive: String, val stamp: Long, val pw: String?, val format: Format) {
        /** A tar / 7z / RAR stream is out (they share one decoder, so one reader at a time). */
        var busy = false
        /** Zip streams handed out and not closed yet (zip entries are independent). */
        var open = 0
        var used = System.currentTimeMillis()
        var zip: ZipFile? = null
        var zipHeaders: Map<String, ZipHeader>? = null
        var zipServed = 0
        var tar: TarArchiveInputStream? = null
        var tarPos = -1
        /** What a file with several names in the archive holds: otherwise each name would unpack all of it from the start. */
        var tarLinked: Pair<Int, ByteArray>? = null
        var sevenZ: SevenZFile? = null
        var sevenZEntries: Map<String, SevenZArchiveEntry>? = null
        var rar: RarArchive? = null
        var rarHeaders: Map<String, RarHeader>? = null

        /** zip4j keeps every stream it ever opened in a list until close: recycle it now and then. */
        fun closeZip() { runCatching { zip?.close() }; zip = null; zipHeaders = null; zipServed = 0 }

        fun close() {
            closeZip()
            runCatching { tar?.close() }; tar = null; tarPos = -1; tarLinked = null
            runCatching { sevenZ?.close() }; sevenZ = null; sevenZEntries = null
            runCatching { rar?.close() }; rar = null; rarHeaders = null
        }
    }

    private val cursorLock = Any()
    private var cursor: Cursor? = null
    private val idleCloser = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "filex-archive-idle").apply { isDaemon = true }
    }

    /** The shared reader for this archive, or a private one when the shared one is busy (two jobs at once). */
    private fun acquire(archive: String, stamp: Long, pw: String?, format: Format): Pair<Cursor, Boolean> = synchronized(cursorLock) {
        fun take(c: Cursor): Cursor { if (format == Format.ZIP) c.open++ else c.busy = true; c.used = System.currentTimeMillis(); return c }
        val c = cursor
        if (c != null && c.archive == archive && c.stamp == stamp && c.pw == pw) {
            return if (format == Format.ZIP || !c.busy) take(c) to true else take(Cursor(archive, stamp, pw, format)) to false
        }
        if (c == null || (!c.busy && c.open == 0)) {
            c?.close()
            val n = take(Cursor(archive, stamp, pw, format))
            cursor = n
            scheduleIdleCheck(n)
            return n to true
        }
        take(Cursor(archive, stamp, pw, format)) to false
    }

    private fun release(c: Cursor, shared: Boolean, broken: Boolean = false) {
        synchronized(cursorLock) {
            c.used = System.currentTimeMillis()
            if (c.format == Format.ZIP) c.open = (c.open - 1).coerceAtLeast(0) else c.busy = false
            if (!shared) {
                c.close()
            } else if (broken && c.format != Format.ZIP) {
                c.close()
                if (cursor === c) cursor = null
            } else if (c.format == Format.ZIP && c.open == 0 && (broken || c.zipServed >= 512)) {
                c.closeZip()
            }
            Unit
        }
    }

    /** Closes the shared reader 20 s after its last use, so the archive file isn't held open. */
    private fun scheduleIdleCheck(c: Cursor) {
        idleCloser.schedule({
            val again = synchronized(cursorLock) {
                when {
                    cursor !== c -> false
                    !c.busy && c.open == 0 && System.currentTimeMillis() - c.used >= IDLE_MS -> { cursor = null; c.close(); false }
                    else -> true
                }
            }
            if (again) scheduleIdleCheck(c)
        }, IDLE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun zipRead(c: Cursor, shared: Boolean, file: File, pw: String?, inner: String): InputStream {
        // zip4j's ZipFile isn't thread-safe: all of this (fast) part runs under the lock.
        val stream = synchronized(cursorLock) {
            val zf = c.zip ?: (if (pw != null) ZipFile(file, pw.toCharArray()) else ZipFile(file)).also { z ->
                c.zip = z
                c.zipHeaders = HashMap<String, ZipHeader>().apply { for (h in z.fileHeaders) if (!h.isDirectory) putIfAbsent(clean(h.fileName), h) }
                c.zipServed = 0
            }
            val h = c.zipHeaders?.get(inner) ?: throw FsException("Entry not found")
            c.zipServed++
            zf.getInputStream(h)
        }
        return onClose(stream, closeInner = true) { failed -> release(c, shared, broken = failed) }
    }

    private fun tarRead(c: Cursor, shared: Boolean, file: File, format: Format, entry: Entry): InputStream {
        c.tarLinked?.takeIf { entry.source != null && it.first == entry.order }?.let { (_, bytes) ->
            return onClose(bytes.inputStream(), closeInner = false) { failed -> release(c, shared, broken = failed) }
        }
        var t = c.tar
        if (t == null || c.tarPos >= entry.order) {
            runCatching { t?.close() }
            t = tar(file, format)
            c.tar = t; c.tarPos = -1
        }
        var at: org.apache.commons.compress.archivers.tar.TarArchiveEntry? = null
        while (c.tarPos < entry.order) {
            at = t.nextEntry ?: throw FsException("Entry not found")
            c.tarPos++
        }
        if (at == null || clean(at.name) != (entry.source ?: entry.inner)) throw FsException("Entry not found")
        if (entry.source != null && entry.size in 0..(8L shl 20)) {
            val bytes = t.readBytes()
            c.tarLinked = entry.order to bytes
            return onClose(bytes.inputStream(), closeInner = false) { failed -> release(c, shared, broken = failed) }
        }
        // Reads stop at the end of this entry; closing must not close the shared stream.
        return onClose(t, closeInner = false) { failed -> release(c, shared, broken = failed) }
    }

    private fun sevenZRead(c: Cursor, shared: Boolean, file: File, pw: String?, inner: String): InputStream {
        val sz = c.sevenZ ?: sevenZ(file, pw).also { z ->
            c.sevenZ = z
            c.sevenZEntries = HashMap<String, SevenZArchiveEntry>().apply {
                for (e in z.entries) { val n = e.name ?: continue; if (!e.isDirectory) putIfAbsent(clean(n), e) }
            }
        }
        val e = c.sevenZEntries?.get(inner) ?: throw FsException("Entry not found")
        // Random access that skips forward within a solid block instead of restarting it.
        return onClose(sz.getInputStream(e), closeInner = false) { failed -> release(c, shared, broken = failed) }
    }

    private fun rarRead(c: Cursor, shared: Boolean, file: File, pw: String?, inner: String): InputStream {
        val arch = c.rar ?: rar(file, pw).also { a ->
            c.rar = a
            c.rarHeaders = HashMap<String, RarHeader>().apply { for (h in a.fileHeaders) if (!h.isDirectory) putIfAbsent(clean(h.fileName), h) }
        }
        val h = c.rarHeaders?.get(inner) ?: throw FsException("Entry not found")
        // Streamed straight through instead of staged in a temporary file (big files needed that much free
        // space in internal storage, and progress sat at 0 until the whole file was unpacked).
        val pipe = Pipe()
        // 0 = running, 1 = the worker is completely done with the archive, 2 = the reader left it to the worker to close.
        val state = java.util.concurrent.atomic.AtomicInteger(0)
        val worker = Thread({
            try { arch.extractFile(h, pipe) } catch (t: Throwable) { pipe.failure = t } finally {
                runCatching { pipe.finish() }
                // The reader gave up waiting: the archive was taken out of the cursor and is closed here, never under a running read.
                if (!state.compareAndSet(0, 1)) runCatching { arch.close() }
            }
        }, "filex-rar").apply { isDaemon = true; start() }
        return onClose(pipe.input, closeInner = true) { failed ->
            // Closing the pipe made its writes fail; the interrupt also wakes a wait. junrar's Archive isn't thread-safe,
            // so it's only closed (or reused) once the worker has really finished with it.
            worker.interrupt()
            worker.join(15_000)
            if (state.compareAndSet(0, 2)) {
                synchronized(cursorLock) { if (c.rar === arch) { c.rar = null; c.rarHeaders = null } }
                release(c, shared, broken = true)
            } else release(c, shared, broken = failed || pipe.failure != null)
        }
    }

    /** [done] gets true when a read failed midway: the shared reader is then not trusted again. */
    private fun onClose(stream: InputStream, closeInner: Boolean, done: (failed: Boolean) -> Unit): InputStream = object : FilterInputStream(stream) {
        private var closed = false
        private var failed = false
        override fun read(): Int = try { super.read() } catch (e: Throwable) { failed = true; throw e }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try { super.read(b, off, len) } catch (e: Throwable) { failed = true; throw e }
        override fun skip(n: Long): Long = try { super.skip(n) } catch (e: Throwable) { failed = true; throw e }
        override fun close() {
            if (closed) return
            closed = true
            try { if (closeInner) super.close() } finally { done(failed) }
        }
    }

    /** One writer, one reader, at most 8 × 256 KB in memory (no thread-liveness quirks like PipedInputStream). */
    private class Pipe : OutputStream() {
        private val queue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(8)
        private val end = ByteArray(0)
        @Volatile var failure: Throwable? = null
        @Volatile private var readerGone = false

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var left = len
            while (left > 0) {
                // Checked for every chunk: nothing more is unpacked once the reader has closed.
                if (readerGone) throw java.io.IOException("Stopped")
                val n = minOf(left, 256 * 1024)
                val chunk = b.copyOfRange(o, o + n)
                while (!queue.offer(chunk, 200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    if (readerGone) throw java.io.IOException("Stopped")
                }
                o += n; left -= n
            }
        }

        /** The writer is done (also after a failure). */
        fun finish() {
            try {
                while (!readerGone && !queue.offer(end, 200, java.util.concurrent.TimeUnit.MILLISECONDS)) Unit
            } catch (e: InterruptedException) {
                Unit // the reader closed and interrupted us: nobody waits for the end marker
            }
        }

        val input: InputStream = object : InputStream() {
            private var cur: ByteArray? = null
            private var pos = 0
            private var done = false
            override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (true) {
                    if (done) return -1
                    val c = cur
                    if (c != null && pos < c.size) {
                        val n = minOf(len, c.size - pos)
                        System.arraycopy(c, pos, b, off, n)
                        pos += n
                        return n
                    }
                    // A timed wait: close() from another thread (which empties the queue) can't leave this stuck forever.
                    val next = queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (next == null) {
                        if (readerGone) throw java.io.IOException("Stream closed")
                        continue
                    }
                    if (next === end) {
                        done = true
                        failure?.let { throw java.io.IOException(it.message ?: "Couldn't unpack this file", it) }
                        return -1
                    }
                    cur = next; pos = 0
                }
            }
            override fun available(): Int = cur?.let { it.size - pos } ?: 0
            override fun close() { readerGone = true; queue.clear() }
        }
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
