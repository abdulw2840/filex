package com.filex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.Samples.dark
import com.filex.app.Samples.everything
import com.filex.app.Samples.keep
import com.filex.app.Samples.keepBoth
import com.filex.app.Samples.render
import com.filex.app.Samples.texts
import com.filex.app.Samples.unlike
import com.filex.app.Samples.write
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.AnnotateJob
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.Face
import com.filex.app.core.pdf.FieldKey
import com.filex.app.core.pdf.FillFormJob
import com.filex.app.core.pdf.InkMark
import com.filex.app.core.pdf.InsertPagesJob
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveBookmark
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInfo
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveJob
import com.filex.app.core.pdf.LiveLines
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LiveNumbers
import com.filex.app.core.pdf.LiveOutput
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfEdits
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfShow
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.Trail
import com.filex.app.core.pdf.WatermarkSpec
import com.filex.app.core.pdf.beforeTurn
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.Placed
import com.filex.app.ui.pdf.live.paintSheet
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceCharacteristicsDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What live editing writes, read back with the PDF library and with Android's own renderer. */
@RunWith(AndroidJUnit4::class)
class LiveExportTest {
    private val dir = Samples.dir("export")
    private var last = 0L
    private fun id() = ++last
    private fun page(source: Int, index: Int, turn: Int = 0, crop: Margins? = null, vararg marks: LiveMark) = LivePage(id(), PageFrom.Pdf(source, index), turn, crop, marks.toList())
    private fun text(s: String, x: Float, y: Float, turn: Float = 0f, size: Float = 0.05f, color: Int = 0xFF000000.toInt(), face: Face = Face.SANS, back: Int? = null, bold: Boolean = false, wrap: Float = 0f) =
        LiveText(id(), x, y, turn, s, size, color, face, bold, 0, back, wrap)

    private fun save(doc: LiveDoc, files: Map<Int, File>, name: String, output: LiveOutput = LiveOutput(), log: Samples.Log = Samples.Log(), original: File? = null): File {
        val out = File(dir, "$name.pdf")
        PdfTools.run(LiveJob(doc, files, output, "report", original, out), log)
        assertEquals("progress adds up", log.total, log.steps)
        return out
    }

    @Test fun everythingAtOnce() {
        val a = Samples.report(File(dir, "a.pdf"))
        val b = Samples.report(File(dir, "b.pdf"), listOf("ECHO", "FOXTROT"), form = false)
        val pic = Samples.picture(File(dir, "p.jpg"))
        val doc = LiveDoc(
            listOf(
                page(0, 2, 0, null, text("Hello there", 0.5f, 0.9f), LiveShape(id(), 0.5f, 1.1f, 20f, ShapeKind.ARROW, 0.3f, 0f, 0xFFD32F2F.toInt(), 0.006f)),
                page(1, 0),
                page(0, 0, 90),
                LivePage(id(), PageFrom.Blank(595f, 842f), marks = listOf(text("On an empty page", 0.5f, 0.2f))),
                LivePage(id(), PageFrom.Picture(pic.path, 595f, 372f)),
                page(0, 3),
            ),
            numbers = LiveNumbers("{n} of {total}", Anchor.BOTTOM_CENTER), lines = LiveLines(header = "Top {n}", footer = ""), watermark = WatermarkSpec("DRAFT"),
            form = mapOf(FieldKey(0, "name") to "Ada Lovelace"), info = LiveInfo("New title", "Me", "", ""),
        )
        val out = save(doc, mapOf(0 to a, 1 to b), "all", LiveOutput(lock = LiveLock("pass word")))
        assertTrue("it can't be opened without the password", runCatching { PDDocument.load(out).close() }.isFailure)
        val t = texts(out, "pass word")
        assertEquals(6, t.size)
        val bare = t.map { x -> x.filterNot { it.isWhitespace() } }
        assertTrue(t[0], "CHARLIE" in t[0] && "Hello there" in t[0]); assertTrue("ECHO" in t[1]); assertTrue("ALPHA" in bare[2]); assertTrue("On an empty page" in t[3]); assertTrue("DELTA" in t[5])
        for (i in 0..5) { assertTrue("number on ${i + 1}: ${t[i]}", "${i + 1}of6" in bare[i]); assertTrue("Top${i + 1}" in bare[i]); assertTrue("DRAFT" in bare[i]) }
        PDDocument.load(out, "pass word").use { d ->
            assertEquals(90, d.getPage(2).rotation)
            assertEquals("New title", d.documentInformation.title)
            // The form is still a form, with the answer in it.
            assertEquals("Ada Lovelace", (d.documentCatalog.acroForm.getField("name") as PDTextField).value)
            // Bookmarks lead to the same pages as before, wherever those are now; the one to a page that's gone is gone.
            d.isAllSecurityToBeRemoved = true
            d.save(File(dir, "open.pdf"))
        }
        val open = File(dir, "open.pdf")
        assertEquals(listOf("Chapter ALPHA" to 2, "Chapter CHARLIE" to 0, "Chapter DELTA" to 5), PdfEdits.readBookmarks(open, null).map { it.title to it.page })
        val all = everything(open)
        assertFalse("a page that was left out is still in the file", "BRAVO" in all); assertFalse("FOXTROT" in all)
        for (i in 0..5) keep(render(open, i, 700), "export-${i + 1}")
    }

    /** The screen and the file show the same, however the page is turned and cropped. */
    @Test fun whatYouSeeIsWhatIsSaved() = runBlocking {
        val a = Samples.report(File(dir, "w.pdf"), listOf("ALPHA", "BRAVO"), form = false)
        // One page that's stored lying on its side.
        PDDocument.load(a).use { d -> d.getPage(1).rotation = 90; d.save(a) }
        val pic = Samples.picture(File(dir, "s.png"), 300, 300)
        fun marks() = listOf(
            LiveBand(id(), listOf(PdfBox(0.12f, 0.24f, 0.7f, 0.27f)), 0xFFFFEB3B.toInt(), BandStyle.MARK), LiveBand(id(), listOf(PdfBox(0.12f, 0.31f, 0.6f, 0.34f)), 0xFFD32F2F.toInt(), BandStyle.UNDER),
            LivePicture(id(), 0.75f, 0.65f, 15f, pic.path, 0.3f, 1f, 0.8f),
            text("Plain words", 0.35f, 0.5f), text("Bold on blue\ntwo lines", 0.4f, 0.75f, 0f, 0.04f, 0xFFFFFFFF.toInt(), Face.SERIF, 0xFF1565C0.toInt(), true),
            text("Turned", 0.8f, 0.4f, -90f, 0.06f, 0xFF2E7D32.toInt()), text("سلام दुनिया 😀", 0.3f, 0.93f, 0f, 0.06f), text("This is broken into lines by its width", 0.75f, 0.95f, 0f, 0.03f, wrap = 0.25f),
            LiveSign(id(), 0.3f, 1.05f, -8f, listOf(Trail(floatArrayOf(0f, 0.3f, 0.2f, 0f, 0.35f, 0.35f, 0.5f, 0.05f, 0.7f, 0.3f, 1f, 0.1f))), 0.4f, 0.35f, 0xFF0D47A1.toInt(), 0.02f),
            LiveShape(id(), 0.7f, 1.15f, 0f, ShapeKind.BOX, 0.2f, 0.08f, 0xFFD32F2F.toInt(), 0.006f), LiveShape(id(), 0.85f, 1.25f, 30f, ShapeKind.CIRCLE, 0.15f, 0.08f, 0xFF6A1B9A.toInt(), 0.004f, 0xFFFFC46B.toInt()),
            LiveShape(id(), 0.25f, 1.25f, 0f, ShapeKind.ARROW, 0.3f, 0f, 0xFF000000.toInt(), 0.006f), LiveShape(id(), 0.5f, 1.25f, 0f, ShapeKind.TICK, 0.07f, 0.07f, 0xFF2E7D32.toInt(), 0.008f),
            LiveInk(id(), Trail(FloatArray(60) { i -> if (i % 2 == 0) 0.1f + i * 0.012f else 0.6f + kotlin.math.sin(i / 3f) * 0.03f }), 0xFFEF6C00.toInt(), 0.006f, false),
            LiveInk(id(), Trail(floatArrayOf(0.12f, 0.36f, 0.6f, 0.37f)), 0xFFA5F26B.toInt(), 0.024f, true),
        )
        val pages = ArrayList<LivePage>()
        for (turn in listOf(0, 90, 180, 270)) pages += LivePage(id(), PageFrom.Pdf(0, 0), turn, null, marks())
        pages += LivePage(id(), PageFrom.Pdf(0, 0), 0, Margins(0.1f, 0.05f, 0.15f, 0.02f), marks())
        pages += LivePage(id(), PageFrom.Pdf(0, 0), 90, Margins(0.1f, 0.05f, 0.15f, 0.02f).beforeTurn(90), marks())
        pages += LivePage(id(), PageFrom.Pdf(0, 1), 0, null, marks().map { m -> if (m is LiveText) m.copy(cy = m.cy * 0.5f) else m })
        pages += LivePage(id(), PageFrom.Pdf(0, 1), 270, Margins(0f, 0.2f, 0f, 0f), marks().take(6))
        // And with something blacked out, which takes the page through a picture on its way.
        pages += LivePage(id(), PageFrom.Pdf(0, 0), 90, Margins(0.05f, 0f, 0f, 0f), marks().take(5) + LiveHide(id(), PdfBox(0.1f, 0.22f, 0.5f, 0.3f), 0xFF000000.toInt()) + text("Over it", 0.3f, 0.26f, -90f, 0.04f, 0xFFFFFFFF.toInt()) + marks().drop(9))
        pages[1] = pages[1].copy(numberAt = com.filex.app.core.pdf.NumberAt(0.2f, 0.4f)); pages[4] = pages[4].copy(numberAt = com.filex.app.core.pdf.NumberAt(1f, 1f))
        val doc = LiveDoc(pages, numbers = LiveNumbers(at = com.filex.app.core.pdf.NumberAt(0.62f, 0.9f)), lines = LiveLines(header = "The header", headerAlign = 0, footer = "{file}", footerAlign = 2), watermark = WatermarkSpec("COPY", nx = 0.5f, ny = 0.45f))
        val out = save(doc, mapOf(0 to a), "wysiwyg")

        // The same pages, painted by the very code that paints the screen.
        val s = withContext(Dispatchers.Main) { LiveSession(Samples.ctx) }
        assertTrue(withContext(Dispatchers.Main) { s.open(listOf(a.path)) })
        withContext(Dispatchers.Main) { s.name = "report"; s.edit { doc } }
        val worst = StringBuilder()
        var bad = 0f
        for ((i, p) in pages.withIndex()) {
            val saved = render(out, i, 620)
            val shown = withContext(Dispatchers.Main) {
                val picture = s.renderer.picture(p.from, 1080)
                val map = s.map(p)
                // Stamps are loaded the first time they're drawn.
                repeat(2) { paintSheet(Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)), s, p, i, Placed(map, 0.01f, 0f, 0f), picture); delay(400) }
                Bitmap.createBitmap(620, (620 * map.height / map.width).toInt(), Bitmap.Config.ARGB_8888).also { paintSheet(Canvas(it), s, p, i, Placed(map, 620f / map.width, 0f, 0f), picture) }
            }
            val off = unlike(shown, saved)
            keepBoth(shown, saved, "wysiwyg-${i + 1}")
            worst.append("page ${i + 1}: ${"%.4f".format(off)}\n")
            bad = maxOf(bad, off)
        }
        withContext(Dispatchers.Main) { s.close(keepDraft = false) }
        File(Samples.shots, "wysiwyg.txt").writeText(worst.toString())
        // Android 8 draws letters a little harder: a page that ends up a dot higher differs more there.
        assertTrue("the saved pages look different from the screen:\n$worst", bad < if (android.os.Build.VERSION.SDK_INT < 28) 0.016f else 0.01f)
    }

    /** Dim photos: brighter on the pages that were chosen and nowhere else, the way the screen showed it, and the text stays text. */
    @Test fun dimPhotosGetBrighter() = runBlocking {
        val photo = Samples.dimSheet(File(dir, "dim.jpg"))
        val a = Samples.scans(File(dir, "scans.pdf"), photo)
        val pages = listOf(
            LivePage(id(), PageFrom.Pdf(0, 0), tone = LiveTone(Tone.PAPER, 1f)), LivePage(id(), PageFrom.Pdf(0, 1)), LivePage(id(), PageFrom.Pdf(0, 0), 90, tone = LiveTone(Tone.BRIGHT, 1f)),
            LivePage(id(), PageFrom.Pdf(0, 2), tone = LiveTone(Tone.INK)), LivePage(id(), PageFrom.Picture(photo.path, 595f, 793f), tone = LiveTone(Tone.INK, 1f)),
        )
        val log = Samples.Log()
        val out = save(LiveDoc(pages), mapOf(0 to a), "tones", log = log)
        assertEquals(emptyList<String>(), log.warnings)
        val t = texts(out)
        assertTrue("$t", "CAPTION 1" in t[0] && "CAPTION 2" in t[1] && "ONLY WORDS" in t[3])
        val r = pages.indices.map { render(out, it, 620) }
        // Between two lines of writing, in the darkest corner of the paper.
        fun corner(b: Bitmap) = Samples.light(b, 0.80f, 0.81f, 0.84f, 0.83f)
        assertTrue("the other page keeps its photo: ${corner(r[1])}", corner(r[1]) < 110)
        assertTrue("paper is white, in the dark corner too: ${corner(r[0])}", corner(r[0]) > 215)
        assertTrue("and there's still writing on it", dark(r[0], 0.2f, 0.25f, 0.8f, 0.75f, 100) > 5000)

        val off = shown(a, pages).mapIndexed { i, b -> keepBoth(b, r[i], "tones-${i + 1}"); unlike(b, r[i]) }
        assertTrue("the saved pages look different from the screen: $off", off.all { it < 0.02f })
    }

    /** [pages] of [f] the way the screen shows them, once filex knows where the photos on them are. */
    private suspend fun shown(f: File, pages: List<LivePage>, look: (LiveSession) -> Unit = {}): List<Bitmap> {
        val s = withContext(Dispatchers.Main) { LiveSession(Samples.ctx) }
        assertTrue(withContext(Dispatchers.Main) { s.open(listOf(f.path)) })
        withContext(Dispatchers.Main) { s.edit { LiveDoc(pages) } }
        val end = android.os.SystemClock.elapsedRealtime() + 30_000
        while (withContext(Dispatchers.Main) { pages.any { s.renderer.photos(it.from) == null } } && android.os.SystemClock.elapsedRealtime() < end) delay(30)
        return withContext(Dispatchers.Main) {
            pages.mapIndexed { i, p ->
                val picture = s.renderer.picture(p.from, 1080, p.tone)
                val map = s.map(p)
                Bitmap.createBitmap(620, (620 * map.height / map.width).toInt(), Bitmap.Config.ARGB_8888).also { paintSheet(Canvas(it), s, p, i, Placed(map, 620f / map.width, 0f, 0f), picture) }
            }.also { look(s); s.close(keepDraft = false) }
        }
    }

    /** Also a page without any photo, like a cover: that's where black and white did nothing. */
    @Test fun blackAndWhiteIsForTheWholePage() = runBlocking {
        val photo = Samples.dimSheet(File(dir, "bw.jpg"))
        val f = File(dir, "cover.pdf")
        PDDocument().use { d ->
            repeat(2) { Samples.cover(d) }
            val p = PDPage(PDRectangle.A4); d.addPage(p)
            PDPageContentStream(d, p).use { it.drawImage(com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromStream(d, photo.inputStream()), 0f, 0f, 595f, 793f) }
            d.save(f)
        }
        fun at(i: Int, t: LiveTone?) = LivePage(id(), PageFrom.Pdf(0, i), tone = t)
        val pages = listOf(at(0, LiveTone(Tone.INK)), at(1, null), at(2, LiveTone(Tone.INK)), at(1, LiveTone(Tone.INK, 0.5f)), at(0, LiveTone(Tone.PAPER)))
        val log = Samples.Log()
        val out = save(LiveDoc(pages), mapOf(0 to f), "cover-out", log = log)
        assertEquals(emptyList<String>(), log.warnings)
        val r = pages.indices.map { render(out, it, 620) }
        assertTrue("colour left on the cover: ${Samples.color(r[0])}", Samples.color(r[0]) <= 4)
        assertTrue("colour left on the photo: ${Samples.color(r[2])}", Samples.color(r[2]) <= 4)
        assertTrue("the other page keeps its colours", Samples.color(r[1]) > 150)
        assertTrue("half of them at half strength: ${Samples.color(r[3])}", Samples.color(r[3]) in 60..Samples.color(r[1]) - 40)
        assertTrue("without a photo the paper isn't touched", unlike(r[1], r[4]) < 0.002f)
        // Nothing went white: the field, the bar at the top, the writing.
        assertTrue("the bar: ${Samples.light(r[0], 0.3f, 0.03f, 0.7f, 0.08f)}", Samples.light(r[0], 0.3f, 0.03f, 0.7f, 0.08f) in 50..130)
        assertTrue("the writing", dark(r[0], 0.1f, 0.28f, 0.6f, 0.35f, 140) > 800)
        assertTrue("COVER PAGE" in texts(out)[0] && "Second line" in texts(out)[0])
        PDDocument.load(out).use { d -> assertTrue("what the highlight says is still there", d.getPage(0).annotations.any { it.contents == "Look at this again" }) }

        val seen = shown(f, pages) { s ->
            assertEquals("no photo on the cover", emptyList<PdfBox>(), s.renderer.photos(pages[0].from))
            assertEquals(1, s.renderer.photos(pages[2].from)!!.size)
        }
        assertTrue("colour left on the screen: ${Samples.color(seen[0])}", Samples.color(seen[0]) <= 4)
        val off = seen.mapIndexed { i, b -> keepBoth(b, r[i], "bw-${i + 1}"); unlike(b, r[i], near = 1) }
        assertTrue("the saved pages look different from the screen: $off", off.all { it < 0.02f })
    }

    /** Scanners save a sheet in strips, or on its side. The light is that of the whole sheet all the same: no seams. */
    @Test fun aScanInPiecesIsOneSheet() = runBlocking {
        val photo = Samples.dimSheet(File(dir, "strips.jpg"))
        val whole = android.graphics.BitmapFactory.decodeFile(photo.path)
        val f = File(dir, "strips.pdf")
        fun jpeg(d: PDDocument, b: Bitmap) = com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(d, b, 0.95f)
        PDDocument().use { d ->
            fun page(draw: (PDPageContentStream) -> Unit) = PDPage(PDRectangle(600f, 800f)).also { p -> d.addPage(p); PDPageContentStream(d, p).use(draw) }
            page { it.drawImage(jpeg(d, whole), 0f, 0f, 600f, 800f) }
            // Twelve strips, then the picture turned and put upright again.
            page { cs -> for (i in 0 until 12) cs.drawImage(jpeg(d, Bitmap.createBitmap(whole, 0, i * 100, 900, 100)), 0f, 800f - (i + 1) * 800f / 12, 600f, 800f / 12) }
            val turned = Bitmap.createBitmap(whole, 0, 0, 900, 1200, android.graphics.Matrix().apply { postRotate(90f) }, true)
            page { cs -> cs.drawImage(jpeg(d, turned), com.tom_roush.pdfbox.util.Matrix(0f, 800f, -600f, 0f, 600f, 0f)) }
            // Only the middle of it is seen: the rest is cut off, and there's writing next to it.
            page { cs -> cs.addRect(100f, 200f, 400f, 400f); cs.clip(); cs.drawImage(jpeg(d, whole), 0f, 0f, 600f, 800f) }
            d.save(f)
        }
        val pages = List(4) { LivePage(id(), PageFrom.Pdf(0, it), tone = LiveTone(Tone.PAPER)) }
        val log = Samples.Log()
        val out = save(LiveDoc(pages), mapOf(0 to f), "strips-out", log = log)
        assertEquals(emptyList<String>(), log.warnings)
        val r = pages.indices.map { render(out, it, 620) }
        assertTrue("the paper is white", Samples.light(r[0], 0.88f, 0.3f, 0.93f, 0.8f) > 225)
        assertTrue("strips: ${unlike(r[0], r[1])}", unlike(r[0], r[1]) < 0.01f)
        assertTrue("on its side: ${unlike(r[0], r[2])}", unlike(r[0], r[2]) < 0.01f)
        val seen = shown(f, pages) { s ->
            for (i in 0..2) assertEquals("page ${i + 1}", 1, s.renderer.photos(pages[i].from)!!.size)
            s.renderer.photos(pages[3].from)!!.single().let { b -> assertEquals(100 / 600f, b.left, 0.01f); assertEquals(0.25f, b.top, 0.01f); assertEquals(500 / 600f, b.right, 0.01f); assertEquals(0.75f, b.bottom, 0.01f) }
        }
        val off = seen.mapIndexed { i, b -> keepBoth(b, r[i], "strips-${i + 1}"); unlike(b, r[i], near = 1) }
        assertTrue("the saved pages look different from the screen: $off", off.all { it < 0.02f })
    }

    /** Some programs give all pages one long list of pictures. Only what a page really shows counts, and only that page changes. */
    @Test fun aListForAllPages() {
        val one = Samples.dimSheet(File(dir, "one.jpg")); val two = Samples.dimSheet(File(dir, "two.jpg"), 800, 1100)
        val f = File(dir, "list.pdf")
        PDDocument().use { d ->
            val list = PDResources()
            val images = listOf(one, two).map { com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromStream(d, it.inputStream()) }
            val names = images.map { list.add(it) }
            for (k in 0..2) {
                val p = PDPage(PDRectangle(600f, 800f)); p.resources = list; d.addPage(p)
                p.setContents(com.tom_roush.pdfbox.pdmodel.common.PDStream(d).apply { createOutputStream().use { it.write((if (k < 2) "q 600 0 0 800 0 0 cm /${names[k].name} Do Q" else "0 0 1 rg 100 100 200 200 re f").toByteArray()) } })
            }
            d.save(f)
        }
        val out = save(LiveDoc(listOf(page(0, 0).copy(tone = LiveTone(Tone.PAPER)), page(0, 1), page(0, 2).copy(tone = LiveTone(Tone.PAPER)))), mapOf(0 to f), "list-out")
        val was = List(3) { render(f, it, 400) }; val now = List(3) { render(out, it, 400) }
        assertTrue(Samples.light(now[0], 0.88f, 0.3f, 0.93f, 0.8f) > 225)
        assertTrue("the second page keeps its photo", unlike(was[1], now[1]) < 0.002f)
        assertTrue("the third has none", unlike(was[2], now[2]) < 0.002f)
    }

    /** Black and white for the whole PDF: no colour is left, and it's still a PDF with text, not a stack of pictures. */
    @Test fun blackAndWhiteKeepsTheText() {
        val f = File(dir, "colours.pdf")
        PDDocument().use { d -> Samples.cover(d); Samples.cover(d); d.save(f) }
        Samples.addHighlight(f)
        val doc = LiveDoc(listOf(page(0, 0, 0, null, text("Mine", 0.5f, 0.9f, color = 0xFFD32F2F.toInt())), page(0, 1, 90)))
        val plain = save(doc, mapOf(0 to f), "colour"); val gray = save(doc, mapOf(0 to f), "no-colour", LiveOutput(gray = true)); val both = save(doc, mapOf(0 to f), "no-colour-small", LiveOutput(gray = true, shrink = CompressPreset.SMALL, flatten = true))
        // Android's own renderer leaves highlights out; in black and white they're part of the page.
        val whole = com.filex.app.core.pdf.PdfShow.copy(plain)!!
        for (i in 0..1) {
            val was = render(whole, i, 500); val now = render(gray, i, 500)
            keepBoth(was, now, "grey-${i + 1}")
            assertTrue(Samples.color(was) > 150)
            assertTrue("colour left on page ${i + 1}: ${Samples.color(now)}", Samples.color(now) <= 4)
            assertTrue("as pictures: ${Samples.color(render(both, i, 500))}", Samples.color(render(both, i, 500)) <= 12)
            // The same picture without its colours, not a white page.
            assertTrue("page ${i + 1} looks different: ${unlike(was, now)}", unlike(was, now) < 0.02f)
        }
        texts(gray).let { t -> assertTrue("$t", "COVER PAGE" in t[0] && "Mine" in t[0])
            // The second one is turned: what's read there is in pieces, with its colours too.
            assertEquals(texts(plain)[1].filterNot { it.isWhitespace() }, t[1].filterNot { it.isWhitespace() }) }
        assertEquals("", texts(both)[0])
        assertTrue("${plain.length()} → ${gray.length()}", gray.length() < plain.length() * 1.3 + 5000)
    }

    @Test fun whatIsBlackedOutIsReallyGone() {
        val a = Samples.report(File(dir, "h.pdf"))
        val log = Samples.Log()
        val doc = LiveDoc(
            listOf(page(0, 0, 0, null, LiveHide(id(), PdfBox(0.1f, 0.13f, 0.5f, 0.19f), 0xFF000000.toInt()), text("Checked", 0.5f, 1.3f)), page(0, 1), page(0, 3)),
            words = listOf("jane example", "not in there"), form = mapOf(FieldKey(0, "city") to "Jane Example City"),
        )
        val out = save(doc, mapOf(0 to a), "hidden", log = log)
        val t = texts(out)
        assertEquals(3, t.size)
        assertFalse(t.any { "Jane" in it || "ALPHA" in it })
        assertTrue("what's written afterwards stays text", "Checked" in t[0])
        // The bookmark's own title wasn't asked to go.
        val all = everything(out).replace("Chapter ALPHA", "")
        // The bare number can also be the size of something in there: what's around it tells.
        fun around(at: Int) = all.substring((at - 80).coerceAtLeast(0), (at + 80).coerceIn(0, all.length))
        File(Samples.shots, "hidden.txt").writeText(generateSequence(all.indexOf("4711")) { all.indexOf("4711", it + 1) }.takeWhile { it >= 0 }.joinToString("\n") { around(it) })
        for (w in listOf("Jane", "ALPHA", "4711-0815")) { val at = all.indexOf(w); assertTrue("$w is still in the file: ${around(at)}", at < 0) }
        val p = render(out, 0, 600)
        keep(p, "hidden-1"); keep(render(out, 2, 600), "hidden-3")
        assertTrue("the area is black", dark(p, 0.12f, 0.1f, 0.48f, 0.13f, 40) > 2000)
        // The answer that was typed is on the page, except for the hidden word in it.
        assertTrue(dark(render(out, 2, 600), 0.2f, 0.66f, 0.66f, 0.73f) > 100)
    }

    /** A PDF with a visible layer (a bar in the upper half) and a hidden one (a bar in the lower half). [turned]: said the other way round, "all are off but this one". */
    private fun layers(name: String, title: String, turned: Boolean = false): File = File(dir, "$name.pdf").also { f ->
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.A4)
            d.addPage(p)
            d.write(p, title, size = 60f)
            val all = PDOptionalContentProperties()
            val shown = PDOptionalContentGroup("$name shown"); val hidden = PDOptionalContentGroup("$name hidden")
            all.addGroup(shown); all.addGroup(hidden)
            if (turned) { all.baseState = PDOptionalContentProperties.BaseState.OFF; all.setGroupEnabled(shown, true) } else all.setGroupEnabled(hidden, false)
            d.documentCatalog.ocProperties = all
            for ((l, y) in listOf(shown to 500f, hidden to 300f)) PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true).use {
                it.beginMarkedContent(COSName.OC, l); it.addRect(100f, y, 400f, 100f); it.fill(); it.endMarkedContent()
            }
            d.version = 1.5f
            d.save(f)
        }
    }

    private fun bars(f: File, page: Int) = render(f, page, 600).let { b -> listOf(0.35f, 0.58f).map { y -> dark(b, 0.2f, y - 0.02f, 0.8f, y + 0.02f) > 5000 } }

    /** What a file keeps on a hidden layer stays hidden in every new file its pages go to. */
    @Test fun hiddenLayersStayHidden() {
        val a = layers("a", "ALPHA"); val b = layers("b", "BRAVO", turned = true)
        val plain = Samples.report(File(dir, "l.pdf"), listOf("CHARLIE"), form = false)
        val right = listOf(true, false)
        assertEquals("the first one itself", right, bars(a, 0)); assertEquals("the second one itself", right, bars(b, 0))
        val made = ArrayList<Pair<File, List<Int>>>()
        made += save(LiveDoc(listOf(page(0, 0), page(1, 0))), mapOf(0 to a, 1 to b), "layers-ab") to listOf(0, 1)
        made += save(LiveDoc(listOf(page(1, 0), page(0, 0), page(1, 0))), mapOf(0 to a, 1 to b), "layers-ba") to listOf(0, 1, 2)
        made += save(LiveDoc(listOf(page(2, 0), page(1, 0), page(0, 0))), mapOf(0 to a, 1 to b, 2 to plain), "layers-plain") to listOf(1, 2)
        fun tool(name: String, job: (File) -> PdfJob) = File(dir, "$name.pdf").also { PdfTools.run(job(it), Samples.Log()) }
        for ((n, f) in listOf("a" to a, "b" to b)) {
            made += tool("extract-$n") { PdfJob.Extract(f, "1", it, null) } to listOf(0)
            made += tool("insert-$n") { InsertPagesJob(plain, 0, 0, f, null, it, null) } to listOf(0)
            made += tool("merge-$n") { PdfJob.Merge(listOf(plain, f), it) } to listOf(1)
            made += PdfTools.run(PdfJob.SplitEvery(f, 1, dir, "split-$n", null), Samples.Log()).single() to listOf(0)
        }
        for ((f, pages) in made) for (i in pages) {
            val look = bars(f, i)
            if (look != right) keep(render(f, i, 600), "layers-${f.nameWithoutExtension}-$i")
            assertEquals("${f.name}, page ${i + 1}: the visible one, the hidden one", right, look)
        }
        // Other readers list them by name, each once.
        PDDocument.load(made[0].first).use { d -> assertEquals(listOf("a hidden", "a shown", "b hidden", "b shown"), d.documentCatalog.ocProperties.groupNames.sorted()) }
    }

    /** Some files say their page is 0 × 0. Android shows a Letter page then, and that's where everything belongs. */
    @Test fun aPageThatSaysItHasNoSize() {
        val a = File(dir, "nosize.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.LETTER)
            d.addPage(p)
            d.write(p, "SECRET", y = 500f, size = 40f); d.write(p, "PUBLIC", y = 200f, size = 40f)
            p.cosObject.setItem(COSName.MEDIA_BOX, COSArray().apply { repeat(4) { add(COSInteger.ZERO) } })
            d.save(a)
        }
        val out = save(LiveDoc(listOf(page(0, 0, 0, null, LiveHide(id(), PdfBox(0.05f, 0.3f, 0.95f, 0.55f), 0xFF000000.toInt()), text("Checked", 0.5f, 0.15f)))), mapOf(0 to a), "nosize")
        val t = texts(out).single()
        val b = render(out, 0, 612)
        keep(b, "nosize")
        // A page with something blacked out becomes a picture: what's left on it is seen, not read.
        assertTrue(t, "Checked" in t); assertFalse("SECRET" in everything(out))
        assertTrue("the rest is still there", dark(b, 0.1f, 0.7f, 0.4f, 0.76f) > 900)
        assertTrue("the area is black", dark(b, 0.1f, 0.25f, 0.9f, 0.4f, 40) > 0.95f * 0.8f * 612 * 0.15f * 792)
        assertTrue("and it ends where it should", dark(b, 0.1f, 0.45f, 0.9f, 0.6f, 40) == 0)
    }

    @Test fun whiteCoversTooAndRemoves() {
        val a = Samples.report(File(dir, "v.pdf"), listOf("ALPHA"), form = false)
        val out = save(LiveDoc(listOf(page(0, 0, 0, null, LiveHide(id(), PdfBox(0.05f, 0.1f, 0.9f, 0.2f), 0xFFFFFFFF.toInt())))), mapOf(0 to a), "white")
        val p = render(out, 0, 600)
        assertEquals("nothing left to see there", 0, dark(p, 0.06f, 0.08f, 0.89f, 0.135f, 200))
        assertFalse("ALPHA" in everything(out).replace("Chapter ALPHA", ""))
    }

    @Test fun theSamePlaceInTwoColors() {
        val a = Samples.report(File(dir, "c.pdf"), listOf("ALPHA"), form = false)
        val b = PdfBox(0.1f, 0.1f, 0.9f, 0.3f)
        val out = save(LiveDoc(listOf(page(0, 0, 0, null, LiveHide(id(), b, 0xFF000000.toInt())), page(0, 0, 0, null, LiveHide(id(), b, 0xFFFFFFFF.toInt())))), mapOf(0 to a), "colors")
        val middle = listOf(0, 1).map { android.graphics.Color.green(render(out, it, 600).getPixel(300, 120)) }
        assertTrue("black, then white: $middle", middle[0] < 12 && middle[1] > 243)
    }

    @Test fun answersAndCommentsAreShown() {
        val a = Samples.report(File(dir, "f.pdf"), listOf("ALPHA", "FORM"))
        assertNotNull("a form is something Android doesn't draw", PdfShow.copy(a))
        assertNull("nothing to add", PdfShow.copy(Samples.report(File(dir, "plain.pdf"), listOf("X"), form = false)))
        val spots = PdfEdits.readSpots(a)
        assertEquals(listOf("name", "city"), spots.map { it.field.name }); assertTrue(spots.all { it.page == 1 })
        val v = PdfShow.copy(a, null, mapOf("name" to "Grace Hopper"))!!
        val b = spots[0].box
        val before = dark(render(a, 1, 600), b.left, b.top, b.right, b.bottom); val after = dark(render(v, 1, 600), b.left, b.top, b.right, b.bottom)
        assertTrue("the answer shows up: $before → $after", after > before + 100)
        keep(render(v, 1, 600), "answers")
        Samples.addHighlight(a)
        val h = render(PdfShow.copy(a)!!, 0, 600)
        keep(h, "comment")
        val c = h.getPixel((365f / 595 * 600).toInt(), (152f / 595 * 600).toInt())
        assertTrue("a highlight from another app is yellow: ${Integer.toHexString(c)}", android.graphics.Color.blue(c) < 160 && android.graphics.Color.red(c) > 200)
    }

    /**
     * A form has each field once. On a second copy of its page the answers are part of the page, also the ones that were
     * only stored as words, left to be drawn by whoever opens the file.
     */
    @Test fun aFormPageTwiceShowsItsAnswersTwice() {
        val a = Samples.report(File(dir, "f2.pdf"), listOf("ALPHA", "FORM"))
        PDDocument.load(a).use { d ->
            // Without what the library repairs by itself.
            val form = PDAcroForm(d, d.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM) as COSDictionary)
            for (f in form.fields) { f.cosObject.setString(COSName.V, "Answer to ${f.partialName}"); f.widgets.forEach { it.cosObject.removeItem(COSName.AP) } }
            form.setNeedAppearances(true)
            d.save(a)
        }
        val b = PdfEdits.readSpots(a).first { it.field.name == "name" }.box
        val out = save(LiveDoc(listOf(page(0, 1), page(0, 1))), mapOf(0 to a), "form-twice")
        val fields = PDDocument.load(out).use { d ->
            assertEquals(2, d.documentCatalog.acroForm.fields.size)
            d.pages.map { p -> p.annotations.count { it is PDAnnotationWidget } }
        }
        assertEquals("only one of them can be filled in", listOf(0, 2), fields.sorted())
        val seen = PdfShow.copy(out)!!
        for (i in 0..1) {
            keep(render(seen, i, 600), "form-twice-$i")
            val n = dark(render(if (fields[i] == 0) out else seen, i, 600), b.left, b.top, b.right, b.bottom)
            assertTrue("the answer on page ${i + 1}: $n", n > 100)
        }
    }

    /**
     * Fields of a form, and boxes made in other apps, lie on top of their page. What's put there now has to be seen all
     * the same, with live editing and with the tools for signing and drawing. What isn't covered stays what it was.
     */
    @Test fun whatIsPutOnAFormIsSeen() {
        val a = Samples.report(File(dir, "over.pdf"), listOf("ALPHA", "FORM"))
        val white = PDColor(floatArrayOf(1f, 1f, 1f), PDDeviceRGB.INSTANCE)
        PDDocument.load(a).use { d ->
            // "name" has a background, as in many forms. "city" is see-through and empty.
            (d.documentCatalog.acroForm.getField("name") as PDTextField).apply {
                widgets[0].appearanceCharacteristics = PDAppearanceCharacteristicsDictionary(COSDictionary()).apply { background = white }
                value = "Jane"
            }
            // Two boxes from another app.
            for (y in listOf(520f, 200f)) d.getPage(0).annotations.add(PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE).apply {
                rectangle = PDRectangle(100f, y, 200f, 40f); page = d.getPage(0); interiorColor = white; color = PDColor(floatArrayOf(0f, 0f, 0f), PDDeviceRGB.INSTANCE)
                constructAppearances(d)
            })
            d.save(a)
        }
        val w = 595f; val h = 842f
        /** Is there something black at a place, given in points from the lower left, with everything on the page that lies on top of it? */
        fun black(f: File, page: Int, x: Float, y: Float): Boolean {
            val b = render(PdfShow.copy(f) ?: f, page, 595)
            keep(b, "over-${f.nameWithoutExtension}-$page")
            return android.graphics.Color.red(b.getPixel(x.toInt(), (b.height - y / h * b.height).toInt())) < 60
        }
        fun PDDocument.fields() = documentCatalog.acroForm?.fields.orEmpty().map { it.partialName }
        fun block(x: Float, y: Float, w1: Float = 60f, h1: Float = 20f, fill: Boolean = true) =
            LiveShape(id(), x / w, (h - y) / w, 0f, ShapeKind.BOX, w1 / w, h1 / w, 0xFF000000.toInt(), 2f / w, if (fill) 0xFF000000.toInt() else null)

        assertFalse(black(a, 1, 255f, 287f))
        val out = save(
            LiveDoc(listOf(page(0, 0, 0, null, block(200f, 540f)), page(0, 1, 0, null, block(255f, 287f), block(255f, 247f)))), mapOf(0 to a), "covered",
        )
        assertTrue("on the box", black(out, 0, 200f, 540f)); assertTrue("on the filled field", black(out, 1, 255f, 287f)); assertTrue("on the empty one", black(out, 1, 255f, 247f))
        PDDocument.load(out).use { d ->
            assertEquals("the covered field is part of the page, the see-through one is still a field", listOf("city"), d.fields())
            assertEquals("the other box is still there", 1, d.getPage(0).annotations.count { it is PDAnnotationSquareCircle })
        }
        assertTrue("its answer can still be read", "Jane" in texts(out)[1])
        // A frame around a field leaves it alone.
        val framed = save(LiveDoc(listOf(page(0, 1, 0, null, block(255f, 287f, 290f, 40f, fill = false)))), mapOf(0 to a), "framed")
        PDDocument.load(framed).use { d -> assertEquals(listOf("name", "city"), d.fields()) }

        // The tools of old.
        val drawn = File(dir, "drawn.pdf")
        PdfTools.run(AnnotateJob(a, mapOf(1 to listOf(InkMark(listOf(0.3f, 0.6f), List(2) { (h - 287f) / h }, 0xFF000000.toInt(), 0.02f, false))), drawn, null), Samples.Log())
        assertTrue("a line on the field", black(drawn, 1, 255f, 287f))
        PDDocument.load(drawn).use { d -> assertEquals(listOf("city"), d.fields()) }
        val signed = File(dir, "signed.pdf")
        val stamp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt()) }
        PdfTools.run(PdfJob.Sign(a, stamp, 1, Anchor.BOTTOM_CENTER, 2f, signed, null), Samples.Log())
        assertTrue("a signature on the field", black(signed, 1, 255f, 287f))
        assertEquals(2, Samples.pages(signed))
    }

    @Test fun theOtherToolsKeepNothingOfDeletedPages() {
        val a = Samples.report(File(dir, "o.pdf"))
        val filled = File(dir, "filled.pdf")
        PdfTools.run(FillFormJob(a, mapOf("name" to "ANSWER"), false, filled, null), Samples.Log())
        for ((name, job) in listOf<Pair<String, (File) -> PdfJob>>(
            "organize" to { o -> PdfJob.Organize(filled, listOf(2, 0), mapOf(0 to 90), o, null) }, "extract" to { o -> PdfJob.Extract(filled, "3, 1", o, null) },
        )) {
            val out = File(dir, "$name.pdf")
            PdfTools.run(job(out), Samples.Log())
            // Letters of a turned page come one per line.
            val got = texts(out).map { t -> t.filterNot { it.isWhitespace() } }
            assertEquals(name, 2, got.size); assertTrue(name, got[0].startsWith("CHARLIE") && got[1].startsWith("ALPHA"))
            val all = everything(out)
            for (w in listOf("BRAVO", "DELTA", "ANSWER")) assertFalse("$name: $w is still in the file", w in all)
        }
        val parts = PdfTools.run(PdfJob.SplitEvery(filled, 1, dir, "part", null), Samples.Log())
        assertEquals(4, parts.size)
        assertFalse("BRAVO" in everything(parts[0])); assertFalse("ANSWER" in everything(parts[0]))
        // The answer is on its own page, and it can be seen there.
        assertTrue(dark(render(parts[3], 0, 600), 0.22f, 0.63f, 0.6f, 0.67f) > 100)
        // Turning a filled form into a picture keeps the answer as well.
        val pics = PdfTools.run(PdfJob.ToImages(filled, 96, false, false, "4", dir, "pics", null), Samples.Log())
        val b = android.graphics.BitmapFactory.decodeFile(pics[0].listFiles()!!.single().path)
        assertTrue(dark(b, 0.22f, 0.63f, 0.6f, 0.67f) > 100)
    }

    @Test fun fontsHandedDownFromAboveComeAlong() {
        val f = File(dir, "inherit.pdf")
        PDDocument().use { d ->
            repeat(2) { i -> val p = PDPage(PDRectangle.A4); d.addPage(p); d.write(p, "PAGE$i") }
            // Fonts and size listed once for all pages, in the tree above them: common in older files.
            val root = d.documentCatalog.pages.cosObject
            root.setItem(COSName.RESOURCES, d.getPage(0).cosObject.getDictionaryObject(COSName.RESOURCES))
            root.setItem(COSName.MEDIA_BOX, d.getPage(0).cosObject.getDictionaryObject(COSName.MEDIA_BOX))
            for (p in d.pages) { p.cosObject.removeItem(COSName.RESOURCES); p.cosObject.removeItem(COSName.MEDIA_BOX) }
            d.save(f)
        }
        fun fonts(x: File) = PDDocument.load(x).use { d -> d.getPage(0).resources?.fontNames?.count() ?: 0 }
        // What the library does by itself: the page arrives without its fonts.
        val naive = File(dir, "naive.pdf")
        PDDocument.load(f).use { src -> PDDocument().use { dst -> dst.importPage(src.getPage(0)); dst.save(naive) } }
        assertEquals("the library alone loses the fonts", 0, fonts(naive))
        for ((name, job) in listOf<Pair<String, (File) -> PdfJob>>(
            "org" to { o -> PdfJob.Organize(f, listOf(1), emptyMap(), o, null) }, "ext" to { o -> PdfJob.Extract(f, "2", o, null) },
            "live" to { o -> LiveJob(LiveDoc(listOf(page(0, 1), page(0, 1, 90))), mapOf(0 to f), LiveOutput(), "x", null, o) },
        )) {
            val out = File(dir, "$name.pdf")
            PdfTools.run(job(out), Samples.Log())
            assertTrue("$name has its fonts", fonts(out) > 0)
            assertTrue("$name shows its text", dark(render(out, 0, 600), 0f, 0f, 1f, 1f) > 200)
        }
    }

    @Test fun theSamePageTwiceIsTwoPages() {
        val a = Samples.report(File(dir, "t.pdf"), listOf("ALPHA", "BRAVO"))
        val out = save(LiveDoc(listOf(page(0, 1, 0, null, text("First", 0.5f, 1.2f)), page(0, 1), page(0, 1, 0, null, text("Third", 0.5f, 1.2f)))), mapOf(0 to a), "twice")
        val t = texts(out)
        assertTrue("First" in t[0] && "Third" !in t[0]); assertTrue("First" !in t[1] && "Third" !in t[1] && "BRAVO" in t[1]); assertTrue("Third" in t[2] && "First" !in t[2])
        assertFalse("ALPHA" in everything(out))
    }

    @Test fun smallerAndBlackAndWhite() {
        val pic = Samples.picture(File(dir, "big.png"), 2400, 1600)
        val doc = LiveDoc(listOf(LivePage(id(), PageFrom.Picture(pic.path, 595f, 397f), marks = listOf(text("Words", 0.5f, 0.1f)))), bookmarks = emptyList())
        val same = save(doc, emptyMap(), "same"); val small = save(doc, emptyMap(), "small", LiveOutput(shrink = CompressPreset.SMALL)); val flat = save(doc, emptyMap(), "flat", LiveOutput(shrink = CompressPreset.SMALL, flatten = true)); val gray = save(doc, emptyMap(), "gray", LiveOutput(gray = true))
        assertTrue("${same.length()} → ${small.length()}", small.length() < same.length())
        assertTrue("Words" in texts(small)[0]); assertEquals("", texts(flat)[0])
        val b = render(gray, 0, 300)
        for (x in listOf(20, 150, 280)) { val c = b.getPixel(x, 100); assertTrue(kotlin.math.abs(android.graphics.Color.red(c) - android.graphics.Color.blue(c)) < 12) }
    }

    /** Someone who wants a smaller file is told when there isn't one. */
    @Test fun smallerIsNotAlwaysPossible() {
        val words = mapOf(0 to Samples.report(File(dir, "w.pdf"), form = false))
        val pages = LiveDoc(List(4) { page(0, it) })
        val pic = Samples.picture(File(dir, "big.png"), 2400, 1600)
        fun said(doc: LiveDoc, output: LiveOutput) = Samples.Log().also { save(doc, words, "o${System.nanoTime()}", output, it) }.warnings.joinToString()
        assertEquals("", said(pages, LiveOutput()))
        said(pages, LiveOutput(shrink = CompressPreset.BALANCED)).let { assertTrue(it, "no pictures inside" in it) }
        said(pages, LiveOutput(shrink = CompressPreset.SMALL, flatten = true)).let { assertTrue(it, "take more room" in it && "As it is" in it && "preset" !in it) }
        said(pages, LiveOutput(shrink = CompressPreset.SMALL, gray = true)).let { assertTrue(it, "no pictures inside" in it) }
        assertEquals("", said(pages, LiveOutput(gray = true)))
        assertEquals("", said(LiveDoc(listOf(LivePage(id(), PageFrom.Picture(pic.path, 595f, 397f)))), LiveOutput(shrink = CompressPreset.SMALL)))
    }

    @Test fun ownBookmarksAndAGoneFile() {
        val a = Samples.report(File(dir, "g.pdf"), listOf("ALPHA", "BRAVO"), form = false)
        val p1 = page(0, 0); val p2 = page(0, 1)
        val out = save(LiveDoc(listOf(p2, p1), bookmarks = listOf(LiveBookmark("To alpha", p1.id), LiveBookmark("Under it", p2.id, 1), LiveBookmark("Gone", 9999))), mapOf(0 to a), "marks")
        assertEquals(listOf(Triple("To alpha", 1, 0), Triple("Under it", 0, 1)), PdfEdits.readBookmarks(out, null).map { Triple(it.title, it.page, it.level) })
        a.delete()
        val target = File(dir, "never.pdf")
        assertTrue(runCatching { PdfTools.run(LiveJob(LiveDoc(listOf(p1)), mapOf(0 to a), LiveOutput(), "x", null, target), Samples.Log()) }.isFailure)
        assertFalse("nothing half-done is left", target.exists()); assertFalse(dir.listFiles()!!.any { "filex_tmp" in it.name })
    }
}
