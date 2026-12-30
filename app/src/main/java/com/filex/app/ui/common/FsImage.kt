package com.filex.app.ui.common

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.webkit.MimeTypeMap
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.Dimension
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * A picture or video in a place filex itself may not read: Android/data, /data, /system, an SD card's raw
 * folder. Like MT Manager, its preview is read through root or Shizuku. Files filex can read directly keep
 * using plain File thumbnails.
 */
data class FsImage(val path: String, val modified: Long, val size: Long)

/** Folder in the cache with previews of videos. */
const val KEPT = "video-previews"

private val appFolderRx = Regex("/Android/(data|obb)(/|$)")

/**
 * A picture inside a ZIP: entries can be read directly, so it gets a preview. Other archive types (tar.gz, 7z, rar)
 * have to be decompressed from the start for every picture, so they stay without previews.
 */
fun isZipEntry(path: String): Boolean =
    com.filex.app.core.archive.ArchivePaths.split(path)?.first
        ?.let { com.filex.app.core.archive.ArchivePaths.formatOf(it.substringAfterLast('/')) == com.filex.app.core.archive.ArchivePaths.Format.ZIP } == true

/** SVG drawings: shown when opened, but never rendered automatically for a thumbnail. */
fun isSvg(name: String): Boolean = name.endsWith(".svg", true) || name.endsWith(".svgz", true)

/** True for paths where the preview may need root or Shizuku (a plain string check, cheap while scrolling). */
fun needsHelper(path: String): Boolean {
    if (path.contains('!')) return false // inside an archive
    val shared = path.startsWith("/storage/") || path.startsWith("/sdcard")
    return !shared || appFolderRx.containsMatchIn(path)
}

object FsImageKeyer : Keyer<FsImage> {
    override fun key(data: FsImage, options: Options): String = "fs:${data.path}:${data.modified}:${data.size}"
}

class FsImageFetcherFactory(private val fs: () -> FileSystem) : Fetcher.Factory<FsImage> {
    override fun create(data: FsImage, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
        override suspend fun fetch(): FetchResult? = load(data, options, fs())
    }

    private companion object {
        /** Root runs one command at a time: a screenful of previews mustn't queue up in front of everything else. */
        val gate = Semaphore(2)
        /** Videos filex can read by itself. */
        val videos = Semaphore(3)

        suspend fun load(d: FsImage, options: Options, fs: FileSystem): FetchResult? = (if (isVideo(d) && File(d.path).canRead()) videos else gate).withPermit {
            withContext(Dispatchers.IO) {
                val name = d.path.substringAfterLast('/')
                if (!isVideo(d)) return@withContext image(d, name, fs)
                val kept = keptAt(d, options)
                val bmp = kept?.takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } ?: video(d, options, fs)?.also { keep(it, kept) }
                bmp?.let { ImageFetchResult(it.asImage(), isSampled = true, dataSource = DataSource.DISK) }
            }
        }

        fun isVideo(d: FsImage) = FileTypes.kindOf(FileItem(d.path, d.path.substringAfterLast('/'), false, d.size, 0)) == FileKind.VIDEO

        fun side(options: Options) = ((options.size.width as? Dimension.Pixels)?.px ?: 160).coerceIn(64, 512) * 2

        /**
         * Where the preview of a video is kept: finding a picture in a film takes long, and folders are opened again and again.
         * Null for what's from the vault: nothing of it stays.
         */
        fun keptAt(d: FsImage, options: Options): File? {
            if (com.filex.app.core.vault.Vault.isCopy(options.context, d.path)) return null
            val key = java.security.MessageDigest.getInstance("SHA-1").digest("${d.path}|${d.modified}|${d.size}|${side(options)}".toByteArray()).joinToString("") { "%02x".format(it) }
            return File(options.context.cacheDir, "$KEPT/$key.jpg")
        }

        fun keep(b: Bitmap, to: File?) {
            if (to == null) return
            runCatching {
                to.parentFile?.mkdirs()
                val part = File(to.parentFile, "${to.name}.${System.nanoTime()}.part")
                val ok = runCatching { part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } }.getOrDefault(false)
                if (!ok || !part.renameTo(to)) part.delete()
            }
        }

        fun image(d: FsImage, name: String, fs: FileSystem): FetchResult? {
            // No automatic previews of SVG: a crafted drawing can take huge time / memory to render while scrolling.
            if (isSvg(name)) return null
            // Reading all of it just for a small preview isn't worth it (less for a picture that has to be unpacked first).
            val cap = (if (com.filex.app.core.archive.ArchivePaths.isInside(d.path)) 12L else 40L) * 1024 * 1024
            if (d.size > cap) return null
            val f = File(d.path)
            // Read here, while holding the permit, and never more than the cap whatever the size claims to be
            // (a zip entry's stated size can be faked while it inflates to gigabytes).
            val bytes = (if (f.canRead()) FileInputStream(f) else fs.openRead(d.path)).use { input ->
                val out = java.io.ByteArrayOutputStream(d.size.coerceIn(0L, cap).toInt().coerceAtLeast(8192))
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > cap) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            return SourceFetchResult(ImageSource(okio.Buffer().write(bytes), okio.FileSystem.SYSTEM), mime, DataSource.DISK)
        }

        /** First picture of the video; a big file is never copied: only the pieces the decoder asks for are read. */
        fun video(d: FsImage, options: Options, fs: FileSystem): Bitmap? {
            val r = MediaMetadataRetriever()
            var ranged: RangeSource? = null
            return try {
                val f = File(d.path)
                if (f.canRead()) r.setDataSource(f.path) else r.setDataSource(RangeSource(d.path, d.size, fs).also { ranged = it })
                val max = side(options)
                val frame = (if (android.os.Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, max, max)
                } else {
                    r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }) ?: return null
                val scale = minOf(1f, max.toFloat() / maxOf(frame.width, frame.height))
                if (scale < 1f) {
                    Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
                        .also { if (it !== frame) frame.recycle() }
                } else frame
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
                runCatching { ranged?.close() }
            }
        }
    }
}

/** Feeds the video decoder from a file it can't open: pieces are read on request (and kept for the next request). */
private class RangeSource(private val path: String, private val total: Long, private val fs: FileSystem) : MediaDataSource() {
    private val chunk = 512 * 1024
    private val cache = LruCache<Long, ByteArray>(8)

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || offset < 0 || size < 0 || offset > buffer.size || size > buffer.size - offset) return -1
        if (size == 0) return 0
        if (total in 1..position) return -1
        var done = 0
        var pos = position
        while (done < size && (total <= 0 || pos < total)) {
            val idx = pos / chunk
            val block = cache.get(idx) ?: fs.readRange(path, idx * chunk, chunk)?.takeIf { it.isNotEmpty() }?.also { cache.put(idx, it) } ?: break
            val inBlock = (pos - idx * chunk).toInt()
            if (inBlock >= block.size) break
            val n = minOf(size - done, block.size - inBlock)
            System.arraycopy(block, inBlock, buffer, offset + done, n)
            done += n; pos += n
        }
        return if (done == 0) -1 else done
    }

    override fun getSize(): Long = if (total > 0) total else -1
    override fun close() { cache.evictAll() }
}
