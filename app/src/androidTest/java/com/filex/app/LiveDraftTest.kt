package com.filex.app

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.ops.OpKind
import com.filex.app.core.pdf.LiveJob
import com.filex.app.core.pdf.LiveOutput
import com.filex.app.core.pdf.FileLook
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.PdfTools
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.LiveView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Unsaved work: every open document has its own, and nothing of it is lost or mixed up. */
@RunWith(AndroidJUnit4::class)
class LiveDraftTest {
    /** Not in filex's own folders: files in there are only passing through and get no draft. */
    private val dir = File(Environment.getExternalStorageDirectory(), "Download/filex-test-drafts")
    private val root = File(Samples.ctx.filesDir, "live")

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs(); root.deleteRecursively() }

    private fun main(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }
    private suspend fun until(what: () -> Boolean) = withTimeout(15_000) { while (!what()) delay(50) }
    private suspend fun session(vararg files: File, page: Int = 0, read: Boolean = false) = LiveSession(Samples.ctx).also { it.begin(files.map { f -> f.path }, page, read) }

    @Test fun twoOpenDocumentsKeepApart() = main {
        val a = Samples.report(File(dir, "a.pdf")); val b = Samples.report(File(dir, "b.pdf"), listOf("ECHO"), form = false)
        val picture = Samples.picture(File(dir, "p.jpg"))
        val one = session(a)
        until { one.loaded && one.busy == null }
        assertFalse(one.changed)
        one.addPicture(picture)
        assertTrue(one.changed)
        delay(1500)

        // Another one on top of it: what's still open isn't offered there, and closing it leaves the first alone.
        val two = session()
        delay(600)
        assertTrue(two.kept.isEmpty())
        assertTrue(two.open(listOf(b.path)))
        two.addPicture(picture)
        two.saved()
        two.close(keepDraft = true)
        delay(600)
        assertTrue("its picture is still there", File((one.page!!.marks.single() as LivePicture).path).isFile)
        one.close(keepDraft = true)
        delay(800)

        // Another day.
        val three = session()
        until { three.kept.isNotEmpty() }
        val k = three.kept.single()
        assertEquals("a", k.draft.name); assertTrue(k.there)
        assertTrue(three.resume(k))
        assertTrue(three.kept.isEmpty()); assertTrue(three.changed)
        assertEquals(4, three.doc.pages.size)
        assertTrue(File((three.doc.pages[0].marks.single() as LivePicture).path).isFile)
        three.close(keepDraft = true)
        delay(800)

        // The file isn't what it was: that's said instead of putting things in the wrong places.
        a.appendBytes(byteArrayOf(10))
        val four = session()
        until { four.kept.isNotEmpty() }
        assertFalse(four.kept.single().there)
        four.forget(four.kept.single())
        assertTrue(four.kept.isEmpty())
        four.close(keepDraft = true)
        delay(800)
        assertEquals("nothing is left behind", emptyList<String>(), root.list().orEmpty().toList())
        assertTrue("the originals are never touched", a.isFile && b.isFile && picture.isFile)
    }

    /** Whether a file is still the same: a new date alone says nothing, something else in it does. */
    @Test fun whatCountsAsAChange() {
        val files = List(25) { Samples.report(File(dir, "n$it.pdf"), listOf("ALPHA"), form = false) }
        val looks = files.map { FileLook.of(it) }
        val moved = sortedSetOf<Int>()
        repeat(8) {
            Thread.sleep(500)
            files.forEachIndexed { i, f -> if (f.lastModified() != looks[i].time) moved += i; assertTrue(f.name, looks[i].fits(f)) }
        }
        File(Samples.shots, "dates.txt").writeText("Android ${android.os.Build.VERSION.SDK_INT}: the storage changed the date of ${moved.size} of ${files.size} files by itself\n" +
            moved.joinToString("\n") { "${files[it].name}: ${looks[it].time} -> ${files[it].lastModified()}" })
        files[0].setLastModified(looks[0].time - 60_000)
        assertTrue("only its date is different", looks[0].fits(files[0]))
        java.io.RandomAccessFile(files[1], "rw").use { it.seek(it.length() - 40); it.write("CHANGED".toByteArray()) }
        files[1].setLastModified(looks[1].time + 60_000)
        assertFalse("just as long, but something else in it", looks[1].fits(files[1]))
        files[2].appendText("\n")
        assertFalse("longer", looks[2].fits(files[2]))
        files[3].delete()
        assertFalse("gone", looks[3].fits(files[3]))
        File(dir, "empty").apply { createNewFile() }.let { assertTrue(FileLook.of(it).fits(it)) }
    }

    @Test fun theSameFileAgainIsAskedAbout() = main {
        val a = Samples.report(File(dir, "a.pdf"))
        val one = session(a)
        until { one.loaded && one.busy == null }
        one.turnPages(setOf(one.doc.pages[1].id))
        // Closed at once: the last change hadn't been written down yet.
        one.close(keepDraft = true)
        delay(800)
        val two = session(a, page = 2, read = true)
        until { two.again != null }
        assertFalse(two.loaded)
        val k = two.again!!
        two.again = null
        assertTrue(two.resume(k))
        assertEquals(listOf(0, 90, 0, 0), two.doc.pages.map { it.turn })
        two.saved()
        two.close(keepDraft = true)
        delay(800)
        val three = session(a, page = 2, read = true)
        until { three.loaded && three.busy == null }
        assertNull(three.again)
        assertEquals(2, three.index); assertEquals(LiveView.READ, three.view)
        three.close(keepDraft = true)
    }

    @Test fun savingGoesOnWithoutItsSheet() = main {
        val ops = (Samples.ctx.applicationContext as FilexApp).graph.operations
        val a = Samples.report(File(dir, "a.pdf"))
        val s = session(a)
        until { s.loaded && s.busy == null }
        s.removePages(setOf(s.doc.pages[0].id))
        s.notice = null
        val doc = s.doc; val files = s.sources.associate { it.id to it.plain }; val out = File(dir, "out.pdf")
        val id = ops.custom(OpKind.PDF, "Save out.pdf", dir.path, origin = "pdf") {
            val made = runInterruptible { PdfTools.run(LiveJob(doc, files, LiveOutput(), "a", a, out), this) }
            withContext(Dispatchers.Main) { s.made = made; s.saved(doc) }
        }
        var shown: String? = null
        s.saving(id, ops::awaitEnd) { shown = it }
        assertNotNull(s.saveRun)
        until { s.saveRun == null && s.notice != null }
        assertEquals("Saved out.pdf", s.notice!!.text)
        s.notice!!.run()
        assertEquals(out.path, shown)
        assertFalse(s.changed)
        assertEquals(listOf("BRAVO", "CHARLIE", "DELTA"), Samples.texts(out).map { it.lines().first() })
        s.close(keepDraft = true)
    }
}
