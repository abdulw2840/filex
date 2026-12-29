package com.filex.app.core.pdf

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.text.Normalizer
import java.util.IdentityHashMap
import java.util.Locale

/** One match: page index and its boxes as fractions (0..1) of the page width/height, top-left origin. */
data class PdfHit(val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Text search inside a PDF (pdfbox), with the position of every match for highlighting. */
object PdfSearch {
    /** One drawn character (or ligature). [box] hugs it, for highlighting; [cover] hides all of it, accents and tails included. */
    internal class Glyph(val text: String, val box: PdfBox, val cover: PdfBox)

    fun search(file: File, query: String, onPage: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): List<PdfHit> {
        val q = fold(query.trim()).replace(Regex("\\s+"), " ")
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<PdfHit>()
        PdfTools.load(file, null).use { doc ->
            val n = doc.numberOfPages
            for (p in 0 until n) {
                if (cancelled()) break
                onPage(p, n)
                val glyphs = runCatching { glyphs(doc.getPage(p)) }.getOrNull() ?: continue
                // Words are separated by a gap (null): read as one space.
                match(glyphs, q) { g -> if (g == null) " " else fold(g.text) }.forEach { found ->
                    val b = found.map { it.box }.reduce { a, c -> a.union(c) }
                    hits += PdfHit(p, b.left, b.top, b.right, b.bottom)
                }
            }
        }
        return hits
    }

    /**
     * Where [term] is on the page, for blacking it out: nothing may be missed, so it's found however the PDF stores it.
     * Spaces, line breaks, hyphens, accents and joined letters don't matter ("con fiden-tial", "ﬁle", "José" = "Jose"),
     * and text that runs right to left is found too. It may cover a little too much, never too little.
     */
    internal fun findLoose(glyphs: List<Glyph?>, term: String): List<List<Glyph>> {
        val q = squash(term)
        if (q.isEmpty()) return emptyList()
        val text = { g: Glyph? -> if (g == null) "" else squash(g.text) }
        val rtl = q.any { Character.getDirectionality(it).let { d -> d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC } }
        return match(glyphs, q, text) + if (rtl) match(glyphs, q.reversed(), text) else emptyList()
    }

    /** True when [text] has [term] in it, judged as [findLoose] does. */
    internal fun hasLoose(text: String, term: String): Boolean = squash(term).let { it.isNotEmpty() && it in squash(text) }

    /**
     * Where [words] are in [file], judged the way blacking out does it: word → page → boxes (fractions of the page as
     * shown). [onPage] is told how far it is.
     */
    fun findWords(file: File, words: List<String>, onPage: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): Map<String, Map<Int, List<PdfBox>>> {
        val out = words.associateWith { HashMap<Int, List<PdfBox>>() }
        PdfTools.load(file, null).use { doc ->
            val n = doc.numberOfPages
            for (p in 0 until n) {
                if (cancelled()) break
                onPage(p, n)
                val text = runCatching { letters(doc.getPage(p)) }.getOrNull() ?: continue
                for (w in words) {
                    val found = text.find(w)
                    if (found.isNotEmpty()) out.getValue(w)[p] = places(found)
                }
            }
        }
        return out
    }

    /** A word that's drawn twice, a hair apart, is one place. */
    private fun places(boxes: List<PdfBox>): List<PdfBox> {
        fun area(b: PdfBox) = (b.right - b.left).coerceAtLeast(0f) * (b.bottom - b.top).coerceAtLeast(0f)
        val out = ArrayList<PdfBox>()
        for (b in boxes) {
            val i = out.indexOfFirst { a ->
                val both = PdfBox(maxOf(a.left, b.left), maxOf(a.top, b.top), minOf(a.right, b.right), minOf(a.bottom, b.bottom))
                a == b || both.right > both.left && both.bottom > both.top && area(both) > 0.8f * minOf(area(a), area(b))
            }
            if (i < 0) out += b else out[i] = out[i].union(b)
        }
        return out
    }

    private fun match(glyphs: List<Glyph?>, q: String, textOf: (Glyph?) -> String): List<List<Glyph>> {
        val sb = StringBuilder()
        val owner = ArrayList<Glyph?>()
        for (g in glyphs) for (c in textOf(g)) { sb.append(c); owner.add(g) }
        val out = ArrayList<List<Glyph>>()
        var from = 0
        while (true) {
            val i = sb.indexOf(q, from)
            if (i < 0) break
            owner.subList(i, i + q.length).filterNotNull().distinct().takeIf { it.isNotEmpty() }?.let { out += it }
            // One further, not past it: "aa" in "aaa" is there twice.
            from = i + 1
        }
        return out
    }

    private fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    internal fun squash(s: String): String {
        val d = Normalizer.normalize(Normalizer.normalize(s, Normalizer.Form.NFKD).lowercase(Locale.ROOT).replace("ß", "ss"), Normalizer.Form.NFKD)
        return d.filterNot { c ->
            c.isWhitespace() || c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() || c in "-\u2010\u2011\u2012\u2013\u2014\u2212\u0640" ||
                c in '\u0300'..'\u036F' || c in '\u064B'..'\u065F'
        }
    }

    private fun glyph(tp: TextPosition, page: PDPage) = Glyph(tp.unicode ?: "", boxOf(tp, page, 0.8f, 0.2f), boxOf(tp, page, 1.0f, 0.3f))

    /** Everything written on [page], line by line as seen; null where there's a gap. */
    private fun glyphs(page: PDPage): List<Glyph?> {
        val out = ArrayList<Glyph?>()
        val reader = object : PdfPageReader() {
            override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                for (tp in textPositions) out += glyph(tp, page)
                out += null
            }
        }
        reader.sortByPosition = true
        reader.setShouldSeparateByBeads(false)
        reader.read(page)
        return out
    }

    /** What a page says, for blacking words out. [readable]: false when that can't be told: a scan, or letters without a meaning. */
    internal class PageText(private val orders: List<List<Glyph>>, val readable: Boolean, val none: Boolean) {
        /** Every place [word] is at, a box for each line of it. */
        fun find(word: String): List<PdfBox> = orders.flatMap { findLoose(it, word) }.distinct().flatMap { g -> PdfPageLayer.lines(g.map { it.cover }) }.distinct()
        fun says(word: String): Boolean = orders.any { findLoose(it, word).isNotEmpty() }
    }

    internal fun letters(page: PDPage): PageText {
        val l = PdfPageLetters(page)
        val known = IdentityHashMap<TextPosition, Glyph>()
        val orders = l.orders.map { o -> o.map { tp -> known.getOrPut(tp) { glyph(tp, page) } } }
        val text = orders[0].joinToString("") { it.text }.filterNot { it.isWhitespace() }
        val unknown = l.unknown + text.count { it == '\uFFFD' || it in '\uE000'..'\uF8FF' || it.isISOControl() }
        return PageText(orders, text.isNotEmpty() && unknown * 4 < text.length + l.unknown, text.isEmpty() && l.unknown == 0)
    }

    /**
     * A character's place on the page as shown, whichever way it runs (upright, sideways, slanted): from where it
     * starts to where it ends, [up] and [down] times its size beyond its baseline.
     */
    private fun boxOf(tp: TextPosition, page: PDPage, up: Float, down: Float): PdfBox {
        val m = tp.textMatrix
        val x0 = m.translateX; val y0 = m.translateY
        val x1 = tp.endX; val y1 = tp.endY
        val size = maxOf(m.scalingFactorY, tp.heightDir, 1f)
        val len = kotlin.math.hypot(m.shearX, m.scaleY).coerceAtLeast(1e-6f)
        val ux = m.shearX / len; val uy = m.scaleY / len
        val xs = ArrayList<Float>(6); val ys = ArrayList<Float>(6)
        fun corner(x: Float, y: Float) { xs += x; ys += y }
        for ((x, y) in listOf(x0 to y0, x1 to y1)) {
            corner(x + ux * size * up, y + uy * size * up)
            corner(x - ux * size * down, y - uy * size * down)
        }
        // Written top to bottom (some Japanese and Chinese): the line has no width of its own.
        val adv = kotlin.math.hypot(x1 - x0, y1 - y0)
        if (adv < 1e-3f || kotlin.math.abs((x1 - x0) * ux + (y1 - y0) * uy) > 0.7f * adv) for ((x, y) in listOf(x0 to y0, x1 to y1)) {
            corner(x + uy * size * 0.6f, y - ux * size * 0.6f); corner(x - uy * size * 0.6f, y + ux * size * 0.6f)
        }
        val crop = page.seen
        return shown(page, xs.min() / crop.width, ys.min() / crop.height, xs.max() / crop.width, ys.max() / crop.height)
    }

    /** From a place on the page as stored (parts of it, origin bottom left) to the page as shown (turned, origin top left). */
    internal fun shown(page: PDPage, u: Float, v: Float): Pair<Float, Float> = when (((page.rotation % 360) + 360) % 360) {
        90 -> v to u; 180 -> (1f - u) to v; 270 -> (1f - v) to (1f - u); else -> u to (1f - v)
    }

    internal fun shown(page: PDPage, u0: Float, v0: Float, u1: Float, v1: Float): PdfBox {
        val (a0, b0) = shown(page, u0, v0)
        val (a1, b1) = shown(page, u1, v1)
        return PdfBox(minOf(a0, a1), minOf(b0, b1), maxOf(a0, a1), maxOf(b0, b1))
    }
}
