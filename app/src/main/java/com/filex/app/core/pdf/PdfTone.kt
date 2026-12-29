package com.filex.app.core.pdf

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap

/** A picture packed as a JPEG, ready to go into a PDF. */
internal class Jpeg(val bytes: ByteArray, val width: Int, val height: Int) {
    fun into(doc: PDDocument) = PDImageXObject(doc, ByteArrayInputStream(bytes), COSName.DCT_DECODE, width, height, 8, PDDeviceRGB.INSTANCE)

    companion object {
        /** [b] has nothing see-through; it's gone after this. */
        fun of(b: Bitmap, quality: Int): Jpeg = try {
            val o = ByteArrayOutputStream((b.width * b.height / 5).coerceIn(16_384, 8 shl 20))
            if (!b.compress(Bitmap.CompressFormat.JPEG, quality, o)) throw IOException("The picture couldn't be packed")
            Jpeg(o.toByteArray(), b.width, b.height)
        } finally { b.recycle() }
    }
}

/**
 * Enhances the photos and scans on pages of [doc]. Only the pictures change: text stays text, and other pages that show
 * the same picture keep it as it was. [side]: how sharp they have to stay; bigger photos may be read smaller.
 *
 * It goes in three steps, because only one thread may touch a PDF: [begin] takes the photos of a page out of it,
 * [Page.work] does the heavy part on any thread, and [Page.finish] puts them back.
 */
internal class PdfTone(private val doc: PDDocument, private val side: Int = SIDE, private val quality: Int = 90) {
    /** How many pictures were enhanced, how many couldn't be read, and whether any is less sharp than the original. */
    class Done(val changed: Int, val failed: Int, val reduced: Boolean)

    internal class Photo(private val tone: LiveTone, private var read: (() -> Bitmap?)?, private val quality: Int, private val from: PDImageXObject, private val plain: Boolean) {
        private val full = maxOf(from.width, from.height)
        private var tried = false
        private var jpeg: Jpeg? = null
        private var image: PDImageXObject? = null
        var reduced = false; private set

        /** The heavy part. A photo that's on several pages is done once; who comes second waits. */
        @Synchronized fun work(wide: Boolean) {
            val read = read
            if (tried || read == null) return
            try {
                val raw = read()
                if (raw != null) {
                    reduced = maxOf(raw.width, raw.height) < full * 0.9f
                    jpeg = Jpeg.of(PhotoTones.change(raw, tone, wide).apply { setHasAlpha(false) }, quality)
                }
            } catch (e: InterruptedException) { throw e } catch (_: Exception) {} catch (_: OutOfMemoryError) {}
            tried = true
            // The packed original isn't needed any more: a PDF can have hundreds of them.
            this.read = null
        }

        /** What it became, in [doc]; null: it stays as it is. */
        @Synchronized fun put(doc: PDDocument): PDImageXObject? {
            image?.let { return it }
            val j = jpeg ?: return null
            jpeg = null
            val cos = from.cosObject
            return j.into(doc).also { new ->
                if (plain) PdfPictures.profile(from)?.let { new.cosObject.setItem(COSName.COLORSPACE, it) }
                val soft = cos.getItem(COSName.SMASK)
                if (soft != null) new.cosObject.setItem(COSName.SMASK, soft) else cos.getItem(COSName.MASK)?.let { new.cosObject.setItem(COSName.MASK, it) }
                image = new
            }
        }
    }

    /** Where a photo is shown. */
    internal class Place(val res: PDResources, val name: COSName, val photo: Photo)

    /** A page being enhanced. */
    internal inner class Page {
        val places = ArrayList<Place>()
        val empty get() = places.isEmpty()

        /** Needs nothing of the PDF: any thread will do. [wide]: use several, somebody is waiting. */
        fun work(wide: Boolean) = places.forEach { it.photo.work(wide) }

        fun finish(): Done {
            var changed = 0; var failed = 0; var reduced = false
            for (p in places) {
                val new = p.photo.put(doc)
                if (new == null) failed++ else { p.res.put(p.name, new); changed++; if (p.photo.reduced) reduced = true }
            }
            return Done(changed, failed, reduced)
        }
    }

    /** A picture that's on many pages is made once and shared again. */
    private val photos = IdentityHashMap<COSBase, HashMap<LiveTone, Photo>>()
    /** Groups within groups, for one page: some files have them without end. */
    private var groups = 0

    fun apply(page: PDPage, tone: LiveTone): Done = begin(page, tone).also { it.work(wide = true) }.finish()

    fun begin(page: PDPage, tone: LiveTone): Page {
        groups = 0
        PdfPages.own(page)
        return Page().also { p -> page.resources?.let { walk(it, tone, 0, p) } }
    }

    private fun walk(res: PDResources, tone: LiveTone, depth: Int, page: Page) {
        for (name in res.xObjectNames.toList()) {
            when (val x = runCatching { res.getXObject(name) }.getOrNull()) {
                is PDImageXObject -> if (photo(x)) page.places += Place(res, name, photos.getOrPut(x.cosObject) { HashMap() }.getOrPut(tone) { take(x, tone) })
                is PDFormXObject -> if (depth < 6 && groups < 200 && holds(x.resources, Collections.newSetFromMap(IdentityHashMap()))) {
                    groups++
                    // A copy of the group, with a list of pictures of its own: other pages may use the same one.
                    val mine = PDFormXObject(twin(x.cosObject))
                    mine.resources?.let { walk(it, tone, depth + 1, page) }
                    res.put(name, mine)
                }
            }
        }
    }

    private fun take(x: PDImageXObject, tone: LiveTone): Photo {
        val cos = x.cosObject
        val mask = cos.getDictionaryObject(COSName.MASK)
        // One colour that counts as see-through, or colours mixed with those behind: neither survives a change.
        if (mask != null && mask !is COSStream || (cos.getDictionaryObject(COSName.SMASK) as? COSStream)?.containsKey(COSName.getPDFName("Matte")) == true) return Photo(tone, null, quality, x, false)
        val read = PdfPictures.prepare(x, side)
        if (read != null) return Photo(tone, read, quality, x, true)
        // Kinds only Android's own PDF renderer can draw.
        val drawn = if (x.width.toLong() * x.height <= 16_000_000) PdfPictures.drawn(x) else null
        return Photo(tone, drawn?.let { b -> { b } }, quality, x, false)
    }

    private fun holds(res: PDResources?, seen: MutableSet<COSBase>): Boolean {
        if (res == null || !seen.add(res.cosObject)) return false
        return res.xObjectNames.any { n -> when (val x = runCatching { res.getXObject(n) }.getOrNull()) { is PDImageXObject -> photo(x); is PDFormXObject -> holds(x.resources, seen); else -> false } }
    }

    private fun twin(s: COSStream): COSStream {
        val out = doc.document.createCOSStream()
        for ((k, v) in s.entrySet()) if (k != COSName.LENGTH) out.setItem(k, v)
        (s.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.let { r ->
            val mine = COSDictionary(r)
            (r.getDictionaryObject(COSName.XOBJECT) as? COSDictionary)?.let { mine.setItem(COSName.XOBJECT, COSDictionary(it)) }
            out.setItem(COSName.RESOURCES, mine)
        }
        s.createRawInputStream().use { i -> out.createRawOutputStream().use { i.copyTo(it) } }
        return out
    }

    /** Not a logo, a line or a stencil, and not black and white already. */
    private fun photo(x: PDImageXObject): Boolean =
        !x.isStencil && x.width >= 160 && x.height >= 160 && x.cosObject.getInt(COSName.BITS_PER_COMPONENT, 8) > 1

    companion object {
        /** Sharp enough to print a page with; a bigger photo is read smaller. */
        const val SIDE = 3000
        /** Sharp enough to fill the screen with a page. */
        const val SCREEN = 1400
    }
}
