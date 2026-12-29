package com.filex.app

import com.filex.app.core.pdf.Lie
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfPhotos
import com.filex.app.core.pdf.PhotoLight
import com.filex.app.core.pdf.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Photos on a page: pieces that belong together, and the light of a whole sheet used for each of them. */
class PhotoPlacesTest {
    private fun near(a: PdfBox, b: PdfBox) = assertTrue("$a isn't $b", abs(a.left - b.left) + abs(a.top - b.top) + abs(a.right - b.right) + abs(a.bottom - b.bottom) < 1e-4f)

    @Test fun stripsAreOneSheet() {
        val strips = List(12) { PdfBox(0f, it / 12f, 1f, (it + 1) / 12f) }
        near(PdfPhotos.join(strips).single(), PdfBox(0f, 0f, 1f, 1f))
        near(PdfPhotos.join(strips.reversed()).single(), PdfBox(0f, 0f, 1f, 1f))
        // Every second one first: the gaps between them are closed later.
        near(PdfPhotos.join(strips.filterIndexed { i, _ -> i % 2 == 0 } + strips.filterIndexed { i, _ -> i % 2 == 1 }).single(), PdfBox(0f, 0f, 1f, 1f))
        // Two photos next to each other stay two.
        assertEquals(2, PdfPhotos.join(listOf(PdfBox(0f, 0f, 0.4f, 1f), PdfBox(0.5f, 0f, 1f, 1f))).size)
        assertEquals(emptyList<PdfBox>(), PdfPhotos.join(emptyList()))
    }

    @Test fun whereAPictureLies() {
        // On its side: its width runs down the page, its height to the left.
        val l = Lie(1f, 0f, 0f, 1f, -1f, 0f)
        near(l.box, PdfBox(0f, 0f, 1f, 1f)); assertFalse(l.isWhole)
        assertTrue(Lie(0f, 0f, 1f, 0f, 0f, 1f).isWhole)
        // The lower half of the page is all there is of the area.
        assertTrue(Lie(0f, 0.5f, 1f, 0f, 0f, 0.5f).within(PdfBox(0f, 0.5f, 1f, 1f)).isWhole)
    }

    /** A sheet that's lit from one side comes out the same, in one piece or in several. */
    @Test fun piecesGetTheLightOfTheWhole() {
        val w = 240; val h = 320
        // Bright on the left, dark on the right, with writing on it.
        fun dot(x: Int, y: Int): Int { val v = (230 - 130 * x / w).let { if (y % 16 in 6..8 && x % 20 < 14) it / 4 else it }; return (0xFF shl 24) or (v shl 16) or ((v * 0.95f).toInt() shl 8) or (v * 0.8f).toInt() }
        val px = IntArray(w * h) { dot(it % w, it / w) }
        val light = PhotoLight.of(px, w, h)
        for (tone in listOf(LiveTone(Tone.PAPER), LiveTone(Tone.INK), LiveTone(Tone.BRIGHT))) {
            val whole = IntArray(w * h)
            light.Work(tone).let { work -> for (y in 0 until h) { val r = px.copyOfRange(y * w, (y + 1) * w); work.row(r, w, 0.5f / w, 1f / w, (y + 0.5f) / h); r.copyInto(whole, y * w) } }
            var worst = 0
            val parts = 8; val ph = h / parts
            for (k in 0 until parts) {
                val work = light.on(Lie(0f, k.toFloat() / parts, 1f, 0f, 0f, 1f / parts)).Work(tone)
                for (y in 0 until ph) {
                    val at = (k * ph + y) * w
                    val r = px.copyOfRange(at, at + w); work.row(r, w, 0.5f / w, 1f / w, (y + 0.5f) / ph)
                    for (x in 0 until w) for (s in listOf(16, 8, 0)) worst = maxOf(worst, abs(((r[x] shr s) and 0xFF) - ((whole[at + x] shr s) and 0xFF)))
                }
            }
            assertTrue("${tone.kind}: $worst", worst <= 14)
            // And turned by a quarter: the dots of the picture run down the sheet.
            val side = light.on(Lie(1f, 0f, 0f, 1f, -1f, 0f)).Work(tone)
            var off = 0
            for (y in 0 until w) {
                // Row y of the turned picture is column w - 1 - y of the sheet.
                val r = IntArray(h) { px[it * w + (w - 1 - y)] }; side.row(r, h, 0.5f / h, 1f / h, (y + 0.5f) / w)
                for (x in 0 until h) for (s in listOf(16, 8, 0)) off = maxOf(off, abs(((r[x] shr s) and 0xFF) - ((whole[x * w + (w - 1 - y)] shr s) and 0xFF)))
            }
            assertTrue("${tone.kind} on its side: $off", off <= 14)
        }
    }
}
