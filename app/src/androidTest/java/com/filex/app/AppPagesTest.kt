package com.filex.app

import android.net.Uri
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.data.ThemeMode
import com.filex.app.ui.Screen
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.browser.IncomingMode
import com.filex.app.ui.pdf.live.LiveSession
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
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
            // The files' own first question.
            (ctx.applicationContext as FilexApp).graph.recycleBin.enabled = true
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

    /**
     * What's on the screen has a clock of its own in tests. It would run ahead for as long as something moves (a file that's
     * shown in its folder pulses for five seconds), and messages would be gone before they're looked at. Here it keeps to the real time.
     */
    @Before fun steadyClock() { rule.mainClock.autoAdvance = false }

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
        until("the bar says so") { rule.onAllNodesWithText("Not saved").fetchSemanticsNodes().isNotEmpty() }
        anew()
        shot("1-new-window")
        assertSame("the page", page, vm.stack.single())
        assertSame("its work", s, page.session)
        assertTrue(s.changed)
        until("the bar says so") { rule.onAllNodesWithText("Not saved").fetchSemanticsNodes().isNotEmpty() }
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
        until("the bar says so") { rule.onAllNodesWithText("Not saved").fetchSemanticsNodes().isNotEmpty() }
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

    /** Other apps open files with filex while something in it isn't saved yet. */
    @Test fun whatIsntSavedWaitsBelow() {
        val pdf = Samples.report(File(dir, "work.pdf"))
        val a = File(dir, "notes.txt").apply { writeText("first line\n") }
        val b = File(dir, "other.txt").apply { writeText("another file\n") }
        fun from(f: File, mode: IncomingMode = IncomingMode.OPEN) = rule.runOnUiThread { vm.openIncoming(Uri.fromFile(f), mode) }
        open(Screen.Settings)
        val live = Screen.PdfLive(listOf(pdf.path), dir.path)
        open(live)
        until("the PDF is open") { (live.session as? LiveSession)?.let { it.loaded && it.busy == null } == true }
        val s = live.session as LiveSession
        rule.runOnUiThread { s.turnPages(setOf(s.doc.pages[0].id)) }; settle()

        from(a, IncomingMode.EDIT)
        until("the first text") { text() == "first line\n" }
        assertSame("the PDF waits below it, the settings had nothing to lose", live, vm.stack.first())
        assertEquals(2, vm.stack.size)
        val notes = vm.stack.last() as Screen.Editor
        rule.runOnUiThread { editor()!!.apply { setSelection(0, 0); commitText("typed ") } }
        until("it knows there's something to save") { notes.unsaved }
        anew()
        until("in a new window too") { text() == "typed first line\n" }
        from(b, IncomingMode.EDIT)
        until("the second text") { text() == "another file\n" }
        assertEquals(3, vm.stack.size)
        back()
        until("the first one again") { text() == "typed first line\n" }

        // A folder comes to the front. What waits behind it is mentioned, and one tap leads back.
        from(b, IncomingMode.LOCATE)
        until("the files") { vm.stack.last() === Screen.Files }; settle()
        rule.onNodeWithText("other.txt").assertExists()
        rule.onNodeWithText("notes.txt isn't saved yet").assertExists()
        shot("4-files-in-front")
        rule.onNodeWithText("Open").performClick()
        until("the text") { text() == "typed first line\n" }
        assertEquals(2, vm.stack.size)
        // Back does it as well, once there's no folder left to go up to.
        from(b, IncomingMode.LOCATE)
        until("the files again") { vm.stack.last() === Screen.Files }; settle()
        for (i in 1..12) if (vm.stack.last() === Screen.Files) back()
        assertSame(notes, vm.stack.last())
        until("the text again") { text() == "typed first line\n" }

        // A script asks what to do with it, over whatever is open.
        val script = File(dir, "hello.sh").apply { writeText("echo hello\n") }
        from(script)
        until("the question") { rule.onAllNodesWithText("Run this script in the terminal, or open it in the editor.").fetchSemanticsNodes().isNotEmpty() }
        shot("5-script-question")
        assertSame(notes, vm.stack.last())
        rule.onNodeWithText("Edit").performClick()
        until("the script") { text() == "echo hello\n" }
        back()
        until("and the text") { text() == "typed first line\n" }

        rule.onNodeWithContentDescription("Save").performClick()
        until("saved") { a.readText() == "typed first line\n" && !notes.unsaved }
        back()
        assertSame(live, vm.stack.single()); assertSame("with all that was done", s, live.session); assertTrue(s.changed)
        until("the bar says so") { rule.onAllNodesWithText("Not saved").fetchSemanticsNodes().isNotEmpty() }
    }

    /** The same file once more from another app, with nothing unsaved: what's typed then belongs to the page that's open. */
    @Test fun theSameFileAgain() {
        val a = File(dir, "notes.txt").apply { writeText("first line\n") }
        repeat(2) { rule.runOnUiThread { vm.openIncoming(Uri.fromFile(a), IncomingMode.EDIT) }; until("it's open") { text() == "first line\n" }; settle() }
        rule.runOnUiThread { editor()!!.apply { setSelection(0, 0); commitText("typed ") } }
        until("the open page knows there's something to save") { (vm.stack.single() as Screen.Editor).unsaved }
        open(Screen.Settings)
        back()
        until("and it's still there") { text() == "typed first line\n" }
    }

    /** Text from the vault that's changed is changed in the vault, not only in the copy that's wiped. */
    @Test fun textFromTheVault() {
        val vault = (ctx.applicationContext as FilexApp).graph.vault
        assumeTrue("no vault from before", !vault.exists())
        try {
            vault.create("123456")
            val item = vault.add(File(dir, "secret.txt").apply { writeText("old\n") }) {}
            val copy = File(vault.viewDir(), "${item.id}/secret.txt")
            vault.extractForView(item, copy) {}
            copy.writeText("new and longer\n")
            vault.update(copy.path)
            vault.lock()
            assertFalse(copy.exists())
            assertTrue("not while it's locked", runCatching { vault.update(copy.path) }.isFailure)
            vault.unlock("123456")
            val now = vault.items.value.single { it.id == item.id }
            assertEquals("new and longer\n".length.toLong(), now.size)
            val out = File(dir, "back.txt")
            vault.extract(now, out) {}
            assertEquals("new and longer\n", out.readText())
            vault.remove(listOf(item.id))
        } finally {
            vault.lock()
            File(Environment.getExternalStorageDirectory(), ".filex_vault").deleteRecursively()
        }
    }

    /** Another PDF is opened for editing: the one before makes room, and what was done to it is offered again at once. */
    @Test fun theOneBeforeIsOfferedAgain() {
        val a = Samples.report(File(dir, "one.pdf"), form = false); val b = Samples.report(File(dir, "two.pdf"), form = false)
        val first = Screen.PdfLive(listOf(a.path), dir.path)
        open(first)
        until("the PDF is open") { (first.session as? LiveSession)?.let { it.loaded && it.busy == null } == true }
        rule.runOnUiThread { (first.session as LiveSession).run { turnPages(setOf(doc.pages[0].id)) } }
        settle(300)
        open(Screen.Pdf(b.path, dir.path))
        val fresh = Screen.PdfLive(emptyList(), dir.path)
        open(fresh)
        assertNull("closed", first.session)
        until("offered") { rule.onAllNodesWithText("Go on").fetchSemanticsNodes().isNotEmpty() }
        shot("7-offered-again")
        rule.onNodeWithText("Go on").performClick()
        until("with what was done to it") { (fresh.session as? LiveSession)?.let { it.loaded && it.busy == null && it.changed && it.doc.pages[0].turn == 90 } == true }
        until("the bar says so") { rule.onAllNodesWithText("Not saved").fetchSemanticsNodes().isNotEmpty() }
    }

    /** filex's own theme decides about the clock and the icons next to it, whatever the phone's theme is. */
    @Test fun theClockCanBeRead() {
        fun darkIcons(): Boolean {
            var on = false
            rule.runOnUiThread { on = rule.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars } }
            return on
        }
        try {
            for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.DARK)) {
                rule.runOnUiThread { vm.setTheme(mode) }
                until("dark icons only on the light theme: $mode") { darkIcons() == (mode == ThemeMode.LIGHT) }
            }
            anew()
            until("in a new window as well") { !darkIcons() }
            shot("6-dark")
        } finally {
            rule.runOnUiThread { vm.setTheme(ThemeMode.SYSTEM) }; settle()
        }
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
