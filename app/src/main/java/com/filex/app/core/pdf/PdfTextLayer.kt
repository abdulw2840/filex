package com.filex.app.core.pdf

import android.util.LruCache
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A box as fractions (0..1) of the page as shown (rotation applied), top-left origin. */
data class PdfBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float, slopX: Float = 0f, slopY: Float = 0f) =
        x >= left - slopX && x <= right + slopX && y >= top - slopY && y <= bottom + slopY

    fun union(o: PdfBox) = PdfBox(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
}

sealed interface PdfLinkTarget {
    data class Web(val uri: String) : PdfLinkTarget
    data class Page(val index: Int) : PdfLinkTarget
}

data class PdfLink(val box: PdfBox, val target: PdfLinkTarget)

/**
 * What can be selected and tapped on one page: its text in reading order, the box of every character
 * (null for the spaces and line ends between words) and its links.
 */
class PdfPageLayer(val text: String, val boxes: List<PdfBox?>, val links: List<PdfLink>) {
    val hasText get() = boxes.any { it != null }

    /** The character nearest to the point; [maxDistance] (in page fractions) or null = any distance. */
    fun charAt(x: Float, y: Float, maxDistance: Float? = null): Int? {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in boxes.indices) {
            val b = boxes[i] ?: continue
            val dx = if (x < b.left) b.left - x else if (x > b.right) x - b.right else 0f
            // Being on the right line matters more than being in the right column.
            val dy = (if (y < b.top) b.top - y else if (y > b.bottom) y - b.bottom else 0f) * 3f
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = i }
        }
        if (best < 0) return null
        if (maxDistance != null && bestD > maxDistance * maxDistance) return null
        return best
    }

    /** The word around character [i] (just [i] itself when it isn't part of one). */
    fun wordAt(i: Int): IntRange {
        fun inWord(c: Char) = c.isLetterOrDigit() || c == '_' || c == '\'' || c == '’' || c == '-'
        if (i !in text.indices || !inWord(text[i])) return i..i
        var s = i
        var e = i
        while (s > 0 && inWord(text[s - 1]) && boxes[s - 1] != null) s--
        while (e < text.lastIndex && inWord(text[e + 1]) && boxes[e + 1] != null) e++
        return s..e
    }

    fun linkAt(x: Float, y: Float): PdfLink? =
        links.firstOrNull { it.box.contains(x, y) } ?: links.firstOrNull { it.box.contains(x, y, 0.012f, 0.008f) }

    fun textOf(range: IntRange): String =
        text.substring(range.first.coerceIn(0, text.length), (range.last + 1).coerceIn(0, text.length)).trim()

    /** The boxes to paint for [range], one per line. */
    fun highlight(range: IntRange): List<PdfBox> = lines(range.mapNotNull { boxes.getOrNull(it) })

    val lastIndex get() = text.lastIndex

    companion object {
        /** Joins boxes that sit on the same line into one. */
        fun lines(boxes: List<PdfBox>): List<PdfBox> {
            val out = ArrayList<PdfBox>()
            var cur: PdfBox? = null
            for (b in boxes) {
                val c = cur
                cur = if (c != null && sameLine(c, b)) c.union(b) else { c?.let(out::add); b }
            }
            cur?.let(out::add)
            return out
        }

        private fun sameLine(a: PdfBox, b: PdfBox): Boolean {
            val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            return overlap > 0.5f * minOf(a.bottom - a.top, b.bottom - b.top)
        }
    }
}

/**
 * Text and links for the pages of one PDF, read with PDFBox on demand (a few pages are kept). Works on every Android
 * version and for any PDF with real text; a scanned page (a picture of text) simply has none.
 */
class PdfTextLayers(private val file: File) : AutoCloseable {
    private val lock = Mutex()
    private var doc: PDDocument? = null
    @Volatile private var closed = false
    private val cache = LruCache<Int, PdfPageLayer>(16)

    suspend fun get(page: Int): PdfPageLayer? = cache.get(page) ?: lock.withLock {
        cache.get(page) ?: withContext(Dispatchers.IO) {
            if (closed) null else runCatching { build(page) }.getOrNull()?.also { cache.put(page, it) }
        }
    }

    /** A page being read has to finish first: closed in the background, once it has. */
    override fun close() {
        closed = true
        Thread({
            kotlinx.coroutines.runBlocking {
                lock.withLock { runCatching { doc?.close() }; doc = null }
            }
        }, "pdf-text-close").start()
    }

    private fun build(index: Int): PdfPageLayer {
        val d = doc ?: PdfTools.load(file, null).also { doc = it }
        val page = d.getPage(index)
        val crop = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        val pw = if (rot % 180 != 0) crop.height else crop.width
        val ph = if (rot % 180 != 0) crop.width else crop.height
        val sb = StringBuilder()
        val boxes = ArrayList<PdfBox?>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                for (tp in textPositions) {
                    val h = tp.heightDir.coerceAtLeast(1f)
                    // The glyph's box, a little taller than the font's cap height so a line reads as one band.
                    val b = PdfBox(tp.xDirAdj / pw, (tp.yDirAdj - h * 1.2f) / ph, (tp.xDirAdj + tp.widthDirAdj) / pw, (tp.yDirAdj + h * 0.25f) / ph)
                    for (c in tp.unicode ?: "") { sb.append(c); boxes.add(b) }
                }
            }
            override fun writeWordSeparator() { sb.append(' '); boxes.add(null) }
            override fun writeLineSeparator() { sb.append('\n'); boxes.add(null) }
        }
        stripper.sortByPosition = true
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        runCatching { stripper.getText(d) }

        val links = ArrayList<PdfLink>()
        for (a in runCatching { page.annotations }.getOrDefault(emptyList())) {
            val link = a as? PDAnnotationLink ?: continue
            val rect = link.rectangle ?: continue
            val target = when (val act = runCatching { link.action }.getOrNull()) {
                is PDActionURI -> act.uri?.trim()?.takeIf { it.isNotEmpty() }?.let { PdfLinkTarget.Web(it) }
                is PDActionGoTo -> pageOf(d, runCatching { act.destination }.getOrNull())
                else -> null
            } ?: pageOf(d, runCatching { link.destination }.getOrNull()) ?: continue
            links += PdfLink(shown(rect, crop, rot), target)
        }
        // Web addresses written as plain text (no link in the file) are tappable too.
        val text = sb.toString()
        for (m in WEB.findAll(text)) {
            val url = m.value.trimEnd('.', ',', ';', ':', ')', ']', '}', '\'', '"', '!', '?', '>')
            val range = m.range.first until m.range.first + url.length
            val parts = PdfPageLayer.lines(range.mapNotNull { boxes.getOrNull(it) })
            if (parts.isEmpty() || parts.any { p -> links.any { it.box.contains((p.left + p.right) / 2, (p.top + p.bottom) / 2) } }) continue
            val target = PdfLinkTarget.Web(if (url.startsWith("www.", ignoreCase = true)) "https://$url" else url)
            parts.forEach { links += PdfLink(it, target) }
        }
        return PdfPageLayer(text, boxes, links)
    }

    private fun pageOf(doc: PDDocument, dest: PDDestination?): PdfLinkTarget? {
        val p = when (dest) {
            is PDPageDestination -> dest
            is PDNamedDestination -> runCatching<PDPageDestination?> { doc.documentCatalog.findNamedDestinationPage(dest) }.getOrNull()
            else -> null
        } ?: return null
        val n = runCatching { p.retrievePageNumber() }.getOrDefault(-1)
        return if (n >= 0) PdfLinkTarget.Page(n) else null
    }

    /** A rectangle in the PDF's own coordinates → fractions of the page as shown (cropped, rotated, top-left origin). */
    private fun shown(r: PDRectangle, crop: PDRectangle, rot: Int): PdfBox {
        fun map(x: Float, y: Float): Pair<Float, Float> {
            val a = (x - crop.lowerLeftX) / crop.width
            val b = 1f - (y - crop.lowerLeftY) / crop.height
            return when (rot) { 90 -> (1f - b) to a; 180 -> (1f - a) to (1f - b); 270 -> b to (1f - a); else -> a to b }
        }
        val p1 = map(r.lowerLeftX, r.lowerLeftY)
        val p2 = map(r.upperRightX, r.upperRightY)
        return PdfBox(minOf(p1.first, p2.first), minOf(p1.second, p2.second), maxOf(p1.first, p2.first), maxOf(p1.second, p2.second))
    }

    private companion object {
        val WEB = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"]+""")
    }
}
