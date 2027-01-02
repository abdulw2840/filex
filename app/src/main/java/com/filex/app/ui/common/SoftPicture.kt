package com.filex.app.ui.common

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.filex.app.ui.theme.PictureTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** The background picture [path] as it's seen through frosted glass, and what it's like under text. */
class SoftPicture(val path: String, val image: ImageBitmap, private val tone: PictureTone) {
    private val lifted = tone.lifted()

    /** For a light page a dark picture is shown brighter, or it would only make the page grey. */
    val lift: ColorFilter? = tone.lift.takeIf { it > 1.01f }?.let { by -> ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(by, by, by, 1f) }) }

    fun tone(dark: Boolean) = if (dark) tone else lifted
}

/**
 * Small and blurred once, then drawn big: that looks the same as blurring the page every time it's drawn, costs nothing
 * while scrolling, and works on every Android version. Null when the picture can't be read.
 */
internal suspend fun softPicture(context: Context, path: String): SoftPicture? = withContext(Dispatchers.Default) {
    val request = ImageRequest.Builder(context).data(File(path)).size(SMALL, SMALL).allowHardware(false).build()
    val read = (coil3.SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@withContext null
    val share = SMALL.toFloat() / maxOf(read.width, read.height)
    val w = (read.width * share).roundToInt().coerceAtLeast(1); val h = (read.height * share).roundToInt().coerceAtLeast(1)
    val px = IntArray(w * h)
    Bitmap.createScaledBitmap(read, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
    repeat(3) { blur(px, w, h, SOFT) }
    vivid(px)
    SoftPicture(path, Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap(), toneOf(px))
}

private const val SMALL = 240
private const val SOFT = 3
private const val VIVID = 1.5f

/** Each dot becomes the average of those up to [r] away, along the rows and then along the columns. Three times over, that's a smooth blur. */
internal fun blur(px: IntArray, w: Int, h: Int, r: Int) {
    val line = IntArray(maxOf(w, h))
    fun run(start: Int, step: Int, n: Int) {
        var red = 0; var green = 0; var blue = 0
        fun at(i: Int) = px[start + i.coerceIn(0, n - 1) * step]
        for (i in -r..r) { val c = at(i); red += c shr 16 and 255; green += c shr 8 and 255; blue += c and 255 }
        val all = 2 * r + 1
        for (i in 0 until n) {
            line[i] = -0x1000000 or (red / all shl 16) or (green / all shl 8) or blue / all
            val gone = at(i - r); val next = at(i + r + 1)
            red += (next shr 16 and 255) - (gone shr 16 and 255); green += (next shr 8 and 255) - (gone shr 8 and 255); blue += (next and 255) - (gone and 255)
        }
        for (i in 0 until n) px[start + i * step] = line[i]
    }
    for (y in 0 until h) run(y * w, 1, w)
    for (x in 0 until w) run(x, w, h)
}

/** Blurring greys a picture, and it's shown faintly: its colours are made stronger for it, at the same brightness. */
internal fun vivid(px: IntArray) {
    for (i in px.indices) {
        val c = px[i]
        val red = c shr 16 and 255; val green = c shr 8 and 255; val blue = c and 255
        val grey = (red * 299 + green * 587 + blue * 114) / 1000f
        fun more(v: Int) = (grey + (v - grey) * VIVID).roundToInt().coerceIn(0, 255)
        px[i] = -0x1000000 or (more(red) shl 16) or (more(green) shl 8) or more(blue)
    }
}

/** The brightest and darkest two in a hundred don't count: they're too small to matter for reading. */
internal fun toneOf(px: IntArray): PictureTone {
    fun light(c: Int) = (c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114
    val sorted = px.sortedBy(::light)
    val skip = sorted.size / 50
    var red = 0L; var green = 0L; var blue = 0L
    for (c in px) { red += c shr 16 and 255; green += c shr 8 and 255; blue += c and 255 }
    val n = px.size
    return PictureTone(Color(sorted[n - 1 - skip]), Color(sorted[skip]), Color((red / n).toInt(), (green / n).toInt(), (blue / n).toInt()))
}
