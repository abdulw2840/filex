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
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.PageFrom
import com.filex.app.data.ThemeMode
import com.filex.app.ui.Screen
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.PdfLiveScreen
import com.filex.app.ui.theme.FilexTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        rule.onNodeWithContentDescription("Done").performClick(); settle()
        shot("11-text-selected")
        val t = s.page!!.marks.single() as LiveText
        assertEquals("Hello, live!", t.text)
        // Dragging it: the finger lands on it and it follows.
        rule.onRoot().performTouchInput { down(center.copy(y = height * 0.44f)); for (i in 1..10) moveBy(Offset(0f, height * 0.012f), 16); up() }
        settle()
        shot("12-dragged")
        // Put away; a tap beside it.
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)
        assertEquals(null, s.selected)

        tool("Draw")
        shot("13-draw")
        rule.onRoot().performTouchInput { down(Offset(width * 0.25f, height * 0.5f)); for (i in 1..30) moveTo(Offset(width * (0.25f + i * 0.016f), height * (0.5f + 0.03f * kotlin.math.sin(i / 3f))), 12); up() }
        settle(400)
        assertTrue(s.page!!.marks.last() is LiveInk)
        shot("14-drawn")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        tool("Highlight")
        settle(1500)
        rule.onRoot().performTouchInput { down(Offset(width * 0.2f, height * 0.262f)); for (i in 1..12) moveTo(Offset(width * (0.2f + i * 0.04f), height * 0.262f), 16); up() }
        settle(400)
        shot("15-highlighted")
        assertTrue("it follows the text: ${s.page!!.marks.last()}", s.page!!.marks.last() is LiveBand || s.page!!.marks.last() is LiveInk)
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        tool("Shapes")
        rule.onRoot().performTouchInput { down(Offset(width * 0.3f, height * 0.5f)); for (i in 1..10) moveBy(Offset(width * 0.03f, height * 0.01f), 16); up() }
        settle(400)
        assertTrue(s.page!!.marks.last() is LiveShape)
        shot("16-shape")
        rule.onNodeWithContentDescription("Done").performClick(); settle(500)

        tool("Redact")
        rule.onRoot().performTouchInput { down(Offset(width * 0.15f, height * 0.36f)); for (i in 1..10) moveBy(Offset(width * 0.04f, height * 0.006f), 16); up() }
        settle(400)
        assertTrue(s.page!!.marks.last() is LiveHide)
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

        tool("Crop")
        shot("19-crop")
        rule.onNodeWithContentDescription("Cancel Crop").performClick(); settle(500)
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
        rule.waitUntil(15_000) { rule.onAllNodesWithText("1 of ", substring = true).fetchSemanticsNodes().isNotEmpty() }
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
        val spot = s.spots.values.flatten().first()
        // Where the first field is: the page fills the width while a tool is open.
        val p = rule.onNodeWithContentDescription("Page 4")
        assertNotNull(p)
        rule.onRoot().performTouchInput { val w = width.toFloat(); down(Offset(w * (spot.box.left + spot.box.right) / 2, height * 0.5f)); up() }
        settle(600)
        shot("35-form-tapped")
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
