package com.filex.app

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.FieldKey
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfTools
import com.filex.app.ui.pdf.live.LiveView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Live editing where it gets less ordinary: passwords, unfinished work, many pages, several files, other screens. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LiveMoreTest : LiveUi() {
    private fun button(name: String) = rule.onNodeWithContentDescription(name).performClick().also { settle() }
    private fun press(text: String) = rule.onNodeWithText(text).performClick().also { settle() }

    @Test fun aProtectedFileStaysProtected() {
        val plain = Samples.report(File(dir, "plain.pdf"), form = false); val f = File(dir, "locked.pdf")
        PDDocument.load(plain).use { d -> PdfTools.lock(d, LiveLock("open sesame")); d.save(f) }
        plain.delete()
        fun copies() = Samples.ctx.cacheDir.list().orEmpty().filter { it.startsWith("filex_") }
        copies().forEach { File(Samples.ctx.cacheDir, it).delete() }
        show(listOf(f), wait = false)
        rule.waitUntil(20_000) { s.ask != null }; settle()
        shot("50-password")
        fun give(word: String) { rule.onNode(hasSetTextAction()).performTextInput(word); rule.onNodeWithText("Open").performClick() }
        give("wrong")
        rule.waitUntil(20_000) { s.ask?.wrong == true }; settle()
        shot("51-wrong-password")
        rule.onNodeWithText("Wrong password").assertExists()
        give("open sesame")
        rule.waitUntil(20_000) { s.loaded && s.busy == null }; settle()
        button("Rotate page 1")
        press("Save")
        shot("52-save-protected")
        rule.onNodeWithText("same password as the original", substring = true).assertExists()
        val made = save("locked_edited")
        assertTrue("it still asks for the password", runCatching { PDDocument.load(made).close() }.isFailure)
        PDDocument.load(made, "open sesame").use { assertEquals(4, it.numberOfPages); assertEquals(90, it.getPage(0).rotation) }
        assertTrue("open copies are only there while it's needed: ${copies()}", copies().isNotEmpty())
        shut()
        assertEquals("none is left behind", emptyList<String>(), copies())
    }

    /** A PDF from the vault: its readable copy is wiped as soon as filex is left, also in the middle of the work. */
    @Test fun aFileThatIsWipedMeanwhile() {
        val there = File((Samples.ctx.applicationContext as FilexApp).graph.vault.viewDir(), "test")
        /** Readable copies outside that folder, which the vault doesn't wipe. */
        fun left() = Samples.ctx.cacheDir.list().orEmpty().filter { it.startsWith("filex_") } + File(Samples.ctx.filesDir, "live").walk().filter { it.name == "draft.json" || it.extension == "pdf" }.map { it.path }
        Samples.ctx.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("filex_") }.forEach { it.delete() }
        // Once with a form, whose pages are shown from a copy of their own, and once as it is.
        for (form in listOf(true, false)) {
            there.mkdirs()
            val f = Samples.report(File(there, "wiped.pdf"), form = form)
            show(listOf(f), folder = there)
            button("Rotate page 1")
            there.deleteRecursively()
            assertFalse(f.exists())
            rule.runOnUiThread {
                if (form) s.answer(FieldKey(s.sources[0].id, "name"), "Ada Lovelace") else s.edit { it.copy(words = listOf("Jane Example")) }
            }
            settle(2500)
            if (!form) rule.waitUntil(30_000) { s.hidden["Jane Example"].orEmpty().size == 4 }
            assertEquals(emptyList<String>(), left())
            press("Save")
            val made = save("wiped_edited")
            PDDocument.load(made).use { d ->
                assertEquals(4, d.numberOfPages); assertEquals(if (form) 90 else 0, d.getPage(0).rotation)
                if (form) assertEquals("Ada Lovelace", d.documentCatalog.acroForm.getField("name").valueAsString)
            }
            if (!form) assertFalse("Jane" in Samples.texts(made).joinToString())
            press("Keep editing")
            shut()
            // Nothing of it is kept.
            rule.waitUntil(10_000) { File(Samples.ctx.filesDir, "live").listFiles().orEmpty().isEmpty() }
            assertEquals(emptyList<String>(), left())
            assertEquals("nor next to where it was", emptyList<File>(), there.walk().filter { it.isFile }.toList())
        }
    }

    @Test fun goingOnWhereItWasLeft() {
        val f = Samples.report(File(dir, "later.pdf"))
        show(listOf(f))
        button("Rotate page 1"); settle(1500)
        shut()
        // Opened again: it's asked about first.
        show(listOf(f), keep = true, wait = false)
        rule.waitUntil(20_000) { s.again != null }; settle()
        shot("53-go-on")
        // It's on the page under the question as well.
        rule.onAllNodesWithText("Go on").onLast().performClick()
        rule.waitUntil(20_000) { s.loaded && s.busy == null }; settle()
        assertEquals(90, s.doc.pages[0].turn); assertTrue(s.changed)
        shut()
        // Without a file: it's offered on the first page.
        show(emptyList(), keep = true); settle(1200)
        shot("54-start-with-unfinished-work")
        rule.onNodeWithText("later").assertExists()
        rule.onNodeWithText("Go on").performClick()
        rule.waitUntil(20_000) { s.loaded && s.busy == null }; settle()
        // Leaving asks, and "Discard" means it.
        button("Back")
        shot("55-leaving")
        assertFalse(closed)
        press("Discard"); settle(1200)
        assertTrue(closed)
        assertEquals("nothing is kept", emptyList<String>(), File(Samples.ctx.filesDir, "live").list().orEmpty().toList())
    }

    /** A PDF from another app is only a copy in the cache: unsaved work on it survives all the same, and is offered when it's opened again. */
    @Test fun goingOnWithAFileFromAnotherApp() {
        val cache = File(Samples.ctx.cacheDir, "incoming")
        fun copy(name: String) = File(cache, "$name/mail.pdf").apply { parentFile!!.mkdirs() }
        val f = Samples.report(copy("1")); val inside = f.readBytes()
        show(listOf(f), folder = cache)
        button("Rotate page 1"); settle(1500)
        shut()
        cache.deleteRecursively()
        val again = copy("2").apply { writeBytes(inside); setLastModified(1_600_000_000_000) }
        show(listOf(again), keep = true, wait = false, folder = cache)
        rule.waitUntil(20_000) { s.again != null }; settle()
        rule.onAllNodesWithText("Go on").onLast().performClick()
        rule.waitUntil(20_000) { s.loaded && s.busy == null }; settle()
        assertEquals(90, s.doc.pages[0].turn)
        cache.deleteRecursively()
        press("Save")
        PDDocument.load(save("mail_edited")).use { assertEquals(4, it.numberOfPages); assertEquals(90, it.getPage(0).rotation) }
        press("Keep editing")
        shut()
        rule.waitUntil(10_000) { File(Samples.ctx.filesDir, "live").listFiles().orEmpty().isEmpty() }
    }

    @Test fun onATurnedAndCroppedPage() {
        show(listOf(Samples.report(File(dir, "turned.pdf"))))
        button("Rotate page 1")
        tool("Crop")
        sheet().let { (p, top) -> val c = Offset(p.left, p.top + top); drag(c, c + Offset(p.width * 0.1f, p.height * 0.2f)) }; settle(400)
        done()
        // What's seen on the left of a page turned to the right is its lower edge, and what's seen at the top its left one.
        val c = s.page!!.crop!!
        assertEquals("lower edge", 0.1f, c.bottom, 0.01f); assertEquals("left edge", 0.2f, c.left, 0.01f); assertEquals(0f, c.top + c.right, 0.002f)
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("Level")
        settle()
        done()
        fun text() = s.page!!.marks.single() as LiveText
        assertEquals("level, as the page is seen", -90f, text().turn, 0.1f)
        val from = at(text().cx, text().cy); val by = Offset(90f, 60f)
        drag(from, from + by); settle()
        val now = at(text().cx, text().cy)
        assertEquals("under the finger", from.x + by.x, now.x, 3f); assertEquals(from.y + by.y, now.y, 3f)
        shot("56-turned-and-cropped")
        done()
        press("Save")
        val made = save("turned_edited")
        Samples.keep(Samples.render(made, 0, 900), "ui-56a-as-saved")
    }

    @Test fun allPagesAtOnce() {
        show(listOf(Samples.report(File(dir, "grid.pdf"), listOf("ALPHA", "BRAVO", "CHARLIE", "DELTA", "ECHO"))))
        button("Pages")
        button("Choose page 2"); button("Choose page 4")
        press("Rotate")
        assertEquals(listOf(0, 90, 0, 90, 0), s.doc.pages.map { it.turn })
        press("Copy")
        assertEquals(listOf(0, 1, 1, 2, 3, 3, 4), ids())
        shot("57-copied")
        undo()
        assertEquals(listOf(0, 1, 2, 3, 4), ids())
        // Only these two, as a PDF of their own; the document itself isn't saved by that.
        press("Save as PDF")
        shot("57a-save-two")
        rule.onNodeWithText("Save 2 pages").assertExists()
        val two = save("grid_pages")
        assertEquals(listOf("BRAVO", "DELTA"), Samples.texts(two).map { t -> t.filterNot { it.isWhitespace() }.take(5) })
        assertTrue(s.changed)
        press("Keep editing")
        press("Remove")
        assertEquals(listOf(0, 2, 4), ids())
        rule.onNodeWithText("Undo").performClick(); settle()
        assertEquals(listOf(0, 1, 2, 3, 4), ids())
        // Held and carried: the first page to the place of the third.
        fun middle(n: Int) = rule.onNodeWithContentDescription("Page $n").fetchSemanticsNode().boundsInRoot.center
        val a = middle(1); val b = middle(3)
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(a) }
        settle(800)
        rule.onRoot().performTouchInput { for (i in 1..20) moveTo(a + (b - a) * (i / 20f), 25) }
        settle(700)
        shot("58-carried-in-the-overview")
        rule.onRoot().performTouchInput { up() }
        settle(1000)
        rule.mainClock.autoAdvance = true
        settle(400)
        assertEquals(listOf(1, 2, 0, 3, 4), ids())
        undo()
        assertEquals("one step back", listOf(0, 1, 2, 3, 4), ids())
        // A tap opens a page.
        button("Page 5")
        assertEquals(LiveView.EDIT, s.view); assertEquals(4, s.index)
    }

    @Test fun severalFilesBecomeOne() {
        val own = File(dir, "add").apply { deleteRecursively(); mkdirs() }
        val a = Samples.report(File(own, "first.pdf"), listOf("ALPHA", "BRAVO")); Samples.report(File(own, "second.pdf"), listOf("ECHO", "FOXTROT"), form = false)
        Samples.picture(File(own, "photo.jpg"))
        show(listOf(a), folder = own)
        tool("Add")
        press("Another PDF"); settle(1500)
        shot("59-picker")
        rule.onNodeWithText("second.pdf").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.waitUntil(20_000) { s.doc.pages.size == 4 && s.busy == null }; settle()
        assertEquals("after the page that was shown", listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1), s.doc.pages.map { (it.from as PageFrom.Pdf).let { f -> f.source to f.index } })
        assertEquals("the first new page is shown", 1, s.index)
        shot("59a-added")
        tool("Picture"); settle(1500)
        rule.onNodeWithText("photo.jpg").performClick()
        rule.waitUntil(20_000) { s.page!!.marks.isNotEmpty() }; settle()
        assertTrue(s.selection is LivePicture)
        shot("59b-picture")
        done()
        tool("Header")
        shot("59c-header")
        rule.onNodeWithText("At the top").performTextInput("{file}, page {n} of {total}"); settle()
        shot("59d-header-typed")
        done()
        press("Save")
        val made = save("first_edited")
        val t = Samples.texts(made)
        assertEquals(4, t.size)
        for ((i, w) in listOf("ALPHA", "ECHO", "FOXTROT", "BRAVO").withIndex()) { assertTrue("$i: ${t[i]}", w in t[i]); assertTrue("first, page ${i + 1} of 4" in t[i]) }
        Samples.keep(Samples.render(made, 1, 900), "ui-59e-as-saved")
        // Pictures alone make a document as well.
        shut()
        show(listOf(File(own, "photo.jpg"), Samples.picture(File(own, "tall.png"), 500, 900)))
        assertEquals(2, s.doc.pages.size); assertTrue("not saved anywhere yet", s.changed)
        shot("59f-pictures")
        press("Save")
        assertEquals(2, Samples.pages(save("photo")))
    }

    @Test fun asPictures() {
        show(listOf(Samples.report(File(dir, "show.pdf"), listOf("ALPHA", "BRAVO"), form = false)))
        button("Rotate page 1")
        press("Save")
        options()
        press("JPG")
        rule.onNodeWithText("Black and white").performScrollTo().performClick(); settle(300)
        shot("63-save-pictures")
        val made = save("show_edited", "")
        shot("64-pictures-saved")
        val files = made.listFiles()!!.sorted()
        assertEquals("one for every page", 2, files.size)
        val (a, b) = files.map { BitmapFactory.decodeFile(it.path) }
        assertTrue("turned: ${a.width} × ${a.height}", a.width > a.height); assertTrue("upright: ${b.width} × ${b.height}", b.height > b.width)
        assertEquals("200 dots per inch", 1653f, b.width.toFloat(), 3f)
        // The light blue field is grey now.
        val c = b.getPixel(b.width / 4, b.height * 452 / 842)
        assertEquals(Color.red(c).toFloat(), Color.blue(c).toFloat(), 3f); assertTrue(Color.red(c) in 200..245)
        assertTrue("pictures alone don't count as saved", s.changed)
    }

    @Test fun manyPages() {
        val f = Samples.many(File(dir, "many.pdf"), 400)
        val from = SystemClock.elapsedRealtime()
        show(listOf(f), wait = false)
        rule.waitUntil(30_000) { s.loaded && s.busy == null }
        val opened = SystemClock.elapsedRealtime() - from
        settle()
        button("Pages")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(396); settle(1500)
        shot("60-overview-of-many")
        button("Page 398"); settle()
        assertEquals(397, s.index); assertEquals(LiveView.EDIT, s.view)
        shot("61-page-398")
        button("Remove page 398")
        assertEquals(399, s.doc.pages.size); assertEquals(397, s.index)
        button("Read"); settle(1200)
        assertEquals("reading goes on where one is", 397, s.index)
        shot("62-reading-398")
        press("Save")
        val t = SystemClock.elapsedRealtime()
        val made = save("many_edited")
        val m = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
        File(Samples.shots, "many.txt").writeText("400 pages opened in $opened ms, saved in ${SystemClock.elapsedRealtime() - t} ms, ${m.totalPss / 1024} MB in use\n")
        assertEquals(399, Samples.pages(made))
    }

    @Test fun onItsSide() {
        phone(side = true)
        show(listOf(Samples.report(File(dir, "side.pdf"))))
        shot("70-side-edit")
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("On its side"); settle()
        shot("71-side-typing")
        done()
        shot("72-side-selected")
        done()
        tool("Highlight"); shot("73-side-highlight"); done()
        tool("Numbers"); shot("73a-side-numbers"); done()
        button("Pages"); shot("74-side-pages"); button("Back")
        button("Read"); settle(); shot("75-side-read")
        press("Save"); shot("76-side-save"); options(); shot("76a-side-save-options")
    }

    @Test fun withLargeLetters() {
        phone(letters = 1.6f)
        show(emptyList()); shot("80-large-start")
        shut()
        show(listOf(Samples.report(File(dir, "large.pdf"))))
        shot("81-large-edit")
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("Large"); settle()
        shot("82-large-typing")
        done()
        shot("83-large-selected")
        done()
        for ((name, n) in listOf("Highlight" to 84, "Redact" to 85, "Watermark" to 86, "Numbers" to 87, "Header" to 88, "Enhance" to 88)) { tool(name); shot("$n-large-${name.lowercase()}"); done() }
        press("More"); shot("88a-large-more"); press("Shapes"); shot("88b-large-shapes"); done()
        tool("Add"); shot("89-large-add"); press("Empty page")
        button("Pages"); button("Choose page 1"); shot("90-large-pages"); button("Back"); button("Back")
        button("Read"); settle(); button("Find in document"); settle(); shot("91-large-find")
        press("Save"); shot("92-large-save"); options()
        rule.onNodeWithText("Protect with a password").performScrollTo().performClick(); settle(); shot("93-large-save-more")
    }
}
