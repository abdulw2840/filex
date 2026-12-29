package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Draws what's put on a page, for the screen: the same outlines, letters and places that [LiveWriter] puts into the
 * PDF. Used on one thread only. [pictures] gives a picture that's ready to be drawn, or null while it's loading.
 */
class LivePainter(private val pictures: (String) -> Bitmap?) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    /** Like ink on paper: what's under it stays readable. */
    private val soak = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)

    private class Kept(val w: Float, val path: Path)
    /** Outlines of drawings, kept for as long as they're drawn at the same size. */
    private val paths = IdentityHashMap<Any, Kept>()

    private class PathPen(val p: Path, val k: Float) : LivePen {
        override fun move(x: Float, y: Float) = p.moveTo(x * k, y * k)
        override fun line(x: Float, y: Float) = p.lineTo(x * k, y * k)
        override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = p.cubicTo(x1 * k, y1 * k, x2 * k, y2 * k, x * k, y * k)
        override fun close() = p.close()
    }

    private fun path(of: Any, w: Float, make: (LivePen) -> Unit): Path {
        paths[of]?.let { if (it.w == w) return it.path }
        if (paths.size > 800) paths.clear()
        return Path().also { make(PathPen(it, w)); paths[of] = Kept(w, it) }
    }

    /** [marks] on a page that's [w] pixels wide, its top left corner at (0, 0) of [c]. */
    fun draw(c: Canvas, marks: List<LiveMark>, w: Float) { for (m in marks) draw(c, m, w) }

    fun draw(c: Canvas, m: LiveMark, w: Float) {
        when (m) {
            is LiveInk -> {
                line.color = m.color
                line.strokeWidth = m.width * w
                line.xfermode = if (m.marker) soak else null
                c.drawPath(path(m, w) { LiveShapes.trail(m.trail, it) }, line)
                line.xfermode = null
            }
            is LiveBand -> for (b in m.boxes) band(c, b, m, w)
            is LiveHide -> { fill.color = m.color; c.drawRect(m.box.left * w, m.box.top * w, m.box.right * w, m.box.bottom * w, fill) }
            is LiveThing -> {
                c.save()
                c.translate(m.cx * w, m.cy * w)
                c.rotate(m.turn)
                when (m) {
                    is LiveText -> text(c, m, w)
                    is LivePicture -> picture(c, m, w)
                    is LiveSign -> sign(c, m, w)
                    is LiveShape -> shape(c, m, w)
                }
                c.restore()
            }
        }
    }

    private fun band(c: Canvas, b: PdfBox, m: LiveBand, w: Float) {
        val h = b.bottom - b.top
        fill.color = m.color
        when (m.style) {
            BandStyle.MARK -> { fill.xfermode = soak; c.drawRect(b.left * w, b.top * w, b.right * w, b.bottom * w, fill); fill.xfermode = null }
            BandStyle.UNDER -> LiveBands.under(b, h).let { c.drawRect(it.left * w, it.top * w, it.right * w, it.bottom * w, fill) }
            BandStyle.STRIKE -> LiveBands.strike(b, h).let { c.drawRect(it.left * w, it.top * w, it.right * w, it.bottom * w, fill) }
        }
    }

    private fun text(c: Canvas, t: LiveText, w: Float) {
        val b = LiveFonts.block(t)
        val left = -b.width / 2; val top = -b.height / 2
        // See-through as a whole: letters, their outline and their background don't shine through each other.
        val whole = t.alpha < 0.995f
        if (whole) { val m = t.size; c.saveLayerAlpha((left - m) * w, (top - m) * w, (-left + m) * w, (-top + m) * w, (t.alpha * 255).toInt().coerceIn(0, 255)) }
        t.back?.let { fill.color = it; val p = LiveTexts.PAD * t.size; c.drawRect((left - p) * w, (top - p / 2) * w, (-left + p) * w, (-top + p / 2) * w, fill) }
        // Android 8 only sets letters in whole sizes, which makes a line up to a few percent narrower than it's in the
        // file: there they're set large, as they were measured, and drawn smaller.
        val size = t.size * w
        val set = if (android.os.Build.VERSION.SDK_INT < 28) LiveFonts.AT else size
        val paint = LiveFonts.paint(t.face, set, t.bold)
        paint.color = t.color
        b.lines.forEachIndexed { i, l ->
            if (l.isEmpty()) return@forEachIndexed
            val x = (left + LiveTexts.start(t, b, i)) * w; val y = (top + (i * LiveTexts.LINE + LiveTexts.BASE) * t.size) * w
            if (set == size) c.drawText(l, x, y, paint)
            else { c.save(); c.translate(x, y); c.scale(size / set, size / set); c.drawText(l, 0f, 0f, paint); c.restore() }
        }
        if (whole) c.restore()
    }

    private fun picture(c: Canvas, p: LivePicture, w: Float) {
        val x = p.width / 2 * w; val y = x * p.ratio
        val b = pictures(p.path)
        if (b == null) { fill.color = 0x22808080; c.drawRect(-x, -y, x, y, fill); return }
        image.alpha = (p.alpha * 255).toInt().coerceIn(0, 255)
        c.drawBitmap(b, null, RectF(-x, -y, x, y), image)
    }

    private fun sign(c: Canvas, s: LiveSign, w: Float) {
        val k = s.width * w
        c.translate(-k / 2, -k * s.ratio / 2)
        line.color = s.color
        line.strokeWidth = s.pen * k
        for (t in s.lines) c.drawPath(path(t, k) { LiveShapes.trail(t, it) }, line)
    }

    private fun shape(c: Canvas, s: LiveShape, w: Float) {
        val p = Path().also { LiveShapes.shape(s.kind, s.width, s.height, s.line, PathPen(it, w)) }
        s.fill?.let { if (s.kind == ShapeKind.BOX || s.kind == ShapeKind.CIRCLE) { fill.color = it; c.drawPath(p, fill) } }
        line.color = s.color
        line.strokeWidth = s.line * w
        c.drawPath(p, line)
    }

    /** A text drawn as a picture, and the size it has on the page (page widths). */
    class Drawn(val bitmap: Bitmap, val width: Float, val height: Float)

    /**
     * [t] by itself on a clear picture, upright: for letters a PDF can't write with the phone's font (emoji, Urdu,
     * Hindi…). [pageWidth]: pixels a whole page would be wide.
     */
    fun textPicture(t: LiveText, pageWidth: Float): Drawn {
        val b = LiveFonts.block(t)
        // Room for what sticks out of the lines: tails, accents, slanted letters.
        val margin = t.size * 0.5f
        val w = b.width + 2 * margin; val h = b.height + 2 * margin
        val k = minOf(pageWidth, sqrt(8_000_000f / (w * h).coerceAtLeast(1e-6f)), 8000f / max(w, h).coerceAtLeast(1e-6f))
        val bmp = Bitmap.createBitmap((w * k).toInt().coerceIn(1, 8000), (h * k).toInt().coerceIn(1, 8000), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(w * k / 2, h * k / 2)
        text(c, t.copy(back = null, alpha = 1f), k)
        return Drawn(bmp, w, h)
    }
}

/**
 * What goes on every page (watermark, numbers, header and footer) as ordinary things on a page: the screen and the PDF
 * draw them like everything else, so they can't differ.
 */
object LiveLayers {
    /** Dark grey, like a printed page number. */
    private const val QUIET = 0xFF464646.toInt()
    /** The largest a page number, header or footer gets, in points. */
    const val LARGEST = 72f

    /** [size], or as much smaller as a line of [width] (for each point of size) needs to fit into [room]. */
    fun fit(size: Float, width: Float, room: Float): Float = if (width * size > room) (room / width).coerceAtLeast(1f) else size

    /**
     * Is page [page] (counted from 0) one of [spec] ("1, 3-5", "4-"; empty: every page)? Pages that aren't there any more
     * are left out quietly: a stamp meant for some pages never lands on all of them.
     */
    fun meant(spec: String, page: Int): Boolean {
        if (spec.isBlank()) return true
        return spec.split(',').any { part ->
            val t = part.trim()
            if (t.isEmpty() || t == "-") return@any false
            if ('-' !in t) return@any t.toIntOrNull() == page + 1
            val a = t.substringBefore('-').trim(); val b = t.substringAfter('-').trim()
            val from = if (a.isEmpty()) 1 else a.toIntOrNull() ?: return@any false
            val to = if (b.isEmpty()) Int.MAX_VALUE else b.toIntOrNull() ?: return@any false
            page + 1 in from..to
        }
    }

    /**
     * For page [page] of [doc], [w] × [h] points as it's shown (turned and cropped); places are in widths of that.
     * [ratio] gives the height of a picture for each width, or null while it isn't known.
     */
    fun of(doc: LiveDoc, page: Int, w: Float, h: Float, file: String, ratio: (String) -> Float?): List<LiveMark> {
        val out = ArrayList<LiveMark>()
        doc.watermark?.let { watermark(it, page, w, h, ratio, out) }
        number(doc, page, w, h)?.let { out += it }
        doc.lines?.takeIf { !it.empty && !(it.skipFirst && page == 0) }?.let { l ->
            for ((text, align, top) in listOf(Triple(l.header, l.headerAlign, true), Triple(l.footer, l.footerAlign, false))) {
                if (text.isBlank()) continue
                val t = PdfEdits.fillIn(text, page, doc.pages.size, file)
                val wide = LiveFonts.width(t, Face.SANS)
                val size = fit(l.size, wide, w - 72f)
                val tw = wide * size
                out += line(t, when (align) { 0 -> 36f; 1 -> (w - tw) / 2; else -> w - 36f - tw }.coerceAtLeast(4f), if (top) 24f + size else h - 24f, tw, size, w)
            }
        }
        return out
    }

    /** A page number, ready to be put down: its width and size, and where it starts and stands, in points. */
    private class Number(val text: String, val width: Float, val size: Float, val x: Float, val y: Float)

    private fun lay(doc: LiveDoc, page: Int, w: Float, h: Float): Number? {
        val n = doc.numbers?.takeIf { !(it.skipFirst && page == 0) } ?: return null
        val t = n.format.replace("{n}", "${page + 1}").replace("{total}", "${doc.pages.size}")
        val wide = LiveFonts.width(t, Face.SANS)
        val size = fit(n.size, wide, w - 36f)
        val tw = wide * size
        val at = doc.pages.getOrNull(page)?.numberAt ?: n.at
        // By hand it can go closer to the edge, but never off the page.
        val side = if (at == null) 18f else 6f
        return Number(t, tw, size, clamp(w * (at?.x ?: n.anchor.nx) - tw / 2, side, w - tw - side), clamp(h * (at?.y ?: n.anchor.ny), size + if (at == null) 12f else 2f, h - if (at == null) 18f else 6f))
    }

    private fun clamp(v: Float, lo: Float, hi: Float) = if (hi < lo) lo else v.coerceIn(lo, hi)

    /** The number on page [page], or null when it has none; measured like everything in [of]. */
    fun number(doc: LiveDoc, page: Int, w: Float, h: Float): LiveText? = lay(doc, page, w, h)?.let { line(it.text, it.x, it.y, it.width, it.size, w) }

    /** Where page [page]'s number ends up when it's moved by ([dx], [dy]) points from where it's seen now. */
    fun nudge(doc: LiveDoc, page: Int, w: Float, h: Float, dx: Float, dy: Float): NumberAt? = lay(doc, page, w, h)?.let { n ->
        NumberAt((clamp(n.x + dx, 6f, w - n.width - 6f) + n.width / 2) / w, clamp(n.y + dy, n.size + 2f, h - 6f) / h)
    }

    /** One line of text that starts at [x] and stands on [y], in points from the top left. */
    private fun line(t: String, x: Float, y: Float, tw: Float, size: Float, w: Float) =
        LiveText(0, (x + tw / 2) / w, (y - (LiveTexts.BASE - LiveTexts.LINE / 2) * size) / w, 0f, t, size / w, QUIET)

    private fun watermark(s: WatermarkSpec, page: Int, w: Float, h: Float, ratio: (String) -> Float?, out: MutableList<LiveMark>) {
        if (!meant(s.pages, page)) return
        val short = min(w, h)
        val alpha = s.opacity.coerceIn(0.05f, 1f)
        val at = if (s.tiled) listOf(0.2f, 0.5f, 0.8f).flatMap { x -> listOf(0.2f, 0.5f, 0.8f).map { y -> x to y } } else listOf(s.nx to s.ny)
        for ((x, y) in at) {
            val img = s.image
            // The angle counts the other way round there.
            if (img != null) {
                val r = ratio(img.path) ?: return
                out += LivePicture(0, x, y * h / w, -s.rotation, img.path, (short * 0.3f * s.scale * if (s.tiled) 0.55f else 1f).coerceAtLeast(24f) / w, r, alpha)
            } else if (s.text.isNotBlank()) {
                out += LiveText(0, x, y * h / w, -s.rotation, s.text, (short / 14f * s.scale * if (s.tiled) 0.65f else 1f).coerceIn(8f, 120f) / w, s.color, bold = true, alpha = alpha)
            }
        }
    }
}

/** The lines under and through marked text, for box [b] of one line of it. */
internal object LiveBands {
    fun under(b: PdfBox, h: Float) = PdfBox(b.left, b.bottom - h * 0.1f, b.right, b.bottom - h * 0.02f)
    fun strike(b: PdfBox, h: Float) = PdfBox(b.left, b.top + h * 0.56f, b.right, b.top + h * 0.64f)
}
