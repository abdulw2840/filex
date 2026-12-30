package com.filex.app.core.pdf

import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.util.Matrix
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where the dots of a picture are within an area, both in parts of it (0 to 1, from the top left): the picture's top left
 * corner is at ([x], [y]), its width runs along ([ux], [uy]), its height along ([vx], [vy]). Pictures can lie on their side.
 */
class Lie(val x: Float, val y: Float, val ux: Float, val uy: Float, val vx: Float, val vy: Float) {
    /** The upright box around it. */
    val box: PdfBox get() {
        val xs = floatArrayOf(x, x + ux, x + vx, x + ux + vx); val ys = floatArrayOf(y, y + uy, y + vy, y + uy + vy)
        return PdfBox(xs.min(), ys.min(), xs.max(), ys.max())
    }

    /** The same picture seen from [area], which it's (partly) in. */
    fun within(area: PdfBox): Lie {
        val w = (area.right - area.left).coerceAtLeast(1e-6f); val h = (area.bottom - area.top).coerceAtLeast(1e-6f)
        return Lie((x - area.left) / w, (y - area.top) / h, ux / w, uy / h, vx / w, vy / h)
    }

    /** It is the area, the right way up. */
    val isWhole get() = floatArrayOf(x, y, ux - 1f, uy, vx, vy - 1f).all { abs(it) < 0.002f }
}

/** A photo or scan on a page: how it lies on the page as it's shown, and the box it's seen in (the rest may be cut off). */
internal class PhotoPlace(val image: COSStream, val lie: Lie, val box: PdfBox) {
    /** Nothing of it is cut off. */
    val whole: Boolean get() {
        val all = lie.box
        val w = (all.right - all.left) * 0.01f; val h = (all.bottom - all.top) * 0.01f
        return box.left - all.left <= w && all.right - box.right <= w && box.top - all.top <= h && all.bottom - box.bottom <= h
    }
}

/** Finds the photos and scans on a page: those that are really shown, not everything its file lists for it. */
internal object PdfPhotos {
    private val matte = COSName.getPDFName("Matte")

    /**
     * [d] has enough dots for a photo, or for a piece of one: scans can be saved in strips. Not a logo, a line or a stencil,
     * and not black and white already. One colour that counts as see-through, or colours mixed with those behind, wouldn't
     * survive a change: such pictures stay as they are.
     */
    private fun photo(d: COSStream): Boolean {
        val w = d.getInt(COSName.WIDTH, 0); val h = d.getInt(COSName.HEIGHT, 0)
        if (d.getBoolean(COSName.IMAGE_MASK, false) || min(w, h) < 8 || w.toLong() * h < 160 * 160 || d.getInt(COSName.BITS_PER_COMPONENT, 8) <= 1) return false
        val mask = d.getDictionaryObject(COSName.MASK)
        return (mask == null || mask is COSStream) && (d.getDictionaryObject(COSName.SMASK) as? COSStream)?.containsKey(matte) != true
    }

    private fun things(res: PDResources?) = res?.cosObject?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary
    private fun kind(d: COSStream) = d.getNameAsString(COSName.SUBTYPE)

    /** Quick: without looking at what's done with them. */
    private fun mayHave(things: COSDictionary?, seen: MutableSet<COSBase>, depth: Int = 0): Boolean {
        if (things == null || depth > 12 || !seen.add(things)) return false
        return things.keySet().any { k ->
            val x = things.getDictionaryObject(k) as? COSStream
            when (x?.let(::kind)) {
                "Image" -> photo(x)
                "Form" -> mayHave((x.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary, seen, depth + 1)
                else -> false
            }
        }
    }

    /** About how much memory the biggest photo on [page] takes while it's worked on. */
    fun weight(page: PDPage): Long = runCatching {
        val seen = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        fun most(l: COSDictionary?, depth: Int): Long = if (l == null || depth > 12 || !seen.add(l)) 0L else l.keySet().maxOfOrNull { k ->
            val x = l.getDictionaryObject(k) as? COSStream
            when (x?.let(::kind)) {
                "Image" -> minOf(x.getInt(COSName.WIDTH, 0).toLong() * x.getInt(COSName.HEIGHT, 0), PdfPictures.MOST) * 4
                "Form" -> most((x.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary, depth + 1)
                else -> 0L
            }
        } ?: 0L
        most(things(page.resources), 0)
    }.getOrDefault(0L).coerceAtLeast(24L shl 20)

    /** [but]: things that were drawn into the page only to show it. */
    fun on(page: PDPage, but: Set<COSBase> = emptySet()): List<PhotoPlace> {
        val out = ArrayList<PhotoPlace>()
        runCatching {
            if (!mayHave(things(page.resources), Collections.newSetFromMap(IdentityHashMap()))) return emptyList()
            val c = page.seen
            fun u(x: Float) = (x - c.lowerLeftX) / c.width
            fun v(y: Float) = (y - c.lowerLeftY) / c.height
            Walk(but) { d, m, cut ->
                // Cut down to nothing: it isn't seen.
                if (!photo(d) || cut != null && (cut[2] <= cut[0] || cut[3] <= cut[1])) return@Walk
                // A picture fills the square from (0, 0) to (1, 1), its first row at the top.
                fun at(a: Float, b: Float) = PdfSearch.shown(page, u(m.scaleX * a + m.shearX * b + m.translateX), v(m.shearY * a + m.scaleY * b + m.translateY))
                val (ox, oy) = at(0f, 1f); val (rx, ry) = at(1f, 1f); val (dx, dy) = at(0f, 0f)
                val lie = Lie(ox, oy, rx - ox, ry - oy, dx - ox, dy - oy)
                val all = lie.box
                val seen = if (cut == null) PageLight.WHOLE else PdfSearch.shown(page, u(cut[0]), v(cut[1]), u(cut[2]), v(cut[3]))
                val box = PdfBox(maxOf(all.left, seen.left, 0f), maxOf(all.top, seen.top, 0f), minOf(all.right, seen.right, 1f), minOf(all.bottom, seen.bottom, 1f))
                if (box.right > box.left && box.bottom > box.top) out += PhotoPlace(d, lie, box)
            }.processPage(page)
        }
        return out
    }

    /**
     * The areas of a page that are photos. Pieces that touch each other are one: a scan in strips is still one sheet of
     * paper. What's too small on the page to matter is left out.
     */
    fun areas(places: List<PhotoPlace>): List<PdfBox> = join(places.map { it.box }).filter { (it.right - it.left) * (it.bottom - it.top) >= 0.01f }

    internal fun join(boxes: List<PdfBox>): List<PdfBox> {
        // Those in here never touch each other.
        val out = ArrayList<PdfBox>()
        val near = 0.003f
        for (box in boxes) {
            var a = box
            var at = out.size
            while (true) {
                val k = out.indexOfFirst { b -> b.left <= a.right + near && b.right >= a.left - near && b.top <= a.bottom + near && b.bottom >= a.top - near }
                if (k < 0) break
                // Grown: it may touch others now.
                a = out.removeAt(k).union(a)
                at = minOf(at, k)
            }
            out.add(minOf(at, out.size), a)
        }
        return out
    }

    /**
     * Follows a page's content as a viewer would, without drawing anything. [found] gets each picture, how it's placed, and
     * the box everything outside of is cut off (left, bottom, right, top; null: nothing is).
     */
    private class Walk(private val but: Set<COSBase>, private val found: (COSStream, Matrix, FloatArray?) -> Unit) : PDFStreamEngine() {
        private var depth = 0
        /** Some files draw the same few things without end, others are maps with a million lines. */
        private var most = 4000
        private var steps = 0
        private val until = System.nanoTime() + 3_000_000_000L

        private var clip: FloatArray? = null
        private val clips = ArrayList<FloatArray?>()
        /** So many of them belong to what the group being looked at is part of. */
        private var floor = 0
        /** The box around the shape that's being drawn: it may be what's cut to next. */
        private var shape: FloatArray? = null
        private var cut = false

        init { addOperator(Concatenate()); addOperator(Save()); addOperator(Restore()) }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (++steps and 1023 == 0 && System.nanoTime() > until) throw IllegalStateException("too much on this page")
            fun n(i: Int) = (operands.getOrNull(i) as? COSNumber)?.floatValue() ?: 0f
            when (operator.name) {
                "Do" -> (operands.firstOrNull() as? COSName)?.let(::thing)
                "q" -> { super.processOperator(operator, operands); clips.add(clip) }
                "Q" -> { super.processOperator(operator, operands); if (clips.size > floor) clip = clips.removeAt(clips.size - 1) }
                "re" -> { val x = n(0); val y = n(1); val w = n(2); val h = n(3); corners(x, y, x + w, y + h) }
                "m", "l" -> point(n(0), n(1))
                "v", "y" -> { point(n(0), n(1)); point(n(2), n(3)) }
                "c" -> { point(n(0), n(1)); point(n(2), n(3)); point(n(4), n(5)) }
                "W", "W*" -> cut = true
                "n", "f", "F", "f*", "S", "s", "B", "B*", "b", "b*" -> { if (cut) clip = meet(clip, shape); cut = false; shape = null }
                else -> super.processOperator(operator, operands)
            }
        }

        private fun thing(name: COSName) {
            if (most-- <= 0) return
            val x = things(resources)?.getDictionaryObject(name) as? COSStream ?: return
            val now = graphicsState.currentTransformationMatrix
            when (kind(x)) {
                "Image" -> found(x, now.clone(), clip)
                "Form" -> if (depth < 12 && x !in but) {
                    val form = resources.getXObject(name) as? PDFormXObject ?: return
                    val before = clip; val under = floor
                    floor = clips.size
                    // It's cut to its own box, which lies on the page as its own matrix says.
                    form.bBox?.let { b ->
                        val m = form.matrix.multiply(now)
                        shape = null
                        for ((px, py) in listOf(b.lowerLeftX to b.lowerLeftY, b.upperRightX to b.lowerLeftY, b.lowerLeftX to b.upperRightY, b.upperRightX to b.upperRightY)) point(px, py, m)
                        clip = meet(clip, shape)
                    }
                    shape = null; cut = false
                    depth++
                    try { showForm(form) } finally {
                        depth--
                        while (clips.size > floor) clips.removeAt(clips.size - 1)
                        floor = under; clip = before; shape = null; cut = false
                    }
                }
            }
        }

        private fun corners(x0: Float, y0: Float, x1: Float, y1: Float) { point(x0, y0); point(x1, y0); point(x0, y1); point(x1, y1) }

        private fun point(x: Float, y: Float, m: Matrix = graphicsState.currentTransformationMatrix) {
            val px = m.scaleX * x + m.shearX * y + m.translateX; val py = m.shearY * x + m.scaleY * y + m.translateY
            val s = shape
            if (s == null) shape = floatArrayOf(px, py, px, py)
            else { if (px < s[0]) s[0] = px; if (py < s[1]) s[1] = py; if (px > s[2]) s[2] = px; if (py > s[3]) s[3] = py }
        }

        private fun meet(a: FloatArray?, b: FloatArray?): FloatArray? = when {
            a == null -> b
            b == null -> a
            else -> floatArrayOf(max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3]))
        }
    }
}
