package com.filex.app.core.pdf

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.text.TextPositionComparator
import com.tom_roush.pdfbox.util.IterativeMergeSort
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.StringWriter
import java.util.TreeMap
import kotlin.math.abs

/** Letters drawn twice in one spot: how some PDFs fake bold. */
private class Doubles {
    private val at = HashMap<String, TreeMap<Float, ArrayList<TextPosition>>>()

    fun clear() = at.clear()

    /** [t] is there already: the same letter, as big, in the same place. */
    fun has(t: TextPosition): Boolean {
        val letter = t.unicode ?: return false
        val near = abs(t.width) / letter.length.coerceAtLeast(1) / 3f
        val size = t.textMatrix.scalingFactorY
        val same = at.getOrPut(letter) { TreeMap() }
        if (near > 0f && near < 1e6f && same.subMap(t.x - near, t.x + near).values.any { l ->
                l.any { abs(it.y - t.y) < near && abs(it.textMatrix.scalingFactorY - size) <= 0.1f * size }
            }) return true
        same.getOrPut(t.x) { ArrayList(1) } += t
        return false
    }
}

/**
 * PDFBox's text reader, made to lose no letters. To cope with fake bold it drops a letter when the same one is already
 * near, which also takes letters out of a big word written over small print. Here only the same letter, as big and in
 * the same place, counts as drawn twice.
 */
internal open class PdfPageReader : PDFTextStripper() {
    private val doubles = Doubles()

    init { setSuppressDuplicateOverlappingText(false) }

    override fun startPage(page: PDPage) = doubles.clear()
    override fun processTextPosition(text: TextPosition) { if (!doubles.has(text)) super.processTextPosition(text) }

    /** What [page] says. Only this page is looked at; the library's own way goes through all the others each time. */
    fun read(page: PDPage): String {
        val out = StringWriter()
        output = out
        startPage = 0
        endPage = 0
        processPage(page)
        return out.toString()
    }
}

/**
 * Every letter on a page, for finding words that have to be blacked out. A word can be whole in one order and torn in
 * another, so [orders] has them all: as the file stores them and line by line as seen, each with and without the
 * letters that are drawn twice.
 */
internal class PdfPageLetters(page: PDPage) {
    private class Reader : PDFTextStripper() {
        val all = ArrayList<TextPosition>()
        var unknown = 0

        init {
            setSuppressDuplicateOverlappingText(false)
            setShouldSeparateByBeads(false)
            startPage = 0
            endPage = 0
        }

        override fun showGlyph(textRenderingMatrix: Matrix, font: PDFont, code: Int, unicode: String?, displacement: Vector) {
            // The library leaves these out without a word.
            if (unicode == null && (font !is PDSimpleFont || code != 32)) unknown++
            super.showGlyph(textRenderingMatrix, font, code, unicode, displacement)
        }

        override fun writePage() { charactersByArticle.forEach { all += it } }
    }

    val orders: List<List<TextPosition>>
    /** Letters that can be seen, but the file doesn't say which ones they are. */
    val unknown: Int

    init {
        val r = Reader()
        r.processPage(page)
        unknown = r.unknown
        val doubles = Doubles()
        val once = r.all.filter { !doubles.has(it) }
        orders = (if (once.size == r.all.size) listOf(once) else listOf(once, r.all)).flatMap { listOf(it, asSeen(it)) }
    }

    private fun asSeen(letters: List<TextPosition>): List<TextPosition> {
        val order = TextPositionComparator()
        // Its order isn't always consistent. Java's sorting gives up on that and can leave a list with letters missing.
        return try { letters.sortedWith(order) } catch (_: IllegalArgumentException) { ArrayList(letters).also { IterativeMergeSort.sort(it, order) } }
    }
}
