package com.filex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Environment
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveJob
import com.filex.app.core.pdf.LiveOutput
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfPageLetters
import com.filex.app.core.pdf.PdfShow
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.beforeTurn
import com.filex.app.ui.pdf.live.LiveSession
import com.filex.app.ui.pdf.live.Placed
import com.filex.app.ui.pdf.live.paintSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * PDFs as they turn up in the wild: broken, ancient, exotic. A public collection of them is put on the emulator by
 * .github/scripts/wild-tests.sh; without it there's nothing to do here. Each is opened, changed and saved three ways,
 * and what was saved is compared with the screen. A file that takes the whole process down is skipped the next time.
 */
@RunWith(AndroidJUnit4::class)
class LiveWildTest {
    private val from = File(Environment.getExternalStorageDirectory(), "Download/filex-wild")
    private val dir = Samples.dir("wild")
    private val begun = File(Samples.shots, "begun.txt")
    private val results = File(Samples.shots, "wild.txt")
    private var kept = 0
    /** What's known so far about the file that's being tried. */
    @Volatile private var reached = ""

    private fun <T> main(block: suspend CoroutineScope.() -> T): T = runBlocking(Dispatchers.Main, block)

    @Test fun realFiles() {
        val files = from.listFiles { f -> f.extension == "pdf" }.orEmpty().sortedBy { it.name }
        assumeTrue(files.isNotEmpty())
        val seen = if (begun.exists()) begun.readLines().toSet() else emptySet()
        for (f in files) {
            if (f.name in seen) continue
            begun.appendText(f.name + "\n")
            var said = "TOO SLOW"
            val t = Thread { said = try { one(f) } catch (e: Throwable) { "FAILED\t${e.javaClass.simpleName}: ${e.message}\t${e.stackTrace.take(6).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}" } }
            t.start(); t.join(100_000)
            results.appendText("${f.name}\t${said.replace("\n", " ")}\n")
            // Where it hangs, if it does.
            if (t.isAlive) results.appendText("${f.name}\tHANGS\t${reached.replace("\n", " ")}\t${t.stackTrace.take(16).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}\n")
            // Nothing stops a thread that's lost in a broken file, and nothing brings Android 8's renderer back once it
            // gave up: the next run goes on after it.
            if (t.isAlive || "shows no more PDFs" in said) android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    private fun one(f: File): String {
        val began = SystemClock.elapsedRealtime()
        reached = "opening"
        try { PdfTools.decryptedCopy(f, null).let { if (it != f) it.delete() } } catch (_: PdfTools.WrongPassword) { return "PASSWORD" } catch (e: Throwable) { return "CAN'T BE READ\t${e.message}" }
        val s = main { LiveSession(Samples.ctx) }
        try {
            if (!main { s.open(listOf(f.path)) }) return "NOT OPENED\t${s.notice?.text}"
            val source = s.sources.single()
            // Comments and answers are drawn into the pages in the background.
            if (runCatching { PdfTools.load(source.plain).use { PdfShow.needed(it) } }.getOrDefault(false)) { var n = 0; while (source.view == source.plain && n++ < 60) Thread.sleep(100) }
            val opened = SystemClock.elapsedRealtime() - began

            val first = s.doc.pages.first()
            val ratio = s.map(first).let { it.height / it.width }
            val words = LiveText(9001, 0.5f, ratio * 0.5f, 0f, "Checked", 0.06f, 0xFFD32F2F.toInt(), back = 0xFFFFFFFF.toInt())
            // Written on, the same page once more, turned and cropped, and the rest as it is.
            val doc = LiveDoc(s.doc.pages.flatMapIndexed { i, p ->
                when (i) { 0 -> listOf(p.copy(marks = listOf(words)), p.copy(id = 9000)); 1 -> listOf(p.copy(turn = 90, crop = Margins(0.05f, 0.1f, 0.05f, 0.02f).beforeTurn(90))); else -> listOf(p) }
            })
            val said = StringBuilder("${doc.pages.size} pages, opened in $opened ms")
            fun round(what: String, d: LiveDoc, output: LiveOutput, files: Map<Int, File> = mapOf(source.id to source.plain), skip: Int = 0) {
                val out = File(dir, "$what.pdf")
                val log = Samples.Log()
                val t = SystemClock.elapsedRealtime()
                reached = "$said\t$what: saving"
                PdfTools.run(LiveJob(d, files, output, f.nameWithoutExtension, f, out), log)
                val took = SystemClock.elapsedRealtime() - t
                reached = "$said\t$what: saved in $took ms, comparing"
                if (skip == 0) main { s.edit { d } }
                val off = compare(s, d, out, "${f.nameWithoutExtension}-$what", skip)
                if (what == "plain") PdfTools.load(out).use { x ->
                    // In the order it was written: on a line of the page's own, the letters of both would be mixed.
                    runCatching { PdfPageLetters(x.getPage(0)).orders }.onSuccess { l -> if (l.none { o -> "Checked" in o.joinToString("") { it.unicode.orEmpty() } }) said.append("\t!! the text isn't there") }.onFailure { said.append("\t(text can't be read: ${it.message})") }
                }
                said.append("\t$what ${"%.4f".format(off)} in $took ms, ${f.length() / 1024} → ${out.length() / 1024} KB")
                log.warnings.forEach { said.append(" ($it)") }
                out.delete()
            }
            round("plain", doc, LiveOutput())
            round("small", doc, LiveOutput(shrink = CompressPreset.BALANCED))
            round("hide", doc.change(first.id) { it.copy(marks = listOf(LiveHide(9002, PdfBox(0.1f, ratio * 0.1f, 0.9f, ratio * 0.4f), 0xFF000000.toInt()), words)) }, LiveOutput())
            // Added to another PDF.
            val other = Samples.report(File(dir, "other.pdf"))
            round("added", LiveDoc(listOf(LivePage(9003, PageFrom.Pdf(-1, 0))) + doc.pages), LiveOutput(), mapOf(-1 to other, source.id to source.plain), skip = 1)
            return said.toString()
        } finally {
            main { s.close(keepDraft = false) }
        }
    }

    /** The largest difference between the screen and the file, over the first pages after [skip]; pictures are kept where it's large. */
    private fun compare(s: LiveSession, d: LiveDoc, out: File, name: String, skip: Int): Float {
        val look = PdfShow.copy(out)
        try {
            var worst = 0f
            for (i in skip until minOf(skip + 4, d.pages.size)) {
                val p = d.pages[i]
                // Drawn as large as the screen has it and made smaller the same way: thin lines come out alike then.
                val saved = Samples.render(look ?: out, i, 1000).let { Bitmap.createScaledBitmap(it, 500, (it.height / 2).coerceAtLeast(1), true) }
                val shown = main {
                    val picture = s.renderer.picture(p.from, 1000)
                    val map = s.map(p)
                    Bitmap.createBitmap(500, (500 * map.height / map.width).toInt().coerceIn(1, 4000), Bitmap.Config.ARGB_8888).also { paintSheet(Canvas(it), s, p, i, Placed(map, 500f / map.width, 0f, 0f), picture); delay(1) }
                }
                val off = Samples.unlike(shown, saved)
                if (off > 0.04f && kept < 90) { kept++; Samples.keepBoth(shown, saved, "wild-$name-${i + 1}") }
                worst = maxOf(worst, off)
            }
            return worst
        } finally { look?.delete() }
    }
}
