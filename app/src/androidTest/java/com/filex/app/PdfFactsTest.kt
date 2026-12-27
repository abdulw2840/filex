package com.filex.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.OpenPdf
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfOpen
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
