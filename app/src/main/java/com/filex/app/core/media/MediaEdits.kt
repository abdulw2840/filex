package com.filex.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Colour looks for videos. */
enum class VideoFilter(val label: String) {
    BW("Black & white"), SEPIA("Sepia"), VIVID("Vivid"), WARM("Warm"), COOL("Cool"), BRIGHTER("Brighter"), CONTRAST("More contrast"), FADED("Faded"),
}

/** Where a watermark goes. */
enum class Corner(val label: String, val x: Float, val y: Float) {
    BOTTOM_RIGHT("Bottom right", 1f, -1f), BOTTOM_LEFT("Bottom left", -1f, -1f), TOP_RIGHT("Top right", 1f, 1f), TOP_LEFT("Top left", -1f, 1f), CENTER("Centre", 0f, 0f),
}

/** Picture edits, sound edits and the helpers behind the media tools' newer actions. */
object MediaEdits {

    // ------------------------------------------------------------ video effects

    /** Cuts the picture to [ratio] (width / height), keeping its middle. [w]×[h] = the picture as shown. */
    fun crop(ratio: Float, w: Int, h: Int): Effect? {
        if (w <= 0 || h <= 0) return null
        val a = w.toFloat() / h
        if (kotlin.math.abs(a - ratio) < 0.01f) return null
        return if (ratio < a) { val f = ratio / a; Crop(-f, f, -1f, 1f) } else { val f = a / ratio; Crop(-1f, 1f, -f, f) }
    }

    fun filter(f: VideoFilter): List<Effect> = when (f) {
        VideoFilter.BW -> listOf(RgbFilter.createGrayscaleFilter())
        VideoFilter.SEPIA -> listOf(Sepia)
        VideoFilter.VIVID -> listOf(HslAdjustment.Builder().adjustSaturation(35f).build(), Contrast(0.12f))
        VideoFilter.WARM -> listOf(RgbAdjustment.Builder().setRedScale(1.1f).setGreenScale(1.02f).setBlueScale(0.88f).build())
        VideoFilter.COOL -> listOf(RgbAdjustment.Builder().setRedScale(0.9f).setGreenScale(1f).setBlueScale(1.1f).build())
        VideoFilter.BRIGHTER -> listOf(Brightness(0.12f))
        VideoFilter.CONTRAST -> listOf(Contrast(0.25f))
        VideoFilter.FADED -> listOf(Contrast(-0.2f), HslAdjustment.Builder().adjustSaturation(-25f).build(), Brightness(0.05f))
    }

    private object Sepia : RgbMatrix {
        // Column-major 4×4: each output colour from the input's red, green and blue.
        private val m = floatArrayOf(
            0.393f, 0.349f, 0.272f, 0f,
            0.769f, 0.686f, 0.534f, 0f,
            0.189f, 0.168f, 0.131f, 0f,
            0f, 0f, 0f, 1f,
        )
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
    }

    /**
     * A watermark: [text] drawn white with a soft shadow, or the picture [image], in [corner]. [size] is the height of
     * the text (or the width of the picture) as a fraction of the video's shorter (or longer) side.
     */
    fun watermark(text: String, image: File?, corner: Corner, size: Float, w: Int, h: Int): Effect {
        val bmp = if (image != null) {
            val src = decode(image, 2048)
            val target = (maxOf(w, h) * size).toInt().coerceAtLeast(16)
            // A tall picture is held to the height of the video as well.
            val s = minOf(target.toFloat() / src.width, h * 0.9f / src.height)
            Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true).also { if (it !== src) src.recycle() }
        } else {
            // A long text gets smaller letters rather than running off the picture.
            val px = (minOf(w, h) * size).coerceAtLeast(12f)
            val wide = Paint().apply { textSize = px; typeface = android.graphics.Typeface.DEFAULT_BOLD }.measureText(text) + px
            textBitmap(text, if (w > 0 && wide > w * 0.92f) (px * w * 0.92f / wide).coerceAtLeast(6f) else px)
        }
        // Kept a little in from the edge.
        val inset = 0.04f
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(corner.x * (1 - inset * 2), corner.y * (1 - inset * 2))
            .setOverlayFrameAnchor(corner.x, corner.y)
            .setAlphaScale(0.9f)
            .build()
        return OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(bmp, settings)))
    }

    private fun textBitmap(text: String, px: Float): Bitmap {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = px; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setShadowLayer(px / 8, 0f, px / 16, 0x99000000.toInt())
        }
        val w = (p.measureText(text) + px).toInt().coerceAtLeast(4)
        val h = (p.fontMetrics.descent - p.fontMetrics.ascent + px / 2).toInt().coerceAtLeast(4)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).drawText(text, px / 2, -p.fontMetrics.ascent + px / 4, p) }
    }

    // ------------------------------------------------------------ join

    /**
     * Plays [sources] one after the other into [dest]. Videos are all fitted to the first one's size (black bars
     * where the shape differs); clips without sound get silence. [audioOnly]: sound files → one .m4a.
     */
    suspend fun join(
        context: Context, sources: List<File>, dest: File, audioOnly: Boolean, width: Int, height: Int, onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.Main) {
        if (sources.size < 2) throw IllegalArgumentException("Choose at least two files to join")
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part.${dest.extension}"))
        val items = sources.map { f ->
            val b = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(f))).setRemoveVideo(audioOnly)
            if (!audioOnly && width > 0 && height > 0) {
                b.setEffects(androidx.media3.transformer.Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT))))
            }
            b.build()
        }
        val sequence = EditedMediaItemSequence.Builder(items).experimentalSetForceAudioTrack(true).build()
        val composition = Composition.Builder(sequence).build()
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val builder = Transformer.Builder(context)
                if (!audioOnly) builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
                val transformer = builder.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        val why = when (exportException.errorCode) {
                            in 3001..3999 -> "this phone can't decode one of the files"
                            in 4001..4999 -> "this phone can't encode the result"
                            in 2001..2999 -> "one of the files couldn't be read"
                            else -> exportException.errorCodeName.lowercase().replace('_', ' ')
                        }
                        if (cont.isActive) cont.resumeWithException(java.io.IOException("Couldn't join the files: $why"))
                    }
                }).build()
                run {
                    // Cancel on the thread the transformer belongs to (a cancel from any other thread throws and leaks it).
                    val looper = android.os.Looper.myLooper() ?: android.os.Looper.getMainLooper()
                    cont.invokeOnCancellation { android.os.Handler(looper).post { runCatching { transformer.cancel() } } }
                }
                transformer.start(composition, tmp.path)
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

    // ------------------------------------------------------------ sound

    /** The loudest sample between [startMs] and [endMs] (0 = to the end), 0..1. */
    fun peak(src: File, startMs: Long, endMs: Long, cancelled: () -> Boolean): Float {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw java.io.IOException("${src.name} has no sound")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val startUs = startMs * 1000
            val endUs = if (endMs > 0) endMs * 1000 else Long.MAX_VALUE
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(fmt, null, null, 0)
            c.start()
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var peak = 0f
            while (true) {
                if (cancelled()) throw InterruptedException()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0 || ex.sampleTime > endUs) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    if (info.size > 0 && info.presentationTimeUs >= startUs) {
                        val buf = c.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder())
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        if (floatPcm) { val fb = buf.asFloatBuffer(); while (fb.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(fb.get())) }
                        else { val sb = buf.asShortBuffer(); while (sb.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(sb.get().toInt()) / 32768f) }
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return peak.coerceIn(0f, 1f)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }

    /** Puts [file] into the system's media list and returns its address there (null when it couldn't). */
    suspend fun scan(context: Context, file: File): Uri? = withContext(Dispatchers.IO) {
        kotlinx.coroutines.withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { cont ->
                android.media.MediaScannerConnection.scanFile(context.applicationContext, arrayOf(file.path), null) { _, uri -> if (cont.isActive) cont.resume(uri) }
            }
        }
    }

    /** Makes [uri] the phone's ringtone. Needs "Modify system settings" (true when it worked). */
    fun setRingtone(context: Context, uri: Uri): Boolean = runCatching {
        android.media.RingtoneManager.setActualDefaultRingtoneUri(context, android.media.RingtoneManager.TYPE_RINGTONE, uri); true
    }.getOrDefault(false)

    // ------------------------------------------------------------ images

    /**
     * A photo turned upright from its EXIF orientation, at most [maxSide] px on its longest side and never more pixels
     * than this phone's memory comfortably holds (two photos are edited at once, each needing a copy or two).
     */
    private fun decode(src: File, maxSide: Int): Bitmap {
        val budget = (Runtime.getRuntime().maxMemory() / 4 / 10).coerceIn(4_000_000L, 40_000_000L)
        val side = minOf(maxSide.toLong(), kotlin.math.sqrt(budget * 1.78).toLong()).toInt()
        return try {
            com.filex.app.core.pdf.PdfTools.decodeSampled(src, side) ?: throw java.io.IOException("Couldn't read ${src.name}")
        } catch (e: OutOfMemoryError) {
            throw java.io.IOException("${src.name} is too big to edit on this phone")
        }
    }

    /** Runs a picture edit; running out of memory becomes a message instead of a crash. */
    private inline fun <T> roomy(src: File, block: () -> T): T = try {
        block()
    } catch (e: OutOfMemoryError) {
        throw java.io.IOException("${src.name} is too big to edit on this phone")
    }

    /** The size of a photo as shown (EXIF turns applied), without loading it. */
    private fun shownSize(f: File): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) throw java.io.IOException("Couldn't read ${f.name}")
        val turned = runCatching { ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8 }.getOrDefault(false)
        return if (turned) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    }

    private fun save(bmp: Bitmap, dest: File, format: Bitmap.CompressFormat, quality: Int) {
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        try {
            tmp.outputStream().use { if (!bmp.compress(format, quality, it)) throw java.io.IOException("Couldn't save ${dest.name}") }
            swapFile(tmp, dest)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    fun formatFor(name: String): Bitmap.CompressFormat = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        else -> Bitmap.CompressFormat.JPEG
    }

    /**
     * Saves [src] as a JPEG of at most [maxBytes]: the best quality that fits, and only when even low quality is too
     * big, a smaller picture. Hidden info (camera, location) isn't kept.
     */
    fun toSize(src: File, dest: File, maxBytes: Long): Unit = roomy(src) {
        var bmp = decode(src, 4096)
        try {
            while (true) {
                var lo = 30; var hi = 95; var best: ByteArray? = null
                while (lo <= hi) {
                    val q = (lo + hi) / 2
                    val bytes = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
                    if (bytes.size <= maxBytes) { best = bytes; lo = q + 1 } else hi = q - 1
                }
                if (best != null) {
                    val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
                    try { tmp.writeBytes(best); swapFile(tmp, dest) } catch (e: Throwable) { tmp.delete(); throw e }
                    return
                }
                if (maxOf(bmp.width, bmp.height) < 160) throw java.io.IOException("${src.name} can't be made that small")
                val smaller = Bitmap.createScaledBitmap(bmp, (bmp.width * 0.8f).toInt().coerceAtLeast(1), (bmp.height * 0.8f).toInt().coerceAtLeast(1), true)
                bmp.recycle(); bmp = smaller
            }
        } finally {
            bmp.recycle()
        }
    }

    /** Turns [src] clockwise by [rotate]°, mirrors it when [flip], then cuts it to [ratio] (w/h, null = keep), centred. */
    fun cropRotate(src: File, dest: File, ratio: Float?, rotate: Int, flip: Boolean): Unit = roomy(src) {
        val bmp = decode(src, 8192)
        try {
            // Turned first, then mirrored left to right as it's seen: the other way round a quarter turn ends up upside down.
            val m = android.graphics.Matrix().apply { if (rotate % 360 != 0) postRotate(rotate.toFloat()); if (flip) postScale(-1f, 1f) }
            val turned = if (m.isIdentity) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            try {
                val w = turned.width; val h = turned.height
                val out = if (ratio == null) turned else {
                    val (cw, ch) = if (w.toFloat() / h > ratio) (h * ratio).toInt() to h else w to (w / ratio).toInt()
                    Bitmap.createBitmap(turned, (w - cw) / 2, (h - ch) / 2, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
                }
                try { save(out, dest, formatFor(dest.name), 92) } finally { if (out !== turned) out.recycle() }
            } finally {
                if (turned !== bmp) turned.recycle()
            }
        } finally {
            bmp.recycle()
        }
    }

    /** Writes [text] onto [src] (white with a shadow) in [corner]; [size] = text height as a fraction of the shorter side. */
    fun watermarkImage(src: File, dest: File, text: String, corner: Corner, size: Float, opacity: Float): Unit = roomy(src) {
        val bmp = decode(src, 8192)
        try {
            val out = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: throw java.io.IOException("Not enough memory for ${src.name}")
            try {
                val px = (minOf(out.width, out.height) * size).coerceAtLeast(10f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE; alpha = (opacity * 255).toInt().coerceIn(20, 255); textSize = px
                    typeface = android.graphics.Typeface.DEFAULT_BOLD; setShadowLayer(px / 8, 0f, px / 16, 0x88000000.toInt())
                }
                val margin = minOf(out.width, out.height) * 0.04f
                // A long text gets smaller letters rather than running off the picture.
                val room = (out.width - 2 * margin).coerceAtLeast(1f)
                p.measureText(text).let { if (it > room) p.textSize = (px * room / it).coerceAtLeast(6f) }
                val tw = p.measureText(text)
                val x = when (corner) { Corner.BOTTOM_LEFT, Corner.TOP_LEFT -> margin; Corner.CENTER -> (out.width - tw) / 2; else -> out.width - margin - tw }
                val y = when (corner) { Corner.TOP_LEFT, Corner.TOP_RIGHT -> margin - p.fontMetrics.ascent; Corner.CENTER -> out.height / 2f - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2; else -> out.height - margin - p.fontMetrics.descent }
                Canvas(out).drawText(text, x, y, p)
                save(out, dest, formatFor(dest.name), 92)
            } finally {
                out.recycle()
            }
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Joins [sources] into one picture, one under the other ([vertical]) or side by side, all the same width (or
     * height). Sizes are read first and each photo is loaded, drawn and let go in turn, so any number fits in memory.
     */
    fun stitch(sources: List<File>, dest: File, vertical: Boolean, gap: Int): Unit = roomy(sources.first()) {
        if (sources.size < 2) throw IllegalArgumentException("Choose at least two images to join")
        val side = if (vertical) 2000 else 1600
        val lengths = sources.map { f ->
            val (w, h) = shownSize(f)
            if (vertical) (h.toLong() * side / w).toInt().coerceAtLeast(1) else (w.toLong() * side / h).toInt().coerceAtLeast(1)
        }
        val total = lengths.sum() + gap * (sources.size - 1)
        val budget = (Runtime.getRuntime().maxMemory() / 4 / 6).coerceIn(4_000_000L, 40_000_000L)
        val shrink = minOf(1f, budget.toFloat() / side / total)
        val outW = (if (vertical) side * shrink else total * shrink).toInt().coerceAtLeast(1)
        val outH = (if (vertical) total * shrink else side * shrink).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(out)
            c.drawColor(android.graphics.Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            var at = 0f
            sources.forEachIndexed { k, f ->
                val len = lengths[k] * shrink
                val b = decode(f, (side * shrink * 1.5f).toInt().coerceAtLeast(64))
                try {
                    val r = if (vertical) android.graphics.RectF(0f, at, outW.toFloat(), at + len) else android.graphics.RectF(at, 0f, at + len, outH.toFloat())
                    c.drawBitmap(b, null, r, paint)
                } finally {
                    b.recycle()
                }
                at += len + gap * shrink
            }
            save(out, dest, formatFor(dest.name), 92)
        } finally {
            out.recycle()
        }
    }

    /** The photo details filex can show and change. */
    val DETAIL_TAGS = listOf(
        ExifInterface.TAG_DATETIME_ORIGINAL to "Date taken (YYYY:MM:DD HH:MM:SS)",
        ExifInterface.TAG_IMAGE_DESCRIPTION to "Description",
        ExifInterface.TAG_ARTIST to "Artist",
        ExifInterface.TAG_COPYRIGHT to "Copyright",
        ExifInterface.TAG_USER_COMMENT to "Comment",
    )

    /** Camera and place, shown read-only next to the editable details. */
    fun readDetails(src: File): Pair<Map<String, String>, List<String>> {
        val e = ExifInterface(src.path)
        val values = DETAIL_TAGS.associate { (tag, _) -> tag to (e.getAttribute(tag) ?: "") }
        val about = listOfNotNull(
            listOfNotNull(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").takeIf { it.isNotBlank() }?.let { "Camera: $it" },
            e.latLong?.let { "Location: %.5f, %.5f".format(java.util.Locale.ROOT, it[0], it[1]) },
            e.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "Aperture: f/$it" },
            e.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { "Exposure: ${it}s" },
            e.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" },
        )
        return values to about
    }

    /**
     * A copy of [src] with the [changes] written into its details (an empty value removes that detail). Only
     * formats whose details can be written (JPEG, PNG, WebP) are accepted; the picture itself isn't re-encoded.
     */
    fun writeDetails(src: File, dest: File, changes: Map<String, String>) {
        val ext = src.extension.lowercase()
        if (ext !in setOf("jpg", "jpeg", "png", "webp")) throw IllegalArgumentException("${src.name}: details can only be changed in JPG, PNG and WebP files")
        val date = changes[ExifInterface.TAG_DATETIME_ORIGINAL]
        if (!date.isNullOrEmpty() && !Regex("\\d{4}:\\d{2}:\\d{2} \\d{2}:\\d{2}:\\d{2}").matches(date)) {
            throw IllegalArgumentException("Write the date as YYYY:MM:DD HH:MM:SS, e.g. 2026:12:24 18:30:00")
        }
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part.$ext"))
        try {
            src.inputStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val e = ExifInterface(tmp.path)
            changes.forEach { (tag, v) -> e.setAttribute(tag, v.ifEmpty { null }) }
            if (!date.isNullOrEmpty()) e.setAttribute(ExifInterface.TAG_DATETIME, date)
            e.saveAttributes()
            swapFile(tmp, dest)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }
}
