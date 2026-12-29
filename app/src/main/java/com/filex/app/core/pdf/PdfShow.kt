package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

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
     * [near]: where [file] really is, if it's read through something else.
     */
    fun copy(file: File, password: String? = null, answers: Map<String, String> = emptyMap(), near: File = file): File? {
        if (file.length() > MAX) return null
        return runCatching { PdfTools.load(file, password).use { doc -> if (answers.isEmpty() && !needed(doc)) null else write(doc, answers, near) } }.getOrNull()
    }

    /** The same from a [doc] that's open already; after this it's what the copy is. [drawn] gets everything that was drawn into its pages. */
    fun copy(doc: PDDocument, answers: Map<String, String>, near: File, drawn: MutableSet<COSBase>): File? =
        if (near.length() > MAX) null else runCatching { write(doc, answers, near, drawn) }.getOrNull()

    private fun write(doc: PDDocument, answers: Map<String, String>, near: File, drawn: MutableSet<COSBase>? = null): File {
        doc.isAllSecurityToBeRemoved = true
        if (answers.isNotEmpty()) PdfEdits.fill(doc, answers) { _, _ -> }
        bake(doc, drawn = drawn)
        val out = File(PdfTools.placeFor(near), "filex_view_${System.nanoTime()}.pdf")
        try { doc.save(out); return out } catch (e: Throwable) { out.delete(); throw e }
    }

    /**
     * Draws the comments and form answers of [doc] into its pages and takes them off as comments. Links stay.
     * [answersOnly]: comments stay comments; for pages that leave their form behind. [remarks]: what comments say can still
     * be read, for a PDF that's kept.
     */
    fun bake(doc: PDDocument, answersOnly: Boolean = false, remarks: Boolean = false, drawn: MutableSet<COSBase>? = null) {
        drawAnswers(doc)
        for (p in doc.pages) if (notes(p).any(::shows)) runCatching { bake(doc, p, remarks, drawn) { shows(it.cosObject) && (!answersOnly || it is PDAnnotationWidget) } }
        // The answers are on the pages now: left as fields too, they'd be drawn twice by other readers.
        runCatching {
            val left = doc.pages.any { p -> notes(p).any { it.getNameAsString(COSName.SUBTYPE) == "Widget" } }
            if (!left) doc.documentCatalog.cosObject.removeItem(COSName.ACRO_FORM)
        }
    }

    /** Some programs leave drawing the answers to whoever opens the form. [only]: just for these boxes of it. */
    private fun drawAnswers(doc: PDDocument, only: Set<COSDictionary>? = null) {
        val form = runCatching { doc.documentCatalog.acroForm }.getOrNull() ?: return
        val all = form.needAppearances
        for (f in form.fieldTree) {
            if (f !is PDTerminalField) continue
            val boxes = f.widgets
            if (only != null && boxes.none { it.cosObject in only }) continue
            if (all || boxes.any { it.normalAppearanceStream == null && !it.isHidden }) runCatching { form.refreshAppearances(listOf(f)) }
        }
    }

    /**
     * The comments on [page] are drawn into it, so what's done to the page is done to them too. What they say can still be
     * read, and fields stay fields.
     */
    fun bakeComments(doc: PDDocument, page: PDPage) {
        if (notes(page).any(::shows)) runCatching { bake(doc, page, remarks = true) { shows(it.cosObject) && it !is PDAnnotationWidget } }
    }

    private fun boxes(l: List<PDAnnotation>): Set<COSDictionary> = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>()).apply { l.forEach { if (it is PDAnnotationWidget) add(it.cosObject) } }

    /**
     * [make] gives a second copy of [page]. A form has each of its fields once, so on the copy the answers become part of
     * the page: left as they are, fields without a look of their own would come out empty there.
     */
    fun twin(doc: PDDocument, page: PDPage, make: () -> PDPage): PDPage {
        val fields = boxes(runCatching { page.annotations }.getOrDefault(emptyList()))
        if (fields.isEmpty()) return make()
        drawAnswers(doc, fields)
        return make().also { runCatching { bake(doc, it) { a -> a is PDAnnotationWidget } } }
    }

    /** Can hide what's under it. Lines, marked text and notes hardly do, and a box that came with a remark keeps it. */
    private fun solid(a: PDAnnotation) = when (a.subtype) {
        "Widget", "FreeText", "Stamp" -> true
        "Square", "Circle", "Polygon" -> a.contents.isNullOrBlank()
        else -> false
    }

    /**
     * Fields, and boxes made in other apps, always lie on top of what's printed on their page: they'd hide a signature that's
     * put there now. Those that are [under] something new (asked with their place, in fractions of [page] as it's shown) become part of
     * the page first. An empty field one can see through stays a field.
     */
    fun bakeUnder(doc: PDDocument, page: PDPage, under: (PdfBox) -> Boolean) {
        runCatching {
            val c = page.seen
            val there = page.annotations.filter { a ->
                val r = a.rectangle
                r != null && solid(a) && !a.isInvisible && !a.isHidden && !a.isNoView && under(
                    PdfSearch.shown(page, (r.lowerLeftX - c.lowerLeftX) / c.width, (r.lowerLeftY - c.lowerLeftY) / c.height, (r.upperRightX - c.lowerLeftX) / c.width, (r.upperRightY - c.lowerLeftY) / c.height),
                )
            }
            if (there.isEmpty()) return
            boxes(there).let { if (it.isNotEmpty()) drawAnswers(doc, it) }
            val go = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
            there.forEach { if (it !is PDAnnotationWidget || paints(it.normalAppearanceStream)) go.add(it.cosObject) }
            if (go.isEmpty()) return
            PdfPages.own(page)
            val gone = bake(doc, page) { it.cosObject in go }
            PdfPages.dropFields(doc, boxes(gone))
        }
    }

    /** There's something to see in [look]: letters, a picture, or an area that's filled. */
    private fun paints(look: PDAppearanceStream?): Boolean {
        if (look == null) return false
        fun says(b: Any?): Boolean = when (b) {
            is COSString -> b.bytes.any { it.toInt() != 0 && it.toInt() != 32 }
            is COSArray -> (0 until b.size()).any { says(b.getObject(it)) }
            else -> false
        }
        return runCatching {
            val p = PDFStreamParser(look.cosObject.createInputStream().use { it.readBytes() })
            var text = false
            while (true) {
                val t = p.parseNextToken() ?: break
                if (t !is Operator) { if (says(t)) text = true; continue }
                if (t.name in fills || text && t.name in letters) return true
                text = false
            }
            false
        }.getOrDefault(true)
    }

    private val fills = setOf("f", "F", "f*", "B", "B*", "b", "b*", "sh", "Do", "BI")
    private val letters = setOf("Tj", "TJ", "'", "\"")

    /**
     * Draws what [which] picks of the comments and fields on [page] into it. Returns those that are gone as such. With
     * [remarks] nothing that was written into them gets lost: a note stays, and so does a mark that came with words, which
     * is only drawn by the page from then on.
     */
    private fun bake(doc: PDDocument, page: PDPage, remarks: Boolean = false, drawn: MutableSet<COSBase>? = null, which: (PDAnnotation) -> Boolean): List<PDAnnotation> {
        val stay = ArrayList<PDAnnotation>()
        val gone = ArrayList<PDAnnotation>()
        val draw = ArrayList<Pair<PDAnnotation, PDAppearanceStream>>()
        for (a in page.annotations) {
            if (!which(a)) { stay += a; continue }
            if (a.isInvisible || a.isHidden || a.isNoView) { if (remarks) stay += a else gone += a; continue }
            if (remarks && a.subtype == "Text") { stay += a; continue }
            var look = a.normalAppearanceStream
            if (look == null && a !is PDAnnotationWidget) { runCatching { a.constructAppearances(doc) }; look = a.normalAppearanceStream }
            val box = look?.bBox
            if (look == null || box == null || box.width <= 0f || box.height <= 0f || a.rectangle == null) { if (a is PDAnnotationWidget) gone += a else stay += a; continue }
            draw += a to look
            drawn?.add(look.cosObject)
            if (remarks && a !is PDAnnotationWidget && !a.contents.isNullOrBlank()) stay += a else gone += a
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
        for ((a, _) in draw) if (a in stay) a.appearance = PDAppearanceDictionary().apply { setNormalAppearance(nothing(doc, a.rectangle)) }
        page.annotations = stay
        return gone
    }

    /** The look of something that isn't seen. */
    private fun nothing(doc: PDDocument, at: PDRectangle) = PDAppearanceStream(doc).apply {
        bBox = PDRectangle(at.width, at.height)
        resources = PDResources()
        cosObject.createOutputStream().use { it.write('\n'.code) }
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
