package com.filex.app.core.archive

import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.tukaani.xz.LZMA2Options
import java.io.File

/**
 * Creates .7z archives (LZMA2) with commons-compress. Photos, videos and other already-compressed
 * files are stored as-is. Written to a temporary file and renamed at the end, so a cancelled job
 * never leaves a broken archive. (7z encryption isn't supported by the library: use ZIP for passwords.)
 */
object SevenZipWriter {
    /** LZMA2 presets kept ≤ 6: higher ones need hundreds of MB of memory to compress. */
    private fun preset(level: ZipLevel) = level.xz

    suspend fun write(sources: List<File>, dest: File, level: ZipLevel, ctx: TaskContext) {
        val jobs = ArrayList<Pair<File, String>>()
        for (src in sources) {
            val base = src.parentFile?.path ?: ""
            com.filex.app.util.FileTrees.walk(src).forEach { f -> jobs += f to f.path.removePrefix(base).trimStart('/') }
        }
        ctx.setTotals(jobs.count { it.first.isFile }, jobs.filter { it.first.isFile }.sumOf { it.first.length() })
        val lzma = listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(preset(level))))
        val copy = listOf(SevenZMethodConfiguration(SevenZMethod.COPY))
        val tmp = File(dest.parentFile, ".${dest.name}.filex-part")
        try {
            SevenZOutputFile(tmp).use { out ->
                out.setContentMethods(if (level == ZipLevel.STORE) copy else lzma)
                val buf = ByteArray(256 * 1024)
                for ((f, name) in jobs) {
                    currentCoroutineContext().ensureActive()
                    val e = out.createArchiveEntry(f, name)
                    val skipPrecompressed = level != ZipLevel.MAXIMUM && level != ZipLevel.SMALLEST && ZipLevel.isPrecompressed(f.name)
                    if (f.isFile && (level == ZipLevel.STORE || skipPrecompressed)) e.contentMethods = copy
                    out.putArchiveEntry(e)
                    if (f.isFile) {
                        ctx.status(f.name)
                        f.inputStream().use { i ->
                            while (true) {
                                val n = i.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                ctx.progressBytes(n.toLong())
                                currentCoroutineContext().ensureActive()
                            }
                        }
                        ctx.step(f.name)
                    }
                    out.closeArchiveEntry()
                }
                out.finish()
            }
            if (!tmp.renameTo(dest)) throw java.io.IOException("Couldn't save ${dest.name}")
            ctx.touched(dest.parent ?: "/")
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }
}
