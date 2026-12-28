package com.filex.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.OpenPdf
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfOpen
import com.filex.app.core.pdf.PdfShow
import com.filex.app.core.pdf.PdfTools
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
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

    /**
     * Android 8 never forgets the first PDF it couldn't open: every PDF after it fails, and the ones that are open too.
     * filex looks at a file first, so it doesn't come to that.
     */
    @Test fun aPdfThatCantBeOpenedLeavesTheOthersAlone() {
        val good = Samples.report(File(dir, "good.pdf"))
        val whole = good.readBytes()
        val locked = File(dir, "locked.pdf")
        PDDocument.load(good).use { d -> PdfTools.lock(d, LiveLock("open sesame")); d.save(locked) }
        // Protected without a password to open it, only against printing: that can be shown.
        val quiet = File(dir, "quiet.pdf")
        PDDocument.load(good).use { d ->
            d.protect(StandardProtectionPolicy("owner", "", AccessPermission().apply { setCanPrint(false) }).apply { encryptionKeyLength = 128 })
            d.save(quiet)
        }
        val bad = listOf(
            locked,
            File(dir, "empty.pdf").apply { writeBytes(ByteArray(0)) },
            File(dir, "web.pdf").apply { writeText("<html><body>Not found</body></html>") },
            File(dir, "half.pdf").apply { writeBytes(whole.copyOf(whole.size / 2)) },
            File(dir, "start.pdf").apply { writeBytes(whole.copyOf(300)) },
            File(dir, "noise.pdf").apply { writeBytes("%PDF-1.7\n".toByteArray() + ByteArray(40_000) { (it * 31 % 251).toByte() } + "\nstartxref\n12\n%%EOF".toByteArray()) },
        )
        PdfOpen.open(good).use { before ->
            for (f in bad) {
                val said = runCatching { PdfOpen.open(f).use { it.pdf.pageCount } }
                if (f == locked) assertTrue("a password is asked for: $said", said.exceptionOrNull() is SecurityException)
                // The one that's open is still drawn, and the next one opens.
                assertTrue("after ${f.name}, the open one", drawn(before))
                PdfOpen.open(good).use { assertEquals("after ${f.name}", 4, it.pdf.pageCount); assertTrue("after ${f.name}, another one", drawn(it)) }
            }
            PdfOpen.open(quiet).use { assertEquals("only against printing", 4, it.pdf.pageCount); assertTrue(drawn(it)) }
        }
        assertTrue("whole", PdfOpen.isWhole(good)); assertFalse("protected", PdfOpen.isWhole(locked)); assertFalse("half", PdfOpen.isWhole(File(dir, "half.pdf")))
    }

    private fun drawn(o: OpenPdf) = o.pdf.openPage(0).use { p ->
        val b = Bitmap.createBitmap(300, 424, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        Samples.dark(b, 0f, 0f, 1f, 0.4f) > 20
    }

    /** How Android draws small letters, by itself and made smaller from twice the size: for looking at, on every version. */
    @Test fun smallLetters() {
        val f = Samples.report(File(dir, "letters.pdf"))
        fun ink(b: Bitmap): Double { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return px.sumOf { 255.0 - Color.green(it) } / px.size }
        PdfOpen.open(f).use { o -> o.pdf.openPage(0).use { p ->
            fun at(w: Int, mode: Int) = Bitmap.createBitmap(w, w * p.height / p.width, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, mode) }
            val plain = at(720, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val big = at(1440, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY).let { Bitmap.createScaledBitmap(it, 720, plain.height, true) }
            val print = at(720, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            for ((b, n) in listOf(plain to "a-plain", big to "b-from-twice", print to "c-print")) Samples.keep(Bitmap.createBitmap(b, 80, 80, 560, 300), "letters-$n")
            File(Samples.shots, "letters.txt").writeText("Android ${android.os.Build.VERSION.RELEASE}: ink ${"%.3f".format(ink(plain))} by itself, ${"%.3f".format(ink(big))} from twice the size, ${"%.3f".format(ink(print))} for print\n")
        } }
    }

    /** Android draws the answers in a form only since version 15 or so. filex puts them on the page itself: once, on every version. */
    @Test fun formAnswersAreOnThePageOnce() {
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
        fun dark(x: File) = Samples.dark(Samples.render(x, 0, 595), 0.07f, 0.18f, 0.77f, 0.31f)
        if (android.os.Build.VERSION.SDK_INT <= 34) assertEquals("dark dots where the answer is, by itself", 0, dark(f))
        val copy = PdfShow.copy(f)!!
        assertTrue("dark dots where the answer is: ${dark(copy)}", dark(copy) > 1500)
        // Nothing left that a newer Android would draw a second time.
        PDDocument.load(copy).use { d -> assertEquals(0, d.getPage(0).annotations.size); assertTrue(d.documentCatalog.acroForm == null) }
        copy.delete()
    }

    /** See-through ink laid down twice would be darker. */
    @Test fun aHighlightIsLaidDownOnce() {
        val f = Samples.report(File(dir, "marked.pdf"), form = false)
        Samples.addHighlight(f)
        val copy = PdfShow.copy(f)!!
        val b = Samples.render(copy, 0, 1190)
        // Within the band, right above the letters.
        val c = b.getPixel((360f / 595 * b.width).toInt(), (138f / 842 * b.height).toInt())
        assertTrue("the band is yellow: ${Integer.toHexString(c)}", Color.red(c) > 240 && Color.green(c) in 215..245 && Color.blue(c) < 40)
        PDDocument.load(copy).use { d -> assertTrue("still a comment", d.getPage(0).annotations.none { it.subtype == "Highlight" }) }
        copy.delete()
    }

    /** "44endobj", without a space: some programs write their numbers like that. Such a PDF opened, and then couldn't be saved. */
    @Test fun numbersThatRunIntoTheNextWord() {
        val text = "BT /F1 24 Tf 72 700 Td (GLUED TOGETHER) Tj ET"
        val out = StringBuilder("%PDF-1.4\n")
        val at = ArrayList<Int>()
        fun obj(body: String) { at += out.length; out.append("${at.size} 0 obj\n$body") }
        obj("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        obj("<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
        obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Rotate 7 0 R /Contents 4 0 R /Resources << /Font << /F1 6 0 R >> >> >>\nendobj\n")
        obj("<< /Length 5 0 R >>\nstream\n$text\nendstream\nendobj\n")
        obj("${text.length}endobj\n")
        obj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n")
        obj("0endobj\n")
        val table = out.length
        out.append("xref\n0 ${at.size + 1}\n0000000000 65535 f \n")
        at.forEach { out.append("%010d 00000 n \n".format(it)) }
        out.append("trailer\n<< /Size ${at.size + 1} /Root 1 0 R >>\nstartxref\n$table\n%%EOF\n")
        val f = File(dir, "glued.pdf").apply { writeBytes(out.toString().toByteArray(Charsets.ISO_8859_1)) }
        val done = File(dir, "glued-out.pdf")
        PdfTools.run(PdfJob.Organize(f, listOf(0), emptyMap(), done, null), Quiet)
        assertEquals("GLUED TOGETHER", PDDocument.load(done).use { PDFTextStripper().getText(it).trim() })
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
