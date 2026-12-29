package com.filex.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.inWidths
import com.filex.app.ui.pdf.live.LiveView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Live editing with real fingers, on a real screen. Every step leaves a picture to look at. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LiveUiTest : LiveUi() {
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
        shot("07-overview")
        rule.onNodeWithContentDescription("Choose page 2").performClick(); rule.onNodeWithContentDescription("Choose page 4").performClick(); settle()
        shot("07a-chosen")
        rule.onNodeWithText("2 of 5 chosen").assertExists()
        // The way back: first nothing is chosen any more, then it's the page again, not out of the document.
        rule.onNodeWithContentDescription("Back").performClick(); settle()
        assertEquals(LiveView.PAGES, s.view); assertTrue(s.chosen.isEmpty())
        rule.onNodeWithContentDescription("Choose all pages").performClick(); settle(400)
        assertEquals(5, s.chosen.size)
        rule.onNodeWithContentDescription("Choose none").performClick(); settle(400)
        rule.onNodeWithContentDescription("Back").performClick(); settle()
        assertEquals(LiveView.EDIT, s.view); assertFalse(closed)
        // The same from reading, however often one went to and fro.
        repeat(2) { rule.onNodeWithContentDescription("Read").performClick(); settle(); rule.onNodeWithContentDescription("Edit").performClick(); settle() }
        rule.onNodeWithContentDescription("Read").performClick(); settle()
        rule.onNodeWithContentDescription("Back").performClick(); settle()
        assertEquals(LiveView.EDIT, s.view)
        rule.onNodeWithContentDescription("Back").performClick(); settle()
        rule.onNodeWithText("Save your changes?").assertExists()
    }

    /** Holds the page in the middle and takes it along to [stops] (parts of the width), waiting [wait] at each of them. */
    private fun carry(vararg stops: Float, wait: Long = 4000, look: () -> Unit = {}) {
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.45f)) }
        settle(900)
        var x = 0.5f
        for (to in stops) {
            val from = x
            rule.onRoot().performTouchInput { for (i in 1..10) moveTo(Offset(width * (from + (to - from) * i / 10f), height * 0.45f), 16) }
            x = to
            settle(wait)
        }
        look()
        rule.onRoot().performTouchInput { up() }
        settle(1500)
        rule.mainClock.autoAdvance = true
        settle(300)
    }

    /** The place that's kept free is really there to be seen, right under the finger. */
    private fun placeUnder(x: Float, page: Int) {
        val all = rule.onRoot().fetchSemanticsNode().size.width
        val b = rule.onNodeWithContentDescription("Page $page").fetchSemanticsNode().let { it.positionInRoot.x to it.positionInRoot.x + it.size.width }
        assertTrue("the free place (${b.first}..${b.second}) is under the finger at ${all * x} of $all", b.first <= all * x && b.second >= all * x && b.first >= -2 && b.second <= all + 2)
    }

    @Test fun carriedToTheVeryEnd() {
        show(listOf(Samples.many(File(dir, "six.pdf"), 6)))
        carry(0.95f) { shot("08-at-the-end"); placeUnder(0.95f, 6) }
        shot("09-dropped-at-the-end")
        assertEquals("the first page is the last one now", listOf(1, 2, 3, 4, 5, 0), ids())
        assertEquals("and it's shown", 5, s.index)
        // And all the way back.
        carry(0.05f) { shot("10-at-the-start"); placeUnder(0.05f, 1) }
        assertEquals(listOf(0, 1, 2, 3, 4, 5), ids())
        // At the end the finger may wander off the edge again.
        carry(0.95f, 0.7f, wait = 3000) { placeUnder(0.7f, 6) }
        assertEquals(listOf(1, 2, 3, 4, 5, 0), ids())
    }

    @Test fun carriedInAHurry() {
        show(listOf(Samples.many(File(dir, "two.pdf"), 2)))
        // Let go while the pages are still moving.
        carry(0.95f, wait = 0)
        assertEquals(listOf(1, 0), ids())
        // Held at its side and let go again: it stays where it is.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(Offset(width * 0.18f, height * 0.45f)) }
        settle(1800)
        rule.onRoot().performTouchInput { up() }
        settle(1500)
        rule.mainClock.autoAdvance = true
        settle(300)
        assertEquals("only held, not carried", listOf(1, 0), ids())
    }

    @Test fun dimPhotosAndWatermarks() {
        val dim = Samples.dimSheet(File(dir, "dim.jpg"))
        val f = Samples.scans(File(dir, "scans.pdf"), dim)
        // In front of the photos a cover without any.
        PDDocument.load(f).use { d -> Samples.cover(d).let { p -> d.pages.remove(p); d.pages.insertBefore(p, d.getPage(0)) }; d.save(f) }
        show(listOf(f))
        fun looks() = s.doc.pages.map { it.tone?.kind }
        /** The page as it's on the screen now, without the arrows at its sides. */
        fun seen(): Bitmap { settle(700); return sheet().let { (at, top) -> shot().let { Bitmap.createBitmap(it, (at.left + at.width * 0.14f).toInt(), (at.top + top).toInt() + 4, (at.width * 0.72f).toInt(), at.height.toInt() - 8) } } }
        rule.waitUntil(30_000) { s.doc.pages.all { s.renderer.photos(it.from) != null } }
        shot("11-cover")
        assertTrue("it has colours", Samples.color(seen()) > 150)
        rule.onNodeWithContentDescription("Enhance page 1").performClick(); settle()
        shot("11a-enhance-cover")
        assertEquals("only opening it changes nothing", listOf(null, null, null, null), looks())
        rule.onNodeWithText("Brighten").assertIsNotEnabled(); rule.onNodeWithText("Clean paper").assertIsNotEnabled()
        rule.onNodeWithText("Black & white").performClick(); settle()
        shot("11b-cover-black-and-white")
        assertEquals(listOf(Tone.INK, null, null, null), looks())
        seen().let { b -> assertTrue("colour left on the cover: ${Samples.color(b)}", Samples.color(b) <= 6); assertTrue("it's all still there", Samples.dark(b, 0f, 0f, 1f, 1f, 140) > 2000) }
        // The slider brings some of the colours back.
        rule.onNodeWithContentDescription("Strength").performTouchInput { click(Offset(width * 0.3f, height / 2f)) }; settle()
        assertTrue("${s.page!!.tone}", s.page!!.tone!!.strength < 0.6f)
        assertTrue(Samples.color(seen()) > 30)
        // All pages at once, those that come later as well.
        rule.onNodeWithText("Black & white").performClick(); settle(400)
        rule.onNodeWithText("All pages").performClick(); settle()
        assertEquals(List(4) { Tone.INK }, looks())
        shot("14b-all-pages")
        rule.onNodeWithContentDescription("Next page").performClick(); settle()
        shot("14-ink")
        seen().let { b -> assertTrue("colour left on the photo: ${Samples.color(b)}", Samples.color(b) <= 6) }
        rule.onNodeWithText("Clean paper").performClick(); settle(); shot("13-paper")
        assertEquals("still all of them", List(4) { Tone.PAPER }, looks())
        // This page only.
        rule.onNodeWithText("This page").performClick(); settle(400)
        rule.onNodeWithText("Brighten").performClick(); settle(); shot("12-brighten")
        assertEquals(listOf(Tone.PAPER, Tone.BRIGHT, Tone.PAPER, Tone.PAPER), looks())
        rule.onNodeWithText("Original").performClick(); settle(); shot("12b-original")
        assertEquals(listOf(Tone.PAPER, null, Tone.PAPER, Tone.PAPER), looks())
        done()
        undo()
        assertEquals("one step back", Tone.BRIGHT, looks()[1])
        // On one page only, then on the ones that are typed in.
        tool("Watermark"); shot("15-watermark")
        rule.onNodeWithText("Look").performClick(); settle(400); shot("15a-watermark-look")
        rule.onNodeWithText("Pages").performClick(); settle(400)
        rule.onNodeWithText("This one").performClick(); settle(); shot("15b-watermark-one")
        assertEquals("2", s.doc.watermark?.pages)
        rule.onNodeWithText("Choose").performClick(); settle(); shot("16-watermark-choose")
        rule.onNodeWithText("All").performClick(); settle()
        assertEquals("", s.doc.watermark?.pages)
        // Taken off again, and brought back.
        rule.onNodeWithContentDescription("Remove from all pages").performClick(); settle()
        assertEquals(null, s.doc.watermark); assertEquals(null, s.tool)
        shot("16a-watermark-removed")
        undo()
        assertEquals("CONFIDENTIAL", s.doc.watermark?.text)
        // As large as it gets.
        rule.runOnIdle { s.edit { it.copy(lines = com.filex.app.core.pdf.LiveLines("Invoice 2026", 1, "A footer that's far too long for one line in letters of this size", 1, 72f)) } }
        tool("Header"); shot("17-large-header")
        rule.onNodeWithText("Look").performClick(); settle(400); shot("17a-header-look"); done()
    }

    @Test fun pageNumbersGoWhereTheyShould() {
        show(listOf(Samples.many(File(dir, "four.pdf"), 4)))
        fun on(i: Int) = s.map(s.doc.pages[i]).let { com.filex.app.core.pdf.LiveLayers.number(s.doc, i, it.width, it.height)!! }
        tool("Numbers")
        val stick = rule.onNodeWithContentDescription("Move the page number")
        val first = on(0)
        // A tap on a side is one small step, on all pages.
        stick.performTouchInput { click(Offset(width * 0.88f, height / 2f)) }; settle()
        assertTrue("a step to the right", on(0).cx > first.cx && on(0).cx < first.cx + 0.02f)
        assertEquals("on every page", on(0).cx, on(3).cx, 0.001f); assertEquals(first.cy, on(0).cy, 0.001f)
        // Pushed up and held: it runs.
        rule.mainClock.autoAdvance = false
        stick.performTouchInput { down(center); moveTo(Offset(width / 2f, height * 0.1f)) }
        settle(1000)
        stick.performTouchInput { up() }
        settle(600)
        rule.mainClock.autoAdvance = true
        settle(300)
        shot("18-numbers-moved")
        val all = on(0)
        assertTrue("well up the page: ${first.cy} to ${all.cy}", all.cy < first.cy - 0.1f)
        assertEquals("straight up", s.doc.numbers!!.at!!.x, (first.cx + 0.004f), 0.003f)
        assertEquals(all.cy, on(2).cy, 0.001f)
        // This page only, by dragging the number itself.
        rule.onNodeWithText("This page").performClick(); settle(400)
        drag(at(all.cx, all.cy), at(all.cx - 0.25f, all.cy + 0.2f)); settle()
        shot("19-number-of-its-own")
        assertTrue("moved: ${on(0).cx}", on(0).cx < all.cx - 0.2f)
        assertEquals("the others stay", all.cx, on(1).cx, 0.001f); assertEquals(all.cy, on(1).cy, 0.001f)
        // The next page is moved together with all others again; the one with its own place stays.
        val own = on(0)
        rule.onNodeWithContentDescription("Next page").performClick(); settle()
        rule.onNodeWithContentDescription("Move the page number").performTouchInput { click(Offset(width * 0.12f, height / 2f)) }; settle()
        assertTrue(on(1).cx < all.cx && on(3).cx < all.cx); assertEquals(own, on(0))
        // Back with the others.
        rule.onNodeWithContentDescription("Previous page").performClick(); settle()
        rule.onNodeWithText("All pages").performClick(); settle()
        assertEquals(on(1).cx, on(0).cx, 0.001f)
        undo()
        assertEquals(own, on(0))
        // To one of the usual places: this one alone, then all of them.
        rule.onNodeWithContentDescription("Top right").performClick(); settle()
        assertTrue("${on(0)}", on(0).cx > 0.7f && on(0).cy < 0.2f); assertTrue(on(2).cx < 0.6f)
        shot("19b-number-top-right")
        rule.onNodeWithText("All pages").performClick(); settle(400)
        rule.onNodeWithContentDescription("Bottom left").performClick(); settle()
        for (i in 0..3) assertTrue("${on(i)}", on(i).cx < 0.3f && on(i).cy > 1.2f)
        rule.onNodeWithText("Style").performClick(); settle(400)
        rule.onNode(androidx.compose.ui.test.hasText("Page 1 of 4") and androidx.compose.ui.test.hasClickAction()).performClick(); settle(400)
        assertEquals("Page {n} of {total}", s.doc.numbers!!.format)
        shot("19c-number-style")
        done()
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
        rule.onNodeWithContentDescription("Change the text").performClick(); settle()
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
        // Wiped away and brought back. The page stays where it is when going from the pen to the eraser.
        val before0 = sheet().first
        rule.onNodeWithText("Eraser").performClick(); settle(600)
        assertEquals(before0.width, sheet().first.width, 1f); assertEquals(before0.top, sheet().first.top, 1f)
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
        // What there is besides its style: colours, and the same for everything on a page.
        rule.runOnIdle { s.selected = s.page!!.marks.first { it is LiveText }.id }; settle()
        shot("20-text-style")
        rule.onNodeWithText("Colour").performClick(); settle(400)
        rule.onNodeWithText("Background").performClick(); settle(400)
        shot("20a-text-colours")
        rule.onNodeWithText("More").performClick(); settle(900)
        shot("20b-text-more")
        val alone = s.doc.pages.map { it.marks.size }
        rule.onNodeWithText("On every page").performClick(); settle()
        assertEquals(alone.mapIndexed { i, n -> if (i == s.index) n else n + 1 }, s.doc.pages.map { it.marks.size })
        undo(); done()
        // All there is behind "More".
        rule.onNodeWithText("More").performClick(); settle()
        shot("21-more")
        rule.onNodeWithText("Numbers").performClick(); settle()
        shot("21a-numbers")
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
        options()
        shot("24a-save-options")
        rule.onNodeWithText("Smaller").performClick()
        rule.onNodeWithText("Protect with a password").performScrollTo().performClick(); settle(600)
        rule.onNode(hasSetTextAction() and hasText("Password")).performScrollTo().performTextInput("secret1")
        rule.onNode(hasSetTextAction() and hasText("Repeat password")).performScrollTo().performTextInput("secret1")
        settle(400)
        shot("25-save-locked")
        val made = save("tools_edited")
        shot("26-saved")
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
        val word = rule.onNodeWithContentDescription("Page 1").fetchSemanticsNode().let { it.positionInRoot + Offset(it.size.width * 0.25f, it.size.width * 0.244f) }
        rule.onRoot().performTouchInput { down(word) }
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
        // Back to reading: what was searched for is still there, what was just written is found too, and nothing jumps.
        tool("Text")
        rule.onNode(hasSetTextAction()).performTextInput("Delta, once more"); settle()
        done(); done()
        rule.onNodeWithContentDescription("Read").performClick(); settle(1500)
        rule.waitUntil(30_000) { rule.onAllNodesWithText("1 of 2 · page 4").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(3, s.index)
        shot("36a-back-to-reading")
        // Only the text.
        rule.onNodeWithText("Save").performClick(); settle()
        options()
        // Not the tool of that name below the page.
        rule.onAllNodesWithText("Text").onLast().performClick(); settle(300)
        shot("37-save-text")
        val made = save("read_edited", "txt").readText()
        shot("38-text-saved")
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
