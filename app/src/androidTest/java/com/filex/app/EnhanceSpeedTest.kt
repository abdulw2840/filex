package com.filex.app

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveJob
import com.filex.app.core.pdf.LiveOutput
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.Tone
import com.filex.app.ui.pdf.live.LiveSession
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** How long enhancing takes for a PDF of photographed pages, 12 megapixels each. The times are kept with the pictures of the run. */
@RunWith(AndroidJUnit4::class)
class EnhanceSpeedTest {
    private val dir = Samples.dir("speed")
    private val notes = File(Samples.shots, "speed.txt")

    private inline fun <T> time(what: String, block: () -> T): T {
        val from = SystemClock.elapsedRealtime()
        val r = block()
        val line = "$what: ${SystemClock.elapsedRealtime() - from} ms"
        android.util.Log.i("filex-speed", line)
        notes.appendText(line + "\n")
        return r
    }

    /** [n] pages, each with a photo of its own (the same dots, but another picture in the file). */
    private fun scan(n: Int): File = File(dir, "scan$n.pdf").also { f ->
        val photo = Samples.dimSheet(File(dir, "photo.jpg"), 3000, 4000).readBytes()
        PDDocument().use { d ->
            repeat(n) {
                val img = JPEGFactory.createFromStream(d, photo.inputStream())
                val p = PDPage(PDRectangle.A4); d.addPage(p)
                PDPageContentStream(d, p).use { it.drawImage(img, 20f, 50f, 555f, 740f) }
            }
            d.save(f)
        }
    }

    @Test fun pageByPageAndSaving() = runBlocking {
        val n = 16
        val f = scan(n)
        val s = withContext(Dispatchers.Main) { LiveSession(Samples.ctx) }
        assertTrue(withContext(Dispatchers.Main) { s.open(listOf(f.path)) })
        val tone = LiveTone(Tone.PAPER)
        fun page(i: Int) = PageFrom.Pdf(0, i)
        withContext(Dispatchers.Main) {
            time("first page") { assertNotNull(s.renderer.picture(page(0), 1080, tone)) }
            time("all $n pages, one after the other") { for (i in 0 until n) assertNotNull(s.renderer.picture(page(i), 1080, tone)) }
            s.close(keepDraft = false)
        }
        fun save(name: String, output: LiveOutput, t: LiveTone?) = File(dir, "$name.pdf").also { out ->
            time("saving $name") { PdfTools.run(LiveJob(LiveDoc(List(n) { LivePage(it + 1L, page(it), tone = t) }), mapOf(0 to f), output, "x", null, out), Samples.Log()) }
            assertEquals(n, Samples.pages(out))
        }
        save("enhanced", LiveOutput(), tone)
        // Every page's photo is bright now, and still there.
        for (i in listOf(0, 7, 15)) {
            val was = Samples.render(f, i, 400); val now = Samples.render(File(dir, "enhanced.pdf"), i, 400)
            if (i == 0) Samples.keepBoth(was, now, "speed-saved")
            // The margin right of the writing, and the writing itself.
            assertTrue("dim before: ${Samples.light(was, 0.86f, 0.5f, 0.89f, 0.6f)}", Samples.light(was, 0.86f, 0.5f, 0.89f, 0.6f) < 110)
            assertTrue("paper of page ${i + 1}: ${Samples.light(now, 0.86f, 0.5f, 0.89f, 0.6f)}", Samples.light(now, 0.86f, 0.5f, 0.89f, 0.6f) > 225)
            assertTrue("writing of page ${i + 1}", Samples.dark(now, 0.2f, 0.3f, 0.8f, 0.7f, 110) > 3000)
        }
        save("smaller", LiveOutput(shrink = CompressPreset.BALANCED), null)
        save("black and white", LiveOutput(gray = true), null)
        assertTrue("the photos got smaller", File(dir, "smaller.pdf").length() < f.length())
        Unit
    }

    /** "Use on all pages": everything gets done without anybody going there, and the screen stays free meanwhile. */
    @Test fun allPagesInTheBackground() = runBlocking {
        val n = 16
        val f = scan(n)
        val s = withContext(Dispatchers.Main) { LiveSession(Samples.ctx) }
        assertTrue(withContext(Dispatchers.Main) { s.open(listOf(f.path)) })
        // How long the screen's thread is held up at most.
        val worst = java.util.concurrent.atomic.AtomicLong()
        val watch = Thread { runCatching { while (true) { val from = SystemClock.elapsedRealtime(); runBlocking { withContext(Dispatchers.Main) {} }; worst.accumulateAndGet(SystemClock.elapsedRealtime() - from, ::maxOf); Thread.sleep(8) } } }.apply { isDaemon = true; start() }
        val tone = LiveTone(Tone.PAPER)
        time("all $n pages in the background") {
            withContext(Dispatchers.Main) { s.edit { d -> d.change(d.pages.map { it.id }.toSet()) { it.copy(tone = tone) } } }
            val end = SystemClock.elapsedRealtime() + 120_000
            while (withContext(Dispatchers.Main) { s.enhancedSoFar.first } < n && SystemClock.elapsedRealtime() < end) delay(20)
        }
        watch.interrupt()
        notes.appendText("the screen waited at most ${worst.get()} ms\n")
        withContext(Dispatchers.Main) {
            assertEquals(n to n, s.enhancedSoFar)
            time("then going to every page") { for (i in 0 until n) assertNotNull(s.renderer.picture(PageFrom.Pdf(0, i), 1080, tone)) }
            // Another strength, then all of it taken back: nothing is left to do.
            s.edit { d -> d.change(d.pages.map { it.id }.toSet()) { it.copy(tone = tone.copy(strength = 0.5f)) } }
            assertEquals(0, s.enhancedSoFar.first)
            s.undo()
            assertEquals(n to n, s.enhancedSoFar)
            s.close(keepDraft = false)
        }
        delay(1500)
        assertEquals("copies left behind", emptyList<String>(), Samples.ctx.cacheDir.list()!!.filter { it.startsWith("filex_live_tone") })
    }
}
