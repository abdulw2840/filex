package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File

/**
 * Android's PDF renderer only draws what's printed on the pages themselves. Highlights, stamps and comments made in
 * other apps, and the answers in a form, stay invisible. Here they're made part of the pages, in a copy that's only for
 * showing the PDF and for turning its pages into pictures; the PDF itself isn't changed.
 */
internal object PdfShow {
    /** A copy means writing the whole file again: not for huge ones. */
    private const val MAX = 200L shl 20

    private val quiet = setOf("Link", "Popup", "FileAttachment", "Sound", "Movie", "Screen", "RichMedia", "3D", "PrinterMark", "TrapNet")

    private fun notes(p: PDPage): List<COSDictionary> {
        val l = p.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return emptyList()
        return (0 until l.size()).mapNotNull { l.getObject(it) as? COSDictionary }
    }

    private fun shows(a: COSDictionary) = (a.getNameAsString(COSName.SUBTYPE) ?: "") !in quiet

    /** There's something on the pages that Android wouldn't draw. */
    fun needed(doc: PDDocument): Boolean = doc.pages.any { p -> notes(p).any(::shows) }

    /**
     * [file] the way it should look, with [answers] filled into its form: a copy in the cache that's the caller's to
     * delete, or null when the file is fine as it is (or can't be read that way: it's then shown without them).
     */
    fun copy(file: File, password: String? = null, answers: Map<String, String> = emptyMap()): File? {
        if (file.length() > MAX) return null
        return runCatching {
            PdfTools.load(file, password).use { doc ->
                if (answers.isEmpty() && !needed(doc)) return@use null
                doc.isAllSecurityToBeRemoved = true
                if (answers.isNotEmpty()) PdfEdits.fill(doc, answers) { _, _ -> }
                bake(doc)
                val out = File(System.getProperty("java.io.tmpdir") ?: return@use null, "filex_view_${System.nanoTime()}.pdf")
                try { doc.save(out); out } catch (e: Throwable) { out.delete(); throw e }
            }
        }.getOrNull()
    }

    /**
     * Draws the comments and form answers of [doc] into its pages and takes them off as comments. Links stay.
     * [answersOnly]: comments stay comments; for pages that leave their form behind.
     */
    fun bake(doc: PDDocument, answersOnly: Boolean = false) {
        drawAnswers(doc)
        for (p in doc.pages) if (notes(p).any(::shows)) runCatching { bake(doc, p, answersOnly) }
        // The answers are on the pages now: left as fields too, they'd be drawn twice by other readers.
        runCatching {
            val left = doc.pages.any { p -> notes(p).any { it.getNameAsString(COSName.SUBTYPE) == "Widget" } }
            if (!left) doc.documentCatalog.cosObject.removeItem(COSName.ACRO_FORM)
        }
    }

    /** Some programs leave drawing the answers to whoever opens the form. */
    private fun drawAnswers(doc: PDDocument) {
        val form = runCatching { doc.documentCatalog.acroForm }.getOrNull() ?: return
        val all = form.needAppearances
        for (f in form.fieldTree) {
            if (f !is PDTerminalField) continue
            if (all || f.widgets.any { it.normalAppearanceStream == null && !it.isHidden }) runCatching { form.refreshAppearances(listOf(f)) }
        }
    }

    private fun bake(doc: PDDocument, page: PDPage, answersOnly: Boolean) {
        val stay = ArrayList<PDAnnotation>()
        val draw = ArrayList<Pair<PDAnnotation, PDAppearanceStream>>()
        for (a in page.annotations) {
            if (!shows(a.cosObject) || (answersOnly && a !is PDAnnotationWidget)) { stay += a; continue }
            if (a.isInvisible || a.isHidden || a.isNoView) continue
            var look = a.normalAppearanceStream
            if (look == null && a !is PDAnnotationWidget) { runCatching { a.constructAppearances(doc) }; look = a.normalAppearanceStream }
            val box = look?.bBox
            if (look == null || box == null || box.width <= 0f || box.height <= 0f || a.rectangle == null) { if (a !is PDAnnotationWidget) stay += a; continue }
            draw += a to look
        }
        if (draw.isNotEmpty()) PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for ((a, look) in draw) {
                cs.saveGraphicsState()
                // Laid over text without this, a highlight from some programs would hide what it marks.
                if (a.subtype == "Highlight") cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { blendMode = BlendMode.MULTIPLY })
                cs.transform(fit(a, look))
                cs.drawForm(PDFormXObject(look.cosObject))
                cs.restoreGraphicsState()
            }
        }
        page.annotations = stay
    }

    /** The look's own box, once its own matrix is applied, stretched onto the comment's place (PDF 32000, 12.5.5). */
    private fun fit(a: PDAnnotation, look: PDAppearanceStream): Matrix {
        val m = look.matrix
        val b = look.bBox
        val xs = FloatArray(4); val ys = FloatArray(4)
        listOf(b.lowerLeftX to b.lowerLeftY, b.upperRightX to b.lowerLeftY, b.lowerLeftX to b.upperRightY, b.upperRightX to b.upperRightY).forEachIndexed { k, (x, y) ->
            xs[k] = m.scaleX * x + m.shearX * y + m.translateX
            ys[k] = m.shearY * x + m.scaleY * y + m.translateY
        }
        val r = a.rectangle
        val w = (xs.max() - xs.min()).takeIf { it > 0f } ?: 1f
        val h = (ys.max() - ys.min()).takeIf { it > 0f } ?: 1f
        val sx = r.width / w; val sy = r.height / h
        return Matrix(sx, 0f, 0f, sy, r.lowerLeftX - xs.min() * sx, r.lowerLeftY - ys.min() * sy)
    }
}
