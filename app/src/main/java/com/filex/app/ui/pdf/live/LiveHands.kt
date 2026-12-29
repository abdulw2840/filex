package com.filex.app.ui.pdf.live

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveThing
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfPageLayer
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.Trail
import com.filex.app.core.pdf.boxAround
import com.filex.app.core.pdf.extent
import com.filex.app.core.pdf.hits
import com.filex.app.core.pdf.inWidths
import com.filex.app.core.pdf.local
import com.filex.app.core.pdf.moved
import com.filex.app.core.pdf.placed
import com.filex.app.core.pdf.scaled
import com.filex.app.core.pdf.toPage
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The little buttons around the thing that's selected. */
enum class Grip { DELETE, COPY, EDIT, SIZE, WIDE, TALL }

/** Sizes that depend on the screen, in pixels. */
class Touch(val dp: Float, val slop: Float, val hold: Long) {
    /** How close a finger has to be to a button around the selection. */
    val near = 26 * dp
    val pad = 10 * dp
}

/** Corners of the frame around [m] on the screen: top left, top right, bottom right, bottom left, as the thing itself is turned. */
internal fun frame(m: LiveMark, at: Placed, touch: Touch): List<Offset> {
    if (m is LiveThing) {
        val pad = touch.pad / at.unit
        val (w, h) = m.extent(textSize)
        // Never so small that its buttons lie on top of each other.
        val least = 30 * touch.dp / at.unit
        val x = max(w / 2 + pad, least); val y = max(h / 2 + pad, least * 0.8f)
        val t = m.toPage()
        return listOf(-x to -y, x to -y, x to y, -x to y).map { (a, b) -> at.toScreen(t.x(a, b), t.y(a, b)) }
    }
    val b = at.toScreen(boxAround(m, textSize))
    val p = touch.pad
    return listOf(Offset(b.left - p, b.top - p), Offset(b.right + p, b.top - p), Offset(b.right + p, b.bottom + p), Offset(b.left - p, b.bottom + p))
}

/** The buttons around [m] and where they are. */
internal fun grips(m: LiveMark, corners: List<Offset>): List<Pair<Grip, Offset>> {
    val (a, b, c, d) = corners
    return when (m) {
        is LiveText -> listOf(Grip.DELETE to a, Grip.COPY to b, Grip.SIZE to c, Grip.EDIT to d, Grip.WIDE to (b + c) / 2f)
        is LivePicture, is LiveSign -> listOf(Grip.DELETE to a, Grip.COPY to b, Grip.SIZE to c)
        is LiveShape -> listOf(Grip.DELETE to a, Grip.COPY to b, Grip.SIZE to c) +
            if (m.kind == ShapeKind.LINE || m.kind == ShapeKind.ARROW) emptyList() else listOf(Grip.WIDE to (b + c) / 2f, Grip.TALL to (c + d) / 2f)
        is LiveHide -> listOf(Grip.DELETE to a, Grip.COPY to b, Grip.SIZE to c)
        is LiveInk, is LiveBand -> listOf(Grip.DELETE to a)
    }
}

/** What's under a finger at [p] on the page, the topmost thing first. */
internal fun markAt(page: LivePage, at: Placed, p: Offset, touch: Touch, which: (LiveMark) -> Boolean = { true }): LiveMark? {
    val q = at.toPage(p)
    val slop = 8 * touch.dp / at.unit
    return page.marks.lastOrNull { which(it) && hits(it, q.x, q.y, slop, textSize) }
}

/** What one finger does from the moment it lands until it lifts. */
internal abstract class Grab {
    /** [older]: where it was on the way there, so fast lines don't get corners. */
    abstract fun move(p: Offset, older: List<Offset>)
    abstract fun end()
    /** It lifted again without moving. */
    open fun tap() = end()
    /** Counts from the very first dot, not only once the finger has clearly moved: small letters are small moves. */
    open val eager = false
    /** Nothing has come of it yet: a finger that's just held still means the page under it. */
    open val loose = false
    /** A second finger came: it was the start of a pinch. */
    open fun cancel() {}
}

/** Everything fingers do to the page. [say]: a short tick to feel. */
internal class LiveHands(
    private val s: LiveSession, private val stage: LiveStage, private val touch: Touch,
    private val tick: () -> Unit, private val zoomAt: (LivePage, Offset) -> Unit,
) {
    /** Text of the current page, once it's read; for marking it. */
    var layer: PdfPageLayer? = null
    var onSpot: (PageFrom.Pdf, com.filex.app.core.pdf.PdfEdits.Spot) -> Unit = { _, _ -> }
    private var lastTap = 0L
    private var lastAt = Offset.Zero

    private val whole get() = s.tool == LiveTool.CROP

    /** Where the page is right now: it may still be settling into its place while a finger is already at work on it. */
    private fun now(at: Placed) = s.page?.let { stage.placed(it, whole) } ?: at

    // ------------------------------------------------------------------------------------------ what a finger takes hold of

    fun grab(p: Offset): Grab? {
        val page = s.page ?: return null
        if (!stage.settled) return null
        val at = stage.placed(page, whole)
        s.selection?.let { m ->
            val corners = frame(m, at, touch)
            grips(m, corners).filter { (it.second - p).getDistance() <= touch.near }.minByOrNull { (it.second - p).getDistance() }?.let { (grip, _) -> return handle(grip, m, at, p) }
            if (inside(corners, p) && m !is LiveBand) return Move(m, at, p)
        }
        val on = p.x in at.left..(at.left + at.width) && p.y in at.top..(at.top + at.height)
        return when (s.tool) {
            LiveTool.DRAW -> if (s.eraser) Erase(at).also { it.move(p, emptyList()) } else if (on) Draw(at, p, s.penColor, s.penWidth, marker = false) else null
            LiveTool.MARK -> if (!on) null else {
                val q = at.toPage(p)
                val l = layer
                val i = if (s.freehand || l == null) null else l.charAt(q.x, q.y / at.map.ratio, 0.045f)
                if (l != null && i != null) MarkText(at, l, i) else Draw(at, p, s.markColor, if (s.markStyle == com.filex.app.core.pdf.BandStyle.MARK) 0.024f else 0.0035f, marker = s.markStyle == com.filex.app.core.pdf.BandStyle.MARK, straight = true)
            }
            LiveTool.SHAPE -> if (on) Shape(at, p) else null
            LiveTool.HIDE -> if (on && !s.hideWords) Hide(at, p) else null
            LiveTool.CROP -> Crop(at, p)
            LiveTool.WATERMARK -> if (on && s.doc.watermark?.tiled == false) Water(at, p) else null
            LiveTool.NUMBERS -> numberAt(at)?.takeIf { (l, r) -> p.x in l.x - touch.near..r.x + touch.near && p.y in l.y - touch.near..r.y + touch.near }?.let { Num(at, p) }
            // What's on the page comes along right away, without being selected first.
            null -> markAt(page, at, p, touch) { it is LiveThing || it is LiveHide || (it is LiveInk && !it.marker) }?.takeIf { !large(it, at) }?.let { Take(it, at, p) }
            else -> null
        }
    }

    /** It takes up so much of the page, or of the screen, that a finger on it rather wants to swipe to the next page. */
    private fun large(m: LiveMark, at: Placed): Boolean {
        val b = at.toScreen(boxAround(m, textSize))
        val size = (b.right - b.left) * (b.bottom - b.top)
        return size > 0.2f * at.width * at.height || size > 0.2f * stage.area.width * stage.area.height
    }

    private fun inside(c: List<Offset>, p: Offset): Boolean {
        // On the same side of all four edges.
        var sign = 0
        for (i in 0..3) {
            val a = c[i]; val b = c[(i + 1) % 4]
            val side = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
            val now = if (side > 0) 1 else if (side < 0) -1 else 0
            if (now != 0) { if (sign == 0) sign = now else if (sign != now) return false }
        }
        return true
    }

    private fun handle(grip: Grip, m: LiveMark, at: Placed, p: Offset): Grab = when (grip) {
        Grip.DELETE -> Button(p) { s.removeMark(m.id) }
        Grip.COPY -> Button(p) { s.duplicateMark(m.id) }
        Grip.EDIT -> Button(p) { s.typing = m.id }
        Grip.SIZE -> if (m is LiveHide) Edges(m, at, p) else Size(m as LiveThing, at, p)
        Grip.WIDE -> Stretch(m as LiveThing, at, wide = true)
        Grip.TALL -> Stretch(m as LiveThing, at, wide = false)
    }

    /** A button: only when the finger lifts where it landed. */
    private inner class Button(val start: Offset, val run: () -> Unit) : Grab() {
        private var p = start
        override fun move(p: Offset, older: List<Offset>) { this.p = p }
        override fun end() { if ((p - start).getDistance() < touch.near) run() }
    }

    private inner class Move(val m: LiveMark, val at: Placed, start: Offset) : Grab() {
        private val from = at.toPage(start)
        private val box = boxAround(m, textSize)
        private var snapped = false to false
        override fun move(p: Offset, older: List<Offset>) {
            val at = now(at)
            val q = at.toPage(p)
            var dx = q.x - from.x; var dy = q.y - from.y
            // Eases into the middle of the page, across and down.
            val cx = (box.left + box.right) / 2 + dx; val cy = (box.top + box.bottom) / 2 + dy
            val midX = 0.5f; val midY = at.map.ratio / 2
            val near = 7 * touch.dp / at.unit
            val sx = abs(cx - midX) < near; val sy = abs(cy - midY) < near
            if (sx) dx += midX - cx
            if (sy) dy += midY - cy
            if ((sx && !snapped.first) || (sy && !snapped.second)) tick()
            snapped = sx to sy
            val r = at.map.ratio
            stage.guides = listOfNotNull(if (sx) at.toScreen(0.5f, 0f) to at.toScreen(0.5f, r) else null, if (sy) at.toScreen(0f, r / 2) to at.toScreen(1f, r / 2) else null)
            s.liveReplace(moved(m, dx, dy))
        }
        override fun end() { stage.guides = emptyList(); s.settle() }
        override fun tap() {
            stage.guides = emptyList()
            s.settle()
            if (m is LiveText) s.typing = m.id
        }
        override fun cancel() { stage.guides = emptyList(); s.giveUp() }
    }

    /** Something that isn't selected yet: a tap selects it, pulling at it takes it along. */
    private inner class Take(val m: LiveMark, val at: Placed, val start: Offset) : Grab() {
        private var going: Move? = null
        override val loose get() = going == null
        private fun pick() { s.finishTyping(); s.selected = m.id }
        // Its options open when it's let go: until then nothing may shift under the finger.
        override fun move(p: Offset, older: List<Offset>) { (going ?: Move(m, at, start).also { s.hold(); pick(); going = it }).move(p, older) }
        override fun end() { going?.end(); s.release() }
        override fun tap() = pick()
        override fun cancel() { going?.let { it.cancel(); s.selected = null }; s.release() }
    }

    /** Bigger, smaller and turned, all with one finger. */
    private inner class Size(val m: LiveThing, val at: Placed, start: Offset) : Grab() {
        private val mid = at.toScreen(m.cx, m.cy)
        private val v0 = start - mid
        private var snapped = false
        override fun move(p: Offset, older: List<Offset>) {
            val v = p - mid
            val by = (v.getDistance() / v0.getDistance().coerceAtLeast(1f)).coerceAtLeast(0.02f)
            val a = Math.toDegrees((atan2(v.y, v.x) - atan2(v0.y, v0.x)).toDouble()).toFloat()
            val (turn, level) = straighten(m.turn + a)
            if (level && !snapped) tick()
            snapped = level
            s.liveReplace(m.scaled(by).let { it.placed(it.cx, it.cy, turn) })
        }
        override fun end() { s.settle() }
        override fun cancel() { s.giveUp() }
    }

    /** Pulls one side of a shape or a text's box; the other side stays where it is. */
    private inner class Stretch(val m: LiveThing, val at: Placed, val wide: Boolean) : Grab() {
        private val size = m.extent(textSize)
        override fun move(p: Offset, older: List<Offset>) {
            val q = at.toPage(p)
            val (x, y) = m.local(q.x, q.y)
            val pad = touch.pad / at.unit
            val old = if (wide) size.first else size.second
            val new = ((if (wide) x else y) - pad + old / 2).coerceIn(0.02f, 3f)
            val shift = (new - old) / 2
            val t = m.toPage()
            val cx = if (wide) t.x(shift, 0f) else t.x(0f, shift)
            val cy = if (wide) t.y(shift, 0f) else t.y(0f, shift)
            val now = when (m) {
                is LiveText -> m.copy(wrap = max(new, m.size * 1.2f))
                is LiveShape -> if (wide) m.copy(width = new) else m.copy(height = new)
                else -> return
            }
            if (now is LiveText) {
                // Its top left corner stays, however many lines it becomes.
                val h = now.extent(textSize).second
                val down = (h - size.second) / 2
                s.liveReplace(now.placed(t.x(shift, down), t.y(shift, down)))
            } else s.liveReplace(now.placed(cx, cy))
        }
        override fun end() { s.settle() }
        override fun cancel() { s.giveUp() }
    }

    private inner class Edges(val m: LiveHide, val at: Placed, start: Offset) : Grab() {
        private val d: Offset
        private val far: Offset
        private val fixed: Offset
        init {
            // The corner that's held is the one shown bottom right; on a turned page that's another one of the box.
            val c = at.toScreen(m.box)
            far = Offset(c.right, c.bottom); fixed = Offset(c.left, c.top)
            d = far - start
        }
        override fun move(p: Offset, older: List<Offset>) {
            val e = p + d
            val a = at.toPage(fixed)
            val b = at.toPage(Offset(max(e.x, fixed.x + 6 * touch.dp), max(e.y, fixed.y + 6 * touch.dp)))
            s.liveReplace(m.copy(box = PdfBox(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))))
        }
        override fun end() { s.settle() }
        override fun cancel() { s.giveUp() }
    }

    private inner class Draw(val at: Placed, start: Offset, val color: Int, val width: Float, val marker: Boolean, val straight: Boolean = false) : Grab() {
        private var xy = FloatArray(256)
        private var n = 0
        private val began = System.nanoTime()
        override val eager get() = !straight
        init { add(start); show() }
        private fun add(p: Offset) {
            val q = now(at).toPage(p)
            if (n > 0 && hypot(q.x - xy[(n - 1) * 2], q.y - xy[(n - 1) * 2 + 1]) < 0.0012f) return
            if ((n + 1) * 2 > xy.size) xy = xy.copyOf(xy.size * 2)
            xy[n * 2] = q.x; xy[n * 2 + 1] = q.y; n++
        }
        private fun trail(): Trail {
            val t = Trail(xy.copyOf(n * 2))
            // A marker drawn along a line of text is meant to be straight.
            if (straight && n > 2) {
                val b = t.box(); val w = b.right - b.left; val h = b.bottom - b.top
                if (h < 0.018f && w > 4 * h) return Trail(floatArrayOf(t.x(0), (b.top + b.bottom) / 2, t.x(n - 1), (b.top + b.bottom) / 2))
                if (w < 0.018f && h > 4 * w) return Trail(floatArrayOf((b.left + b.right) / 2, t.y(0), (b.left + b.right) / 2, t.y(n - 1)))
            }
            return t
        }
        private fun show() { stage.draft = LiveInk(-1, trail(), color, width, marker) }
        override fun move(p: Offset, older: List<Offset>) { older.forEach(::add); add(p); show() }
        override fun end() { stage.draft = null; if (n > 0) s.edit { it.put(s.current, LiveInk(s.id(), trail(), color, width, marker)) } }
        override fun tap() {
            // A pen leaves a dot. Where a highlighter finds no text, a tap picks up what's marked there.
            if (straight) { stage.draft = null; s.selected = s.page?.let { markAt(it, at, lastAt, touch) }?.id } else end()
        }
        override fun cancel() { if (n > 24 && System.nanoTime() - began > 300_000_000) end() else stage.draft = null }
    }

    /** Takes away whole lines, the way they were drawn. */
    private inner class Erase(val at: Placed) : Grab() {
        override fun move(p: Offset, older: List<Offset>) {
            val page = s.page ?: return
            val at = now(at)
            val gone = (older + p).mapNotNull { markAt(page, at, it, touch) { m -> m is LiveInk || m is LiveBand } }.map { it.id }.toSet()
            stage.eraser = p
            if (gone.isNotEmpty()) { s.live { it.take(s.current, gone) }; tick() }
        }
        override fun end() { stage.eraser = null; s.settle() }
        override fun cancel() { stage.eraser = null; s.giveUp() }
    }

    private inner class MarkText(val at: Placed, val text: PdfPageLayer, val first: Int) : Grab() {
        private val start = text.wordAt(first)
        private var range = start
        init { show() }
        private fun boxes() = text.highlight(range).map { it.inWidths(at.map.ratio) }
        private fun band(id: Long) = LiveBand(id, boxes(), s.markColor, s.markStyle)
        private fun show() { stage.draft = if (boxes().isEmpty()) null else band(-1) }
        override fun move(p: Offset, older: List<Offset>) {
            val q = now(at).toPage(p)
            val i = text.charAt(q.x, q.y / at.map.ratio) ?: return
            // Whole words, in whichever direction the finger goes.
            val w = text.wordAt(i)
            val now = min(start.first, w.first)..max(start.last, w.last)
            if (now != range) { range = now; show() }
        }
        override fun end() { stage.draft = null; if (boxes().isNotEmpty()) s.edit { it.put(s.current, band(s.id())) } }
        override fun tap() {
            // A tap on something that's already marked selects it, to change or remove it.
            stage.draft = null
            val q = at.toPage(lastAt)
            val old = s.page?.marks?.lastOrNull { it is LiveBand && hits(it, q.x, q.y, 0f, textSize) }
            if (old != null) s.selected = old.id else end()
        }
        override fun cancel() { stage.draft = null }
    }

    private inner class Shape(val at: Placed, val start: Offset) : Grab() {
        private val a = at.toPage(start)
        private var b = a
        private fun shape(id: Long): LiveShape? {
            val fill = if (s.shapeFilled) s.shapeColor else null
            if (s.shape == ShapeKind.LINE || s.shape == ShapeKind.ARROW) {
                val len = hypot(b.x - a.x, b.y - a.y)
                if (len * at.unit < 8 * touch.dp) return null
                val (angle, _) = straighten(Math.toDegrees(atan2(b.y - a.y, b.x - a.x).toDouble()).toFloat())
                return LiveShape(id, (a.x + b.x) / 2, (a.y + b.y) / 2, angle, s.shape, len, 0f, s.shapeColor, s.shapeLine)
            }
            // As wide and as high as it's seen, on a turned page too.
            val m = at.map
            val w = abs(m.toShown.x(b.x, b.y) - m.toShown.x(a.x, a.y)) / m.baseW; val h = abs(m.toShown.y(b.x, b.y) - m.toShown.y(a.x, a.y)) / m.baseW
            if (max(w, h) * at.unit < 8 * touch.dp) return null
            return LiveShape(id, (a.x + b.x) / 2, (a.y + b.y) / 2, -at.map.turn.toFloat(), s.shape, max(w, 0.01f), max(h, 0.01f), s.shapeColor, s.shapeLine, fill)
        }
        override fun move(p: Offset, older: List<Offset>) { b = now(at).toPage(p); stage.draft = shape(-1) }
        override fun end() { stage.draft = null; shape(s.id())?.let { s.put(it) } }
        override fun tap() {
            stage.draft = null
            val old = s.page?.let { markAt(it, at, start, touch) }
            if (old != null) { s.selected = old.id; return }
            if (s.selected != null) { s.selected = null; return }
            val q = at.toPage(start)
            val (w, h) = when (s.shape) { ShapeKind.LINE, ShapeKind.ARROW -> 0.3f to 0f; ShapeKind.TICK, ShapeKind.CROSS -> 0.06f to 0.06f; else -> 0.25f to 0.15f }
            s.put(LiveShape(s.id(), q.x, q.y, -at.map.turn.toFloat(), s.shape, w, h, s.shapeColor, s.shapeLine, if (s.shapeFilled) s.shapeColor else null))
        }
        override fun cancel() { stage.draft = null }
    }

    private inner class Hide(val at: Placed, val start: Offset) : Grab() {
        private val a = at.toPage(start)
        private var b = a
        private fun box() = PdfBox(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)).takeIf { (it.right - it.left) * at.unit > 6 * touch.dp && (it.bottom - it.top) * at.unit > 4 * touch.dp }
        override fun move(p: Offset, older: List<Offset>) {
            // Up to the edge of the page, not further.
            b = now(at).let { it.toPage(Offset(p.x.coerceIn(it.left, it.left + it.width), p.y.coerceIn(it.top, it.top + it.height))) }
            // See-through until the finger lifts, so it shows what it will cover.
            stage.draft = box()?.let { LiveHide(-1, it, (s.hideColor and 0xFFFFFF) or 0x8C000000.toInt()) }
        }
        override fun end() { stage.draft = null; box()?.let { b -> s.edit { it.put(s.current, LiveHide(s.id(), b, s.hideColor)) } } }
        override fun tap() {
            stage.draft = null
            s.selected = s.page?.let { markAt(it, at, start, touch) }?.id
        }
        override fun cancel() { stage.draft = null }
    }

    /** Pulls the nearest edge or corner of the crop; in the middle, all of it. */
    private inner class Crop(val at: Placed, val start: Offset) : Grab() {
        private val m0 = stage.crop
        private val l: Boolean; private val r: Boolean; private val t: Boolean; private val b: Boolean
        init {
            val x0 = at.left + m0.left * at.width; val x1 = at.left + at.width * (1 - m0.right)
            val y0 = at.top + m0.top * at.height; val y1 = at.top + at.height * (1 - m0.bottom)
            val near = touch.near * 1.3f
            var left = abs(start.x - x0) < near; var right = abs(start.x - x1) < near && abs(start.x - x1) < abs(start.x - x0)
            if (left && right) left = false
            var top = abs(start.y - y0) < near; val low = abs(start.y - y1) < near && abs(start.y - y1) < abs(start.y - y0)
            if (top && low) top = false
            var bottom = low
            if (start.y < y0 - near || start.y > y1 + near) { left = false; right = false }
            if (start.x < x0 - near || start.x > x1 + near) { top = false; bottom = false }
            l = left; r = right; t = top; b = bottom
        }
        override fun move(p: Offset, older: List<Offset>) {
            val dx = (p.x - start.x) / at.width; val dy = (p.y - start.y) / at.height
            val least = 0.1f
            stage.crop = if (l || r || t || b) Margins(
                top = if (t) (m0.top + dy).coerceIn(0f, 1f - m0.bottom - least) else m0.top,
                bottom = if (b) (m0.bottom - dy).coerceIn(0f, 1f - m0.top - least) else m0.bottom,
                left = if (l) (m0.left + dx).coerceIn(0f, 1f - m0.right - least) else m0.left,
                right = if (r) (m0.right - dx).coerceIn(0f, 1f - m0.left - least) else m0.right,
            ) else {
                val x = dx.coerceIn(-m0.left, m0.right); val y = dy.coerceIn(-m0.top, m0.bottom)
                Margins(m0.top + y, m0.bottom - y, m0.left + x, m0.right - x)
            }
        }
        override fun end() {}
        override fun cancel() { stage.crop = m0 }
    }

    private inner class Water(val at: Placed, val start: Offset) : Grab() {
        private val w0 = s.doc.watermark
        override fun move(p: Offset, older: List<Offset>) {
            val w = w0 ?: return
            val x = (w.nx + (p.x - start.x) / at.width).coerceIn(0.03f, 0.97f); val y = (w.ny + (p.y - start.y) / at.height).coerceIn(0.03f, 0.97f)
            val sx = abs(x - 0.5f) < 0.015f; val sy = abs(y - 0.5f) < 0.012f
            val mid = Offset(at.left + at.width / 2, at.top + at.height / 2)
            stage.guides = listOfNotNull(if (sx) Offset(mid.x, at.top) to Offset(mid.x, at.top + at.height) else null, if (sy) Offset(at.left, mid.y) to Offset(at.left + at.width, mid.y) else null)
            s.live { d -> d.copy(watermark = d.watermark?.copy(nx = if (sx) 0.5f else x, ny = if (sy) 0.5f else y)) }
        }
        override fun end() { stage.guides = emptyList(); s.settle() }
        override fun cancel() { stage.guides = emptyList(); s.giveUp() }
    }

    /** The corners of the page number on the screen. */
    private fun numberAt(at: Placed): Pair<Offset, Offset>? {
        val n = com.filex.app.core.pdf.LiveLayers.number(s.doc, s.index, at.map.width, at.map.height) ?: return null
        val (w, h) = textSize(n)
        val mid = Offset(at.left + n.cx * at.width, at.top + n.cy * at.width)
        val half = Offset(w * at.width / 2, h * at.width / 2)
        return mid - half to mid + half
    }

    private inner class Num(val at: Placed, val start: Offset) : Grab() {
        private val before = s.doc
        override fun move(p: Offset, older: List<Offset>) {
            val x = at.left + at.width / 2
            val middle = s.moveNumber((p.x - start.x) / at.width, (p.y - start.y) / at.width, before, snap = true)
            stage.guides = if (middle) listOf(Offset(x, at.top) to Offset(x, at.top + at.height)) else emptyList()
        }
        override fun end() { stage.guides = emptyList(); s.settle() }
        override fun cancel() { stage.guides = emptyList(); s.giveUp() }
    }

    // ------------------------------------------------------------------------------------------ taps

    fun tap(p: Offset, time: Long) {
        val twice = time - lastTap < 320 && (p - lastAt).getDistance() < 40 * touch.dp
        lastTap = if (twice) 0 else time
        lastAt = p
        val page = s.page ?: return
        val at = stage.placed(page, whole)
        // A page that peeks in from the side comes to the middle.
        if (stage.wide.value < 0.5f) {
            val i = stage.placeOn(p.x) ?: return
            // The place for adding pages has a button of its own.
            if (i >= s.doc.pages.size) return
            if (i != stage.centred()) { s.finishTyping(); s.show(s.doc.pages[i].id); return }
        }
        val spot = spotAt(page, at, p)
        when (s.tool) {
            null -> {
                val m = markAt(page, at, p, touch)
                when {
                    twice && m == null -> zoomAt(page, p)
                    m != null -> { s.finishTyping(); s.selected = m.id }
                    s.selected != null || s.typing != null -> { s.finishTyping(); s.selected = null }
                    // Forms are filled in where they are: a tap on a field is enough.
                    spot != null -> { s.start(LiveTool.FORM); onSpot(spot.first, spot.second) }
                }
            }
            LiveTool.FORM -> if (spot != null) onSpot(spot.first, spot.second) else if (twice) zoomAt(page, p)
            else -> { s.selected = null; if (twice) zoomAt(page, p) }
        }
    }

    private fun spotAt(page: LivePage, at: Placed, p: Offset): Pair<PageFrom.Pdf, com.filex.app.core.pdf.PdfEdits.Spot>? {
        val from = page.from as? PageFrom.Pdf ?: return null
        val q = at.toPage(p)
        val slop = 6 * touch.dp / at.unit
        return s.spots[from]?.filter { it.box.inWidths(at.map.ratio).contains(q.x, q.y, slop, slop) }
            ?.minByOrNull { (it.box.right - it.box.left) * (it.box.bottom - it.box.top) }?.let { from to it }
    }

    /** Remembers where the finger was, for things that are told only that it lifted. */
    fun landed(p: Offset) { lastAt = p }

    fun canLift(p: Offset): Boolean {
        val page = s.page ?: return false
        if (s.tool != null || s.typing != null || s.doc.pages.size < 2 || !stage.settled || stage.zoom > 1.02f) return false
        val at = stage.placed(page)
        return p.x in at.left..(at.left + at.width) && p.y in at.top..(at.top + at.height)
    }

    // ------------------------------------------------------------------------------------------ two fingers

    /** The thing two fingers turn and resize, or null when they move the page. */
    fun pinched(a: Offset, b: Offset): LiveThing? {
        val m = s.selection as? LiveThing ?: return null
        val page = s.page ?: return null
        val c = frame(m, stage.placed(page), touch)
        return m.takeIf { inside(c, a) || inside(c, b) || inside(c, (a + b) / 2f) }
    }
}

/** [angle] made exactly upright or level when it nearly is. */
internal fun straighten(angle: Float): Pair<Float, Boolean> {
    val a = ((angle % 360f) + 360f) % 360f
    val near = Math.round(a / 90f) * 90f
    return if (abs(a - near) < 3.5f) (near % 360f) to true else a to false
}

/**
 * All touches on the pages. They're seen here first; what isn't meant for the page (swiping from one to the next) is
 * left to the row underneath.
 */
internal suspend fun PointerInputScope.liveTouches(
    s: LiveSession, stage: LiveStage, hands: LiveHands, touch: Touch, lift: (Offset) -> Unit, drop: () -> Unit, settle: () -> Unit,
) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    s.release()
    // A page that's just landing: wait for it.
    if (stage.lifted != null) { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }; return@awaitEachGesture }
    hands.landed(first.position)
    // Still rolling from one page to the next: a touch only stops it.
    val rolling = stage.list.isScrollInProgress
    var grab: Grab? = if (rolling) null else hands.grab(first.position)
    if (grab != null) first.consume()
    val mayLift = (grab == null || grab.loose) && !rolling && hands.canLift(first.position)
    var moved = false
    var held = false
    var two = false
    var panned = false
    var thing: LiveThing? = null
    var by = 1f; var angle = 0f; var shift = Offset.Zero
    var time = first.uptimeMillis
    while (true) {
        val ev = if (mayLift && !moved && !held && !two) withTimeoutOrNull((touch.hold - (time - first.uptimeMillis)).coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Initial) }
            else awaitPointerEvent(PointerEventPass.Initial)
        if (ev == null) { held = true; grab = null; lift(first.position); continue }
        time = ev.changes.first().uptimeMillis
        val down = ev.changes.filter { it.pressed }
        if (down.isEmpty()) { if (grab != null || held || two || panned) ev.changes.forEach { it.consume() }; break }
        if (down.size >= 2 && !held) {
            val page = s.page
            if (!two) {
                two = true
                val g = grab
                grab = null
                g?.cancel()
                thing = hands.pinched(down[0].position, down[1].position)
            }
            val zoom = ev.calculateZoom(); val pan = ev.calculatePan(); val turn = ev.calculateRotation(); val mid = ev.calculateCentroid()
            val t = thing
            if (t != null && page != null) {
                by *= zoom; angle += turn; shift += pan
                val at = stage.placed(page)
                val c = at.toScreen(t.cx, t.cy) + shift
                val q = at.toPage(c)
                s.liveReplace(t.scaled(by).placed(q.x, q.y, straighten(t.turn + angle).first))
            } else if (page != null && mid != Offset.Unspecified) stage.zoomBy(page, zoom, mid, pan, s.tool == LiveTool.CROP)
            ev.changes.forEach { it.consume() }
            continue
        }
        if (two) { ev.changes.forEach { it.consume() }; continue }
        val c: PointerInputChange = ev.changes.firstOrNull { it.id == first.id } ?: continue
        if (held) { c.consume(); stage.lifted?.follow(c.position); continue }
        if (!moved && (c.position - first.position).getDistance() > touch.slop) moved = true
        val g = grab
        if (g != null) {
            c.consume()
            if (moved || g.eager) g.move(c.position, c.historical.map { it.position })
        } else if (moved && stage.zoom > 1.01f) {
            c.consume()
            panned = true
            stage.pan += c.position - c.previousPosition
        }
    }
    when {
        held -> drop()
        two -> { if (thing != null) s.settle(); settle() }
        grab != null -> if (moved || grab.eager) grab.end() else grab.tap()
        panned -> settle()
        !moved && !rolling -> hands.tap(first.position, time)
    }
}
