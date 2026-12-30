package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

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
 * Enhances the photos and scans on pages of [doc]: those that are shown there ([PdfPhotos]). Only the pictures change: text
 * stays text, and other pages that show the same picture keep it as it was. [side]: how sharp a photo has to stay; bigger
 * ones may be read smaller.
 *
 * It goes in three steps, because only one thread may touch a PDF: [begin] takes the photos of a page out of it,
 * [Page.work] does the heavy part on any thread, and [Page.finish] puts them back.
 */
internal class PdfTone(private val doc: PDDocument, private val side: Int = SIDE, private val quality: Int = 90) {
    /** How many pictures were enhanced, and how many couldn't be. */
    class Done(val changed: Int, val failed: Int)

    /** Photos that are one sheet of paper together, or of which only a part is seen: the light is what's seen of all of them. */
    internal class Sheet(private var pieces: List<Pair<PdfPictures.Taken, Lie>>, private val ratio: Float) {
        private var light: PhotoLight? = null

        @Synchronized fun light(): PhotoLight = light ?: run {
            val n = PhotoTones.LOOK
            val w = (if (ratio > 1f) n / ratio else n.toFloat()).roundToInt().coerceAtLeast(8); val h = (if (ratio > 1f) n.toFloat() else n * ratio).roundToInt().coerceAtLeast(8)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                val c = Canvas(b)
                c.drawColor(Color.WHITE)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                for ((taken, l) in pieces) {
                    // Twice as many dots as needed: they're averaged a little on the way.
                    val p = taken.small((2 * max(hypot(l.ux * w, l.uy * h), hypot(l.vx * w, l.vy * h))).roundToInt().coerceAtLeast(16)) ?: continue
                    c.drawBitmap(p, Matrix().apply {
                        setValues(floatArrayOf(l.ux * w / p.width, l.vx * w / p.height, l.x * w, l.uy * h / p.width, l.vy * h / p.height, l.y * h, 0f, 0f, 1f))
                    }, paint)
                }
                PhotoTones.light(b)
            } finally { b.recycle() }
        }.also { light = it; pieces = emptyList() }
    }

    /** [lie]: where in its [sheet] it is. [plain]: it was read as it is, so it may need the colour profile it came with. */
    internal class Photo(
        private val from: COSStream, private val tone: LiveTone, private val quality: Int,
        private var taken: PdfPictures.Taken?, private val plain: Boolean, private var sheet: Sheet?, private val lie: Lie,
    ) {
        private var tried = false
        private var jpeg: Jpeg? = null
        private var image: PDImageXObject? = null

        /** The heavy part. A photo that's on several pages is done once; who comes second waits. */
        @Synchronized fun work(wide: Boolean) {
            val t = taken
            if (tried || t == null) return
            try {
                // Looked at before any piece of it is changed.
                val light = sheet?.light()?.on(lie)
                val raw = t.full()
                if (raw != null) jpeg = Jpeg.of(PhotoTones.change(raw, tone, light ?: PhotoTones.light(raw), wide).apply { setHasAlpha(false) }, quality)
            } catch (e: InterruptedException) { throw e } catch (_: Exception) {} catch (_: OutOfMemoryError) {}
            tried = true
            // The packed original isn't needed any more: a PDF can have hundreds of them.
            taken = null; sheet = null
        }

        /** What it became, in [doc]; null: it stays as it is. */
        @Synchronized fun put(doc: PDDocument): PDImageXObject? {
            image?.let { return it }
            val j = jpeg ?: return null
            jpeg = null
            return j.into(doc).also { new ->
                val d = new.cosObject
                if (plain) PdfPictures.profile(from)?.let { d.setItem(COSName.COLORSPACE, it) }
                if (from.getDictionaryObject(COSName.SMASK) != null) d.setItem(COSName.SMASK, from.getItem(COSName.SMASK))
                else if (from.getDictionaryObject(COSName.MASK) != null) d.setItem(COSName.MASK, from.getItem(COSName.MASK))
                // The layer it's on: a hidden one stays hidden.
                from.getItem(COSName.OC)?.let { d.setItem(COSName.OC, it) }
                image = new
            }
        }
    }

    /** Where a photo is listed. */
    internal class Place(val res: PDResources, val name: COSName, val photo: Photo)

    /** A page being enhanced. */
    internal inner class Page {
        val photos = ArrayList<Photo>()
        val places = ArrayList<Place>()

        /** Needs nothing of the PDF: any thread will do. [wide]: use several, somebody is waiting. */
        fun work(wide: Boolean) = photos.forEach { it.work(wide) }

        fun finish(): Done {
            val done = Collections.newSetFromMap(IdentityHashMap<Photo, Boolean>())
            for (p in places) p.photo.put(doc)?.let { p.res.put(p.name, it); done.add(p.photo) }
            return Done(done.size, photos.size - done.size)
        }
    }

    /** What one photo becomes depends on the tone, and on the others when it's only a piece. Those that become the same are in the PDF once. */
    private val made = IdentityHashMap<COSBase, HashMap<Any, Photo>>()
    private val sheets = HashMap<Any, Sheet>()
    private val numbers = IdentityHashMap<COSBase, Int>()
    /** Groups within groups, for one page: some files have them without end. */
    private var groups = 0

    fun begin(page: PDPage, tone: LiveTone): Page {
        val out = Page()
        val shown = PdfPhotos.on(page)
        val areas = PdfPhotos.areas(shown)
        if (areas.isEmpty() || tone.strength <= 0f) return out
        PdfPages.own(page)
        val g = PageGeometry(page)
        val todo = IdentityHashMap<COSBase, Photo>()
        for (a in areas) {
            val here = shown.filter { a.contains((it.box.left + it.box.right) / 2, (it.box.top + it.box.bottom) / 2) }
            prepare(here, a, g.shownW, g.shownH, tone, todo, out)
        }
        groups = 0
        page.resources?.let { put(it, todo, 0, out) }
        return out
    }

    /** Takes the pictures in [pieces], which make up the area [a] of a page of [w] × [h] points, out of the PDF. */
    private fun prepare(pieces: List<PhotoPlace>, a: PdfBox, w: Float, h: Float, tone: LiveTone, todo: MutableMap<COSBase, Photo>, page: Page) {
        val aw = (a.right - a.left) * w; val ah = (a.bottom - a.top) * h
        val alone = pieces.size == 1 && pieces[0].whole
        val lies = pieces.map { it.lie.within(a) }
        // The same pieces in the same places on another page are the same sheet.
        val key: Any = if (alone) tone else tone to pieces.indices.map { i ->
            val l = lies[i]
            numbers.getOrPut(pieces[i].image) { numbers.size } to floatArrayOf(l.x, l.y, l.ux, l.uy, l.vx, l.vy).map { (it * 1000).roundToInt() }
        }
        val new = ArrayList<Pair<PdfPictures.Taken, Lie>>()
        fun sheet() = if (alone) null else sheets.getOrPut(key) { Sheet(new, ah / aw) }
        for ((i, p) in pieces.withIndex()) {
            val d = p.image
            // Shown twice on this page: the first place counts.
            if (todo.containsKey(d)) continue
            val known = made[d]?.get(key)
            val photo = known ?: run {
                // As sharp as if the whole area were one picture of [side] dots.
                val l = lies[i]
                val pw = d.getInt(COSName.WIDTH, 1); val ph = d.getInt(COSName.HEIGHT, 1)
                val dots = max(pw / hypot(l.ux * aw, l.uy * ah).coerceAtLeast(0.01f), ph / hypot(l.vx * aw, l.vy * ah).coerceAtLeast(0.01f)) * max(aw, ah)
                val enough = (side * (max(pw, ph) / dots)).roundToInt().coerceIn(1, side)
                val read = PdfPictures.taken(d, enough)
                // Kinds only Android's own PDF renderer can draw.
                val taken = read ?: PdfPictures.drawn(d, enough, bare = true)?.let { PdfPictures.Taken(it) }
                if (taken != null) new += taken to l
                Photo(d, tone, quality, taken, read != null, sheet(), l).also { made.getOrPut(d) { HashMap() }[key] = it }
            }
            todo[d] = photo
            page.photos += photo
        }
    }

    /** Remembers every place in [res] where one of the pictures [todo] is listed. Other pages that use the same lists keep theirs. */
    private fun put(res: PDResources, todo: Map<COSBase, Photo>, depth: Int, page: Page) {
        val things = res.cosObject.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return
        for (name in things.keySet().toList()) {
            val x = things.getDictionaryObject(name) as? COSStream ?: continue
            val photo = todo[x]
            if (photo != null) { page.places += Place(res, name, photo); continue }
            if (x.getNameAsString(COSName.SUBTYPE) != "Form" || depth >= 12 || groups >= 200 || !holds(x, todo, Collections.newSetFromMap(IdentityHashMap()))) continue
            groups++
            // A copy of the group, with a list of pictures of its own: other pages may use the same one.
            val mine = PDFormXObject(twin(x))
            mine.resources?.let { put(it, todo, depth + 1, page) }
            res.put(name, mine)
        }
    }

    private fun holds(form: COSStream, todo: Map<COSBase, Photo>, seen: MutableSet<COSBase>, depth: Int = 0): Boolean {
        val things = (form.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return false
        if (depth > 12 || !seen.add(things)) return false
        return things.keySet().any { k -> val x = things.getDictionaryObject(k) as? COSStream; x != null && (todo.containsKey(x) || x.getNameAsString(COSName.SUBTYPE) == "Form" && holds(x, todo, seen, depth + 1)) }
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

    private companion object {
        /** Sharp enough to print a page with; a bigger photo is read smaller. */
        const val SIDE = 3000
    }
}
