package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Enhances the photos and scans on pages of [doc]. Only the pictures change: text stays text, and other pages that show
 * the same picture keep it as it was.
 */
internal class PdfTone(private val doc: PDDocument) {
    /** How many pictures were enhanced, and how many couldn't be read. */
    class Done(val changed: Int, val failed: Int)

    private class Made(val image: PDImageXObject?, val failed: Boolean)
    /** A picture that's on many pages is made once and shared again. */
    private val made = IdentityHashMap<COSBase, HashMap<LiveTone, Made>>()
    private var changed = 0
    private var failed = 0
    /** Groups within groups, for one page: some files have them without end. */
    private var groups = 0

    fun apply(page: PDPage, tone: LiveTone): Done {
        changed = 0; failed = 0; groups = 0
        PdfPages.own(page)
        page.resources?.let { walk(it, tone, 0) }
        return Done(changed, failed)
    }

    private fun walk(res: PDResources, tone: LiveTone, depth: Int) {
        for (name in res.xObjectNames.toList()) {
            when (val x = runCatching { res.getXObject(name) }.getOrNull()) {
                is PDImageXObject -> if (photo(x)) {
                    val m = made.getOrPut(x.cosObject) { HashMap() }.getOrPut(tone) { enhance(x, tone) }
                    if (m.failed) failed++
                    m.image?.let { res.put(name, it); changed++ }
                }
                is PDFormXObject -> if (depth < 6 && groups < 200 && holds(x.resources, Collections.newSetFromMap(IdentityHashMap()))) {
                    groups++
                    // A copy of the group, with a list of pictures of its own: other pages may use the same one.
                    val mine = PDFormXObject(twin(x.cosObject))
                    mine.resources?.let { walk(it, tone, depth + 1) }
                    res.put(name, mine)
                }
            }
        }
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

    private fun enhance(img: PDImageXObject, tone: LiveTone): Made {
        val cos = img.cosObject
        val soft = cos.getItem(COSName.SMASK)
        val mask = cos.getDictionaryObject(COSName.MASK)
        // One colour that counts as see-through, or colours mixed with those behind: neither survives a change.
        if (mask != null && mask !is COSStream || (cos.getDictionaryObject(COSName.SMASK) as? COSStream)?.containsKey(COSName.getPDFName("Matte")) == true) return Made(null, true)
        return try {
            val read = PdfPictures.read(img, SIDE)
            val raw = read ?: (if (img.width.toLong() * img.height <= 16_000_000) PdfPictures.drawn(img) else null) ?: return Made(null, true)
            val new = try { PhotoTones.apply(raw, tone) } finally { raw.recycle() }
            new.setHasAlpha(false)
            val jpg = try { JPEGFactory.createFromImage(doc, new, 0.9f) } finally { new.recycle() }
            if (read != null) PdfPictures.profile(img)?.let { jpg.cosObject.setItem(COSName.COLORSPACE, it) }
            if (soft != null) jpg.cosObject.setItem(COSName.SMASK, soft) else if (mask != null) jpg.cosObject.setItem(COSName.MASK, cos.getItem(COSName.MASK))
            Made(jpg, false)
        } catch (e: InterruptedException) { throw e } catch (_: Exception) { Made(null, true) } catch (_: OutOfMemoryError) { Made(null, true) }
    }

    companion object {
        /** Sharp enough to print a page with; a bigger photo is read smaller. */
        private const val SIDE = 3000

        /** Page [index] of [file] as a PDF of its own, for looking at it: written to [out]. */
        fun single(file: File, index: Int, out: File) {
            PdfTools.load(file, null).use { src ->
                src.isAllSecurityToBeRemoved = true
                PDDocument().use { d -> PdfPages.bring(d, src, listOf(index)); d.save(out) }
            }
        }

        /** The page in [single] as it looks enhanced, written to [out]. Nothing's written when no picture on it changed. */
        fun look(single: File, tone: LiveTone, out: File): Done = PdfTools.load(single, null).use { d ->
            PdfTone(d).apply(d.getPage(0), tone).also { if (it.changed > 0) d.save(out) }
        }
    }
}
