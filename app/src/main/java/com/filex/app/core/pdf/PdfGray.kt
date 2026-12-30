package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState

/**
 * Takes the colours out of whole pages, whatever is on them: text, drawings, pictures of any kind. Nothing on the page is
 * touched. A sheet is laid over it that only lets the brightness through, so text stays text and the file stays as small
 * as it was. [Ink] says the same for what's shown on the screen.
 */
internal class PdfGray(private val doc: PDDocument) {
    private val states = HashMap<Float, PDExtendedGraphicsState>()

    /** White has no colour: what's under it takes that over, and keeps its brightness. */
    private fun sheet(strength: Float) = states.getOrPut(strength) {
        PDExtendedGraphicsState().apply {
            nonStrokingAlphaConstant = strength
            // Whoever doesn't know the first one takes the next: a white sheet that changes nothing, instead of one that hides the page.
            cosObject.setItem(COSName.BM, COSArray().apply { add(COSName.getPDFName("Saturation")); add(COSName.getPDFName("Multiply")) })
        }
    }

    /** [strength]: 1 leaves no colour at all. */
    fun cover(page: PDPage, strength: Float = 1f) {
        if (strength <= 0f) return
        PdfPages.own(page)
        val s = page.sheet
        fun white(cs: PDPageContentStream) { cs.setNonStrokingColor(1f, 1f, 1f); cs.addRect(s.lowerLeftX, s.lowerLeftY, s.width, s.height); cs.fill() }
        // Paper is white, also for viewers that see nothing where nothing was drawn.
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.PREPEND, true, false).use { it.saveGraphicsState(); white(it); it.restoreGraphicsState() }
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.saveGraphicsState()
            it.setGraphicsStateParameters(sheet(strength.coerceAtMost(1f)))
            white(it)
            it.restoreGraphicsState()
        }
        // Mixed as light, not as printing ink.
        val d = page.cosObject
        val had = d.getDictionaryObject(COSName.GROUP) as? COSDictionary
        d.setItem(COSName.GROUP, (if (had == null) COSDictionary() else COSDictionary(had)).apply {
            setItem(COSName.TYPE, COSName.GROUP); setItem(COSName.S, COSName.TRANSPARENCY); setItem(COSName.CS, COSName.DEVICERGB)
        })
        if (doc.version < 1.4f) doc.version = 1.4f
    }
}

/** Colours without colour: the same sums [PdfGray] leaves to whoever shows the PDF. */
object Ink {
    /** Dots [from] until [to] of [px], [strength] of the way to grey. */
    fun row(px: IntArray, from: Int, to: Int, strength: Float) {
        val s = (strength.coerceIn(0f, 1f) * 256f + 0.5f).toInt()
        for (i in from until to) {
            val c = px[i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val l = (r * 30 + g * 59 + b * 11) / 100
            px[i] = (c and 0xFF000000.toInt()) or ((r + (((l - r) * s) shr 8)) shl 16) or ((g + (((l - g) * s) shr 8)) shl 8) or (b + (((l - b) * s) shr 8))
        }
    }
}
