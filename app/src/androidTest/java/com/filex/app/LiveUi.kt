package com.filex.app

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.pdf.PageFrom
import com.filex.app.data.ThemeMode
import com.filex.app.ui.Screen
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.PdfLiveScreen
import com.filex.app.ui.pdf.live.Placed
import com.filex.app.ui.pdf.live.SheetPlace
import com.filex.app.ui.pdf.live.Touch
import com.filex.app.ui.pdf.live.frame
import com.filex.app.ui.theme.FilexTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

/** What the tests of live editing share: the screen, fingers on exact places of a page, and a picture of every step. */
abstract class LiveUi {
    @get:Rule(order = 0) val rule = createAndroidComposeRule<ComponentActivity>()
    /** What was on the screen when something went wrong. */
    @get:Rule(order = 1) val lastLook = object : TestWatcher() {
        override fun failed(e: Throwable, d: Description) { ui.takeScreenshot()?.let { Samples.keep(it, "failed-${d.methodName}") } }
    }
    protected val dir = File(Environment.getExternalStorageDirectory(), "Download/filex-test").apply { mkdirs() }
    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private var open by mutableStateOf<Screen.PdfLive?>(null)
    private var set = false
    private lateinit var screen: Screen.PdfLive
    internal val s get() = screen.session as LiveSession
    protected val closed get() = open == null

    /** Opens [files]. [keep]: with the unsaved work from before. [wait]: until they're there. */
    protected fun show(files: List<File>, dark: Boolean = false, keep: Boolean = false, wait: Boolean = true, folder: File = dir) {
        // Nothing left over from the test before.
        if (!keep) { File(Samples.ctx.filesDir, "live").deleteRecursively(); File(Samples.ctx.filesDir, "signatures.json").delete() }
        screen = Screen.PdfLive(files.map { it.path }, folder.path)
        if (!set) {
            set = true
            steady()
            // The window is set up the way filex does it (see debug/AndroidManifest.xml), and behind the bars.
            rule.runOnUiThread { rule.activity.enableEdgeToEdge() }
            rule.setContent {
                FilexTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
                    open?.let { sc -> key(sc.hashCode(), sc) { PdfLiveScreen(sc, { open === sc }, { open = null }, {}) } }
                }
            }
        }
        rule.runOnUiThread { open = screen }
        if (wait && files.isNotEmpty()) rule.waitUntil(30_000) { screen.session != null && s.loaded && s.busy == null }
        settle()
    }

    /** Right after its start the emulator may still make the window anew: until it stays the same one. */
    private fun steady() {
        var a = rule.activity
        var since = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - since < 1200) {
            Thread.sleep(100)
            val b = rule.activity
            if (b !== a) { a = b; since = SystemClock.uptimeMillis() }
        }
    }

    /** Closed from outside, the way another part of filex would do it. */
    protected fun shut() { rule.runOnUiThread { open = null }; settle(1500) }

    /**
     * Lets [ms] pass, for what's on the screen (it has a clock of its own in tests) and for what works in the background.
     * A little at a time: what comes back from the background goes on with the next tick of that clock.
     */
    protected fun settle(ms: Long = 900) {
        rule.waitForIdle()
        for (i in 0 until ms / 50) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50) }
        rule.waitForIdle()
    }

    protected fun shot(): Bitmap { rule.waitForIdle(); return ui.takeScreenshot()!! }
    protected fun shot(name: String) { rule.waitForIdle(); ui.takeScreenshot()?.let { Samples.keep(it, "ui-$name") } }

    /** Opens a tool: right away, or by way of "More" where there's no room for all of them. */
    protected fun tool(name: String) {
        rule.waitForIdle()
        if (rule.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()) { rule.onNodeWithText("More").performClick(); settle(700) }
        rule.onNodeWithText(name).let { n -> runCatching { n.performScrollTo() }; n.performClick() }
        settle()
    }
    /** What a PDF is saved as, how big, black and white, a password: folded away until it's wanted. */
    protected fun options() { rule.onNodeWithText("Options").performClick(); settle(700) }
    protected fun done() { rule.onNodeWithContentDescription("Done").performClick(); settle(600) }
    protected fun undo() { rule.onNodeWithContentDescription("Undo").performClick(); settle() }

    /** Presses "Save" in the sheet and waits for the end; returns the newest file whose name starts with [name]. */
    protected fun save(name: String, ext: String = "pdf"): File {
        rule.onAllNodesWithText("Save").let { all -> all[all.fetchSemanticsNodes().size - 1].performScrollTo().performClick() }
        rule.waitUntil(120_000) { rule.onAllNodesWithText("Keep editing").fetchSemanticsNodes().isNotEmpty() }
        settle()
        val end = s.saveEnd?.status
        assertTrue("It wasn't saved: ${(end as? TaskStatus.Failed)?.message ?: end}", end == TaskStatus.Done)
        return File(Environment.getExternalStorageDirectory(), "FileX/PDF").listFiles()!!.filter { it.name.startsWith(name) && it.extension == ext }.maxBy { it.lastModified() }
    }

    /** How the page that's shown lies on the screen, and how far down its area starts. */
    internal fun sheet(): Pair<Placed, Float> = rule.onNodeWithContentDescription("Page ${s.index + 1}").fetchSemanticsNode().let { it.config[SheetPlace]() to it.positionInRoot.y }
    /** Where a place on the page (in page widths) is on the screen. */
    protected fun at(x: Float, y: Float) = sheet().let { (p, top) -> p.toScreen(x, y) + Offset(0f, top) }
    protected fun drag(from: Offset, to: Offset, lift: Boolean = true) = rule.onRoot().performTouchInput { down(from); for (i in 1..12) moveTo(from + (to - from) * (i / 12f), 16); if (lift) up() }
    /** The button that makes the selected thing bigger and turns it. */
    protected fun sizeGrip(): Offset = sheet().let { (p, top) ->
        val d = Samples.ctx.resources.displayMetrics.density
        frame(s.selection!!, p, Touch(d, 8 * d, 400))[2] + Offset(0f, top)
    }
    protected fun ids() = s.doc.pages.map { (it.from as PageFrom.Pdf).index }

    // ---- the phone itself

    private var other = false

    /** Another size of letters, or the phone on its side: as set in the system, before anything is shown. */
    protected fun phone(letters: Float = 1f, side: Boolean = false) {
        other = letters != 1f || side
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("settings put system font_scale $letters")).use { it.readBytes() }
        ui.setRotation(if (side) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
        Thread.sleep(3000)
    }

    @After fun back() { if (other) phone() }
}
