package com.filex.app.core.archive

import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.lingala.zip4j.progress.ProgressMonitor
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class ArchiveFormat(val ext: String, val label: String, val password: Boolean = false, val split: Boolean = true) {
    ZIP("zip", "ZIP", password = true),
    SEVEN_Z("7z", "7z"),
    TAR("tar", "TAR"),
    TAR_GZ("tar.gz", "TAR.GZ"),
    TAR_XZ("tar.xz", "TAR.XZ"),
    TAR_BZ2("tar.bz2", "TAR.BZ2"),
    TAR_LZMA("tar.lzma", "TAR.LZMA"),
    TAR_LZ4("tar.lz4", "TAR.LZ4"),
    ;

    companion object {
        /** "Movies.tar.gz" → TAR_GZ (longest matching extension wins). */
        fun of(name: String) = entries.sortedByDescending { it.ext.length }.firstOrNull { name.endsWith(".${it.ext}", true) }
        fun stripExt(name: String) = of(name)?.let { name.dropLast(it.ext.length + 1) } ?: name
    }
}

/** TAR family, split ZIPs and splitting any file into numbered parts. */
object ArchiveWriter {
    private fun entries(sources: List<File>): List<Pair<File, String>> = sources.flatMap { src ->
        val base = src.parentFile?.path ?: ""
        com.filex.app.util.FileTrees.walk(src).map { it to it.path.removePrefix(base).trimStart('/') }
    }

    /** .tar, .tar.gz, .tar.xz, .tar.bz2, .tar.lz4. Written to a temporary file first. */
    suspend fun tar(sources: List<File>, dest: File, format: ArchiveFormat, level: ZipLevel, ctx: TaskContext, levelValue: Int = level.value) {
        val list = entries(sources)
        ctx.setTotals(list.count { it.first.isFile }, list.filter { it.first.isFile }.sumOf { it.first.length() })
        val tmp = File(dest.parentFile, ".filex-${java.util.UUID.randomUUID().toString().take(8)}.tar-part")
        try {
            BufferedOutputStream(FileOutputStream(tmp), 256 * 1024).use { raw ->
                compressor(raw, format, levelValue).use { comp ->
                    TarArchiveOutputStream(comp).use { tar ->
                        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                        tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                        val buf = ByteArray(256 * 1024)
                        for ((f, name) in list) {
                            currentCoroutineContext().ensureActive()
                            tar.putArchiveEntry(tar.createArchiveEntry(f, if (f.isDirectory) "$name/" else name))
                            if (f.isFile) {
                                ctx.status(f.name)
                                f.inputStream().use { i ->
                                    while (true) {
                                        val n = i.read(buf); if (n < 0) break
                                        tar.write(buf, 0, n); ctx.progressBytes(n.toLong())
                                        currentCoroutineContext().ensureActive()
                                    }
                                }
                                ctx.step(f.name)
                            }
                            tar.closeArchiveEntry()
                        }
                        tar.finish()
                    }
                }
            }
            if (!tmp.renameTo(dest)) throw java.io.IOException("Couldn't save ${dest.name}")
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    private fun compressor(out: OutputStream, format: ArchiveFormat, level: Int): OutputStream = when (format) {
        ArchiveFormat.TAR_GZ -> GzipCompressorOutputStream(out, GzipParameters().apply {
            compressionLevel = level.coerceIn(0, 9)
        })
        // xz / lzma presets above 6 need hundreds of MB of memory to compress.
        ArchiveFormat.TAR_XZ -> XZCompressorOutputStream(out, level.coerceIn(0, 6))
        ArchiveFormat.TAR_LZMA -> org.tukaani.xz.LZMAOutputStream(out, org.tukaani.xz.LZMA2Options(level.coerceIn(0, 6)), -1)
        ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(out, level.coerceIn(1, 9))
        ArchiveFormat.TAR_LZ4 -> FramedLZ4CompressorOutputStream(out)
        else -> object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        }
    }

    /**
     * ZIP split into volumes of [partBytes] (name.z01, name.z02 … name.zip), the standard format
     * 7-Zip, WinRAR and filex open. Folder structure and AES password are kept.
     */
    suspend fun splitZip(sources: List<File>, dest: File, password: String?, level: ZipLevel, partBytes: Long, ctx: TaskContext, encryption: ZipEncryption = ZipEncryption.AES_256) {
        // name.zip and its volumes name.z01, name.z02 …: never write over (or later delete) files that were already there.
        val dir = dest.parentFile
        val partName = Regex(Regex.escape(dest.nameWithoutExtension) + "\\.z\\d{2,}")
        if (dest.exists()) throw java.io.IOException("\"${dest.name}\" already exists")
        val existing = dir?.listFiles { f -> partName.matches(f.name) }.orEmpty()
        if (existing.isNotEmpty()) {
            throw java.io.IOException("\"${existing.first().name}\" already exists in this folder, so the parts of ${dest.name} would mix with it. Choose another name.")
        }
        // Files, plus folders with no file inside (otherwise they vanish from the archive; links are left out by
        // the walk, so a folder holding only links counts as empty).
        val walked = sources.flatMap { s -> com.filex.app.util.FileTrees.walk(s) }
        val withFiles = HashSet<String>()
        for (f in walked) if (f.isFile) { var p = f.parentFile; while (p != null && withFiles.add(p.path)) p = p.parentFile }
        val files = walked.filter { it.isFile || (it.isDirectory && it.path !in withFiles) }
        ctx.setTotals(files.count { it.isFile }, files.sumOf { if (it.isFile) it.length() else 0L })
        val common = commonParent(sources)
        val params = ZipParameters().apply {
            defaultFolderPath = common.path
            val deflate = level.deflate
            compressionMethod = if (deflate == null) CompressionMethod.STORE else CompressionMethod.DEFLATE
            if (deflate != null) compressionLevel = deflate
            applyEncryption(password, encryption)
        }
        val zip = if (password != null) ZipFile(dest, password.toCharArray()) else ZipFile(dest)
        zip.isRunInThread = true
        try {
            zip.createSplitZipFile(files, params, true, partBytes.coerceAtLeast(65_536))
            val pm = zip.progressMonitor
            var last = 0L
            while (pm.state == ProgressMonitor.State.BUSY) {
                try { currentCoroutineContext().ensureActive() } catch (e: Throwable) { pm.isCancelAllTasks = true; throw e }
                val now = pm.workCompleted
                if (now > last) { ctx.progressBytes(now - last); last = now }
                pm.fileName?.let { ctx.status(File(it).name) }
                delay(250)
            }
            if (pm.result == ProgressMonitor.Result.ERROR) throw java.io.IOException(pm.exception?.message ?: "Couldn't create the ZIP")
            if (pm.result == ProgressMonitor.Result.CANCELLED) throw kotlinx.coroutines.CancellationException()
        } catch (e: Throwable) {
            // Let zip4j's background thread stop first, or it keeps writing the volumes being removed.
            // It checks the cancel flag between buffers, so this is normally quick; the limit is only a safety net.
            runCatching {
                val pm = zip.progressMonitor
                pm.isCancelAllTasks = true
                // Checked every 100 ms, so this returns as soon as it has stopped; 60 s at most.
                val until = System.currentTimeMillis() + 60_000
                while (pm.state == ProgressMonitor.State.BUSY && System.currentTimeMillis() < until) Thread.sleep(100)
            }
            // Remove the partial volumes this run made: name.zip, name.z01, name.z02 … (none existed before: checked above).
            dir?.listFiles { f -> f == dest || partName.matches(f.name) }?.forEach { it.delete() }
            throw e
        } finally {
            runCatching { zip.close() }
        }
    }

    /** The deepest folder holding all [sources] (zip entry names are made relative to it). */
    private fun commonParent(sources: List<File>): File {
        var c = sources.first().parentFile ?: return File("/")
        for (s in sources.drop(1)) {
            val p = s.parentFile ?: return File("/")
            while (p.path != c.path && !p.path.startsWith(c.path.trimEnd('/') + "/")) c = c.parentFile ?: return File("/")
        }
        return c
    }

    /**
     * Splits a finished archive into name.001, name.002 … (7-Zip's volume format), deleting the original.
     * Existing files are never overwritten; on failure only the parts made here are removed.
     */
    suspend fun splitFile(file: File, partBytes: Long, ctx: TaskContext): List<File> {
        if (partBytes < 65_536) throw java.io.IOException("Parts must be at least 64 KB")
        val length = file.length()
        // Nothing to split (an empty or missing file, or one that already fits in one part): the original stays as it is.
        if (!file.isFile || length <= 0L) throw java.io.IOException("${file.name} is empty, so there is nothing to split")
        if (length <= partBytes) throw java.io.IOException("${file.name} already fits in one part, so it wasn't split")
        val count = ((length + partBytes - 1) / partBytes).coerceAtLeast(1)
        (1..count).map { File(file.parentFile, "${file.name}.${it.toString().padStart(3, '0')}") }.firstOrNull { it.exists() }?.let {
            throw java.io.IOException("\"${it.name}\" already exists in this folder, so ${file.name} wasn't split. Move or rename it first.")
        }
        val parts = ArrayList<File>()
        ctx.status("Splitting into parts")
        var total = 0L
        try {
            file.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                var index = 1
                var eof = false
                while (!eof) {
                    currentCoroutineContext().ensureActive()
                    // Exactly filled the last part: don't start (and then drop) an extra one.
                    if (parts.isNotEmpty() && total == length) break
                    val part = File(file.parentFile, "${file.name}.${(index++).toString().padStart(3, '0')}")
                    // createNewFile is atomic: a file that appeared meanwhile is never overwritten (nor deleted below).
                    if (!part.createNewFile()) throw java.io.IOException("\"${part.name}\" already exists in this folder, so ${file.name} wasn't split")
                    parts += part
                    var written = 0L
                    FileOutputStream(part).use { o ->
                        while (written < partBytes) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), partBytes - written).toInt())
                            if (n < 0) { eof = true; break }
                            o.write(buf, 0, n); written += n
                        }
                    }
                    total += written
                    if (written == 0L) { part.delete(); parts.remove(part) }
                }
            }
            if (parts.isEmpty() || total <= 0L || total != file.length() || parts.sumOf { it.length() } != total) throw java.io.IOException("The parts don't add up to ${file.name}: nothing was split")
        } catch (e: Throwable) {
            parts.forEach { it.delete() }
            throw e
        }
        // The parts are complete: if the original can't be removed, both are kept (never delete good parts).
        if (!file.delete()) ctx.warn("Parts created, but the original ${file.name} couldn't be removed, so it was kept")
        return parts
    }
}
