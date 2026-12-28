package com.filex.app

import android.os.Environment
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.ui.Screen
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.pdf.live.LiveSession
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File

/**
 * filex's own window and the pages in it. A page that's covered by another one, and a window that Android makes anew
 * (another language, other system colours), must neither lose what's open and typed nor do anything a second time.
 */
@RunWith(AndroidJUnit4::class)
class AppPagesTest {
    private val ctx = Samples.ctx
    private val dir = File(Environment.getExternalStorageDirectory(), "Download/filex-test-pages")

    /** The welcome tour has been seen; before the window opens. */
    @get:Rule(order = 0) val seen = object : ExternalResource() {
        override fun before() {
            ctx.getSharedPreferences("onboarding", 0).edit().putBoolean("done", true).putBoolean("setupDoneShown", true).commit()
            ctx.getSharedPreferences("filex_motion", 0).edit().putBoolean("opening", false).commit()
            dir.deleteRecursively(); dir.mkdirs()
            // No unsaved work from another time: that would be asked about first.
            File(ctx.filesDir, "live").deleteRecursively()
        }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule(order = 2) val lastLook = object : TestWatcher() {
        override fun failed(e: Throwable, d: Description) { InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { Samples.keep(it, "failed-${d.methodName}") } }
    }

    private val vm get() = ViewModelProvider(rule.activity)[BrowserViewModel::class.java]

    private fun settle(ms: Long = 900) { for (i in 0 until ms / 50) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50) } }

    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        for (i in 0 until ms / 50) { if (ok()) return; Thread.sleep(50); rule.mainClock.advanceTimeBy(50) }
        assertTrue(what, ok())
    }

    private fun open(s: Screen) { rule.runOnUiThread { vm.openScreen(s) }; until("$s is open") { vm.stack.lastOrNull() == s }; settle() }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle() }

    /** What Android does after a change of language or colours. */
    private fun anew() {
        val old = rule.activity
        rule.activityRule.scenario.recreate()
        until("there's a new window") { rule.activity !== old }
        settle(1500)
    }

    private fun shot(name: String) { InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { Samples.keep(it, "app-$name") } }

    @Test fun aNewWindowKeepsWhatIsOpen() {
        val f = Samples.report(File(dir, "open.pdf"))
        val page = Screen.PdfLive(listOf(f.path), dir.path)
        open(page)
        until("the PDF is open") { (page.session as? LiveSession)?.let { it.loaded && it.busy == null } == true }
        val s = page.session as LiveSession
        rule.runOnUiThread { s.turnPages(setOf(s.doc.pages[0].id)) }
        settle()
        rule.onNodeWithText("Not saved").assertExists()
        anew()
        shot("1-new-window")
        assertSame("the page", page, vm.stack.single())
        assertSame("its work", s, page.session)
        assertTrue(s.changed)
        rule.onNodeWithText("Not saved").assertExists()
        // Not just there: one can go on.
        rule.onNodeWithContentDescription("Undo").performClick()
        settle()
        assertFalse(s.changed)
        // Under another page as well.
        rule.runOnUiThread { s.turnPages(setOf(s.doc.pages[0].id)) }
        settle()
        open(Screen.Settings)
        anew()
        assertEquals(2, vm.stack.size)
        back()
        assertSame(s, page.session)
        rule.onNodeWithText("Not saved").assertExists()
    }

    private fun editor(): CodeEditor? {
        var found: CodeEditor? = null
        rule.runOnUiThread {
            fun look(v: View) { if (v is CodeEditor) found = v else if (v is ViewGroup) for (i in 0 until v.childCount) look(v.getChildAt(i)) }
            look(rule.activity.window.decorView)
        }
        return found
    }
    private fun text() = editor()?.text?.toString()

    @Test fun unsavedTextStays() {
        val a = File(dir, "notes.txt").apply { writeText("first line\n") }
        val b = File(dir, "other.txt").apply { writeText("another file\n") }
        val page = Screen.Editor(a.path, dir.path)
        open(page)
        until("the file is there") { text() == "first line\n" }
        assertFalse(page.unsaved)
        rule.runOnUiThread { editor()!!.apply { setSelection(0, 0); commitText("typed ") } }
        until("it knows there's something to save") { page.unsaved }
        assertEquals("typed first line\n", text())

        // Another page on top, and back.
        open(Screen.Settings)
        assertNull("the editor itself is gone", editor())
        back()
        until("the text is back") { text() == "typed first line\n" }
        assertTrue(page.unsaved)
        shot("2-back-to-the-text")
        rule.runOnUiThread { editor()!!.undo() }; settle(200)
        assertEquals("undo goes on from there", "first line\n", text())
        rule.runOnUiThread { editor()!!.redo() }; settle(200)
        assertEquals("typed first line\n", text())

        // Another file: this one waits below it.
        open(Screen.Editor(b.path, dir.path))
        until("the other file") { text() == "another file\n" }
        assertEquals(2, vm.stack.size)
        back()
        until("the first one again") { text() == "typed first line\n" }

        // The same file once more: its page comes back, with the text.
        open(Screen.Settings)
        rule.runOnUiThread { vm.openScreen(Screen.Editor(a.path, dir.path)) }
        until("its page comes forward") { vm.stack.lastOrNull() === page }
        until("with what was typed") { text() == "typed first line\n" }

        anew()
        until("in a new window too") { text() == "typed first line\n" }
        assertEquals("nothing was written yet", "first line\n", a.readText())
        rule.onNodeWithContentDescription("Save").performClick()
        until("saved") { a.readText() == "typed first line\n" && !page.unsaved }
        // Nothing to lose any more: the next file takes its place.
        open(Screen.Editor(b.path, dir.path))
        assertEquals(1, vm.stack.count { it is Screen.Editor })
    }

    @Test fun aScriptRunsOnce() {
        assumeTrue("the terminal works on this processor", (ctx.applicationContext as FilexApp).graph.terminals.nativeReady)
        val ran = File(ctx.filesDir, "ran.txt").apply { delete() }
        val script = File(dir, "once.sh").apply { writeText("echo ran >> ${ran.path}\n") }
        open(Screen.Terminal(dir.path, script.path))
        until("it ran") { ran.isFile && ran.readLines().size == 1 }
        open(Screen.Settings)
        back()
        settle(2500)
        assertEquals("not again on the way back", 1, ran.readLines().size)
        anew()
        settle(2500)
        assertEquals("nor in a new window", 1, ran.readLines().size)
        shot("3-script")
        // Asked for again, it runs again.
        back()
        open(Screen.Terminal(dir.path, script.path))
        until("a second time") { ran.readLines().size == 2 }
    }
}
