package com.filex.app.core.pdf

import android.graphics.Bitmap
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Ways to make a dim photo easier to see; [usual]: how strong it is to begin with. */
enum class Tone(val label: String, val usual: Float) { BRIGHT("Brighten", 0.8f), PAPER("Clean paper", 1f), INK("Black & white", 1f) }

/** [strength]: 0 leaves the photo as it is, 1 is all of it. */
data class LiveTone(val kind: Tone, val strength: Float = kind.usual)

/**
 * The light in a photo: how dark and bright it gets, and how bright its paper is from place to place (a flash lights
 * the middle, a hand throws a shadow). Measured once on a small copy, so every size and every piece of the photo is
 * changed in the same way.
 */
class PhotoLight private constructor(
    private val low: Float, private val high: Float, private val gamma: Float,
    private val cols: Int, private val rows: Int, private val paper: FloatArray,
    /** Cells across and down; the last ones may stick out. */
    private val across: Float, private val down: Float,
    /** Colour of the light: how much of red, green and blue white paper has here. */
    private val cast: FloatArray,
) {
    /** Changes rows of a photo. Not for several threads at once. */
    inner class Work(private val tone: LiveTone) {
        private val s = tone.strength.coerceIn(0f, 1f)
        /** Brightness → how many times as bright. */
        private val lift = FloatArray(256) { l ->
            if (l == 0) 1f else {
                val v = ((l - low) / (high - low)).coerceIn(0f, 1f)
                val new = v.pow(gamma) * 255f
                (1f + (new / l - 1f) * s).coerceIn(0f, 6f)
            }
        }

        /** [n] dots of [px] from the left; the first one is at ([x], [y]), the next ones [dx] further each (fractions of the photo). */
        fun row(px: IntArray, n: Int, x: Float, dx: Float, y: Float) {
            if (tone.kind == Tone.BRIGHT) { for (i in 0 until n) px[i] = bright(px[i]); return }
            val gy = (y * down - 0.5f).coerceIn(0f, rows - 1f)
            val j = min(gy.toInt(), max(rows - 2, 0)); val fy = gy - j; val j1 = min(j + 1, rows - 1)
            for (i in 0 until n) {
                val gx = ((x + dx * i) * across - 0.5f).coerceIn(0f, cols - 1f)
                val k = min(gx.toInt(), max(cols - 2, 0)); val fx = gx - k; val k1 = min(k + 1, cols - 1)
                val a = paper[j * cols + k] * (1 - fx) + paper[j * cols + k1] * fx
                val b = paper[j1 * cols + k] * (1 - fx) + paper[j1 * cols + k1] * fx
                px[i] = clean(px[i], a * (1 - fy) + b * fy)
            }
        }

        private fun bright(c: Int): Int {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val k = lift[luma(r, g, b)]
            return (c and OPAQUE) or (whole(r * k) shl 16) or (whole(g * k) shl 8) or whole(b * k)
        }

        private fun clean(c: Int, light: Float): Int {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val nr: Float; val ng: Float; val nb: Float
            if (tone.kind == Tone.INK) {
                val t = ((luma(r, g, b) / light - 0.42f) / 0.40f).coerceIn(0f, 1f)
                nr = t * t * (3 - 2 * t) * 255f; ng = nr; nb = nr
            } else {
                nr = curve(r / (light * cast[0])); ng = curve(g / (light * cast[1])); nb = curve(b / (light * cast[2]))
            }
            return (c and OPAQUE) or (whole(r + (nr - r) * s) shl 16) or (whole(g + (ng - g) * s) shl 8) or whole(b + (nb - b) * s)
        }

        /** Paper becomes white, letters get darker. */
        private fun curve(v: Float) = ((v - 0.28f) / 0.62f).coerceIn(0f, 1f) * 255f
        private fun whole(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)
    }

    companion object {
        private const val OPAQUE = 0xFF000000.toInt()
        private fun luma(r: Int, g: Int, b: Int) = (77 * r + 150 * g + 29 * b) shr 8

        /** [px]: a small copy of the photo (a few hundred dots a side), [w] × [h]. */
        fun of(px: IntArray, w: Int, h: Int): PhotoLight {
            val counts = IntArray(256)
            var all = 0
            fun seen(c: Int) = c ushr 24 >= 128
            fun luma(c: Int): Int = luma((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
            for (c in px) if (seen(c)) { counts[luma(c)]++; all++ }
            /** The brightness [part] of [n] dots stay below. */
            fun below(h: IntArray, n: Int, part: Float): Int { var left = (n * part).toInt(); for (i in 0..255) { left -= h[i]; if (left < 0) return i }; return 255 }

            // A photo that's dark all over is stretched to the full range; its darkest parts stay dark.
            val low = min(below(counts, all, 0.01f), 50).toFloat()
            val high = max(below(counts, all, 0.985f).toFloat(), low + 50f).coerceAtMost(255f)
            val middle = ((below(counts, all, 0.5f) - low) / (high - low)).coerceIn(0.04f, 1f)
            val gamma = if (middle >= 0.5f) 1f else (ln(0.5f) / ln(middle)).coerceIn(0.45f, 1f)

            // Paper: the brightest quarter of every cell. Letters take up less than that leaves.
            val side = max(4, (max(w, h) + 23) / 24)
            val cols = (w + side - 1) / side; val rows = (h + side - 1) / side
            val raw = FloatArray(cols * rows); val colors = Array(cols * rows) { FloatArray(3) }
            val cell = IntArray(256)
            for (j in 0 until rows) for (i in 0 until cols) {
                cell.fill(0)
                var n = 0
                fun each(f: (Int) -> Unit) { for (y in j * side until min(h, (j + 1) * side)) for (x in i * side until min(w, (i + 1) * side)) px[y * w + x].let { if (seen(it)) f(it) } }
                each { cell[luma(it)]++; n++ }
                if (n == 0) continue
                val from = below(cell, n, 0.75f)
                var m = 0; var r = 0f; var g = 0f; var b = 0f
                each { if (luma(it) >= from) { m++; r += (it shr 16) and 0xFF; g += (it shr 8) and 0xFF; b += it and 0xFF } }
                val at = j * cols + i
                colors[at][0] = r / m; colors[at][1] = g / m; colors[at][2] = b / m
                raw[at] = luma((r / m).toInt(), (g / m).toInt(), (b / m).toInt()).toFloat()
            }
            val sorted = raw.sortedArray()
            val peak = max(sorted[((sorted.size - 1) * 0.95f).toInt()], 1f)
            // The colour of the light, from the bright half: yellow lamps don't make the paper yellow.
            val cast = FloatArray(3) { 1f }
            val half = sorted[sorted.size / 2]
            var sum = 0f; val rgb = FloatArray(3)
            for (at in raw.indices) if (raw[at] >= half && raw[at] > 0f) { sum += raw[at]; for (k in 0..2) rgb[k] += colors[at][k] }
            if (sum > 0f) for (k in 0..2) cast[k] = (rgb[k] / sum).coerceIn(0.7f, 1.3f)

            // Where something dark covers a whole cell, the paper is as bright as next to it. What's dark over a large
            // area (the table around the paper) stays dark instead of becoming grey noise.
            val wide = FloatArray(raw.size)
            fun around(from: FloatArray, i: Int, j: Int, f: (Float) -> Unit) { for (y in max(0, j - 1)..min(rows - 1, j + 1)) for (x in max(0, i - 1)..min(cols - 1, i + 1)) f(from[y * cols + x]) }
            for (j in 0 until rows) for (i in 0 until cols) { var m = 0f; around(raw, i, j) { m = max(m, it) }; wide[j * cols + i] = max(m, peak * 0.4f) }
            val soft = FloatArray(raw.size)
            for (j in 0 until rows) for (i in 0 until cols) { var t = 0f; var n = 0; around(wide, i, j) { t += it; n++ }; soft[j * cols + i] = max(t / n, 1f) }
            return PhotoLight(low, high, gamma, cols, rows, soft, w.toFloat() / side, h.toFloat() / side, cast)
        }
    }
}

/** The same for Android's pictures. */
internal object PhotoTones {
    fun light(b: Bitmap): PhotoLight {
        val k = min(1f, 288f / max(b.width, b.height))
        val w = max(1, (b.width * k).toInt()); val h = max(1, (b.height * k).toInt())
        val small = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== b) small.recycle()
        return PhotoLight.of(px, w, h)
    }

    /** A new picture: [b] in its new light. [b] stays as it is. */
    fun apply(b: Bitmap, tone: LiveTone, light: PhotoLight = light(b)): Bitmap {
        val w = b.width; val h = b.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(b.hasAlpha())
        val work = light.Work(tone)
        val row = IntArray(w)
        for (y in 0 until h) {
            if (Thread.currentThread().isInterrupted) { out.recycle(); throw InterruptedException() }
            b.getPixels(row, 0, w, 0, y, w, 1)
            work.row(row, w, 0.5f / w, 1f / w, (y + 0.5f) / h)
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }
}
