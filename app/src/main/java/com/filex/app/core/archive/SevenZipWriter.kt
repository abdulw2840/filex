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
internal object SevenZipJavaWriter {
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
        val tmp = File(dest.parentFile, ".${com.filex.app.util.FileNames.fit(dest.name, 120)}.filex-part")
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

/** Creates .7z with the native 7-Zip engine: levels 0–9, solid, threads, passwords, hidden names, volumes. */
object SevenZipWriter {
    suspend fun write(sources: List<File>, dest: File, level: ZipLevel, ctx: TaskContext) =
        write(sources, dest, SevenZOptions(level = level.value), ctx)

    /** Archives being made right now: a second one of the same name would clear away the first one's unfinished parts. */
    private val making: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    suspend fun write(sources: List<File>, dest: File, o: SevenZOptions, ctx: TaskContext) {
        if (!making.add(dest.path)) throw java.io.IOException("\"${dest.name}\" is already being made")
        try { make(sources, dest, o, ctx) } finally { making.remove(dest.path) }
    }

    private suspend fun make(sources: List<File>, dest: File, o: SevenZOptions, ctx: TaskContext) {
        val wantsNative = !o.password.isNullOrEmpty() || o.volumeBytes > 0 || o.headerEncryption
        if (!SevenZipEngine.available()) {
            if (wantsNative) throw java.io.IOException("The 7-Zip engine couldn't start on this device, so passwords and split parts aren't available. Use ZIP instead.")
            return SevenZipJavaWriter.write(sources, dest, ZipLevel.fromValue(o.level), ctx)
        }
        if (dest.exists()) throw java.io.IOException("\"${dest.name}\" already exists")
        if (o.volumeBytes > 0) {
            val dir = dest.parentFile
            val clash = dir?.listFiles { f -> f.name.startsWith(dest.name + ".") && f.name.drop(dest.name.length + 1).matches(Regex("\\d{3}")) }.orEmpty()
            if (clash.isNotEmpty()) throw java.io.IOException("\"${clash.first().name}\" already exists in this folder. Choose another name.")
        }
        val items = ArrayList<Pair<File, String>>()
        for (src in sources) {
            val base = src.parentFile?.path ?: ""
            com.filex.app.util.FileTrees.walk(src).forEach { f -> items += f to f.path.removePrefix(base).trimStart('/') }
        }
        val files = items.filter { it.first.isFile }
        ctx.setTotals(files.size, files.sumOf { it.first.length() })
        if (o.volumeBytes > 0) {
            val total = files.sumOf { it.first.length() }
            if ((total + o.volumeBytes - 1) / o.volumeBytes > VolumedOutStream.MAX_VOLUMES) throw java.io.IOException("That would make more than ${VolumedOutStream.MAX_VOLUMES} parts. Choose a bigger part size.")
        }
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val dir = dest.parentFile ?: File(".")
        val tmpName = ".${com.filex.app.util.FileNames.fit(dest.name, 120)}.filex-part"
        val tmp = File(dir, tmpName)
        // Leftovers of an earlier crash: "rw" doesn't truncate, so old bytes could end up after the new archive.
        tmp.delete()
        // All of them: after a crash one in the middle can be missing.
        dir.listFiles { f -> f.name.startsWith("$tmpName.") && f.name.drop(tmpName.length + 1).matches(Regex("\\d{3}")) }?.forEach { it.delete() }
        val vol = if (o.volumeBytes > 0) VolumedOutStream(tmpName, dir, o.volumeBytes) else null
        val raf = if (vol == null) java.io.RandomAccessFile(tmp, "rw") else null
        val out: net.sf.sevenzipjbinding.IOutStream = vol ?: net.sf.sevenzipjbinding.impl.RandomAccessFileOutStream(raf)
        var ok = false
        try {
            val arc = net.sf.sevenzipjbinding.SevenZip.openOutArchive7z()
            arc.setLevel(o.level.coerceIn(0, 9))
            arc.setSolid(o.solid)
            if (o.threads > 0) arc.setThreadCount(o.threads)
            val pw = o.password?.takeIf { it.isNotEmpty() }
            if (pw != null && o.headerEncryption) arc.setHeaderEncryption(true)
            val cb = if (pw != null) PwCallback(items, ctx, job, pw) else Callback(items, ctx, job)
            try {
                kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { arc.createArchive(out, items.size, cb) }
            } finally { runCatching { arc.close() } }
            ok = true
        } catch (e: net.sf.sevenzipjbinding.SevenZipException) {
            if (job?.isActive == false) throw kotlinx.coroutines.CancellationException("cancelled")
            throw java.io.IOException(e.message ?: "7-Zip couldn't create the archive")
        } finally {
            runCatching { vol?.close() }
            runCatching { raf?.close() }
            if (!ok) { vol?.deleteAll(); tmp.delete() }
        }
        val made = vol?.volumes()
        if (vol == null || made.isNullOrEmpty() || made.size == 1) {
            val src = if (vol == null) tmp else made!!.first()
            if (!src.renameTo(dest)) { src.delete(); throw java.io.IOException("Couldn't save ${dest.name}") }
        } else {
            val moved = ArrayList<File>()
            for ((i, f) in made.withIndex()) {
                val t = File(dir, "${dest.name}.${(i + 1).toString().padStart(3, '0')}")
                if (!f.renameTo(t)) { moved.forEach { it.delete() }; made.forEach { it.delete() }; throw java.io.IOException("Couldn't save ${t.name}") }
                moved += t
            }
        }
        ctx.touched(dest.parent ?: "/")
    }

    private open class Callback(
        val items: List<Pair<File, String>>, val ctx: TaskContext, val job: kotlinx.coroutines.Job?,
    ) : net.sf.sevenzipjbinding.IOutCreateCallback<net.sf.sevenzipjbinding.IOutItem7z> {
        override fun setTotal(total: Long) {}
        override fun setCompleted(complete: Long) { check() }
        override fun setOperationResult(operationResultOk: Boolean) {}
        fun check() { if (job?.isActive == false) throw net.sf.sevenzipjbinding.SevenZipException("cancelled") }

        override fun getItemInformation(index: Int, f: net.sf.sevenzipjbinding.impl.OutItemFactory<net.sf.sevenzipjbinding.IOutItem7z>): net.sf.sevenzipjbinding.IOutItem7z {
            check()
            val (file, name) = items[index]
            val item = f.createOutItem()
            if (file.isDirectory) { item.propertyIsDir = true } else { item.dataSize = file.length() }
            item.propertyPath = name
            item.propertyLastModificationTime = java.util.Date(file.lastModified())
            return item
        }

        override fun getStream(index: Int): net.sf.sevenzipjbinding.ISequentialInStream? {
            check()
            val file = items[index].first
            if (!file.isFile) return null
            ctx.status(file.name)
            return LazyIn(file, ctx, this)
        }
    }

    private class PwCallback(items: List<Pair<File, String>>, ctx: TaskContext, job: kotlinx.coroutines.Job?, val pw: String) :
        Callback(items, ctx, job), net.sf.sevenzipjbinding.ICryptoGetTextPassword {
        override fun cryptoGetTextPassword(): String = pw
    }

    /** Opens its file on first read and closes it at the end, so thousands of files are never open together. */
    private class LazyIn(val f: File, val ctx: TaskContext, val cb: Callback) : net.sf.sevenzipjbinding.ISequentialInStream {
        private var ins: java.io.InputStream? = null
        override fun close() { runCatching { ins?.close() }; ins = null }
        override fun read(data: ByteArray): Int {
            cb.check()
            val i = ins ?: try { f.inputStream().also { ins = it } } catch (e: java.io.IOException) {
                throw net.sf.sevenzipjbinding.SevenZipException("Couldn't read ${f.name}: ${e.message}")
            }
            val n = try { i.read(data) } catch (e: java.io.IOException) {
                runCatching { i.close() }; ins = null
                throw net.sf.sevenzipjbinding.SevenZipException("Couldn't read ${f.name}: ${e.message}")
            }
            if (n <= 0) { runCatching { i.close() }; ins = null; ctx.step(f.name); return 0 }
            ctx.progressBytes(n.toLong())
            return n
        }
    }
}
