package com.filex.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfTools
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What Android's renderer and the PDF library really do, where filex depends on it. */
@RunWith(AndroidJUnit4::class)
class PdfFactsTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, "facts").apply { deleteRecursively(); mkdirs() }

    private object Quiet : TaskContext {
        override fun setTotals(items: Int, bytes: Long) {}
        override fun progressBytes(n: Long) {}
        override fun step(name: String) {}
        override fun status(text: String) {}
        override fun warn(message: String) {}
        override fun touched(dir: String) {}
    }

    private fun write(doc: PDDocument, page: PDPage, text: String, y: Float = 700f) {
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true).use {
            it.beginText(); it.setFont(PDType1Font.HELVETICA, 24f); it.newLineAtOffset(72f, y); it.showText(text); it.endText()
        }
    }

    /** Everything readable in the file, in any object, reachable from a page or not. */
    private fun everything(f: File): String = PDDocument.load(f).use { d ->
        d.document.objects.mapNotNull { o -> (o.`object` as? COSStream)?.let { s -> runCatching { s.createInputStream().use { String(it.readBytes(), Charsets.ISO_8859_1) } }.getOrNull() } }.joinToString("\n")
    }

    @Test fun androidDoesNotDrawFormAnswers() {
        val f = File(dir, "form.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.A4); d.addPage(p)
            val form = PDAcroForm(d); d.documentCatalog.acroForm = form
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            val field = PDTextField(form).apply { partialName = "a"; defaultAppearance = "/Helv 40 Tf 0 g" }
            form.fields.add(field)
            val w = field.widgets[0]
            w.rectangle = PDRectangle(50f, 600f, 400f, 80f); w.page = p
            p.annotations.add(w)
            field.value = "MMMMMMMM"
            d.save(f)
        }
        val dark = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r -> r.openPage(0).use { p ->
                val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                var n = 0
                for (y in 150 until 260) for (x in 40 until 460) if (Color.red(b.getPixel(x, y)) < 128) n++
                n
            } }
        }
        assertEquals("dark dots where the answer is", 0, dark)
    }

    @Test fun deletedPagesAreReallyGone() {
        val f = File(dir, "three.pdf")
        PDDocument().use { d ->
            val pages = List(3) { PDPage(PDRectangle.A4).also(d::addPage) }
            write(d, pages[0], "FIRSTPAGE"); write(d, pages[1], "SECRETPAGE"); write(d, pages[2], "THIRDPAGE")
            // An ordinary link, as Word and most other programs write them: it says which page it's on.
            pages[0].annotations.add(PDAnnotationLink().apply {
                rectangle = PDRectangle(72f, 700f, 200f, 30f); page = pages[0]
                destination = PDPageFitDestination().apply { page = pages[2] }
            })
            d.save(f)
        }
        val out = File(dir, "one.pdf")
        PdfTools.run(PdfJob.Organize(f, listOf(0), emptyMap(), out, null), Quiet)
        val all = everything(out)
        assertTrue(all.contains("FIRSTPAGE"))
        assertFalse("a deleted page is still in the file", all.contains("SECRETPAGE"))
    }

    @Test fun pagesKeepTheFontsTheyInherit() {
        val f = File(dir, "inherit.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.A4); d.addPage(p)
            write(d, p, "INHERITED")
            // Fonts listed once for all pages, in the tree above them: allowed, and common in older files.
            val root = d.documentCatalog.pages.cosObject
            root.setItem(COSName.RESOURCES, p.cosObject.getDictionaryObject(COSName.RESOURCES))
            p.cosObject.removeItem(COSName.RESOURCES)
            d.save(f)
        }
        val out = File(dir, "inherit-out.pdf")
        PdfTools.run(PdfJob.Organize(f, listOf(0), emptyMap(), out, null), Quiet)
        assertEquals("INHERITED", PDDocument.load(out).use { PDFTextStripper().getText(it).trim() })
        assertTrue(PDDocument.load(out).use { d -> d.getPage(0).resources.fontNames.any() })
    }
}
