package com.filex.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfSearch
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.RedactJob
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Finding the words that have to be blacked out: none may be missed, however a PDF draws its letters. */
@RunWith(AndroidJUnit4::class)
class PdfWordsTest {
    private val dir = Samples.dir("words")
    private val helvetica = PDType1Font.HELVETICA

    private fun page(name: String, draw: PDPageContentStream.(PDDocument) -> Unit): File = File(dir, "$name.pdf").also { f ->
        PDDocument().use { d -> val p = PDPage(PDRectangle.A4); d.addPage(p); PDPageContentStream(d, p).use { it.draw(d) }; d.save(f) }
    }

    private fun PDPageContentStream.words(text: String, x: Float, y: Float, size: Float, font: PDFont = helvetica) {
        beginText(); setFont(font, size); newLineAtOffset(x, y); showText(text); endText()
    }

    private fun PDPageContentStream.smallPrint() = repeat(95) { i -> words("the quick brown fox jumps over the lazy dog, all of it in small print, so every letter is near somewhere, and once more", 40f, 810f - i * 8, 7.5f) }

    private fun wide(text: String, size: Float) = helvetica.getStringWidth(text) / 1000 * size

    /** Blacks [word] out and returns how much of its place is black, and what was said about it. */
    private fun blackOut(f: File, word: String, mustFind: Boolean = true): Pair<File, List<String>> {
        val out = File(dir, f.nameWithoutExtension + "-out.pdf"); val log = Samples.Log()
        PdfTools.run(RedactJob(f, listOf(word), emptyMap(), out, null, mustFind = mustFind), log)
        return out to log.warnings
    }

    /** How much of the place of [text] is black in [f]. */
    private fun black(f: File, text: String, x: Float, y: Float, size: Float): Float {
        val b = Samples.render(f, 0, 1190)
        val l = x / 595; val r = (x + wide(text, size)) / 595; val t = (842 - y - size * 0.7f) / 842; val m = (842 - y) / 842
        return Samples.dark(b, l, t, r, m).toFloat() / (((r - l) * b.width).toInt() * ((m - t) * b.height).toInt())
    }

    @Test fun aBigWordOverSmallPrint() {
        val f = page("stamp") { smallPrint(); words("Rosebud", 120f, 400f, 60f) }
        val found = PdfSearch.findWords(f, listOf("rosebud")).getValue("rosebud")
        assertEquals("found on the screen: $found", 1, found[0]?.size)
        val (out, _) = blackOut(f, "Rosebud")
        val covered = black(out, "Rosebud", 120f, 400f, 60f)
        assertTrue("only $covered of it is covered", covered > 0.97f)
        assertFalse("still in the file", "Rosebud" in Samples.everything(out))
        // The small print goes in the other direction just as well.
        val under = page("under") { words("REMARKABLE", 60f, 400f, 80f); smallPrint(); words("tiny secret", 200f, 420f, 7.5f) }
        assertEquals(1, PdfSearch.findWords(under, listOf("tiny secret")).getValue("tiny secret")[0]?.size)
        assertTrue(black(blackOut(under, "tiny secret").first, "tiny secret", 200f, 420f, 7.5f) > 0.97f)
    }

    /** Bold made by drawing twice, letter by letter or word by word: one place each, and all of it goes. */
    @Test fun lettersThatAreDrawnTwice() {
        val f = page("bold") {
            var x = 100f
            for (c in "Password") { repeat(2) { words("$c", x + it * 0.4f, 600f, 20f) }; x += wide("$c", 20f) }
            repeat(2) { words("Password", 100f + it * 0.4f, 500f, 20f) }
        }
        val found = PdfSearch.findWords(f, listOf("password")).getValue("password")[0].orEmpty()
        assertEquals("$found", 2, found.size)
        val (out, _) = blackOut(f, "password")
        for (y in listOf(600f, 500f)) assertTrue(black(out, "Password", 100f, y, 20f) > 0.97f)
    }

    /** What can't be read is said, or somebody would believe the word isn't there. */
    @Test fun whatCantBeReadIsSaid() {
        fun told(f: File) = blackOut(f, "secret", mustFind = false).second.filter { "can't be looked for" in it }
        val roboto = File("/system/fonts/Roboto-Regular.ttf")
        val mute = page("mute") { d -> words("The secret is out", 100f, 600f, 30f, PDType0Font.load(d, roboto)) }
        PDDocument.load(mute).use { d ->
            val fonts = d.getPage(0).resources.cosObject.getDictionaryObject(COSName.FONT) as COSDictionary
            fonts.keySet().forEach { (fonts.getDictionaryObject(it) as COSDictionary).removeItem(COSName.TO_UNICODE) }
            d.save(mute)
        }
        assertEquals("letters without a meaning", 1, told(mute).size)
        val shapes = page("shapes") { repeat(60) { i -> moveTo(100f + i, 600f); curveTo(120f + i, 640f, 140f + i, 560f, 160f + i, 600f) }; stroke() }
        assertEquals("letters that may be drawn as shapes", 1, told(shapes).size)
        assertEquals("an empty page", 0, told(page("empty") { }).size)
        assertEquals("a frame", 0, told(page("frame") { addRect(40f, 40f, 500f, 700f); stroke() }).size)
        assertEquals("only spaces", 0, told(page("spaces") { words("   ", 100f, 600f, 12f) }).size)
        assertEquals("ordinary text without the word", 0, told(page("plain") { smallPrint() }).size)
    }

    /** A page the size of a stamp: its size stays exactly what it was, and it isn't coarse afterwards. */
    @Test fun aTinyPageStaysSharp() {
        val f = File(dir, "tiny.pdf")
        PDDocument().use { d -> val p = PDPage(PDRectangle(40.6f, 20.4f)); d.addPage(p); PDPageContentStream(d, p).use { it.words("Hello Jane", 2f, 8f, 7f) }; d.save(f) }
        val (out, _) = blackOut(f, "Jane")
        PDDocument.load(out).use { d ->
            assertEquals(40.6f, d.getPage(0).mediaBox.width, 0.01f); assertEquals(20.4f, d.getPage(0).mediaBox.height, 0.01f)
            val r = d.getPage(0).resources
            val picture = r.xObjectNames.map { r.getXObject(it) }.filterIsInstance<com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject>().single()
            assertTrue("${picture.width} dots wide", picture.width >= 1190)
        }
    }

    /** A page whose corner isn't at zero, cropped or not: the black is where the word is. */
    @Test fun aPageThatStartsElsewhere() {
        for (cropped in listOf(false, true)) {
            val f = File(dir, "shifted-$cropped.pdf")
            PDDocument().use { d ->
                val p = PDPage(PDRectangle(-200f, 300f, 595f, 842f)); d.addPage(p)
                if (cropped) p.cropBox = PDRectangle(-150f, 350f, 400f, 500f)
                PDPageContentStream(d, p).use { it.words("Rosebud", -100f, 500f, 40f) }
                d.save(f)
            }
            val b = (if (cropped) PdfBox(50f / 400, 1 - 178f / 500, (50 + wide("Rosebud", 40f)) / 400, 1 - 150f / 500) else PdfBox(100f / 595, 1 - 228f / 842, (100 + wide("Rosebud", 40f)) / 595, 1 - 200f / 842))
            val (out, _) = blackOut(f, "Rosebud")
            val r = Samples.render(out, 0, 1190)
            val share = Samples.dark(r, b.left, b.top, b.right, b.bottom).toFloat() / ((b.right - b.left) * r.width * (b.bottom - b.top) * r.height)
            assertTrue("cropped $cropped: only $share of it is black", share > 0.95f)
        }
    }

    /** A stamp says it only in the way it's drawn. */
    @Test fun aWordOnAStamp() {
        val f = File(dir, "stamped.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.A4); d.addPage(p)
            PDPageContentStream(d, p).use { it.words("Nothing here", 72f, 700f, 20f) }
            val look = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(d).apply { bBox = PDRectangle(200f, 40f); resources = com.tom_roush.pdfbox.pdmodel.PDResources() }
            PDPageContentStream(d, look).use { it.words("Rosebud", 5f, 10f, 24f) }
            p.annotations = listOf(com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationRubberStamp().apply {
                rectangle = PDRectangle(100f, 300f, 200f, 40f)
                appearance = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary().apply { setNormalAppearance(look) }
            })
            d.save(f)
        }
        val (out, _) = blackOut(f, "Rosebud")
        PDDocument.load(out).use { d -> assertEquals("it's gone with the page's comments", 0, d.getPage(0).annotations.size) }
        val r = Samples.render(out, 0, 1190)
        assertTrue("its place is black", Samples.dark(r, 110f / 595, 1 - 335f / 842, 290f / 595, 1 - 305f / 842) > 0.9f * (180f / 595 * r.width) * (30f / 842 * r.height))
    }
}
