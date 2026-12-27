package com.filex.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.inWidths
import com.filex.app.data.ThemeMode
import com.filex.app.ui.Screen
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.PdfLiveScreen
import com.filex.app.ui.pdf.live.SheetPlace
import com.filex.app.ui.pdf.live.Touch
import com.filex.app.ui.pdf.live.frame
import com.filex.app.ui.theme.FilexTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Live editing with real fingers, on a real screen. Every step leaves a picture to look at. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LiveUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = File(android.os.Environment.getExternalStorageDirectory(), "Download/filex-test").apply { mkdirs() }
    private lateinit var screen: Screen.PdfLive
    private val s get() = screen.session as LiveSession

    private fun show(files: List<File>, dark: Boolean = false) {
        // Nothing left over from the test before.
        File(Samples.ctx.filesDir, "live").deleteRecursively(); File(Samples.ctx.filesDir, "signatures.json").delete()
        screen = Screen.PdfLive(files.map { it.path }, dir.path)
        rule.setContent { FilexTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) { PdfLiveScreen(screen, { true }, {}, {}) } }
        if (files.isNotEmpty()) rule.waitUntil(20_000) { screen.session != null && s.loaded && s.busy == null }
        settle()
    }

    /** Lets [ms] pass, for what's on the screen (it has a clock of its own in tests) and for what works in the background. */
    private fun settle(ms: Long = 900) { rule.waitForIdle(); Thread.sleep(ms); rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    private fun shot(name: String) {
        rule.waitForIdle()
        val b: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        Samples.keep(b, "ui-$name")
    }

    private fun tool(name: String) { rule.onNodeWithText(name).performScrollTo().performClick(); settle(600) }
    private fun done() { rule.onNodeWithContentDescription("Done").performClick(); settle(600) }

    /** How the page that's shown lies on the screen, and how far down its area starts. */
    private fun sheet() = rule.onNodeWithContentDescription("Page ${s.index + 1}").fetchSemanticsNode().let { it.config[SheetPlace]() to it.positionInRoot.y }
    /** Where a place on the page (in page widths) is on the screen. */
    private fun at(x: Float, y: Float) = sheet().let { (p, top) -> p.toScreen(x, y) + Offset(0f, top) }
    private fun drag(from: Offset, to: Offset, lift: Boolean = true) = rule.onRoot().performTouchInput { down(from); for (i in 1..12) moveTo(from + (to - from) * (i / 12f), 16); if (lift) up() }
    /** The button that makes the selected thing bigger and turns it. */
    private fun sizeGrip(): Offset = sheet().let { (p, top) ->
        val d = Samples.ctx.resources.displayMetrics.density
        frame(s.selection!!, p, Touch(d, 8 * d, 400))[2] + Offset(0f, top)
    }
    private fun ids() = s.doc.pages.map { (it.from as PageFrom.Pdf).index }

    @Test fun pagesLikeAHomeScreen() {
        show(listOf(Samples.report(File(dir, "report.pdf"), listOf("ALPHA", "BRAVO", "CHARLIE", "DELTA", "ECHO"))))
        shot("01-pages")
        assertEquals(listOf(0, 1, 2, 3, 4), ids())
        // Swiping.
        rule.onRoot().performTouchInput { swipeLeft(startX = width * 0.8f, endX = width * 0.2f) }
        settle()
        assertEquals("the next page", 1, s.index)
        // Hold page 2, carry it to the right edge, wait there while the row moves on, let go. While it's held something
        // moves in every frame, so nothing is ever "idle": time only goes on when it's told to.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.5f)) }
        settle(700)
        rule.onRoot().performTouchInput { moveBy(Offset(30f, 0f)) }
        settle(500)
        shot("02-held")
        rule.onRoot().performTouchInput { for (i in 1..12) moveTo(Offset(width * (0.5f + 0.46f * i / 12f), height * 0.45f), 16) }
        settle(1100)
        shot("03-at-the-edge")
        rule.onRoot().performTouchInput { for (i in 1..6) moveTo(Offset(width * (0.96f - 0.36f * i / 6f), height * 0.45f), 16) }
        settle(300)
        rule.onRoot().performTouchInput { up() }
        settle(1200)
        rule.mainClock.autoAdvance = true
        settle(300)
        shot("04-dropped")
        val now = ids()
        assertTrue("page 2 moved to the right: $now", now.indexOf(1) >= 2)
        assertEquals("nothing lost", setOf(0, 1, 2, 3, 4), now.toSet())
        assertEquals("the moved page is the one that's shown", now.indexOf(1), s.index)
        // One step back puts it where it was.
        rule.onNodeWithContentDescription("Undo").performClick(); settle()
        assertEquals(listOf(0, 1, 2, 3, 4), ids())
        // A picture that covers most of the page doesn't get in the way: swiping over it still leads to the next page.
        val from = s.index
        rule.runOnIdle { s.put(LivePicture(s.id(), 0.5f, 0.7f, 0f, Samples.picture(File(dir, "big.png"), 300, 400).path, 0.8f, 1.33f), select = false) }
        settle()
        val big = s.page!!.marks.single()
        drag(at(0.75f, 0.7f), at(0.1f, 0.7f)); settle()
        assertEquals("swiped on", from + 1, s.index)
        assertEquals("and the picture stayed", big, s.doc.pages[from].marks.single())
        rule.onNodeWithContentDescription("Undo").performClick(); settle()
        assertEquals("undone, and shown", from, s.index)
        assertTrue(s.page!!.marks.isEmpty())
        // Turn and remove, right on the page.
        rule.onNodeWithContentDescription("Rotate page ${s.index + 1}").performClick(); settle()
        assertEquals(90, s.page!!.turn)
        shot("05-turned")
        val at = s.index
        rule.onNodeWithContentDescription("Remove page ${at + 1}").performClick(); settle()
        assertEquals(4, s.doc.pages.size)
        shot("06-removed")
        rule.onNodeWithText("Undo").performClick(); settle()
        assertEquals(5, s.doc.pages.size)
        // All pages.
        rule.onNodeWithContentDescription("Pages").performClick(); settle()
        rule.onNodeWithContentDescription("Choose page 2").performClick(); rule.onNodeWithContentDescription("Choose page 4").performClick(); settle()
        shot("07-overview")
    }

    @Test fun everyToolLeavesItsMark() {
        show(listOf(Samples.report(File(dir, "tools.pdf"))))
        // Text, typed right onto the page.
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("Hello, live!")
        settle(900)
        shot("10-typing")
        done()
        shot("11-text-selected")
        fun text() = s.page!!.marks.first() as LiveText
        val t = text()
        assertEquals("Hello, live!", t.text)
        // Dragging it: it follows the finger exactly.
        drag(at(t.cx, t.cy), at(t.cx + 0.1f, t.cy + 0.2f)); settle()
        shot("12-dragged")
        assertEquals(t.cx + 0.1f, text().cx, 0.01f); assertEquals(t.cy + 0.2f, text().cy, 0.01f)
        // Bigger, by its corner.
        val mid = at(text().cx, text().cy)
        drag(sizeGrip(), mid + (sizeGrip() - mid) * 1.5f); settle()
        assertEquals("one and a half times as large", t.size * 1.5f, text().size, t.size * 0.12f)
        assertEquals("and still level", 0f, text().turn, 0.01f)
        shot("12a-bigger")
        // Put away.
        done()
        assertEquals(null, s.selected)

        // Taken along without selecting it first. Its options wait until it's let go: nothing shifts under the finger.
        val free = text()
        drag(at(free.cx, free.cy), at(free.cx - 0.15f, free.cy + 0.1f), lift = false)
        shot("12b-carried")
        assertEquals(free.id, s.selected)
        rule.onNodeWithText("Sign").assertExists()
        rule.onRoot().performTouchInput { up() }; settle()
        assertEquals(free.cx - 0.15f, text().cx, 0.01f); assertEquals(free.cy + 0.1f, text().cy, 0.01f)
        rule.onNodeWithContentDescription("Delete Text").assertExists()
        done()

        // Held still, the finger means the page, also where something lies on it.
        val still = text()
        rule.mainClock.autoAdvance = false
        val on = at(still.cx, still.cy)
        rule.onRoot().performTouchInput { down(on) }
        settle(700)
        shot("12c-page-held-by-a-text")
        rule.onNodeWithText("Page 1").assertExists()
        rule.onRoot().performTouchInput { up() }
        settle(1200)
        rule.mainClock.autoAdvance = true
        settle(300)
        assertEquals("the text is where it was", still, text())
        assertEquals("and so is the page", listOf(0, 1, 2, 3), ids())

        // A long line goes on in the next one before it runs off the page.
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("A line that is far too long for the page goes on in the next one by itself, and then in another")
        settle()
        shot("12d-long-text")
        done()
        val long = s.selection as LiveText
        val (w, h) = LiveFonts.size(long)
        assertTrue("within the page: $w", long.cx - w / 2 >= 0f && long.cx + w / 2 <= 1f)
        assertTrue("several lines", h > 2 * long.size)
        // Writing on keeps its first line and its left edge where they are.
        rule.onNodeWithContentDescription("Change the text").performScrollTo().performClick(); settle()
        rule.onNode(hasSetTextAction()).performTextInput(". And one more sentence, long enough for a line of its own.")
        settle()
        done()
        val longer = s.selection as LiveText
        val (w2, h2) = LiveFonts.size(longer)
        assertTrue(h2 > h)
        assertEquals("the left edge", long.cx - w / 2, longer.cx - w2 / 2, 0.002f); assertEquals("the first line", long.cy - h / 2, longer.cy - h2 / 2, 0.002f)
        rule.onNodeWithContentDescription("Delete Text").performClick(); settle(600)
        assertEquals(1, s.page!!.marks.size)

        tool("Draw")
        shot("13-draw")
        val wave = List(31) { i -> at(0.2f + i * 0.02f, 0.85f + 0.05f * kotlin.math.sin(i / 3f)) }
        rule.onRoot().performTouchInput { down(wave[0]); for (i in 1..30) moveTo(wave[i], 12); up() }
        settle(400)
        val ink = s.page!!.marks.last() as LiveInk
        assertEquals("drawn where the finger was", 0.2f, ink.trail.x(0), 0.005f); assertEquals(0.85f, ink.trail.y(0), 0.005f)
        assertEquals(0.8f, ink.trail.x(ink.trail.size - 1), 0.005f)
        shot("14-drawn")
        // Wiped away and brought back.
        rule.onNodeWithText("Eraser").performClick(); settle(300)
        shot("14a-eraser")
        drag(wave[15] - Offset(0f, 60f), wave[15] + Offset(0f, 60f)); settle(400)
        assertFalse(s.page!!.marks.any { it is LiveInk })
        rule.onNodeWithContentDescription("Undo").performClick(); settle(400)
        assertTrue(s.page!!.marks.last() is LiveInk)
        done()

        tool("Highlight")
        settle(1500)
        // Along the first line of the text.
        drag(at(0.13f, 0.244f), at(0.5f, 0.244f)); settle(400)
        shot("15-highlighted")
        val band = (s.page!!.marks.last() as LiveBand).boxes.single()
        assertEquals("from the first word on", 72f / 595f, band.left, 0.01f)
        assertTrue("as far as the finger went: ${band.right}", band.right in 0.48f..0.6f)
        done()

        tool("Shapes")
        drag(at(0.3f, 1.05f), at(0.6f, 1.2f)); settle(400)
        val shape = s.page!!.marks.last() as LiveShape
        assertEquals(0.3f, shape.width, 0.01f); assertEquals(0.15f, shape.height, 0.01f); assertEquals(0.45f, shape.cx, 0.01f)
        shot("16-shape")
        done()

        tool("Redact")
        drag(at(0.2f, 0.6f), at(0.5f, 0.7f)); settle(400)
        val hide = (s.page!!.marks.last() as LiveHide).box
        assertEquals(0.2f, hide.left, 0.01f); assertEquals(0.6f, hide.top, 0.01f); assertEquals(0.5f, hide.right, 0.01f); assertEquals(0.7f, hide.bottom, 0.01f)
        shot("17-blacked-out")
        // Cancelling a tool takes back what it did, and nothing else.
        val before = s.page!!.marks.size
        rule.onNodeWithContentDescription("Cancel Redact").performClick(); settle(500)
        assertEquals(before - 1, s.page!!.marks.size)

        tool("Redact")
        rule.onNodeWithText("Words").performClick(); settle(300)
        rule.onNode(hasSetTextAction()).performTextInput("Jane Example")
        rule.onNodeWithContentDescription("Black out this word").performClick()
        rule.waitUntil(15_000) { s.searching == null && s.count("Jane Example") != null }
        settle()
        assertEquals("once on every page", 4, s.count("Jane Example"))
        shot("18-words")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        // Cropped by a corner, and undone again.
        tool("Crop")
        val high = sheet().first.map.ratio
        drag(at(0f, 0f), at(0.1f, 0.1f)); settle(400)
        shot("19-crop")
        done()
        val crop = s.page!!.crop!!
        assertEquals(0.1f, crop.left, 0.01f); assertEquals(0.1f / high, crop.top, 0.01f); assertEquals(0f, crop.right, 0.001f); assertEquals(0f, crop.bottom, 0.001f)
        shot("19a-cropped")
        rule.onNodeWithContentDescription("Undo").performClick(); settle(500)
        assertEquals(null, s.page!!.crop)
        tool("Watermark"); shot("20-watermark")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)
        tool("Numbers"); shot("21-numbers")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        tool("Sign")
        shot("22-sign")
        rule.onNodeWithText("Sign here").performTouchInput { down(center.copy(x = -250f)); for (i in 1..20) moveBy(Offset(28f, 40f * kotlin.math.cos(i.toFloat())), 12); up() }
        settle(300)
        rule.onNodeWithText("Put it on the page").performClick(); settle()
        assertTrue(s.page!!.marks.last() is LiveSign)
        shot("23-signed")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        // Save it, smaller and with a password.
        rule.onNodeWithText("Save").performClick(); settle()
        shot("24-save")
        rule.onNodeWithText("Smaller").performClick()
        rule.onNodeWithText("Protect with a password").performScrollTo().performClick(); settle(600)
        rule.onNode(hasSetTextAction() and hasText("Password")).performScrollTo().performTextInput("secret1")
        rule.onNode(hasSetTextAction() and hasText("Repeat password")).performScrollTo().performTextInput("secret1")
        settle(400)
        shot("25-save-locked")
        rule.onAllNodesWithText("Save").let { all -> all[all.fetchSemanticsNodes().size - 1].performScrollTo().assertIsEnabled().performClick() }
        rule.waitUntil(90_000) { rule.onAllNodesWithText("Keep editing").fetchSemanticsNodes().isNotEmpty() }
        settle()
        shot("26-saved")
        val made = File(android.os.Environment.getExternalStorageDirectory(), "FileX/PDF").listFiles()!!.filter { it.name.startsWith("tools_edited") }.maxBy { it.lastModified() }
        val texts = Samples.texts(made, "secret1")
        assertEquals(4, texts.size)
        assertFalse(texts.any { "Jane Example" in it })
        assertFalse("saved means nothing left to lose", s.changed)
    }

    @Test fun readingAndAnswering() {
        show(listOf(Samples.report(File(dir, "read.pdf"))))
        rule.onNodeWithContentDescription("Read").performClick(); settle(1200)
        shot("30-read")
        // Hold a word: it's selected.
        rule.onRoot().performTouchInput { down(Offset(width * 0.3f, height * 0.27f)) }
        settle(800)
        rule.onRoot().performTouchInput { moveBy(Offset(width * 0.2f, 0f), 50); up() }
        settle()
        shot("31-selected")
        rule.onNodeWithText("Mark").performClick(); settle()
        assertTrue("marked while reading", s.page!!.marks.single() is LiveBand)
        shot("31b-marked")
        rule.onNodeWithContentDescription("Find in document").performClick(); settle(600)
        shot("31c-find")
        rule.onNode(hasSetTextAction()).performTextInput("delta")
        rule.waitUntil(30_000) { rule.onAllNodesWithText("1 of 1 · page 4").fetchSemanticsNodes().isNotEmpty() }
        settle()
        shot("32-found")
        assertEquals(3, s.index)
        rule.onNodeWithContentDescription("Dark pages").performClick(); settle()
        shot("33-night")
        // The form, filled in where it is.
        rule.onNodeWithContentDescription("Edit").performClick(); settle(1200)
        assertEquals("the page that was being read", 3, s.index)
        assertTrue(s.hasForm)
        tool("Fill form")
        shot("34-form")
        val field = s.spots.values.flatten().first { it.field.name == "name" }.box.inWidths(sheet().first.map.ratio)
        val on = at((field.left + field.right) / 2, (field.top + field.bottom) / 2)
        rule.onRoot().performTouchInput { down(on); up() }
        settle(600)
        rule.onNode(hasSetTextAction()).performTextInput("Ada Lovelace")
        settle()
        shot("35-form-tapped")
        rule.onNodeWithText("Done").performClick()
        // The answer is drawn into the page a moment later.
        settle(2500)
        shot("36-form-filled")
        assertEquals("Ada Lovelace", s.doc.form.values.single())
        if (s.tool != null) done()
        // Back to reading: what was searched for is still there, and nothing jumps.
        rule.onNodeWithContentDescription("Read").performClick(); settle(1500)
        rule.waitUntil(30_000) { rule.onAllNodesWithText("1 of 1 · page 4").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(3, s.index)
        shot("36a-back-to-reading")
        // Only the text.
        rule.onNodeWithText("Save").performClick(); settle()
        rule.onNodeWithText("Only the text").performClick(); settle(300)
        shot("37-save-text")
        rule.onAllNodesWithText("Save").let { all -> all[all.fetchSemanticsNodes().size - 1].performScrollTo().performClick() }
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Keep editing").fetchSemanticsNodes().isNotEmpty() }
        settle()
        shot("38-text-saved")
        val made = File(android.os.Environment.getExternalStorageDirectory(), "FileX/PDF").listFiles()!!.filter { it.name.startsWith("read_edited") && it.extension == "txt" }.maxBy { it.lastModified() }.readText()
        for (word in listOf("ALPHA", "BRAVO", "CHARLIE", "DELTA", "Jane Example")) assertTrue(word, word in made)
        assertTrue("text alone doesn't count as saved", s.changed)
    }

    @Test fun startingWithNothingAndInTheDark() {
        show(emptyList(), dark = true)
        shot("40-start")
        rule.onNodeWithText("Empty page").performClick(); settle()
        assertEquals(1, s.doc.pages.size)
        shot("41-empty")
        tool("Add")
        shot("42-add")
    }
}
