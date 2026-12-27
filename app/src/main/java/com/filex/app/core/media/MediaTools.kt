package com.filex.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.filex.app.core.recorder.Mp3Encoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Moves [tmp] over [dest] (replacing an existing file); never leaves the result missing. */
internal fun swapFile(tmp: File, dest: File) {
    try {
        java.nio.file.Files.move(tmp.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } catch (e: Exception) {
        if (!tmp.renameTo(dest)) {
            dest.delete()
            if (!tmp.renameTo(dest)) throw java.io.IOException("Couldn't save ${dest.name}")
        }
    }
}

enum class ImageFormat(val ext: String, val label: String) { SAME("", "Same"), JPG("jpg", "JPG"), PNG("png", "PNG"), WEBP("webp", "WebP") }

/** One image job, applied to every selected picture. */
data class ImageJob(
    /** Longest side in pixels; 0 = keep the size. */
    val maxSide: Int = 0,
    val format: ImageFormat = ImageFormat.SAME,
    val quality: Int = 85,
    val removeLocation: Boolean = true,
)

object ImageTools {
    /** Every GPS tag ExifInterface knows (found by reflection, so none is missed). */
    private val GPS_TAGS: List<String> = ExifInterface::class.java.fields
        .filter { it.name.startsWith("TAG_GPS_") && it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .mapNotNull { runCatching { it.get(null) as String }.getOrNull() }.distinct()
    private val KEEP_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
    )

    /** Resizes / converts [src] into [dest]. Re-encoding drops all metadata; dates and camera info are copied back for JPG. */
    fun convert(src: File, dest: File, job: ImageJob) = roomy(src) { convertNow(src, dest, job) }

    /** One very big picture at a time (two workers run side by side), and running out of memory is a message, not a crash. */
    private val big = java.util.concurrent.Semaphore(1)
    private fun <T> roomy(src: File, block: () -> T): T {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(src.path, o) }
        // Unknown size (HEIC on old phones) counts as big.
        val heavy = o.outWidth <= 0 || o.outWidth.toLong() * o.outHeight > 16_000_000
        if (heavy) big.acquire()
        try {
            return block()
        } catch (e: OutOfMemoryError) {
            throw java.io.IOException("${src.name} is too big for this phone's memory. Choose a smaller size")
        } finally {
            if (heavy) big.release()
        }
    }

    private fun convertNow(src: File, dest: File, job: ImageJob) {
        val bmp = decode(src, job.maxSide)
        val fmt = when (if (job.format == ImageFormat.SAME) formatOf(src.name) else job.format) {
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
        }
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        try {
            FileOutputStream(tmp).use { if (!bmp.compress(fmt, job.quality.coerceIn(10, 100), it)) throw java.io.IOException("Couldn't encode ${src.name}") }
            bmp.recycle()
            if (fmt == Bitmap.CompressFormat.JPEG) runCatching {
                val from = ExifInterface(src.path)
                val to = ExifInterface(tmp.path)
                KEEP_TAGS.forEach { t -> from.getAttribute(t)?.let { to.setAttribute(t, it) } }
                if (!job.removeLocation) GPS_TAGS.forEach { t -> from.getAttribute(t)?.let { to.setAttribute(t, it) } }
                to.saveAttributes()
            }
            swapFile(tmp, dest)
            dest.setLastModified(src.lastModified())
        } catch (e: Throwable) {
            tmp.delete(); throw e
        } finally {
            bmp.recycle()
        }
    }

    /** Copies [src] to [dest] with the location data removed, without re-encoding (no quality loss). */
    fun removeLocation(src: File, dest: File) {
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        try {
            src.copyTo(tmp, overwrite = true)
            val exif = ExifInterface(tmp.path)
            GPS_TAGS.forEach { exif.setAttribute(it, null) }
            exif.saveAttributes()
            if (!tmp.renameTo(dest)) { dest.delete(); if (!tmp.renameTo(dest)) throw java.io.IOException("Couldn't save ${dest.name}") }
            dest.setLastModified(src.lastModified())
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    fun canStripInPlace(name: String) = name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp")

    /** What "remove info" takes out. */
    enum class Strip { LOCATION, ALL_BUT_DATE }

    /** Kept by [Strip.ALL_BUT_DATE]: when the picture was taken, and which way up it is (or it would show sideways). */
    private val DATE_TAGS = setOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_ORIENTATION,
    )

    /** Every tag ExifInterface knows (camera, lens, serial numbers, software, owner, XMP…). */
    private val ALL_TAGS: List<String> by lazy {
        ExifInterface::class.java.fields.filter { it.name.startsWith("TAG_") && it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .mapNotNull { runCatching { it.get(null) as String }.getOrNull() }.distinct()
    }

    /**
     * Saves [src] as [dest] without the chosen information. JPG, PNG and WebP keep their exact pixels;
     * other types (HEIC from iPhones…) can't be edited in place and are saved as a JPG (dest should end in .jpg).
     * Returns a note for the user, or null.
     */
    fun strip(src: File, dest: File, mode: Strip): String? = roomy(src) { stripNow(src, dest, mode) }

    /** Coordinates are still written in [f], in some corner nobody asked about (XMP, a text note). */
    private fun saysWhere(f: File): Boolean {
        if (runCatching { ExifInterface(f.path).latLong }.getOrNull() != null) return true
        val keys = listOf("GPSLatitude", "GPSLongitude", "GPSCoordinates").map { it.toByteArray(Charsets.ISO_8859_1) }
        val longest = keys.maxOf { it.size }
        f.inputStream().buffered(1 shl 16).use { i ->
            val buf = ByteArray(1 shl 18)
            var kept = 0
            while (true) {
                val n = i.read(buf, kept, buf.size - kept)
                if (n < 0) return false
                val len = kept + n
                for (k in keys) {
                    var at = 0
                    while (at <= len - k.size) {
                        var j = 0
                        while (j < k.size && buf[at + j] == k[j]) j++
                        if (j == k.size) return true
                        at++
                    }
                }
                // The end is looked at again with what follows: a word can sit across two reads.
                kept = minOf(longest - 1, len)
                System.arraycopy(buf, len - kept, buf, 0, kept)
            }
        }
    }

    private fun stripNow(src: File, dest: File, mode: Strip): String? {
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        var note: String? = null
        try {
            val ext = src.extension.lowercase()
            val isJpeg = ext == "jpg" || ext == "jpeg"
            val webpOk = mode == Strip.ALL_BUT_DATE && ext == "webp" && stripWebpChunks(src, tmp)
            if (mode == Strip.ALL_BUT_DATE && (isJpeg || ext == "png" || webpOk)) {
                // Real strip: rewrite the file keeping only what's needed to show the picture (this drops the EXIF
                // thumbnail, IPTC, XMP, comments, maker notes and text chunks), then put back only the date and orientation.
                val keepTags = runCatching {
                    val from = ExifInterface(src.path)
                    DATE_TAGS.mapNotNull { t -> from.getAttribute(t)?.let { t to it } }
                }.getOrDefault(emptyList())
                if (isJpeg) stripJpegSegments(src, tmp) else if (!webpOk) stripPngChunks(src, tmp)
                if (keepTags.isNotEmpty()) {
                    try {
                        val to = ExifInterface(tmp.path)
                        keepTags.forEach { (t, v) -> to.setAttribute(t, v) }
                        to.saveAttributes()
                    } catch (e: Exception) {
                        if (isJpeg) throw e
                        note = if (webpOk) "the date taken couldn't be kept" else "the date taken couldn't be kept in a PNG"
                    }
                }
                swapFile(tmp, dest)
                dest.setLastModified(src.lastModified())
                return note
            }
            if (canStripInPlace(src.name)) {
                // Location only: also drop XMP and IPTC (they can hold coordinates / place names). When the file can't be
                // rewritten it's copied and the GPS tags are still removed below; the check at the end has the last word.
                val rewritten = mode == Strip.LOCATION && runCatching {
                    when {
                        isJpeg -> { stripJpegSegments(src, tmp, onlyXmpIptc = true); true }
                        ext == "png" -> { stripPngChunks(src, tmp, onlyPlace = true); true }
                        ext == "webp" -> stripWebpChunks(src, tmp, keepExif = true)
                        else -> false
                    }
                }.getOrDefault(false)
                if (!rewritten) src.copyTo(tmp, overwrite = true)
            } else {
                val bmp = decode(src, 0)
                FileOutputStream(tmp).use { if (!bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw java.io.IOException("Couldn't encode ${src.name}") }
                bmp.recycle()
                note = "saved as JPG (${src.extension.uppercase()} can't be edited in place)"
            }
            val exif = ExifInterface(tmp.path)
            if (!canStripInPlace(src.name)) {
                // Re-encoded: copy back only what may stay.
                val from = runCatching { ExifInterface(src.path) }.getOrNull()
                val keep = if (mode == Strip.LOCATION) KEEP_TAGS + DATE_TAGS else DATE_TAGS.toList()
                if (from != null) keep.forEach { t -> if (t != ExifInterface.TAG_ORIENTATION) from.getAttribute(t)?.let { exif.setAttribute(t, it) } }
            } else when (mode) {
                Strip.LOCATION -> GPS_TAGS.forEach { exif.setAttribute(it, null) }
                Strip.ALL_BUT_DATE -> ALL_TAGS.filter { it !in DATE_TAGS }.forEach { t -> runCatching { exif.setAttribute(t, null) } }
            }
            exif.saveAttributes()
            // Never "location removed" while it's still in there somewhere.
            if (mode == Strip.LOCATION && saysWhere(tmp)) throw java.io.IOException("the location couldn't be removed completely. Use \"Remove all info\" for this one")
            swapFile(tmp, dest)
            dest.setLastModified(src.lastModified())
            return note
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    /** Copies a JPEG keeping only the segments needed to display it; drops EXIF/XMP (APP1), IPTC (APP13), other APPn and comments. */
    private fun stripJpegSegments(src: File, out: File, onlyXmpIptc: Boolean = false) {
        src.inputStream().buffered(64 * 1024).use { i ->
            out.outputStream().buffered(64 * 1024).use { o ->
                fun readMarker(): Int {
                    var c = i.read()
                    while (c >= 0 && c != 0xFF) c = i.read()
                    while (c == 0xFF) c = i.read()
                    return c
                }
                if (i.read() != 0xFF || i.read() != 0xD8) throw java.io.IOException("${src.name} isn't a valid JPEG")
                o.write(0xFF); o.write(0xD8)
                var m = readMarker()
                var sawScan = false
                while (m >= 0) {
                    if (m == 0xD9) { o.write(0xFF); o.write(0xD9); if (sawScan) return else break }
                    if (m == 0x01 || m in 0xD0..0xD8) { o.write(0xFF); o.write(m); m = readMarker(); continue }
                    val hi = i.read(); val lo = i.read()
                    if (lo < 0) throw java.io.IOException("${src.name} is damaged")
                    val len = (hi shl 8) or lo
                    if (len < 2) throw java.io.IOException("${src.name} is damaged")
                    val body = ByteArray(len - 2)
                    var got = 0
                    while (got < body.size) { val r = i.read(body, got, body.size - got); if (r < 0) throw java.io.IOException("${src.name} is damaged"); got += r }
                    fun starts(tag: String) = body.size >= tag.length && String(body, 0, tag.length, Charsets.ISO_8859_1) == tag
                    val keep = if (onlyXmpIptc) when (m) {
                        0xE1 -> !(starts("http://ns.adobe.com/xap/1.0/\u0000") || starts("http://ns.adobe.com/xmp/extension/\u0000"))
                        0xED -> false
                        else -> true
                    } else when (m) {
                        0xE0 -> starts("JFIF\u0000")            // JFXX can hold a thumbnail
                        0xE2 -> starts("ICC_PROFILE\u0000")     // colour profile only (not MPF)
                        0xEE -> starts("Adobe")                // colour transform flag
                        in 0xE1..0xEF, 0xFE -> false
                        else -> true
                    }
                    if (keep) { o.write(0xFF); o.write(m); o.write(hi); o.write(lo); o.write(body) }
                    if (m == 0xDA) {
                        sawScan = true
                        var next = -1
                        while (true) {
                            val c = i.read()
                            if (c < 0) break
                            if (c != 0xFF) { o.write(c); continue }
                            var n = i.read()
                            while (n == 0xFF) n = i.read()
                            if (n < 0) break
                            if (n == 0x00 || n in 0xD0..0xD7) { o.write(0xFF); o.write(n); continue }
                            next = n; break
                        }
                        m = next
                    } else m = readMarker()
                }
                if (!sawScan) throw java.io.IOException("${src.name} is damaged")
            }
        }
    }

    /**
     * Copies a WebP without its EXIF and XMP chunks (the picture chunks, colour profile and animation stay), fixing
     * the RIFF size and the EXIF/XMP flags of the VP8X header. Returns false (nothing written that matters) when
     * [src] isn't a RIFF/WEBP file, so the caller can fall back.
     */
    private fun stripWebpChunks(src: File, out: File, keepExif: Boolean = false): Boolean {
        val total = src.length()
        if (total < 12) return false
        java.io.DataInputStream(src.inputStream().buffered(64 * 1024)).use { i ->
            val head = ByteArray(12)
            i.readFully(head)
            if (String(head, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(head, 8, 4, Charsets.ISO_8859_1) != "WEBP") return false
            var written = 4L // "WEBP"
            out.outputStream().buffered(64 * 1024).use { o ->
                o.write(head) // RIFF size is patched below
                val buf = ByteArray(64 * 1024)
                var pos = 12L
                while (pos + 8 <= total) {
                    val h = ByteArray(8)
                    i.readFully(h)
                    val type = String(h, 0, 4, Charsets.ISO_8859_1)
                    val size = (h[4].toLong() and 0xFF) or ((h[5].toLong() and 0xFF) shl 8) or ((h[6].toLong() and 0xFF) shl 16) or ((h[7].toLong() and 0xFF) shl 24)
                    if (pos + 8 + size > total) throw java.io.IOException("${src.name} is damaged")
                    var left = minOf(size + (size and 1L), total - pos - 8) // data + pad byte
                    pos += 8 + left
                    if ((type == "EXIF" && !keepExif) || type == "XMP ") {
                        while (left > 0) { val n = i.skipBytes(minOf(left, Int.MAX_VALUE.toLong()).toInt()); if (n <= 0) { i.readByte(); left-- } else left -= n }
                        continue
                    }
                    o.write(h)
                    written += 8
                    if (type == "VP8X" && left >= 10) {
                        val d = ByteArray(left.toInt())
                        i.readFully(d)
                        d[0] = (d[0].toInt() and (if (keepExif) 0x04 else 0x0C).inv() and 0xFF).toByte() // clear the EXIF (0x08) and XMP (0x04) flags
                        o.write(d)
                        written += d.size
                    } else {
                        while (left > 0) { val n = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (n < 0) throw java.io.IOException("${src.name} is damaged"); o.write(buf, 0, n); left -= n; written += n }
                    }
                }
            }
            java.io.RandomAccessFile(out, "rw").use { f ->
                f.seek(4)
                f.write(byteArrayOf(written.toByte(), (written shr 8).toByte(), (written shr 16).toByte(), (written shr 24).toByte()))
            }
        }
        return true
    }

    /**
     * Copies a PNG without its text, EXIF and time chunks (everything else, including colour profile, stays).
     * [onlyPlace]: only the notes that can say where it was taken go (XMP, embedded raw profiles, notes named after a place).
     */
    private fun stripPngChunks(src: File, out: File, onlyPlace: Boolean = false) {
        val drop = setOf("tEXt", "iTXt", "zTXt", "eXIf", "tIME")
        java.io.DataInputStream(src.inputStream().buffered(64 * 1024)).use { i ->
            java.io.DataOutputStream(out.outputStream().buffered(64 * 1024)).use { o ->
                val sig = ByteArray(8)
                i.readFully(sig)
                if (sig[0] != 0x89.toByte() || sig[1] != 'P'.code.toByte() || sig[2] != 'N'.code.toByte() || sig[3] != 'G'.code.toByte()) throw java.io.IOException("${src.name} isn't a valid PNG")
                o.write(sig)
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val len = i.readInt()
                    val tb = ByteArray(4); i.readFully(tb)
                    val type = String(tb, Charsets.ISO_8859_1)
                    if (len < 0) throw java.io.IOException("${src.name} is damaged")
                    var left = len.toLong() + 4 // data + CRC
                    if (onlyPlace && type in setOf("tEXt", "iTXt", "zTXt") && len <= 16 * 1024 * 1024) {
                        val note = ByteArray(len + 4)
                        i.readFully(note)
                        val name = String(note, 0, note.indexOf(0.toByte()).coerceIn(0, 79), Charsets.ISO_8859_1).lowercase()
                        if ("xmp" in name || "raw profile" in name || "gps" in name || "location" in name || "geo" in name) continue
                        o.writeInt(len); o.write(tb); o.write(note)
                    } else if (type in drop && !(onlyPlace && (type == "eXIf" || type == "tIME"))) {
                        while (left > 0) { val n = i.skipBytes(minOf(left, Int.MAX_VALUE.toLong()).toInt()); if (n <= 0) { i.readByte(); left-- } else left -= n }
                    } else {
                        o.writeInt(len); o.write(tb)
                        while (left > 0) { val n = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (n < 0) throw java.io.IOException("${src.name} is damaged"); o.write(buf, 0, n); left -= n }
                        if (type == "IEND") return
                    }
                }
            }
        }
    }

    fun formatOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "png" -> ImageFormat.PNG
        "webp" -> ImageFormat.WEBP
        else -> ImageFormat.JPG // HEIC/HEIF, BMP, GIF… become JPG
    }

    private fun decode(src: File, maxSide: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            // Applies the EXIF rotation and reads HEIC too.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(src)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                if (maxSide > 0 && maxOf(w, h) > maxSide) {
                    val s = maxSide.toFloat() / maxOf(w, h)
                    d.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                }
            }
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        var sample = 1
        if (maxSide > 0) while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        var bmp = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw java.io.IOException("Can't read ${src.name}")
        if (maxSide > 0 && maxOf(bmp.width, bmp.height) > maxSide) {
            val s = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val rot = runCatching { ExifInterface(src.path).rotationDegrees }.getOrDefault(0)
        if (rot == 0) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true).also { if (it !== bmp) bmp.recycle() }
    }
}

/** Basic facts about a video, for the tools screen. */
data class VideoInfo(val durationMs: Long, val width: Int, val height: Int, val bitrate: Int, val hasAudio: Boolean)

object VideoTools {
    fun info(f: File): VideoInfo? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            VideoInfo(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                w, h, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
            )
        } finally { r.release() }
    }.getOrNull()

    /**
     * Runs one media3 Transformer export. [startMs]/[endMs] trim (endMs 0 = to the end),
     * [shortSide] scales down (0 = keep), [bitrate] in bit/s (0 = encoder default),
     * [audioOnly] drops the picture (→ .m4a). [onProgress] gets 0..1. Cancelling stops it.
     */
    suspend fun export(
        context: Context, src: File, dest: File,
        startMs: Long = 0, endMs: Long = 0, shortSide: Int = 0, bitrate: Int = 0, audioOnly: Boolean = false,
        /** Caps the frame rate (0 = keep). 60 fps screen recordings compress far better at 30. */
        maxFps: Float = 0f,
        /** Turns the picture clockwise by this many degrees (0, 90, 180, 270). */
        rotateCw: Int = 0,
        /** Mirrors the picture left to right. */
        flip: Boolean = false,
        /** Playback speed of the result (1 = unchanged); the sound speeds up or slows down with it. */
        speed: Float = 1f,
        /** Drops the sound track. */
        removeAudio: Boolean = false,
        /** More picture effects (crop, colour filters, watermark), applied after the ones above. */
        videoEffects: List<androidx.media3.common.Effect> = emptyList(),
        /** Sound effects (volume, fades). */
        audioProcessors: List<androidx.media3.common.audio.AudioProcessor> = emptyList(),
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.Main) {
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part.${dest.extension}"))
        val item = MediaItem.Builder().setUri(Uri.fromFile(src)).apply {
            if (startMs > 0 || endMs > 0) setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs)
                    .apply { if (endMs > 0) setEndPositionMs(endMs) }.build(),
            )
        }.build()
        val video = buildList<androidx.media3.common.Effect> {
            if (maxFps > 0f) add(androidx.media3.effect.FrameDropEffect.createDefaultFrameDropEffect(maxFps))
            if (shortSide > 0) add(Presentation.createForShortSide(shortSide))
            if (rotateCw % 360 != 0 || flip) add(
                androidx.media3.effect.ScaleAndRotateTransformation.Builder()
                    // Mirrored left to right as it's seen in the end. It's scaled before it's turned, so with a quarter
                    // turn that is top to bottom here.
                    .setScale(if (flip && rotateCw % 180 == 0) -1f else 1f, if (flip && rotateCw % 180 != 0) -1f else 1f)
                    // media3 turns counter-clockwise.
                    .setRotationDegrees(((360 - rotateCw % 360) % 360).toFloat())
                    .build(),
            )
        }
        val allVideo = video + videoEffects
        val effects = if (allVideo.isEmpty() && audioProcessors.isEmpty()) Effects.EMPTY else Effects(audioProcessors, allVideo)
        val edited = EditedMediaItem.Builder(item).setRemoveVideo(audioOnly).setRemoveAudio(removeAudio && !audioOnly).setEffects(effects)
            .apply { if (speed != 1f) setSpeed(ConstantSpeed(speed)) }.build()
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val builder = Transformer.Builder(context)
                // If the phone's hardware decoder refuses the file (common with high-res 60 fps HEVC),
                // try the next decoder (e.g. software) instead of failing; and don't force its speed.
                val decoders = androidx.media3.transformer.DefaultDecoderFactory.Builder(context)
                    .setEnableDecoderFallback(true).setShouldConfigureOperatingRate(false).build()
                builder.setAssetLoaderFactory(
                    androidx.media3.transformer.DefaultAssetLoaderFactory(
                        context, decoders, androidx.media3.common.util.Clock.DEFAULT,
                        androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context),
                        androidx.media3.datasource.DataSourceBitmapLoader(context),
                    ),
                )
                if (!audioOnly) builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
                if (bitrate > 0) builder.setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build()).build(),
                )
                val transformer = builder.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        val why = when {
                            exportException.errorCode in 3001..3999 -> "this phone can't decode this video"
                            exportException.errorCode in 4001..4999 -> "this phone can't encode the result"
                            exportException.errorCode in 2001..2999 -> "the file couldn't be read"
                            exportException.errorCode in 7001..7999 -> "couldn't save the result"
                            else -> exportException.errorCodeName.lowercase().replace('_', ' ')
                        }
                        if (cont.isActive) cont.resumeWithException(java.io.IOException("Couldn't convert ${src.name}: $why"))
                    }
                }).build()
                run {
                    // Cancel on the thread the transformer belongs to (a cancel from any other thread throws and leaks it).
                    val looper = android.os.Looper.myLooper() ?: android.os.Looper.getMainLooper()
                    cont.invokeOnCancellation { android.os.Handler(looper).post { runCatching { transformer.cancel() } } }
                }
                transformer.start(edited, tmp.path)
                val holder = ProgressHolder()
                launch {
                    while (isActive && cont.isActive) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        delay(300)
                    }
                }
            }
            withContext(Dispatchers.IO) { swapFile(tmp, dest) }
            onProgress(1f)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    /** Saves the frame at [atMs] as a full-size JPEG (written aside, then swapped in). */
    fun frame(src: File, dest: File, atMs: Long) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(src.path)
            val bmp = r.getFrameAtTime(atMs.coerceAtLeast(0) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: throw java.io.IOException("Couldn't read a picture at that moment of ${src.name}")
            val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
            try {
                tmp.outputStream().use { if (!bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw java.io.IOException("Couldn't save the picture") }
                swapFile(tmp, dest)
            } catch (e: Throwable) {
                tmp.delete(); throw e
            } finally {
                bmp.recycle()
            }
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Makes a video from a sound file: [image] shown for the whole length (null = plain black).
     * The picture is scaled to at most 1280 px wide so the video stays small.
     */
    suspend fun audioToVideo(context: Context, audio: File, image: File?, dest: File, durationMs: Long, onProgress: (Float) -> Unit) {
        val pic = image ?: File(context.cacheDir, "black_1280x720.png").also { f ->
            if (!f.exists() || f.length() == 0L) {
                val b = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
                val part = File(f.parentFile, "${f.name}.part")
                try {
                    b.eraseColor(android.graphics.Color.BLACK)
                    FileOutputStream(part).use { if (!b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) throw java.io.IOException("Couldn't make the black picture") }
                    swapFile(part, f)
                } finally {
                    b.recycle(); part.delete()
                }
            }
        }
        val still = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(pic)).setImageDurationMs(durationMs.coerceAtLeast(1000)).build(),
        ).setFrameRate(10).setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(1280, 720, Presentation.LAYOUT_SCALE_TO_FIT)))).build()
        val sound = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).setRemoveVideo(true).build()
        val comp = Composition.Builder(
            androidx.media3.transformer.EditedMediaItemSequence.withVideoFrom(listOf(still)),
            androidx.media3.transformer.EditedMediaItemSequence.withAudioFrom(listOf(sound)),
        ).build()
        runComposition(context, comp, dest, onProgress)
    }

    private suspend fun runComposition(context: Context, comp: Composition, dest: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.Main) {
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part.${dest.extension}"))
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val decoders = androidx.media3.transformer.DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build()
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setAssetLoaderFactory(
                        androidx.media3.transformer.DefaultAssetLoaderFactory(
                            context, decoders, androidx.media3.common.util.Clock.DEFAULT,
                            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context),
                            androidx.media3.datasource.DataSourceBitmapLoader(context),
                        ),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWithException(java.io.IOException("Couldn't make the video: " + exportException.errorCodeName.lowercase().replace('_', ' ')))
                        }
                    }).build()
                run {
                    // Cancel on the thread the transformer belongs to (a cancel from any other thread throws and leaks it).
                    val looper = android.os.Looper.myLooper() ?: android.os.Looper.getMainLooper()
                    cont.invokeOnCancellation { android.os.Handler(looper).post { runCatching { transformer.cancel() } } }
                }
                transformer.start(comp, tmp.path)
                val holder = ProgressHolder()
                launch {
                    while (isActive && cont.isActive) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        delay(300)
                    }
                }
            }
            withContext(Dispatchers.IO) { swapFile(tmp, dest) }
            onProgress(1f)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    /** Decodes the audio track and encodes it as MP3 (LAME). [onProgress] gets 0..1. Blocking. */
    fun audioToMp3(
        src: File, dest: File, kbps: Int = 192, onProgress: (Float) -> Unit, cancelled: () -> Boolean,
        /** Optional trim, in milliseconds (endMs 0 = to the end). */
        startMs: Long = 0, endMs: Long = 0,
        /** Volume factor (1 = unchanged) and fades at the start / end, in milliseconds. */
        gain: Float = 1f, fadeInMs: Long = 0, fadeOutMs: Long = 0,
    ) {
        val ex = MediaExtractor()
        var codecRef: MediaCodec? = null
        var enc: Mp3Encoder? = null
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        val info = MediaCodec.BufferInfo()
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw java.io.IOException("${src.name} has no sound")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val fullUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val startUs = startMs * 1000
            val endUs = if (endMs > 0) endMs * 1000 else Long.MAX_VALUE
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val durationUs = (minOf(endUs, if (fullUs > 0) fullUs else endUs) - startUs).coerceAtLeast(1)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codecRef = codec
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            BufferedOutputStream(FileOutputStream(tmp), 128 * 1024).use { out ->
                var inputDone = false
                var outputDone = false
                var mp3 = ByteArray(0)
                var pcm = ShortArray(0)
                // Some decoders (FLAC, Opus, hi-res) give 32-bit float samples, not 16-bit: read them as such.
                var floatPcm = false
                while (!outputDone) {
                    if (cancelled()) throw InterruptedException()
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0 || ex.sampleTime > endUs) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            if (info.size > 0 && info.presentationTimeUs >= startUs) {
                                val e = enc ?: Mp3Encoder(rate, kbps, channels.coerceIn(1, 2)).also { enc = it }
                                val buf = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder())
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                val shorts = if (floatPcm) info.size / 4 else info.size / 2
                                if (pcm.size < shorts) pcm = ShortArray(shorts)
                                if (floatPcm) {
                                    val fb = buf.asFloatBuffer()
                                    for (k in 0 until shorts) pcm[k] = (fb.get(k).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                } else buf.asShortBuffer().get(pcm, 0, shorts)
                                // More than 2 channels: keep the first two.
                                val count = if (channels > 2) { val fr = shorts / channels; for (k in 0 until fr) { pcm[2 * k] = pcm[k * channels]; pcm[2 * k + 1] = pcm[k * channels + 1] }; fr * 2 } else shorts
                                if (gain != 1f || fadeInMs > 0 || fadeOutMs > 0) {
                                    val ch = channels.coerceIn(1, 2)
                                    val t0 = info.presentationTimeUs - startUs
                                    for (k in 0 until count) {
                                        val t = t0 + (k / ch) * 1_000_000L / rate
                                        pcm[k] = (pcm[k] * Volume.factor(gain, fadeInMs * 1000, fadeOutMs * 1000, durationUs, t)).toInt().coerceIn(-32768, 32767).toShort()
                                    }
                                }
                                if (mp3.size < count * 2 + 7200) mp3 = ByteArray(count * 2 + 7200)
                                val w = e.encode(pcm, count, mp3)
                                if (w > 0) out.write(mp3, 0, w)
                                onProgress(((info.presentationTimeUs - startUs).toFloat() / durationUs).coerceIn(0f, 1f))
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                if (enc == null) throw java.io.IOException("No sound could be read from ${src.name}")
                enc?.let { e -> val tail = ByteArray(7200); val w = e.flush(tail); if (w > 0) out.write(tail, 0, w) }
            }
            if (tmp.length() == 0L) throw java.io.IOException("No sound could be read from ${src.name}")
            swapFile(tmp, dest)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        } finally {
            runCatching { enc?.close() }
            codecRef?.let { c -> runCatching { c.stop() }; c.release() }
            ex.release()
        }
    }
}

/** The same speed for the whole video. */
private class ConstantSpeed(private val speed: Float) : androidx.media3.common.audio.SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = androidx.media3.common.C.TIME_UNSET
}

/** Volume and fades, shared by the MP3 encoder and [GainFade]. */
internal object Volume {
    /** The factor for the sample at [tUs] of a clip [totalUs] long. */
    fun factor(gain: Float, fadeInUs: Long, fadeOutUs: Long, totalUs: Long, tUs: Long): Float {
        var k = gain
        if (fadeInUs > 0 && tUs < fadeInUs) k *= (tUs.toFloat() / fadeInUs).coerceIn(0f, 1f)
        if (fadeOutUs > 0 && totalUs > 0 && tUs > totalUs - fadeOutUs) k *= ((totalUs - tUs).toFloat() / fadeOutUs).coerceIn(0f, 1f)
        return k
    }
}

/** A sound effect for the converter: louder or quieter by [gain], fading in and out over the given times. */
class GainFade(private val gain: Float, private val fadeInUs: Long, private val fadeOutUs: Long, private val totalUs: Long) :
    androidx.media3.common.audio.BaseAudioProcessor() {
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: androidx.media3.common.audio.AudioProcessor.AudioFormat): androidx.media3.common.audio.AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        if (e != androidx.media3.common.C.ENCODING_PCM_16BIT && e != androidx.media3.common.C.ENCODING_PCM_FLOAT) {
            throw androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
        val fmt = inputAudioFormat
        val float = fmt.encoding == androidx.media3.common.C.ENCODING_PCM_FLOAT
        val ch = fmt.channelCount.coerceAtLeast(1)
        val frameBytes = ch * (if (float) 4 else 2)
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.remaining() >= frameBytes) {
            val k = Volume.factor(gain, fadeInUs, fadeOutUs, totalUs, frames * 1_000_000L / fmt.sampleRate.coerceAtLeast(1))
            repeat(ch) {
                if (float) out.putFloat((inputBuffer.float * k).coerceIn(-1f, 1f))
                else out.putShort((inputBuffer.short * k).toInt().coerceIn(-32768, 32767).toShort())
            }
            frames++
        }
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        out.flip()
    }

    override fun onFlush() { frames = 0 }
    override fun onReset() { frames = 0 }
}
