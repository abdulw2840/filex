package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.io.InputStream

/**
 * Reads pictures out of a PDF with their real colours. The PDF library takes everything but plain RGB and grey for RGB:
 * pictures with a palette, a grey colour profile or printing colours come out garbled, plain grey ones see-through, and
 * JPEGs can't be read smaller than they are. Here each kind is read the way it's written; what can't be read for sure
 * gives null, and is better left as it is.
 */
internal object PdfPictures {
    /** More dots than this aren't kept in memory at once: it's about 100 MB. */
    const val MOST = 25_000_000L

    private sealed interface Colors
    private data object Gray : Colors
    private data object Rgb : Colors
    private class Palette(val colors: IntArray) : Colors

    /**
     * [img] without what's see-through. Read smaller right away when that's enough: its longer side keeps at least
     * [side] pixels if it has that many.
     */
    fun read(img: PDImageXObject, side: Int = Int.MAX_VALUE): Bitmap? = runCatching { read(img.cosObject, side, mask = false) }.getOrNull()

    /**
     * [read] in two steps: this one takes what it needs out of the PDF, the one it gives back does the unpacking and can
     * run on any thread, while the PDF is used for something else. What it makes can be written to.
     */
    fun prepare(img: PDImageXObject, side: Int = Int.MAX_VALUE): (() -> Bitmap?)? = taken(img.cosObject, side)?.let { t -> { t.full() } }

    /** The same for picture [d], when it's to be looked at first. */
    fun taken(d: COSStream, side: Int = Int.MAX_VALUE): Taken? = runCatching { prepare(d, side, mask = false) }.getOrNull()

    /** A picture that doesn't need its PDF any more. [sub]: so many times smaller than it is each way is enough. */
    class Taken(private val width: Int, private val height: Int, private val sub: Int, private val unpack: (Int) -> Bitmap?) {
        /** What's unpacked already. */
        constructor(b: Bitmap) : this(b.width, b.height, 1, { b })

        /** All of it. Can be written to. */
        fun full(): Bitmap? = unpack(sub)

        /** Only to look at, never to be changed: at least [side] dots along its longer side, if it has that many. */
        fun small(side: Int): Bitmap? {
            var k = sub
            while (maxOf(width, height) / (k * 2) >= side) k *= 2
            return unpack(k)
        }
    }

    /** [img] as it's meant to be seen, see-through parts included: for saving it as a file of its own. */
    fun whole(img: PDImageXObject): Bitmap? = runCatching {
        val d = img.cosObject
        val b = read(d, Int.MAX_VALUE, mask = false) ?: return null
        val soft = d.getDictionaryObject(COSName.SMASK) as? COSStream
        val hard = if (soft == null) d.getDictionaryObject(COSName.MASK) as? COSStream else null
        val m = (soft ?: hard)?.let { read(it, Int.MAX_VALUE, mask = true) } ?: return b
        val fit = if (m.width == b.width && m.height == b.height) m else Bitmap.createScaledBitmap(m, b.width, b.height, true).also { m.recycle() }
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val color = IntArray(b.width); val cover = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(color, 0, b.width, 0, y, b.width, 1)
            fit.getPixels(cover, 0, b.width, 0, y, b.width, 1)
            for (x in color.indices) {
                val v = cover[x] and 0xFF
                // A soft mask says how solid a dot is; in a hard one, a set dot is left out.
                color[x] = (color[x] and 0xFFFFFF) or ((if (soft != null) v else 255 - v) shl 24)
            }
            out.setPixels(color, 0, b.width, 0, y, b.width, 1)
        }
        b.recycle(); fit.recycle()
        out
    }.getOrNull()

    /**
     * [img] the way Android's own PDF renderer draws it, dot for dot on white: for the kinds that aren't read here, like
     * printing colours, JPEG 2000 and JBIG2. Its longer side has at most [side] dots. Null when Android can't draw it either.
     */
    fun drawn(img: PDImageXObject, side: Int = Int.MAX_VALUE): Bitmap? = drawn(img.cosObject, side, bare = false)

    /** [bare]: without its mask, for a picture that gets the same mask again. */
    fun drawn(img: COSStream, side: Int = Int.MAX_VALUE, bare: Boolean = false): Bitmap? = runCatching {
        val masks = if (bare) listOf(COSName.SMASK, COSName.MASK).mapNotNull { k -> img.getItem(k)?.let { k to it } } else emptyList()
        masks.forEach { (k, _) -> img.removeItem(k) }
        try { draw(img, side) } finally { masks.forEach { (k, v) -> img.setItem(k, v) } }
    }.getOrNull()

    private fun draw(img: COSStream, side: Int): Bitmap? = runCatching {
        val w = img.getInt(COSName.WIDTH, 0); val h = img.getInt(COSName.HEIGHT, 0)
        if (w <= 0 || h <= 0) return null
        val f = File(System.getProperty("java.io.tmpdir") ?: return null, "filex_live_${System.nanoTime()}.pdf")
        try {
            PDDocument().use { d ->
                // No page may be longer than 200 inches.
                val k = minOf(1f, 14_000f / maxOf(w, h))
                val page = PDPage(PDRectangle(w * k, h * k))
                d.addPage(page)
                val name = COSName.getPDFName("P")
                page.resources = PDResources(COSDictionary().apply { setItem(COSName.XOBJECT, COSDictionary().apply { setItem(name, img) }) })
                page.setContents(PDStream(d).apply { createOutputStream().use { it.write("${w * k} 0 0 ${h * k} 0 0 cm /P Do".toByteArray()) } })
                d.save(f)
            }
            PdfOpen.open(f).use { open -> open.pdf.openPage(0).use { p ->
                // What it can't decode it leaves out without a word: a blank picture isn't one.
                val probe = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                p.render(probe, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val px = IntArray(48 * 48).also { probe.getPixels(it, 0, 48, 0, 0, 48, 48); probe.recycle() }
                if (px.all { it ushr 24 == 0 }) return null
                val z = minOf(1f, side.toFloat() / maxOf(w, h), kotlin.math.sqrt((if (side == Int.MAX_VALUE) WHOLE else MOST).toFloat() / (w.toFloat() * h)))
                Bitmap.createBitmap((w * z).toInt().coerceAtLeast(1), (h * z).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                    p.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    setHasAlpha(false)
                }
            } }
        } finally { f.delete() }
    }.getOrNull()

    /** What the numbers of an RGB picture stand for when it isn't plain RGB (a colour profile): a copy made of the same numbers needs it too. */
    fun profile(img: PDImageXObject): COSBase? = profile(img.cosObject)

    fun profile(img: COSStream): COSBase? =
        img.getItem(COSName.COLORSPACE)?.takeIf { img.getDictionaryObject(COSName.COLORSPACE) is COSArray && colors(img.getDictionaryObject(COSName.COLORSPACE), 0) == Rgb }

    private fun read(d: COSStream, side: Int, mask: Boolean): Bitmap? = prepare(d, side, mask)?.full()

    private fun prepare(d: COSStream, side: Int, mask: Boolean): Taken? {
        val w = d.getInt(COSName.WIDTH, 0); val h = d.getInt(COSName.HEIGHT, 0)
        val stencil = d.getBoolean(COSName.IMAGE_MASK, false)
        if (w <= 0 || h <= 0 || (stencil && !mask)) return null
        val colors: Colors = if (stencil) Gray else colors(d.getDictionaryObject(COSName.COLORSPACE), 0) ?: return null
        val bits = if (stencil) 1 else d.getInt(COSName.BITS_PER_COMPONENT, 8)
        val flip = flipped(d, colors, bits) ?: return null
        val stream = PDStream(d)
        var sub = smaller(w, h, side) ?: return null
        if (stream.filters.orEmpty().any { it == COSName.DCT_DECODE || it == COSName.DCT_DECODE_ABBREVIATION }) {
            if (flip || colors is Palette || rawColors(d)) return null
            val bytes = stream.createInputStream(listOf(COSName.DCT_DECODE.name, COSName.DCT_DECODE_ABBREVIATION.name)).use { it.readBytes() }
            // Known now rather than later: what Android can't read is tried in another way.
            val look = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, look)
            if (look.outWidth <= 0 || look.outHeight <= 0) return null
            // Its real size, whatever the PDF says about it.
            sub = smaller(look.outWidth, look.outHeight, side) ?: return null
            return Taken(look.outWidth, look.outHeight, sub) { k -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = k; inMutable = true }) }
        }
        if (bits !in setOf(1, 2, 4, 8, 16)) return null
        return stream.createInputStream().use { dots(it, w, h, bits, colors, flip, sub) }?.let { Taken(it) }
    }

    /** All of a picture is wanted: up to so many dots, about 160 MB. */
    private const val WHOLE = 40_000_000L

    /** How many times smaller [w] × [h] dots are read when its longer side has to keep [side] of them; null: too big for all of it. */
    private fun smaller(w: Int, h: Int, side: Int): Int? {
        if (side == Int.MAX_VALUE) return if (w.toLong() * h > WHOLE) null else 1
        var sub = 1
        while (maxOf(w, h) / (sub * 2) >= side || (w / sub).toLong() * (h / sub) > MOST) sub *= 2
        return sub
    }

    /** [img] is a JPEG that every app shows the way the PDF does: plain colours, nothing see-through. */
    fun plainJpeg(img: PDImageXObject): Boolean = runCatching {
        val d = img.cosObject
        val c = colors(d.getDictionaryObject(COSName.COLORSPACE), 0)
        img.suffix == "jpg" && (c == Gray || c == Rgb) && flipped(d, c, 8) == false && !rawColors(d) &&
            d.getDictionaryObject(COSName.SMASK) == null && d.getDictionaryObject(COSName.MASK) == null
    }.getOrDefault(false)

    /** Dots row by row, [sub] × [sub] of them averaged into one. Null when there are fewer than there should be. */
    private fun dots(input: InputStream, w: Int, h: Int, bits: Int, colors: Colors, flip: Boolean, sub: Int): Bitmap? {
        val parts = if (colors == Rgb) 3 else 1
        val row = ByteArray(((w.toLong() * parts * bits + 7) / 8).toInt())
        val ow = (w + sub - 1) / sub; val oh = (h + sub - 1) / sub
        val top = (1 shl minOf(bits, 8)) - 1
        val level = IntArray(top + 1) { i -> (i * 255 / top).let { if (flip) 255 - it else it } }
        val palette = (colors as? Palette)?.colors
        val r = IntArray(ow); val g = IntArray(ow); val b = IntArray(ow); val line = IntArray(ow)
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(false)
        for (oy in 0 until oh) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            r.fill(0); g.fill(0); b.fill(0)
            val rows = minOf(sub, h - oy * sub)
            repeat(rows) {
                if (!input.fill(row)) { out.recycle(); return null }
                var i = 0
                for (x in 0 until w) {
                    val at = x / sub
                    if (parts == 3) {
                        r[at] += level[sample(row, i, bits)]; g[at] += level[sample(row, i + 1, bits)]; b[at] += level[sample(row, i + 2, bits)]
                        i += 3
                        continue
                    }
                    val v = sample(row, i++, bits)
                    if (palette == null) { r[at] += level[v]; continue }
                    val c = palette[minOf(v, palette.size - 1)]
                    r[at] += (c shr 16) and 0xFF; g[at] += (c shr 8) and 0xFF; b[at] += c and 0xFF
                }
            }
            for (x in 0 until ow) {
                val n = rows * minOf(sub, w - x * sub)
                line[x] = (0xFF shl 24) or if (colors == Gray) r[x] / n * 0x010101 else ((r[x] / n) shl 16) or ((g[x] / n) shl 8) or (b[x] / n)
            }
            out.setPixels(line, 0, ow, 0, oy, ow, 1)
        }
        return out
    }

    /** Number [i] of a row in which each takes [bits] bits (of 16, the upper 8 are enough). */
    private fun sample(row: ByteArray, i: Int, bits: Int): Int = when (bits) {
        8 -> row[i].toInt() and 0xFF
        16 -> row[i * 2].toInt() and 0xFF
        else -> { val at = i * bits; ((row[at shr 3].toInt() and 0xFF) shr (8 - bits - (at and 7))) and ((1 shl bits) - 1) }
    }

    private fun InputStream.fill(row: ByteArray): Boolean {
        var at = 0
        while (at < row.size) { val n = read(row, at, row.size - at); if (n <= 0) return false; at += n }
        return true
    }

    private fun colors(cs: COSBase?, depth: Int): Colors? {
        val name = (cs as? COSName ?: (cs as? COSArray)?.takeIf { it.size() > 0 }?.getObject(0) as? COSName)?.name ?: return null
        val list = cs as? COSArray
        return when (name) {
            "DeviceGray", "G", "CalGray" -> Gray
            "DeviceRGB", "RGB", "CalRGB" -> Rgb
            "ICCBased" -> {
                val p = list?.getObject(1) as? COSStream ?: return null
                val other = p.getDictionaryObject(COSName.ALTERNATE)
                if (((other as? COSArray)?.getObject(0) as? COSName)?.name == "Lab") return null
                when (p.getInt(COSName.N, 0)) { 1 -> Gray; 3 -> Rgb; else -> null }
            }
            "Indexed", "I" -> if (list == null || list.size() < 4 || depth > 0) null else palette(list)
            else -> null
        }
    }

    private fun palette(cs: COSArray): Palette? {
        val parts = when (colors(cs.getObject(1), 1)) { Gray -> 1; Rgb -> 3; else -> return null }
        val count = ((cs.getObject(2) as? COSNumber)?.intValue() ?: return null).coerceIn(0, 255) + 1
        val table = when (val t = cs.getObject(3)) { is COSString -> t.bytes; is COSStream -> t.createInputStream().use { it.readBytes() }; else -> return null }
        fun at(i: Int) = if (i < table.size) table[i].toInt() and 0xFF else 0
        return Palette(IntArray(count) { i -> if (parts == 1) at(i) * 0x010101 else (at(i * 3) shl 16) or (at(i * 3 + 1) shl 8) or at(i * 3 + 2) })
    }

    /** Whether dark and light are swapped; null: stretched in some other way that isn't handled here. */
    private fun flipped(d: COSStream, colors: Colors, bits: Int): Boolean? {
        val v = (d.getDictionaryObject(COSName.DECODE) as? COSArray ?: return false).toFloatArray().toList()
        if (colors is Palette) return if (v.size >= 2 && v[0] == 0f && v[1] == ((1 shl bits) - 1).toFloat()) false else null
        val pairs = v.chunked(2)
        return if (pairs.all { it == listOf(0f, 1f) }) false else if (pairs.all { it == listOf(1f, 0f) }) true else null
    }

    /** A JPEG that says its numbers are RGB already: Android would convert them once more. */
    private fun rawColors(d: COSStream): Boolean {
        val how = d.getDictionaryObject(COSName.DECODE_PARMS)
        val all = if (how is COSArray) (0 until how.size()).map { how.getObject(it) } else listOf(how)
        return all.any { it is COSDictionary && it.getInt(COSName.getPDFName("ColorTransform"), 1) == 0 }
    }
}
