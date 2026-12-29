package com.filex.app.core.pdf

import android.graphics.Bitmap
import kotlin.math.ceil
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
    /** The same light for a picture that's only a part of what was measured, lying in it as [lie] says: a scan in strips, or on its side. */
    fun on(lie: Lie): PhotoLight {
        if (lie.isWhole) return this
        val n = 64
        val grid = FloatArray(n * n) { k ->
            val u = (k % n + 0.5f) / n; val v = (k / n + 0.5f) / n
            paperAt(lie.x + lie.ux * u + lie.vx * v, lie.y + lie.uy * u + lie.vy * v)
        }
        return PhotoLight(low, high, gamma, n, n, grid, n.toFloat(), n.toFloat(), cast)
    }

    private fun paperAt(x: Float, y: Float): Float {
        val gx = (x * across - 0.5f).coerceIn(0f, cols - 1f); val gy = (y * down - 0.5f).coerceIn(0f, rows - 1f)
        val i = min(gx.toInt(), max(cols - 2, 0)); val j = min(gy.toInt(), max(rows - 2, 0))
        val i1 = min(i + 1, cols - 1) - i; val below = (min(j + 1, rows - 1) - j) * cols
        fun line(at: Int) = paper[at] + (paper[at + i1] - paper[at]) * (gx - i)
        val a = line(j * cols + i)
        return a + (line(j * cols + i + below) - a) * (gy - j)
    }

    /** Changes rows of a photo. Each thread needs one of its own. */
    inner class Work(private val tone: LiveTone) {
        private val s = tone.strength.coerceIn(0f, 1f)
        /** Brightness → how many times as bright, in 65536ths. */
        private val lift = IntArray(256) { l ->
            if (l == 0) 65536 else {
                val v = ((l - low) / (high - low)).coerceIn(0f, 1f)
                val new = v.pow(gamma) * 255f
                ((1f + (new / l - 1f) * s).coerceIn(0f, 6f) * 65536f + 0.5f).toInt()
            }
        }
        // Paper becomes white, letters get darker: (v / paper - 0.28) / 0.62, for each colour.
        private val red = 255f / (0.62f * cast[0]); private val green = 255f / (0.62f * cast[1]); private val blue = 255f / (0.62f * cast[2])
        private val off = 0.28f / 0.62f * 255f

        /** The paper along one row, and for each dot which two cells it's between and how far: the same for all rows. */
        private val line = FloatArray(cols)
        private var cell = IntArray(0); private var part = FloatArray(0)
        private var x0 = Float.NaN; private var step = Float.NaN

        private fun columns(n: Int, x: Float, dx: Float) {
            if (cell.size == n && x0 == x && step == dx) return
            cell = IntArray(n); part = FloatArray(n); x0 = x; step = dx
            for (i in 0 until n) {
                val gx = ((x + dx * i) * across - 0.5f).coerceIn(0f, cols - 1f)
                val k = min(gx.toInt(), max(cols - 2, 0))
                cell[i] = k; part[i] = gx - k
            }
        }

        /** [n] dots of [px] from [at] on; the first one is at ([x], [y]), the next ones [dx] further each (fractions of the photo). */
        fun row(px: IntArray, n: Int, x: Float, dx: Float, y: Float, at: Int = 0) {
            if (tone.kind == Tone.BRIGHT) { bright(px, at, at + n); return }
            columns(n, x, dx)
            val gy = (y * down - 0.5f).coerceIn(0f, rows - 1f)
            val j = min(gy.toInt(), max(rows - 2, 0)); val fy = gy - j; val j1 = min(j + 1, rows - 1)
            for (k in 0 until cols) { val a = paper[j * cols + k]; line[k] = a + (paper[j1 * cols + k] - a) * fy }
            if (tone.kind == Tone.INK) ink(px, n, at) else paper(px, n, at)
        }

        private fun bright(px: IntArray, from: Int, to: Int) {
            val lift = lift
            for (i in from until to) {
                val c = px[i]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                val k = lift[(77 * r + 150 * g + 29 * b) shr 8]
                val nr = (r * k + 32768) shr 16; val ng = (g * k + 32768) shr 16; val nb = (b * k + 32768) shr 16
                px[i] = (c and OPAQUE) or ((if (nr > 255) 255 else nr) shl 16) or ((if (ng > 255) 255 else ng) shl 8) or (if (nb > 255) 255 else nb)
            }
        }

        /** One over the brightness of the paper at dot [i]. */
        private fun light(i: Int): Float { val k = cell[i]; val a = line[k]; return 1f / (a + (line[if (k + 1 < cols) k + 1 else k] - a) * part[i]) }

        private fun paper(px: IntArray, n: Int, at: Int) {
            for (i in 0 until n) {
                val c = px[at + i]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                val l = light(i)
                px[at + i] = (c and OPAQUE) or (mix(r, r * red * l - off) shl 16) or (mix(g, g * green * l - off) shl 8) or mix(b, b * blue * l - off)
            }
        }

        private fun ink(px: IntArray, n: Int, at: Int) {
            for (i in 0 until n) {
                val c = px[at + i]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                var t = (((77 * r + 150 * g + 29 * b) shr 8) * light(i) - 0.42f) * 2.5f
                t = if (t < 0f) 0f else if (t > 1f) 1f else t
                val v = t * t * (3 - 2 * t) * 255f
                px[at + i] = (c and OPAQUE) or (mix(r, v) shl 16) or (mix(g, v) shl 8) or mix(b, v)
            }
        }

        /** From [old] towards [new] (kept within 0 to 255), as far as the strength says. */
        private fun mix(old: Int, new: Float): Int {
            val n = if (new < 0f) 0f else if (new > 255f) 255f else new
            return (old + (n - old) * s + 0.5f).toInt()
        }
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
    /** How many dots a side are enough to measure the light. */
    const val LOOK = 288

    /** Made small in steps, so each dot that's looked at is the average of what's there, however big [b] is. */
    fun light(b: Bitmap): PhotoLight {
        var now = b
        fun to(w: Int, h: Int) { val next = Bitmap.createScaledBitmap(now, max(w, 1), max(h, 1), true); if (now !== b && now !== next) now.recycle(); now = next }
        while (max(now.width, now.height) >= 2 * LOOK) to(now.width / 2, now.height / 2)
        val k = LOOK.toFloat() / max(now.width, now.height)
        if (k < 1f) to((now.width * k).toInt(), (now.height * k).toInt())
        val w = now.width; val h = now.height
        val px = IntArray(w * h)
        now.getPixels(px, 0, w, 0, 0, w, h)
        if (now !== b) now.recycle()
        return PhotoLight.of(px, w, h)
    }

    /** A new picture: [b] in its new light. [b] stays as it is. [wide]: on several threads, for what somebody is waiting for. */
    fun apply(b: Bitmap, tone: LiveTone, wide: Boolean = true): Bitmap = copy(b) { paint(b, it, tone, light(b), wide) }

    /** [b] in its new light. It isn't to be used after this. */
    fun change(b: Bitmap, tone: LiveTone, light: PhotoLight, wide: Boolean): Bitmap = change(b) { from, to -> paint(from, to, tone, light, wide) }

    /** What [paint] makes of [b], without needing the room for a second picture when it can be written to. */
    fun change(b: Bitmap, paint: (Bitmap, Bitmap) -> Unit): Bitmap {
        if (b.isMutable && b.config == Bitmap.Config.ARGB_8888) { paint(b, b); return b }
        return try { copy(b) { paint(b, it) } } finally { b.recycle() }
    }

    private fun paint(from: Bitmap, to: Bitmap, tone: LiveTone, light: PhotoLight, wide: Boolean) {
        val w = from.width; val h = from.height
        rows(from, to, wide) { val work = light.Work(tone); { px, at, y -> work.row(px, w, 0.5f / w, 1f / w, (y + 0.5f) / h, at) } }
    }

    /** A picture as big as [b] that [fill] draws. */
    fun copy(b: Bitmap, fill: (Bitmap) -> Unit): Bitmap {
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(b.hasAlpha())
        try { fill(out) } catch (e: Throwable) { out.recycle(); throw e }
        return out
    }

    /**
     * Sends [from] through [work] row by row, into [to]: as big, or the very same picture. Each thread asks for a [work] of
     * its own; it gets many dots, where the row starts among them, and which row it is.
     */
    fun rows(from: Bitmap, to: Bitmap, wide: Boolean, work: () -> (IntArray, Int, Int) -> Unit) {
        val w = from.width; val h = from.height
        // Many rows at a time: every trip to the picture's memory costs.
        val rows = (65_536 / w).coerceIn(1, 64)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val me = Thread.currentThread()
        fun part(first: Int, end: Int) {
            val row = work()
            val px = IntArray(w * rows)
            var y = first
            while (y < end && !stop.get()) {
                if (me.isInterrupted) { stop.set(true); return }
                val n = min(rows, end - y)
                from.getPixels(px, 0, w, 0, y, w, n)
                for (k in 0 until n) row(px, k * w, y + k)
                to.setPixels(px, 0, w, 0, y, w, n)
                y += n
            }
        }
        val parts = if (wide && w.toLong() * h > 400_000) Hands.cores.coerceAtMost(6) else 1
        if (parts == 1) part(0, h) else java.util.stream.IntStream.range(0, parts).parallel().forEach { p -> part((h.toLong() * p / parts).toInt(), (h.toLong() * (p + 1) / parts).toInt()) }
        if (stop.get()) throw InterruptedException()
    }
}

/**
 * The light on a whole page: where its photos are ([areas], parts of the page as it's shown) and how each of them is lit.
 * Only they change; what's printed next to them stays as it is. Black and white is for all of the page. This is what the
 * screen shows; [PdfTone] and [PdfGray] do the same to the PDF itself.
 */
internal class PageLight private constructor(private val areas: List<PdfBox>, private val lights: List<PhotoLight>) {
    /** Puts [from] into [to] (as big, or the very same) in this [tone]. [part]: the part of the page it shows. */
    fun paint(from: Bitmap, to: Bitmap, tone: LiveTone, part: PdfBox = WHOLE, wide: Boolean = true) {
        val n = from.width; val h = from.height
        val dx = (part.right - part.left) / n; val dy = (part.bottom - part.top) / h
        PhotoTones.rows(from, to, wide) {
            val works = lights.map { it.Work(tone) }
            val row = { px: IntArray, at: Int, line: Int ->
                val y = part.top + (line + 0.5f) * dy
                for (k in areas.indices) {
                    val a = areas[k]
                    if (y < a.top || y >= a.bottom) continue
                    // The dots whose middle is in it.
                    val first = ceil((a.left - part.left) / dx - 0.5f).toInt().coerceIn(0, n)
                    val end = ceil((a.right - part.left) / dx - 0.5f).toInt().coerceIn(first, n)
                    if (end == first) continue
                    val w = a.right - a.left
                    works[k].row(px, end - first, (part.left + (first + 0.5f) * dx - a.left) / w, dx / w, (y - a.top) / (a.bottom - a.top), at + first)
                }
                if (tone.kind == Tone.INK) Ink.row(px, at, at + n, tone.strength)
            }
            row
        }
    }

    /** A new picture; [page] stays as it is. */
    fun apply(page: Bitmap, tone: LiveTone): Bitmap = PhotoTones.copy(page) { paint(page, it, tone) }

    /** [page] itself in this [tone]. It isn't to be used after this. */
    fun change(page: Bitmap, tone: LiveTone, wide: Boolean): Bitmap = PhotoTones.change(page) { from, to -> paint(from, to, tone, WHOLE, wide) }

    companion object {
        val WHOLE = PdfBox(0f, 0f, 1f, 1f)

        /** Whether a page with these photos looks any different in this [tone]. */
        fun changes(tone: LiveTone, areas: List<PdfBox>) = tone.strength > 0f && (tone.kind == Tone.INK || areas.isNotEmpty())

        /** Measured in [page], a picture of the whole page. */
        fun of(page: Bitmap, areas: List<PdfBox>) = PageLight(areas, areas.map { a ->
            val x = (a.left * page.width).toInt().coerceIn(0, page.width - 1); val y = (a.top * page.height).toInt().coerceIn(0, page.height - 1)
            val w = ceil(a.right * page.width).toInt().coerceIn(x + 1, page.width) - x; val h = ceil(a.bottom * page.height).toInt().coerceIn(y + 1, page.height) - y
            if (w == page.width && h == page.height) PhotoTones.light(page)
            else Bitmap.createBitmap(page, x, y, w, h).let { b -> PhotoTones.light(b).also { b.recycle() } }
        })
    }
}
