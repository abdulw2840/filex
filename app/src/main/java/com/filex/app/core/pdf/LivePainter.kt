package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import java.util.IdentityHashMap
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
        t.back?.let { fill.color = it; val p = LiveTexts.PAD * t.size; c.drawRect((left - p) * w, (top - p / 2) * w, (-left + p) * w, (-top + p / 2) * w, fill) }
        val paint = LiveFonts.paint(t.face, t.size * w, t.bold)
        paint.color = t.color
        b.lines.forEachIndexed { i, l ->
            if (l.isNotEmpty()) c.drawText(l, (left + LiveTexts.start(t, b, i)) * w, (top + (i * LiveTexts.LINE + LiveTexts.BASE) * t.size) * w, paint)
        }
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
        val k = min(pageWidth, sqrt(8_000_000f / (w * h).coerceAtLeast(1e-6f)))
        val bmp = Bitmap.createBitmap((w * k).toInt().coerceIn(1, 8000), (h * k).toInt().coerceIn(1, 8000), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(w * k / 2, h * k / 2)
        text(c, t.copy(back = null), k)
        return Drawn(bmp, w, h)
    }
}

/**
 * What goes on every page (watermark, numbers, header and footer) for the screen, in the places [PdfTools.stampWatermark],
 * [PdfTools.stampNumbers] and [PdfEdits.stampLines] put it in the PDF. The page is [w] × [h] points as shown, [k] pixels
 * per point, its top left corner at (0, 0).
 */
class LiveLayers(private val pictures: (String) -> Bitmap?) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    private fun letters(size: Float, bold: Boolean, color: Int, alpha: Float = 1f) {
        p.typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.SANS_SERIF
        p.textSize = size; p.color = color; p.alpha = (alpha * 255).toInt()
    }

    fun draw(c: Canvas, doc: LiveDoc, page: Int, w: Float, h: Float, k: Float, file: String) {
        doc.watermark?.let { watermark(c, it, page, doc.pages.size, w, h, k) }
        doc.numbers?.let { numbers(c, it, page, doc.pages.size, w, h, k) }
        doc.lines?.let { lines(c, it, page, doc.pages.size, w, h, k, file) }
    }

    private fun watermark(c: Canvas, s: WatermarkSpec, page: Int, pages: Int, w: Float, h: Float, k: Float) {
        if (s.pages.isNotBlank() && runCatching { page !in PdfTools.parsePages(s.pages, pages) }.getOrDefault(false)) return
        val short = min(w, h)
        val at = if (s.tiled) listOf(0.2f, 0.5f, 0.8f).flatMap { x -> listOf(0.2f, 0.5f, 0.8f).map { y -> x to y } } else listOf(s.nx to s.ny)
        val alpha = s.opacity.coerceIn(0.05f, 1f)
        for ((x, y) in at) {
            c.save()
            c.translate(w * x * k, h * y * k)
            // The PDF counts angles the other way round.
            c.rotate(-s.rotation)
            val img = s.image
            if (img != null) {
                val b = pictures(img.path)
                val iw = (short * 0.3f * s.scale * if (s.tiled) 0.55f else 1f).coerceAtLeast(24f) * k
                if (b != null) { p.alpha = (alpha * 255).toInt(); val ih = iw * b.height / b.width; c.drawBitmap(b, null, RectF(-iw / 2, -ih / 2, iw / 2, ih / 2), p) }
            } else if (s.text.isNotBlank()) {
                val plain = s.text.all { it.code < 0x100 }
                val size = if (plain) (short / 14f * s.scale * if (s.tiled) 0.65f else 1f).coerceIn(8f, 120f) * k else {
                    letters(100f, true, s.color)
                    (short * 0.06f * s.text.length.coerceAtMost(30) / 2f * s.scale * if (s.tiled) 0.55f else 1f).coerceAtLeast(24f) * k * 100f / p.measureText(s.text).coerceAtLeast(1f)
                }
                letters(size, true, s.color, alpha)
                c.drawText(s.text, -p.measureText(s.text) / 2, size / 3, p)
            }
            c.restore()
        }
    }

    private fun numbers(c: Canvas, n: LiveNumbers, page: Int, pages: Int, w: Float, h: Float, k: Float) {
        if (n.skipFirst && page == 0) return
        letters(n.size * k, false, 0xFF464646.toInt())
        val t = n.format.replace("{n}", "${page + 1}").replace("{total}", "$pages")
        val tw = p.measureText(t) / k
        fun clamp(v: Float, lo: Float, hi: Float) = if (hi < lo) lo else v.coerceIn(lo, hi)
        val x = clamp(w * n.anchor.nx - tw / 2, 18f, w - tw - 18f)
        val y = clamp(h * (1f - n.anchor.ny), 18f, h - n.size - 12f)
        c.drawText(t, x * k, (h - y) * k, p)
    }

    private fun lines(c: Canvas, l: LiveLines, page: Int, pages: Int, w: Float, h: Float, k: Float, file: String) {
        if (l.skipFirst && page == 0) return
        letters(l.size * k, false, 0xFF4D4D4D.toInt())
        fun one(text: String, align: Int, y: Float) {
            if (text.isBlank()) return
            val t = PdfEdits.fillIn(text, page, pages, file)
            val tw = p.measureText(t) / k
            val x = when (align) { 0 -> 36f; 1 -> (w - tw) / 2; else -> w - 36f - tw }.coerceAtLeast(4f)
            c.drawText(t, x * k, y * k, p)
        }
        one(l.header, l.headerAlign, 24f + l.size)
        one(l.footer, l.footerAlign, h - 24f)
    }
}

/** The lines under and through marked text, for box [b] of one line of it. */
internal object LiveBands {
    fun under(b: PdfBox, h: Float) = PdfBox(b.left, b.bottom - h * 0.1f, b.right, b.bottom - h * 0.02f)
    fun strike(b: PdfBox, h: Float) = PdfBox(b.left, b.top + h * 0.56f, b.right, b.top + h * 0.64f)
}
