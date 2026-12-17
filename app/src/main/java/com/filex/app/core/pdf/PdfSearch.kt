package com.filex.app.core.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File

/** One match: page index and its boxes as fractions (0..1) of the page width/height, top-left origin. */
data class PdfHit(val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Text search inside a PDF (pdfbox), with the position of every match for highlighting. */
object PdfSearch {
    fun search(file: File, query: String, onPage: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): List<PdfHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<PdfHit>()
        PDDocument.load(file).use { doc ->
            val n = doc.numberOfPages
            for (p in 0 until n) {
                if (cancelled()) break
                onPage(p, n)
                val page = doc.getPage(p)
                val box = page.cropBox
                val rot = page.rotation % 180 != 0
                val pw = if (rot) box.height else box.width
                val ph = if (rot) box.width else box.height
                val chars = ArrayList<TextPosition?>()
                val stripper = object : PDFTextStripper() {
                    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                        chars.addAll(textPositions); chars.add(null) // null = a space between runs
                    }
                }
                stripper.sortByPosition = true
                stripper.startPage = p + 1
                stripper.endPage = p + 1
                runCatching { stripper.getText(doc) }
                // Build the page text with a map from each character back to its position.
                val sb = StringBuilder()
                val owner = ArrayList<TextPosition?>()
                for (tp in chars) {
                    val u = tp?.unicode ?: " "
                    for (c in u) { sb.append(c.lowercaseChar()); owner.add(tp) }
                }
                val text = sb.toString()
                var from = 0
                while (true) {
                    val i = text.indexOf(q, from)
                    if (i < 0) break
                    val ps = owner.subList(i, i + q.length).filterNotNull()
                    if (ps.isNotEmpty()) {
                        val l = ps.minOf { it.xDirAdj }; val r = ps.maxOf { it.xDirAdj + it.widthDirAdj }
                        val t = ps.minOf { it.yDirAdj - it.heightDir }; val b = ps.maxOf { it.yDirAdj }
                        hits += PdfHit(p, l / pw, (t - 1f) / ph, r / pw, (b + 2f) / ph)
                    }
                    from = i + q.length
                }
            }
        }
        return hits
    }
}
