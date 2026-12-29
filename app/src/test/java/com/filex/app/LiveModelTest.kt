package com.filex.app

import com.filex.app.core.pdf.Affine
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.Face
import com.filex.app.core.pdf.FieldKey
import com.filex.app.core.pdf.FileLook
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveBookmark
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveDraft
import com.filex.app.core.pdf.LiveFile
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveHistory
import com.filex.app.core.pdf.LiveInfo
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveJson
import com.filex.app.core.pdf.LiveLines
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LiveNumbers
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LivePen
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveShapes
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveTexts
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.LiveLayers
import com.filex.app.core.pdf.PhotoLight
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.SheetMap
import com.filex.app.core.pdf.Trail
import com.filex.app.core.pdf.WatermarkSpec
import com.filex.app.core.pdf.afterTurn
import com.filex.app.core.pdf.beforeTurn
import com.filex.app.core.pdf.covers
import com.filex.app.core.pdf.hits
import com.filex.app.core.pdf.moved
import com.filex.app.core.pdf.onPage
import com.filex.app.core.pdf.reach
import com.filex.app.core.pdf.scaled
import com.filex.app.core.pdf.whereChanged
import com.filex.app.ui.pdf.live.inkOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Live editing's document, geometry and undo. */
class LiveModelTest {
    private var last = 100L
    private fun next() = ++last
    private fun pages(n: Int) = LiveDoc(List(n) { LivePage(it + 1L, PageFrom.Pdf(0, it)) })
    private fun LiveDoc.ids() = pages.map { it.id }
    private val none: (LiveText) -> Pair<Float, Float> = { 0.2f to 0.05f }
    private fun near(a: Float, b: Float, by: Float = 1e-3f) = assertTrue("$a is not $b", abs(a - b) <= by)

    // ---- geometry

    @Test fun transformationsGoBackAndForth() {
        val m = Affine.move(3f, -2f).then(Affine.turn(37f)).then(Affine.scale(2.5f)).then(Affine.move(-1f, 8f))
        val back = m.inverse()
        for ((x, y) in listOf(0f to 0f, 1f to 0f, -4f to 7.5f)) { near(back.x(m.x(x, y), m.y(x, y)), x); near(back.y(m.x(x, y), m.y(x, y)), y) }
        // Clockwise, as seen with y running down: what points right points down afterwards.
        val q = Affine.turn(90f)
        near(q.x(1f, 0f), 0f); near(q.y(1f, 0f), 1f)
    }

    @Test fun aTurnedPageHasItsCornersWhereTheyBelong() {
        val r = 842f / 595f
        // Where the page's own top left corner ends up.
        for ((turn, corner) in mapOf(0 to (0f to 0f), 90 to (842f to 0f), 180 to (595f to 842f), 270 to (0f to 595f))) {
            val m = SheetMap(595f, 842f, turn)
            near(m.toShown.x(0f, 0f), corner.first, 0.01f); near(m.toShown.y(0f, 0f), corner.second, 0.01f)
            near(m.width, if (turn % 180 == 0) 595f else 842f); near(m.height, if (turn % 180 == 0) 842f else 595f)
            // Back from the screen to the page.
            near(m.toPage.x(m.toShown.x(0.3f, 0.9f), m.toShown.y(0.3f, 0.9f)), 0.3f); near(m.toPage.y(m.toShown.x(0.3f, 0.9f), m.toShown.y(0.3f, 0.9f)), 0.9f)
            near(m.ratio, r)
        }
    }

    @Test fun croppingWhatIsSeenCutsThatVeryPart() {
        val seen = Margins(top = 0.1f, bottom = 0.05f, left = 0.2f, right = 0.02f)
        for (turn in listOf(0, 90, 180, 270)) {
            val whole = SheetMap(600f, 800f, turn)
            val cut = SheetMap(600f, 800f, turn, seen.beforeTurn(turn))
            near(cut.width, whole.width * (1 - 0.22f), 0.05f); near(cut.height, whole.height * (1 - 0.15f), 0.05f)
            for ((x, y) in listOf(0.5f to 0.5f, 0.1f to 1.2f)) {
                near(cut.toShown.x(x, y), whole.toShown.x(x, y) - seen.left * whole.width, 0.05f)
                near(cut.toShown.y(x, y), whole.toShown.y(x, y) - seen.top * whole.height, 0.05f)
            }
            val back = seen.beforeTurn(turn).afterTurn(turn)
            near(back.top, seen.top); near(back.bottom, seen.bottom); near(back.left, seen.left); near(back.right, seen.right)
        }
    }

    @Test fun thePdfsOwnDirectionAgreesWithTheScreens() {
        val crop = Margins(0.1f, 0.2f, 0.05f, 0.15f)
        for (turn in listOf(0, 90, 180, 270)) {
            val m = SheetMap(600f, 800f, turn, crop)
            val up = m.fromPointsUp()
            for ((u, v) in listOf(0.2f to 0.3f, 0.8f to 1.0f)) {
                val x = u * 600; val y = v * 600
                near(up.x(x, 800 - y), m.toShown.x(u, v), 0.05f)
                near(up.y(x, 800 - y), m.height - m.toShown.y(u, v), 0.05f)
            }
        }
    }

    @Test fun areasOutsideTheCropHideNothing() {
        val m = SheetMap(600f, 800f, 0, Margins(0.5f, 0f, 0f, 0f))
        assertNull(m.shownBox(PdfBox(0.1f, 0.1f, 0.9f, 0.3f)))
        val half = m.shownBox(PdfBox(0f, 0.5f, 1f, 1f))!!
        near(half.top, 0f); near(half.bottom, (600f - 400f) / 400f)
    }

    @Test fun onEveryPageItIsSeenAtTheSamePlace() {
        val from = SheetMap(600f, 800f)
        val t = LiveShape(1, 0.25f, 0.2f, 0f, ShapeKind.BOX, 0.2f, 0.1f, 0, 0.004f)
        for (turn in listOf(0, 90, 180, 270)) {
            val to = SheetMap(600f, 800f, turn, Margins(0.1f, 0f, 0.05f, 0f))
            val x = t.onPage(from, to) as LiveShape
            near(to.toShown.x(x.cx, x.cy) / to.width, from.toShown.x(t.cx, t.cy) / from.width)
            near(to.toShown.y(x.cx, x.cy) / to.height, from.toShown.y(t.cx, t.cy) / from.height)
            near(((x.turn + turn) % 360 + 360) % 360, 0f)
        }
        val same = t.onPage(from, SheetMap(600f, 800f)) as LiveShape
        near(same.cx, t.cx); near(same.cy, t.cy); near(same.width, t.width)
        // On paper twice as large it's twice as large, so it takes up the same part of it.
        val big = t.onPage(from, SheetMap(1200f, 1600f)) as LiveShape
        near(big.cx, t.cx); near(big.width, t.width); near(big.line, t.line)
        // The same sheet lying on its side: as large as before to the eye.
        val side = t.onPage(from, SheetMap(800f, 600f)) as LiveShape
        near(side.width * 800f, t.width * 600f, 0.1f); near(side.line * 800f, t.line * 600f, 0.01f)
    }

    // ---- pages

    @Test fun aLineKnowsWhereThePageEnds() {
        val text = LiveText(1, 0.3f, 0.5f, 0f, "x", 0.05f, 0, Face.SANS)
        fun near(a: Pair<Float, Float>, b: Pair<Float, Float>) { assertEquals(a.first, b.first, 1e-3f); assertEquals(a.second, b.second, 1e-3f) }
        val plain = SheetMap(600f, 900f)
        near(0.3f to 0.7f, text.reach(plain))
        // Upside down it's the other way round; upright, the height counts (1.5 widths).
        near(0.7f to 0.3f, text.copy(turn = 180f).reach(plain))
        near(0.5f to 1.0f, text.copy(turn = 90f).reach(plain))
        // What's cropped off can't be written on.
        near(0.2f to 0.5f, text.reach(SheetMap(600f, 900f, 0, Margins(0f, 0f, 0.1f, 0.2f))))
        // On a page that lies on its side, a text that's upright to the eye runs along the page's height.
        near(1.0f to 0.5f, text.copy(turn = -90f).reach(SheetMap(600f, 900f, 90)))
    }

    @Test fun pagesMoveLikeOnAHomeScreen() {
        val d = pages(5)
        assertEquals(listOf(2L, 3L, 1L, 4L, 5L), d.move(1, 2).ids())
        assertEquals(listOf(5L, 1L, 2L, 3L, 4L), d.move(5, 0).ids())
        assertEquals(listOf(1L, 3L, 4L, 5L, 2L), d.move(2, 99).ids())
        assertEquals(d, d.move(3, 2)); assertEquals(d, d.move(77, 0))
    }

    @Test fun oneOfThePagesAlwaysStays() {
        val d = pages(3).copy(bookmarks = listOf(LiveBookmark("a", 1), LiveBookmark("b", 2)))
        assertEquals(listOf(1L, 3L), d.remove(setOf(2)).ids())
        assertEquals("a bookmark to a page that's gone is gone too", listOf("a"), d.remove(setOf(2)).bookmarks!!.map { it.title })
        assertEquals(d, d.remove(setOf(1, 2, 3)))
    }

    @Test fun copiesAreTheirOwn() {
        val d = pages(2).put(1, LiveHide(50, PdfBox(0f, 0f, 1f, 1f), 0)).duplicate(1, ::next)
        assertEquals(3, d.pages.size)
        assertEquals(d.pages[0].from, d.pages[1].from)
        val ids = d.pages.map { it.id } + d.pages.flatMap { p -> p.marks.map { it.id } }
        assertEquals("every page and thing has an id of its own", ids.size, ids.toSet().size)
        // Changing one leaves the other alone.
        assertEquals(1, d.take(d.pages[1].id, d.pages[1].marks.map { it.id }.toSet()).pages[0].marks.size)
    }

    @Test fun undoShowsThePageThatChanged() {
        val d = pages(6)
        assertEquals(3L, whereChanged(d, d.turn(setOf(3))))
        assertEquals("the one that jumped, forwards", 2L, whereChanged(d, d.move(2, 4)))
        assertEquals("and backwards", 5L, whereChanged(d, d.move(5, 0)))
        assertEquals("after a removal, the one in its place", 4L, whereChanged(d, d.remove(setOf(3))))
        assertEquals("the last one removed", 5L, whereChanged(d, d.remove(setOf(6))))
        assertEquals("the one that's back", 3L, whereChanged(d.remove(setOf(3)), d))
        assertNull("several at once: stay", whereChanged(d, d.turn(setOf(2, 3))))
        assertNull("nothing on a single page", whereChanged(d, d.copy(words = listOf("x"))))
    }

    // ---- undo

    @Test fun aWholeDragIsOneStep() {
        val h = LiveHistory(pages(3))
        val start = h.doc
        for (i in 1..20) h.live { it.put(1, LiveHide(i.toLong() + 10, PdfBox(0f, 0f, 1f, 1f), 0)) }
        assertTrue(h.canUndo)
        h.settle()
        assertEquals(1, h.depth)
        assertTrue(h.undo()); assertEquals(start, h.doc); assertFalse(h.canUndo)
        assertTrue(h.redo()); assertEquals(20, h.doc.pages[0].marks.size)
        // A new change ends the way forward.
        h.undo(); h.edit { it.turn(setOf(2)) }
        assertFalse(h.canRedo)
    }

    @Test fun changesThatChangeNothingAreNoSteps() {
        val h = LiveHistory(pages(2))
        assertFalse(h.edit { it.move(1, 0) })
        h.live { it.turn(setOf(1), 360) }; assertFalse(h.settle())
        h.live { it.turn(setOf(1)) }; h.live { it.turn(setOf(1), -90) }; assertFalse("there and back again", h.settle())
        assertEquals(0, h.depth)
    }

    @Test fun aCancelledToolLeavesNoTrace() {
        val h = LiveHistory(pages(2))
        h.edit { it.turn(setOf(1)) }
        val before = h.doc; val depth = h.depth
        h.edit { it.turn(setOf(2)) }; h.edit { it.copy(numbers = LiveNumbers()) }; h.live { it.copy(words = listOf("a")) }
        h.rewind(depth)
        assertEquals(before, h.doc); assertFalse(h.canRedo); assertTrue(h.canUndo)
        h.live { it.turn(setOf(2)) }; h.giveUp(); assertEquals(before, h.doc)
    }

    // ---- things

    /** What's next to a field of a form, or goes around it, isn't on it: the field can stay a field. */
    @Test fun onTopOnlyWhereItReallyIs() {
        val field = PdfBox(0.3f, 0.5f, 0.7f, 0.55f)
        fun on(m: LiveMark) = covers(m, field, none)
        fun shape(kind: ShapeKind, w: Float, h: Float, fill: Int? = null, x: Float = 0.5f, turn: Float = 0f) = LiveShape(next(), x, 0.525f, turn, kind, w, h, 1, 0.006f, fill)
        assertFalse("a frame around it", on(shape(ShapeKind.BOX, 0.6f, 0.2f)))
        assertFalse("a ring around it", on(shape(ShapeKind.CIRCLE, 0.7f, 0.3f)))
        assertTrue("filled, it's on it", on(shape(ShapeKind.BOX, 0.6f, 0.2f, 0xFFFFFF)))
        assertTrue("its sides run across", on(shape(ShapeKind.BOX, 0.2f, 0.2f)))
        assertTrue("so does the ring", on(shape(ShapeKind.CIRCLE, 0.2f, 0.2f)))
        assertTrue("a line across, without any of its points in there", on(shape(ShapeKind.LINE, 0.5f, 0f, turn = 90f)))
        assertFalse("the same line beside it", on(shape(ShapeKind.LINE, 0.5f, 0f, x = 0.8f, turn = 90f)))
        assertTrue("a tick in it", on(shape(ShapeKind.TICK, 0.04f, 0.04f)))
        // Text is 0.2 wide and 0.05 high here.
        fun text(x: Float, y: Float, turn: Float = 0f) = LiveText(next(), x, y, turn, "x", 0.04f, 1)
        assertTrue(on(text(0.5f, 0.525f))); assertFalse("right above it", on(text(0.5f, 0.47f)))
        // Lying across the corner: the box around it reaches in, the text itself doesn't.
        assertFalse(on(text(0.74f, 0.46f, 45f))); assertTrue(on(text(0.71f, 0.49f, 45f)))
        // A signature is where its lines run, not everywhere between them.
        val sign = LiveSign(next(), 0.5f, 0.525f, 0f, listOf(Trail(floatArrayOf(0f, 0f, 1f, 0f)), Trail(floatArrayOf(0f, 0.5f, 1f, 0.5f))), 0.5f, 0.6f, 1, 0.01f)
        assertFalse(on(sign)); assertTrue(on(sign.copy(lines = sign.lines + Trail(floatArrayOf(0f, 0.25f, 1f, 0.25f)))))
        // Drawn on it, a dot too; one sees through a marker, and what's blacked out is gone anyway.
        val across = Trail(floatArrayOf(0.1f, 0.4f, 0.9f, 0.65f))
        assertTrue(on(LiveInk(next(), across, 1, 0.01f, marker = false))); assertFalse(on(LiveInk(next(), across, 1, 0.03f, marker = true)))
        assertTrue(on(LiveInk(next(), Trail(floatArrayOf(0.4f, 0.52f)), 1, 0.01f, marker = false)))
        assertFalse(on(LiveHide(next(), field, 0))); assertFalse(on(LiveBand(next(), listOf(field), 1, BandStyle.MARK)))
    }

    @Test fun turnedThingsAreHitWhereTheyAre() {
        // A long flat line standing upright.
        val s = LiveShape(1, 0.5f, 0.5f, 90f, ShapeKind.LINE, 0.4f, 0f, 0, 0.01f)
        assertTrue(hits(s, 0.5f, 0.32f, 0.01f, none)); assertTrue(hits(s, 0.505f, 0.69f, 0.01f, none))
        assertFalse(hits(s, 0.35f, 0.5f, 0.01f, none))
        val i = LiveInk(2, Trail(floatArrayOf(0f, 0f, 1f, 1f)), 0, 0.01f, false)
        assertTrue(hits(i, 0.5f, 0.505f, 0.01f, none)); assertFalse(hits(i, 0.5f, 0.6f, 0.01f, none))
        val band = LiveBand(3, listOf(PdfBox(0f, 0f, 1f, 0.1f)), 0, BandStyle.MARK)
        assertEquals("marked text stays with its text", band, moved(band, 0.1f, 0.1f))
    }

    @Test fun sizesStaySensible() {
        val t = LiveText(1, 0f, 0f, 0f, "x", 0.05f, 0, wrap = 0.5f)
        (t.scaled(2f) as LiveText).let { near(it.size, 0.1f); near(it.wrap, 1f) }
        assertTrue((t.scaled(1e-6f) as LiveText).size > 0.001f)
        val s = LiveShape(1, 0f, 0f, 0f, ShapeKind.BOX, 0.4f, 0.1f, 0, 0.01f).scaled(0.5f) as LiveShape
        near(s.width, 0.2f); near(s.height, 0.05f)
    }

    @Test fun drawnLinesStartAndEndUnderTheFinger() {
        val got = ArrayList<Pair<Float, Float>>()
        val pen = object : LivePen {
            override fun move(x: Float, y: Float) { got += x to y }
            override fun line(x: Float, y: Float) { got += x to y }
            override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) { got += x to y }
            override fun close() {}
        }
        for (n in 1..9) {
            got.clear()
            val t = Trail(FloatArray(n * 2) { it * 0.1f })
            LiveShapes.trail(t, pen)
            assertEquals(t.x(0) to t.y(0), got.first())
            if (n > 1) { near(got.last().first, t.x(n - 1)); near(got.last().second, t.y(n - 1)) }
            assertTrue("something to see for a tap too", got.size > 1)
        }
    }

    @Test fun textBreaksWhereItHasTo() {
        fun lines(s: String, wrap: Float) = LiveTexts.block(LiveText(1, 0f, 0f, 0f, s, 0.1f, 0, wrap = wrap)) { it.length * 0.5f }
        assertEquals(listOf("one two", "three"), lines("one two\nthree", 0f).lines)
        // 0.5 wide at size 0.1 and half a size per letter: ten letters fit.
        assertEquals(listOf("one two", "three four"), lines("one two three four", 0.5f).lines)
        assertEquals("a word that's too long is cut", listOf("abcdefghij", "klm no"), lines("abcdefghijklm no", 0.5f).lines)
        assertEquals("an empty line is a line", listOf("a", "", "b"), lines("a\n\nb", 0.5f).lines)
        near(lines("one two", 0f).width, 7 * 0.05f)
        assertTrue(lines("", 0f).height > 0f)
    }

    // ---- the draft

    @Test fun nothingIsLostInADraft() {
        val marks = listOf(
            LiveText(11, 0.5f, 0.25f, 12.5f, "Hello \"world\"\nسلام 😀", 0.045f, -0xff0100, Face.SERIF, true, 2, -1, 0.4f),
            LiveText(12, 0.5f, 0.25f, 0f, "plain", 0.045f, 0),
            LivePicture(13, 0.1f, 0.2f, 90f, "/x/y z.png", 0.4f, 1.5f, 0.7f), LivePicture(20, 0.1f, 0.2f, 0f, "/x/e.jpg", 0.4f, 1.5f, 1f, Tone.PAPER, "/x/y z.png"),
            LiveSign(14, 0.3f, 1.1f, -90f, listOf(Trail(floatArrayOf(0f, 0.1f, 1f, 0.33333334f)), Trail(floatArrayOf(0.5f, 0.5f))), 0.4f, 0.3f, 7, 0.011f),
            LiveShape(15, 0.3f, 1.1f, 45f, ShapeKind.ARROW, 0.3f, 0f, 9, 0.004f), LiveShape(16, 0.3f, 1.1f, 0f, ShapeKind.BOX, 0.3f, 0.2f, 9, 0.004f, fill = -1),
            LiveInk(17, Trail(floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f)), 5, 0.02f, true),
            LiveBand(18, listOf(PdfBox(0f, 0.1f, 0.9f, 0.12f), PdfBox(0f, 0.13f, 0.2f, 0.15f)), 3, BandStyle.STRIKE), LiveHide(19, PdfBox(0.1f, 0.1f, 0.2f, 0.2f), -1),
        )
        val doc = LiveDoc(
            listOf(LivePage(1, PageFrom.Pdf(0, 4), 270, Margins(0.1f, 0f, 0.05f, 0.2f), marks), LivePage(2, PageFrom.Blank(595f, 842.5f)), LivePage(3, PageFrom.Picture("/a/b.jpg", 300f, 200f), tone = LiveTone(Tone.INK, 0.35f), numberAt = com.filex.app.core.pdf.NumberAt(0.1f, 0.95f))),
            words = listOf("secret", "naïve \"one\""), watermark = WatermarkSpec("DRAFT", File("/w.png"), 0.4f, 0.6f, 1.5f, -30f, 0.2f, 0x112233, true, "1, 3-"),
            numbers = LiveNumbers("- {n} -", Anchor.TOP_RIGHT, 14f, true, com.filex.app.core.pdf.NumberAt(0.25f, 0.75f)), lines = LiveLines("a", 0, "b {date}", 2, 9f, true),
            form = mapOf(FieldKey(0, "a.b") to "x\ny", FieldKey(1, "c") to "true"), bookmarks = listOf(LiveBookmark("One", 1), LiveBookmark("Two", 3, 1)), info = LiveInfo("t", "a", "", "k"),
        )
        val d = LiveDraft(doc, listOf(LiveFile(0, "/p/q.pdf", FileLook(1234567890123, 99, 4_000_000_000))), "report", 1_700_000_000_000)
        val back = LiveJson.read(LiveJson.write(d))
        assertNotNull(back)
        assertEquals(doc, back!!.doc); assertEquals(d.files, back.files); assertEquals("report", back.name); assertEquals(d.saved, back.saved)
        // Without the optional parts.
        assertEquals(pages(2), LiveJson.read(LiveJson.write(LiveDraft(pages(2), emptyList(), "", 0)))!!.doc)
    }

    @Test fun aBrokenDraftIsNoDraft() {
        val good = LiveJson.write(LiveDraft(pages(2), emptyList(), "x", 0))
        for (bad in listOf("", "{}", good.dropLast(5), good.replace("\"v\":1", "\"v\":2"), good.replace("\"pdf\"", "\"zzz\""))) assertNull(LiveJson.read(bad))
    }

    @Test fun passwordsDontEndUpInReports() { assertFalse("hunter2" in LiveLock("hunter2").toString()) }

    // ---- what goes on every page

    @Test fun aWatermarkStaysOnItsPages() {
        fun on(spec: String) = (0..5).filter { LiveLayers.meant(spec, it) }
        assertEquals((0..5).toList(), on("")); assertEquals(listOf(0, 2, 3), on("1, 3-4")); assertEquals(listOf(4, 5), on("5-")); assertEquals(listOf(0, 1), on("-2"))
        // Its page was removed, or something is still being typed: on no page rather than on all.
        assertEquals(emptyList<Int>(), on("9")); assertEquals(emptyList<Int>(), on("-")); assertEquals(emptyList<Int>(), on("x"))
    }

    @Test fun longLinesGetSmallerLetters() { near(LiveLayers.fit(72f, 5f, 500f), 72f); near(LiveLayers.fit(72f, 10f, 500f), 50f) }

    // ---- dim photos

    @Test fun dimPhotosAreLifted() {
        val w = 240; val h = 320
        fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        fun ink(x: Int, y: Int) = y % 16 < 4 && x in 30..210 && x % 6 < 4
        fun run(px: IntArray, t: LiveTone): IntArray { val work = PhotoLight.of(px, w, h).Work(t); return IntArray(w * h).also { o -> for (y in 0 until h) { val r = px.copyOfRange(y * w, (y + 1) * w); work.row(r, w, 0.5f / w, 1f / w, (y + 0.5f) / h); r.copyInto(o, y * w) } } }
        // Paper that falls off from 150 to 70.
        val dim = IntArray(w * h) { i -> val x = i % w; val y = i / w; val v = 150 - 80 * x / w; gray(if (ink(x, y)) v * 3 / 10 else v) }
        for (kind in listOf(Tone.PAPER, Tone.INK)) {
            val out = run(dim, LiveTone(kind, 1f))
            for (x in listOf(20, 120, 225)) assertTrue("$kind: paper at $x is ${out[168 * w + x] and 0xFF}", (out[168 * w + x] and 0xFF) > 235)
            for (x in listOf(36, 120, 204)) assertTrue("$kind: ink at $x is ${out[162 * w + x] and 0xFF}", (out[162 * w + x] and 0xFF) < 70)
        }
        val bright = run(dim, LiveTone(Tone.BRIGHT, 1f))
        assertTrue("brighter", (bright[168 * w + 20] and 0xFF) > 200)
        assertEquals("at no strength nothing changes", dim.toList(), run(dim, LiveTone(Tone.BRIGHT, 0f)).toList())
        // A good photo stays about the way it is.
        val good = IntArray(w * h) { i -> gray((i % w) * 255 / (w - 1)) }
        val same = run(good, LiveTone(Tone.BRIGHT, 1f))
        for (x in listOf(20, 120, 220)) assertEquals((good[x] and 0xFF).toFloat(), (same[x] and 0xFF).toFloat(), 14f)
    }

    // ---- signatures from photos

    @Test fun inkStaysAndPaperGoesEvenInAShadow() {
        val w = 200; val h = 120
        // Paper that gets much darker from left to right, with a pen line across it.
        fun line(x: Int, y: Int) = y in 58..61 && x in 20..180
        val px = IntArray(w * h) { i -> val x = i % w; val y = i / w; val paper = 235 - x / 2; val v = if (line(x, y)) paper / 3 else paper; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val out = inkOf(px, w, h, 0xFF0D47A1.toInt())
        for (x in listOf(25, 100, 175)) assertTrue("ink at $x", (out[60 * w + x] ushr 24) > 200)
        for ((x, y) in listOf(5 to 5, 195 to 5, 100 to 30, 195 to 110, 5 to 115, 100 to 75)) assertEquals("paper at $x, $y", 0, out[y * w + x] ushr 24)
        assertEquals(0x0D47A1, out[60 * w + 100] and 0xFFFFFF)
    }
}
