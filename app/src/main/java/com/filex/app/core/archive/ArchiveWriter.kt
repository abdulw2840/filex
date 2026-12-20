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
    suspend fun tar(sources: List<File>, dest: File, format: ArchiveFormat, level: ZipLevel, ctx: TaskContext) {
        val list = entries(sources)
        ctx.setTotals(list.count { it.first.isFile }, list.filter { it.first.isFile }.sumOf { it.first.length() })
        val tmp = File(dest.parentFile, ".${dest.name}.filex-part")
        try {
            BufferedOutputStream(FileOutputStream(tmp), 256 * 1024).use { raw ->
                compressor(raw, format, level).use { comp ->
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

    private fun compressor(out: OutputStream, format: ArchiveFormat, level: ZipLevel): OutputStream = when (format) {
        ArchiveFormat.TAR_GZ -> GzipCompressorOutputStream(out, GzipParameters().apply {
            compressionLevel = level.gz
        })
        ArchiveFormat.TAR_XZ -> XZCompressorOutputStream(out, level.xz)
        ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(out, level.gz.coerceIn(1, 9))
        ArchiveFormat.TAR_LZ4 -> FramedLZ4CompressorOutputStream(out)
        else -> object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        }
    }

    /**
     * ZIP split into volumes of [partBytes] (name.z01, name.z02 … name.zip), the standard format
     * 7-Zip, WinRAR and filex open. Folder structure and AES password are kept.
     */
    suspend fun splitZip(sources: List<File>, dest: File, password: String?, level: ZipLevel, partBytes: Long, ctx: TaskContext) {
        // Files, plus folders with nothing in them (otherwise they vanish from the archive).
        val files = sources.flatMap { s -> com.filex.app.util.FileTrees.walk(s).filter { it.isFile || (it.isDirectory && it.list()?.isEmpty() == true) } }
        ctx.setTotals(files.count { it.isFile }, files.sumOf { if (it.isFile) it.length() else 0L })
        val common = sources.first().parentFile ?: File("/")
        val params = ZipParameters().apply {
            defaultFolderPath = common.path
            val deflate = level.deflate
            compressionMethod = if (deflate == null) CompressionMethod.STORE else CompressionMethod.DEFLATE
            if (deflate != null) compressionLevel = deflate
            if (password != null) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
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
            runCatching {
                val pm = zip.progressMonitor
                pm.isCancelAllTasks = true
                var waited = 0
                while (pm.state == ProgressMonitor.State.BUSY && waited < 100) { Thread.sleep(100); waited++ }
            }
            // Remove the partial volumes: exactly name.zip, name.z01, name.z02 …
            val partName = Regex(Regex.escape(dest.nameWithoutExtension) + "\\.z\\d{2,}")
            dest.parentFile?.listFiles { f -> f == dest || partName.matches(f.name) }?.forEach { it.delete() }
            throw e
        } finally {
            runCatching { zip.close() }
        }
    }

    /** Splits a finished archive into name.001, name.002 … (7-Zip's volume format), deleting the original. */
    suspend fun splitFile(file: File, partBytes: Long, ctx: TaskContext): List<File> {
        val parts = ArrayList<File>()
        ctx.status("Splitting into parts")
        try {
            file.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                var index = 1
                var eof = false
                while (!eof) {
                    currentCoroutineContext().ensureActive()
                    val part = File(file.parentFile, "${file.name}.%03d".format(index++))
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
                    if (written == 0L) { part.delete(); parts.remove(part) }
                }
            }
            if (!file.delete()) throw java.io.IOException("The archive was split, but the original couldn't be removed")
        } catch (e: Throwable) {
            parts.forEach { it.delete() }
            throw e
        }
        return parts
    }
}
