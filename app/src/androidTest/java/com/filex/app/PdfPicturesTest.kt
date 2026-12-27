package com.filex.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfPictures
import com.filex.app.core.pdf.PdfTools
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Pictures in every kind of colour a PDF can have: read right, saved right, and the same to look at once they're made smaller. */
@RunWith(AndroidJUnit4::class)
class PdfPicturesTest {
    private val dir = Samples.dir("pictures")
    private val w = 1800
    private val h = 1200

    /** What they show: four colours on a slope from dark to light, with some grain, so it doesn't pack down to nothing. */
    private val seen = IntArray(w * h).also { px ->
        val rnd = java.util.Random(7)
        for (y in 0 until h) for (x in 0 until w) {
            val base = 45 + 150 * x / w + rnd.nextInt(21) - 10
            val left = x < w / 2; val top = y < h / 2
            fun part(more: Boolean) = (base + if (more) 50 else -30).coerceIn(0, 255)
            px[y * w + x] = Color.rgb(part(left && top), part(!left), part(!top))
        }
    }

    private fun lum(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
    private fun gray(v: Int) = Color.rgb(v, v, v)
    private fun few(c: Int) = (Color.red(c) shr 5 shl 5) or (Color.green(c) shr 5 shl 2) or (Color.blue(c) shr 6)
    private fun fewColor(i: Int) = Color.rgb((i shr 5) * 255 / 7, ((i shr 2) and 7) * 255 / 7, (i and 3) * 85)
    private fun least(c: Int) = (Color.red(c) shr 6 shl 2) or (Color.green(c) shr 7 shl 1) or (Color.blue(c) shr 7)
    private fun leastColor(i: Int) = Color.rgb((i shr 2) * 85, ((i shr 1) and 1) * 255, (i and 1) * 255)

    /** One number per dot, [bits] wide, every row beginning with a new byte. */
    private fun pack(bits: Int, value: (Int) -> Int): ByteArray {
        val row = (w * bits + 7) / 8
        val out = ByteArray(row * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * row + (x * bits shr 3)
            out[i] = (out[i].toInt() or (value(seen[y * w + x]) shl (8 - bits - (x * bits and 7)))).toByte()
        }
        return out
    }

    private fun each(vararg parts: (Int) -> Int) = ByteArray(w * h * parts.size) { i -> parts[i % parts.size](seen[i / parts.size]).toByte() }

    private fun stream(d: PDDocument, data: ByteArray): COSStream = d.document.createCOSStream().also { s -> s.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) } }

    private fun image(d: PDDocument, bits: Int, space: COSBase, data: ByteArray): COSStream = stream(d, data).apply {
        setItem(COSName.TYPE, COSName.XOBJECT); setItem(COSName.SUBTYPE, COSName.IMAGE)
        setInt(COSName.WIDTH, w); setInt(COSName.HEIGHT, h); setInt(COSName.BITS_PER_COMPONENT, bits)
        setItem(COSName.COLORSPACE, space)
    }

    private fun profile(d: PDDocument, n: Int) = COSArray().apply {
        add(COSName.ICCBASED)
        add(stream(d, ByteArray(64)).apply { setInt(COSName.N, n); setItem(COSName.ALTERNATE, if (n == 1) COSName.DEVICEGRAY else COSName.DEVICERGB) })
    }

    private fun palette(size: Int, color: (Int) -> Int) = ByteArray(size * 3) { i -> color(i / 3).let { c -> when (i % 3) { 0 -> Color.red(c); 1 -> Color.green(c); else -> Color.blue(c) } }.toByte() }

    /** [color]: what a dot has to look like; null when filex isn't expected to read this kind. [shrinks]: Compress makes it smaller. */
    private class Kind(val name: String, val shrinks: Boolean, val color: ((Int) -> Int)?, val make: (PDDocument) -> COSStream)

    private val kinds = listOf(
        Kind("grey", true, { gray(lum(it)) }) { d -> image(d, 8, COSName.DEVICEGRAY, pack(8, ::lum)) },
        Kind("grey-profile", true, { gray(lum(it)) }) { d -> image(d, 8, profile(d, 1), pack(8, ::lum)) },
        Kind("grey-4bit", false, { gray((lum(it) shr 4) * 17) }) { d -> image(d, 4, COSName.DEVICEGRAY, pack(4) { lum(it) shr 4 }) },
        Kind("black-white", false, { gray(if (lum(it) > 127) 255 else 0) }) { d ->
            image(d, 1, COSName.DEVICEGRAY, pack(1) { if (lum(it) > 127) 0 else 1 }).apply { setItem(COSName.DECODE, COSArray().apply { add(COSInteger.ONE); add(COSInteger.ZERO) }) }
        },
        Kind("colour", true, { it }) { d -> image(d, 8, COSName.DEVICERGB, each(Color::red, Color::green, Color::blue)) },
        Kind("colour-profile", true, { it }) { d -> image(d, 8, profile(d, 3), each(Color::red, Color::green, Color::blue)) },
        Kind("colour-16bit", true, { it }) { d -> image(d, 16, COSName.DEVICERGB, each(Color::red, { 0x55 }, Color::green, { 0xAA }, Color::blue, { 0x11 })) },
        Kind("palette", true, { fewColor(few(it)) }) { d ->
            image(d, 8, COSArray().apply { add(COSName.INDEXED); add(COSName.DEVICERGB); add(COSInteger.get(255)); add(COSString(palette(256, ::fewColor))) }, pack(8, ::few))
        },
        Kind("palette-4bit", false, { leastColor(least(it)) }) { d ->
            image(d, 4, COSArray().apply { add(COSName.INDEXED); add(COSName.DEVICERGB); add(COSInteger.get(15)); add(stream(d, palette(16, ::leastColor))) }, pack(4, ::least))
        },
        Kind("print-colours", false, null) { d -> image(d, 8, COSName.DEVICECMYK, each({ 255 - Color.red(it) }, { 255 - Color.green(it) }, { 255 - Color.blue(it) }, { 0 })) },
    )

    private fun pdf(k: Kind): File = File(dir, "${k.name}.pdf").also { f ->
        PDDocument().use { d ->
            val p = PDPage(PDRectangle(600f, 400f)); d.addPage(p)
            PDPageContentStream(d, p).use { it.drawImage(PDImageXObject(PDStream(k.make(d)), null), 0f, 0f, 600f, 400f) }
            d.save(f)
        }
    }

    private fun <R> picture(f: File, block: (PDImageXObject) -> R): R = PDDocument.load(f).use { d -> d.getPage(0).resources.let { r -> block(r.getXObject(r.xObjectNames.first()) as PDImageXObject) } }

    /** The largest difference in any colour, over dots spread across the picture. */
    private fun off(b: Bitmap, color: (Int) -> Int): Int {
        var worst = 0
        for (y in 3 until h step 41) for (x in 5 until w step 37) {
            val c = b.getPixel(x, y); val e = color(seen[y * w + x])
            worst = maxOf(worst, abs(Color.red(c) - Color.red(e)), abs(Color.green(c) - Color.green(e)), abs(Color.blue(c) - Color.blue(e)))
        }
        return worst
    }

    /** The same for two renderings, compared in fields, so grain and edges don't matter. */
    private fun apart(a: Bitmap, b: Bitmap): Int {
        fun field(x: Bitmap, i: Int, j: Int): IntArray {
            val s = IntArray(3); var n = 0
            for (py in j * x.height / 8 until (j + 1) * x.height / 8) for (px in i * x.width / 12 until (i + 1) * x.width / 12) { val c = x.getPixel(px, py); s[0] += Color.red(c); s[1] += Color.green(c); s[2] += Color.blue(c); n++ }
            return IntArray(3) { s[it] / n }
        }
        var worst = 0
        for (j in 0 until 8) for (i in 0 until 12) { val p = field(a, i, j); val q = field(b, i, j); for (k in 0..2) worst = maxOf(worst, abs(p[k] - q[k])) }
        return worst
    }

    @Test fun everyKindIsReadAsItIsMeant() {
        for (k in kinds) picture(pdf(k)) { img ->
            val b = PdfPictures.whole(img)
            if (k.color == null) { assertNull("${k.name} can't be read for sure", b); return@picture }
            assertNotNull(k.name, b)
            assertEquals(k.name, w to h, b!!.width to b.height)
            assertTrue("${k.name} is off by ${off(b, k.color)}", off(b, k.color) <= 1)
            // Smaller right away: every dot the average of those it stands for.
            val s = PdfPictures.read(img, 500)!!
            assertEquals(k.name, 900 to 600, s.width to s.height)
            val full = Bitmap.createScaledBitmap(b, 900, 600, true)
            assertTrue("${k.name} smaller is off by ${apart(full, s)}", apart(full, s) <= 2)
        }
    }

    @Test fun seeThroughPartsStaySeeThrough() {
        val f = File(dir, "mask.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle(600f, 400f)); d.addPage(p)
            val s = image(d, 8, COSName.DEVICERGB, each(Color::red, Color::green, Color::blue))
            // Solid on the left, half see-through on the right.
            s.setItem(COSName.SMASK, stream(d, ByteArray(100 * 50) { if (it % 100 < 50) 255.toByte() else 128.toByte() }).apply {
                setItem(COSName.TYPE, COSName.XOBJECT); setItem(COSName.SUBTYPE, COSName.IMAGE); setInt(COSName.WIDTH, 100); setInt(COSName.HEIGHT, 50); setInt(COSName.BITS_PER_COMPONENT, 8); setItem(COSName.COLORSPACE, COSName.DEVICEGRAY)
            })
            PDPageContentStream(d, p).use { it.drawImage(PDImageXObject(PDStream(s), null), 0f, 0f, 600f, 400f) }
            d.save(f)
        }
        picture(f) { img ->
            val b = PdfPictures.whole(img)!!
            assertEquals(255, Color.alpha(b.getPixel(200, 600))); assertEquals(128f, Color.alpha(b.getPixel(1600, 600)).toFloat(), 2f)
        }
        // It isn't touched when the file is made smaller.
        val out = File(dir, "mask-small.pdf")
        val before = Samples.render(f, 0, 600)
        PdfTools.run(PdfJob.SmartCompress(f, CompressPreset.BALANCED, out, null), Samples.Log())
        assertTrue(apart(before, Samples.render(out, 0, 600)) <= 3)
    }

    @Test fun smallerLooksTheSame() {
        val said = StringBuilder()
        var bad = 0
        for (k in kinds) {
            val f = pdf(k); val out = File(dir, "${k.name}-small.pdf")
            PdfTools.run(PdfJob.SmartCompress(f, CompressPreset.BALANCED, out, null), Samples.Log())
            val a = Samples.render(f, 0, 600); val b = Samples.render(out, 0, 600)
            val off = apart(a, b)
            Samples.keepBoth(a, b, "smaller-${k.name}")
            val small = out.length() < f.length() * 0.8
            said.append("${k.name}: off by $off, ${f.length() / 1024} → ${out.length() / 1024} KB\n")
            if (off > 6 || (k.shrinks && !small)) bad++
        }
        File(Samples.shots, "smaller.txt").writeText(said.toString())
        assertEquals("these came out wrong:\n$said", 0, bad)
    }

    @Test fun aBigPhotoGetsSmaller() {
        val f = File(dir, "photo.pdf")
        val jpg = Samples.picture(File(dir, "photo.jpg"), 3000, 2000)
        PDDocument().use { d ->
            val p = PDPage(PDRectangle(600f, 400f)); d.addPage(p)
            val img = jpg.inputStream().use { PDImageXObject(d, it, COSName.DCT_DECODE, 3000, 2000, 8, PDDeviceRGB.INSTANCE) }
            PDPageContentStream(d, p).use { it.drawImage(img, 0f, 0f, 600f, 400f) }
            d.save(f)
        }
        val out = File(dir, "photo-small.pdf")
        val log = Samples.Log()
        PdfTools.run(PdfJob.SmartCompress(f, CompressPreset.BALANCED, out, null), log)
        assertTrue("${f.length()} → ${out.length()} ${log.warnings}", out.length() < f.length() * 0.7)
        picture(out) { assertTrue("${it.width}", it.width in 800..1300) }
        assertTrue(apart(Samples.render(f, 0, 600), Samples.render(out, 0, 600)) <= 4)
    }

    @Test fun picturesAreSavedWithTheirColours() {
        for (k in kinds) {
            val log = Samples.Log()
            val made = PdfTools.run(PdfJob.ExtractImages(pdf(k), File(dir, "out").apply { mkdirs() }, k.name, null), log)
            val files = made.flatMap { if (it.isDirectory) it.listFiles().orEmpty().toList() else listOf(it) }
            val b = BitmapFactory.decodeFile(files.single().path)
            // Printing colours are drawn by Android itself: they come out the way every page shows them.
            if (k.color == null) {
                assertEquals(w to h, b.width to b.height)
                assertTrue(apart(Samples.render(pdf(k), 0, 600), Bitmap.createScaledBitmap(b, 600, 400, true)) <= 3)
                continue
            }
            assertTrue("${k.name} is off by ${off(b, k.color)}", off(b, k.color) <= 1)
        }
    }
}
