package com.filex.app.core.pdf

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * A PDF while it's being edited live: which pages it has, in what order, and everything put on them. Nothing here
 * touches a file; the PDF is only written when it's saved (LiveExport). Every change makes a new LiveDoc, so undo is
 * simply going back to the one before.
 *
 * Places on a page are measured in page widths from its top left corner, for the page the way its file shows it: x runs
 * from 0 to 1, y from 0 to height / width. One unit is as long across as it is down, so circles stay round and things
 * can be turned to any angle. Turning or cropping a page doesn't move anything on it.
 */

// ------------------------------------------------------------------------------------------------ geometry

/** A flat transformation: x' = a·x + c·y + e and y' = b·x + d·y + f (the order Android and PDF use too). */
data class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    fun x(px: Float, py: Float) = a * px + c * py + e
    fun y(px: Float, py: Float) = b * px + d * py + f

    /** This one first, then [o]. */
    fun then(o: Affine) = Affine(
        o.a * a + o.c * b, o.b * a + o.d * b,
        o.a * c + o.c * d, o.b * c + o.d * d,
        o.a * e + o.c * f + o.e, o.b * e + o.d * f + o.f,
    )

    fun inverse(): Affine {
        val det = a * d - b * c
        if (abs(det) < 1e-12f) return ONE
        return Affine(d / det, -b / det, -c / det, a / det, (c * f - d * e) / det, (b * e - a * f) / det)
    }

    companion object {
        val ONE = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        fun move(x: Float, y: Float) = Affine(1f, 0f, 0f, 1f, x, y)
        fun scale(s: Float) = Affine(s, 0f, 0f, s, 0f, 0f)
        fun scale(sx: Float, sy: Float) = Affine(sx, 0f, 0f, sy, 0f, 0f)

        /** Clockwise as seen, with y running down. */
        fun turn(degrees: Float): Affine {
            val r = Math.toRadians(degrees.toDouble())
            val c = cos(r).toFloat(); val s = sin(r).toFloat()
            return Affine(c, s, -s, c, 0f, 0f)
        }
    }
}

/** [degrees] as 0, 90, 180 or 270. */
fun quarter(degrees: Int) = ((degrees % 360) + 360) % 360

/** Margins of a page as it's shown after turning it by [turn] → the same margins of the page before it was turned. */
fun Margins.beforeTurn(turn: Int): Margins = when (quarter(turn)) {
    90 -> Margins(top = right, bottom = left, left = top, right = bottom)
    180 -> Margins(top = bottom, bottom = top, left = right, right = left)
    270 -> Margins(top = left, bottom = right, left = bottom, right = top)
    else -> this
}

/** The other way round: margins of the page as its file shows it → as seen once it's turned by [turn]. */
fun Margins.afterTurn(turn: Int): Margins = beforeTurn(360 - quarter(turn))

/**
 * How a page of [baseW] × [baseH] points is shown once it's cropped and turned: from places on the page (page widths,
 * see above) to points on what's shown, from its top left corner, and back.
 */
class SheetMap(val baseW: Float, val baseH: Float, val turn: Int = 0, crop: Margins? = null) {
    private val cutL = (crop?.left ?: 0f) * baseW
    private val cutT = (crop?.top ?: 0f) * baseH
    private val seenW = (baseW * (1f - (crop?.left ?: 0f) - (crop?.right ?: 0f))).coerceAtLeast(1f)
    private val seenH = (baseH * (1f - (crop?.top ?: 0f) - (crop?.bottom ?: 0f))).coerceAtLeast(1f)
    private val q: Int = quarter(turn)

    /** Size of what's shown, in points. */
    val width = if (q % 180 == 0) seenW else seenH
    val height = if (q % 180 == 0) seenH else seenW

    /** From points on the page as its file shows it (y down) to points on what's shown (y down). */
    val fromPoints: Affine = Affine.move(-cutL, -cutT).then(
        when (q) {
            90 -> Affine(0f, 1f, -1f, 0f, seenH, 0f)
            180 -> Affine(-1f, 0f, 0f, -1f, seenW, seenH)
            270 -> Affine(0f, -1f, 1f, 0f, 0f, seenW)
            else -> Affine.ONE
        },
    )

    /** From places on the page (page widths) to points on what's shown. */
    val toShown: Affine = Affine.scale(baseW).then(fromPoints)
    val toPage: Affine = toShown.inverse()

    /** Height of the page in page widths. */
    val ratio = baseH / baseW

    /** A box on the page → fractions (0..1) of what's shown; parts cut off by the crop are left out. Null: nothing of it shows. */
    fun shownBox(b: PdfBox): PdfBox? {
        val x0 = toShown.x(b.left, b.top); val y0 = toShown.y(b.left, b.top)
        val x1 = toShown.x(b.right, b.bottom); val y1 = toShown.y(b.right, b.bottom)
        val l = (min(x0, x1) / width).coerceIn(0f, 1f); val r = (max(x0, x1) / width).coerceIn(0f, 1f)
        val t = (min(y0, y1) / height).coerceIn(0f, 1f); val m = (max(y0, y1) / height).coerceIn(0f, 1f)
        return if (r - l <= 0f || m - t <= 0f) null else PdfBox(l, t, r, m)
    }

    /** From points on the page as its file shows it to points on what's shown, both with y running up as PDF has it. */
    fun fromPointsUp(): Affine =
        Affine(1f, 0f, 0f, -1f, 0f, baseH).then(fromPoints).then(Affine(1f, 0f, 0f, -1f, 0f, height))
}

/** A box given in fractions (0..1) of a page [ratio] times as high as it's wide → the same box in page widths. */
fun PdfBox.inWidths(ratio: Float) = PdfBox(left, top * ratio, right, bottom * ratio)

/** A line drawn by hand: x, y, x, y… Compared by what's in it, so an unchanged drawing never counts as a change. */
class Trail(val xy: FloatArray) {
    val size get() = xy.size / 2
    fun x(i: Int) = xy[i * 2]
    fun y(i: Int) = xy[i * 2 + 1]
    fun map(m: Affine) = Trail(FloatArray(xy.size) { k -> val i = k / 2; if (k % 2 == 0) m.x(x(i), y(i)) else m.y(x(i), y(i)) })
    fun box(): PdfBox {
        if (size == 0) return PdfBox(0f, 0f, 0f, 0f)
        var l = x(0); var r = l; var t = y(0); var b = t
        for (i in 1 until size) { l = min(l, x(i)); r = max(r, x(i)); t = min(t, y(i)); b = max(b, y(i)) }
        return PdfBox(l, t, r, b)
    }

    /** How far (px, py) is from the line. */
    fun distance(px: Float, py: Float): Float {
        if (size == 0) return Float.MAX_VALUE
        if (size == 1) return hypot(px - x(0), py - y(0))
        var best = Float.MAX_VALUE
        for (i in 1 until size) best = min(best, segment(px, py, x(i - 1), y(i - 1), x(i), y(i)))
        return best
    }

    private fun segment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len < 1e-12f) 0f else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Does the line, [thick] to each side, run through [b]? */
    fun crosses(b: PdfBox, thick: Float): Boolean {
        val l = b.left - thick; val t = b.top - thick; val r = b.right + thick; val m = b.bottom + thick
        if (size == 1) return x(0) in l..r && y(0) in t..m
        return (1 until size).any { i ->
            val dx = x(i) - x(i - 1); val dy = y(i) - y(i - 1)
            // The part of this piece that's still inside, side by side.
            var from = 0f; var to = 1f
            for ((p, q) in listOf(-dx to x(i - 1) - l, dx to r - x(i - 1), -dy to y(i - 1) - t, dy to m - y(i - 1))) {
                if (p == 0f) { if (q < 0f) to = -1f } else if (p < 0f) from = max(from, q / p) else to = min(to, q / p)
            }
            from <= to
        }
    }

    override fun equals(other: Any?) = this === other || (other is Trail && xy.contentEquals(other.xy))
    override fun hashCode() = xy.contentHashCode()
    override fun toString() = "Trail($size)"
}

/** Takes the commands that draw an outline, whatever draws it: the screen or the PDF. */
interface LivePen {
    fun move(x: Float, y: Float)
    fun line(x: Float, y: Float)
    fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)
    fun close()
}

/** Outlines, written once and used for the screen and for the saved PDF, so both look the same. */
object LiveShapes {
    /** A hand-drawn line, smoothed: it curves through the middle between its points instead of having corners. */
    fun trail(t: Trail, pen: LivePen) {
        val n = t.size
        if (n == 0) return
        pen.move(t.x(0), t.y(0))
        // A tap leaves a dot.
        if (n == 1) { pen.line(t.x(0) + 0.0003f, t.y(0)); return }
        if (n == 2) { pen.line(t.x(1), t.y(1)); return }
        var sx = t.x(0); var sy = t.y(0)
        for (i in 1 until n - 1) {
            val cx = t.x(i); val cy = t.y(i)
            val last = i == n - 2
            val ex = if (last) t.x(n - 1) else (cx + t.x(i + 1)) / 2
            val ey = if (last) t.y(n - 1) else (cy + t.y(i + 1)) / 2
            pen.curve(sx + (cx - sx) * 2 / 3, sy + (cy - sy) * 2 / 3, ex + (cx - ex) * 2 / 3, ey + (cy - ey) * 2 / 3, ex, ey)
            sx = ex; sy = ey
        }
    }

    /** A shape [w] × [h] around (0, 0), y down. [line] is its thickness, for the size of an arrow's head. */
    fun shape(kind: ShapeKind, w: Float, h: Float, line: Float, pen: LivePen) {
        val x = w / 2; val y = h / 2
        when (kind) {
            ShapeKind.BOX -> { pen.move(-x, -y); pen.line(x, -y); pen.line(x, y); pen.line(-x, y); pen.close() }
            ShapeKind.CIRCLE -> {
                val k = 0.5522848f
                pen.move(x, 0f)
                pen.curve(x, y * k, x * k, y, 0f, y)
                pen.curve(-x * k, y, -x, y * k, -x, 0f)
                pen.curve(-x, -y * k, -x * k, -y, 0f, -y)
                pen.curve(x * k, -y, x, -y * k, x, 0f)
                pen.close()
            }
            ShapeKind.LINE -> { pen.move(-x, 0f); pen.line(x, 0f) }
            ShapeKind.ARROW -> {
                val head = min(max(line * 4f, w * 0.12f), w * 0.6f)
                pen.move(-x, 0f); pen.line(x, 0f)
                pen.move(x - head, -head * 0.62f); pen.line(x, 0f); pen.line(x - head, head * 0.62f)
            }
            ShapeKind.TICK -> { pen.move(-x, y * 0.1f); pen.line(-x * 0.25f, y); pen.line(x, -y) }
            ShapeKind.CROSS -> { pen.move(-x, -y); pen.line(x, y); pen.move(x, -y); pen.line(-x, y) }
        }
    }
}

// ------------------------------------------------------------------------------------------------ what's on a page

/** Something put on a page. [id] is its own for as long as the PDF is open. */
sealed interface LiveMark { val id: Long }

/** Something with a middle and an angle ([turn], degrees clockwise): it can be dragged, turned and resized. */
sealed interface LiveThing : LiveMark {
    val cx: Float
    val cy: Float
    val turn: Float
}

/** Lettering. Every phone has these fonts, so the PDF is made with the very letters shown on the screen. */
enum class Face(val label: String, val files: List<String>) {
    SANS("Plain", listOf("Roboto-Regular.ttf", "NotoSans-Regular.ttf", "DroidSans.ttf")),
    SERIF("Serif", listOf("NotoSerif-Regular.ttf", "DroidSerif-Regular.ttf")),
    MONO("Typewriter", listOf("DroidSansMono.ttf", "RobotoMono-Regular.ttf", "CutiveMono.ttf")),
    HAND("Handwriting", listOf("DancingScript-Regular.ttf", "DancingScript-Bold.ttf")),
}

/** Text. [size] is the height of its letters' box, [wrap] the width it's broken to (0: only where a new line was typed). */
data class LiveText(
    override val id: Long, override val cx: Float, override val cy: Float, override val turn: Float,
    val text: String, val size: Float, val color: Int, val face: Face = Face.SANS, val bold: Boolean = false,
    /** 0 left, 1 centre, 2 right. */
    val align: Int = 0,
    /** Colour behind the text, or null for none. */
    val back: Int? = null,
    val wrap: Float = 0f,
    val alpha: Float = 1f,
) : LiveThing

/** A picture or stamp, [width] page widths wide and [ratio] times as high. [path]: filex's own copy of it. */
data class LivePicture(
    override val id: Long, override val cx: Float, override val cy: Float, override val turn: Float,
    val path: String, val width: Float, val ratio: Float, val alpha: Float = 1f,
    /** Enhanced: how, and the copy it was made from. [path] is the enhanced one then. */
    val tone: Tone? = null, val plain: String? = null,
) : LiveThing

/** A signature, kept as lines so it's sharp at any size. [lines] and [pen] are measured in widths of the signature. */
data class LiveSign(
    override val id: Long, override val cx: Float, override val cy: Float, override val turn: Float,
    val lines: List<Trail>, val ratio: Float, val width: Float, val color: Int, val pen: Float,
) : LiveThing

enum class ShapeKind(val label: String) { BOX("Box"), CIRCLE("Circle"), LINE("Line"), ARROW("Arrow"), TICK("Tick"), CROSS("Cross") }

data class LiveShape(
    override val id: Long, override val cx: Float, override val cy: Float, override val turn: Float,
    val kind: ShapeKind, val width: Float, val height: Float, val color: Int, val line: Float, val fill: Int? = null,
) : LiveThing

/** Drawn with the finger. A [marker] is see-through, like a real one. */
data class LiveInk(override val id: Long, val trail: Trail, val color: Int, val width: Float, val marker: Boolean) : LiveMark

enum class BandStyle(val label: String) { MARK("Highlight"), UNDER("Underline"), STRIKE("Strike out") }

/** Text of the page marked line by line: one box per line. */
data class LiveBand(override val id: Long, val boxes: List<PdfBox>, val color: Int, val style: BandStyle) : LiveMark

/** An area that's blacked out for good: when the PDF is saved, what's under it is really gone. */
data class LiveHide(override val id: Long, val box: PdfBox, val color: Int) : LiveMark

/** Size of [this] thing (page widths), before it's turned. [text] measures a text. */
fun LiveThing.extent(text: (LiveText) -> Pair<Float, Float>): Pair<Float, Float> = when (this) {
    is LiveText -> text(this)
    is LivePicture -> width to width * ratio
    is LiveSign -> width to width * ratio
    is LiveShape -> width to height
}

fun LiveThing.placed(x: Float, y: Float, angle: Float = turn): LiveThing = when (this) {
    is LiveText -> copy(cx = x, cy = y, turn = angle)
    is LivePicture -> copy(cx = x, cy = y, turn = angle)
    is LiveSign -> copy(cx = x, cy = y, turn = angle)
    is LiveShape -> copy(cx = x, cy = y, turn = angle)
}

/** The same thing [by] times as big, never too small to see or too big to handle. */
fun LiveThing.scaled(by: Float): LiveThing = when (this) {
    is LiveText -> (size * by).coerceIn(0.006f, 0.6f).let { copy(size = it, wrap = wrap * (it / size)) }
    is LivePicture -> copy(width = (width * by).coerceIn(0.02f, 3f))
    is LiveSign -> copy(width = (width * by).coerceIn(0.03f, 3f))
    is LiveShape -> {
        val k = (max(width, height) * by).coerceIn(0.01f, 3f) / max(width, height).coerceAtLeast(1e-6f)
        copy(width = width * k, height = height * k)
    }
}

/**
 * The same thing on another page ([from] → [to]), where it's seen at the same place and as large: pages can have other
 * sizes, and be turned or cropped differently.
 */
fun LiveThing.onPage(from: SheetMap, to: SheetMap): LiveThing {
    val x = from.toShown.x(cx, cy) / from.width * to.width
    val y = from.toShown.y(cx, cy) / from.height * to.height
    // As large on paper of the same size, whichever way it lies; larger on larger paper.
    val k = sqrt(to.width * to.height / (from.width * from.height)) * from.baseW / to.baseW
    val t = placed(to.toPage.x(x, y), to.toPage.y(x, y), turn + from.turn - to.turn)
    return if (abs(k - 1f) < 1e-4f) t else t.scaled(k).let { if (it is LiveShape) it.copy(line = it.line * k) else it }
}

/** [mark] moved by (dx, dy). Marked text stays with its text. */
fun moved(mark: LiveMark, dx: Float, dy: Float): LiveMark = when (mark) {
    is LiveThing -> mark.placed(mark.cx + dx, mark.cy + dy)
    is LiveInk -> mark.copy(trail = mark.trail.map(Affine.move(dx, dy)))
    is LiveHide -> mark.copy(box = PdfBox(mark.box.left + dx, mark.box.top + dy, mark.box.right + dx, mark.box.bottom + dy))
    is LiveBand -> mark
}

fun LiveMark.withId(id: Long): LiveMark = when (this) {
    is LiveText -> copy(id = id); is LivePicture -> copy(id = id); is LiveSign -> copy(id = id); is LiveShape -> copy(id = id)
    is LiveInk -> copy(id = id); is LiveBand -> copy(id = id); is LiveHide -> copy(id = id)
}

/** (x, y) seen from the middle of [t], with its turn taken out. */
fun LiveThing.local(x: Float, y: Float): Pair<Float, Float> {
    val m = Affine.move(-cx, -cy).then(Affine.turn(-turn))
    return m.x(x, y) to m.y(x, y)
}

/** From the thing's own middle to the page. */
fun LiveThing.toPage(): Affine = Affine.turn(turn).then(Affine.move(cx, cy))

/** How far it is from the middle of a thing, back and on along its lines, to where the page as it's shown ends; in page widths. */
fun LiveThing.reach(map: SheetMap): Pair<Float, Float> {
    val x = map.toShown.x(cx, cy); val y = map.toShown.y(cx, cy)
    val t = toPage()
    // One page width along its lines, as it's shown.
    val dx = map.toShown.x(t.x(1f, 0f), t.y(1f, 0f)) - x; val dy = map.toShown.y(t.x(1f, 0f), t.y(1f, 0f)) - y
    fun until(dx: Float, dy: Float): Float {
        fun one(at: Float, d: Float, end: Float) = if (d > 1e-3f) (end - at) / d else if (d < -1e-3f) -at / d else Float.MAX_VALUE
        return min(one(x, dx, map.width), one(y, dy, map.height)).coerceIn(0f, 10f)
    }
    return until(-dx, -dy) to until(dx, dy)
}

/** Is (x, y) on [mark]? [slop] makes thin and small things easier to hit. */
fun hits(mark: LiveMark, x: Float, y: Float, slop: Float, text: (LiveText) -> Pair<Float, Float>): Boolean = when (mark) {
    is LiveThing -> {
        val (w, h) = mark.extent(text)
        val (lx, ly) = mark.local(x, y)
        abs(lx) <= max(w / 2, 0f) + slop && abs(ly) <= max(h / 2, 0f) + slop
    }
    is LiveInk -> mark.trail.distance(x, y) <= mark.width / 2 + slop
    is LiveBand -> mark.boxes.any { it.contains(x, y, slop / 2, slop / 2) }
    is LiveHide -> mark.box.contains(x, y, slop / 2, slop / 2)
}

/** The box around [mark] (page widths, upright). */
fun boxAround(mark: LiveMark, text: (LiveText) -> Pair<Float, Float>): PdfBox = when (mark) {
    is LiveThing -> {
        val (w, h) = mark.extent(text)
        val m = mark.toPage()
        val xs = listOf(-w / 2 to -h / 2, w / 2 to -h / 2, w / 2 to h / 2, -w / 2 to h / 2).map { (x, y) -> m.x(x, y) to m.y(x, y) }
        PdfBox(xs.minOf { it.first }, xs.minOf { it.second }, xs.maxOf { it.first }, xs.maxOf { it.second })
    }
    is LiveInk -> mark.trail.box()
    is LiveBand -> mark.boxes.reduce { a, b -> a.union(b) }
    is LiveHide -> mark.box
}

/** The outline of a shape as plain lines. */
private class Outline : LivePen {
    private val lines = ArrayList<ArrayList<Float>>()
    val trails get() = lines.map { Trail(it.toFloatArray()) }
    override fun move(x: Float, y: Float) { lines += arrayListOf(x, y) }
    override fun line(x: Float, y: Float) { lines.last().let { it += x; it += y } }
    override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        val l = lines.last()
        val x0 = l[l.size - 2]; val y0 = l[l.size - 1]
        for (i in 1..8) {
            val t = i / 8f; val u = 1 - t
            line(u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x, u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y)
        }
    }
    override fun close() { lines.last().let { line(it[0], it[1]) } }
}

/**
 * Is [mark] on top of [box] (page widths, upright)? Lines are only where they run: a signature isn't on everything around
 * it, and a frame isn't on what it goes around. What one sees through (a highlight) doesn't count.
 */
fun covers(mark: LiveMark, box: PdfBox, text: (LiveText) -> Pair<Float, Float>): Boolean = when (mark) {
    is LiveBand, is LiveHide -> false
    is LiveInk -> !mark.marker && mark.trail.crosses(box, mark.width / 2)
    is LiveSign -> {
        val m = Affine.move(-0.5f, -mark.ratio / 2).then(Affine.scale(mark.width)).then(mark.toPage())
        mark.lines.any { it.map(m).crosses(box, mark.pen * mark.width / 2) }
    }
    is LiveThing -> if (mark is LiveShape && (mark.fill == null || mark.kind != ShapeKind.BOX && mark.kind != ShapeKind.CIRCLE)) {
        val m = mark.toPage()
        Outline().also { LiveShapes.shape(mark.kind, mark.width, mark.height, mark.line, it) }.trails.any { it.map(m).crosses(box, mark.line / 2) }
    } else {
        // Two boxes, one of them turned: apart as soon as they're apart along a side of either.
        val (w, h) = mark.extent(text)
        val a = boxAround(mark, text)
        val c = listOf(box.left to box.top, box.right to box.top, box.right to box.bottom, box.left to box.bottom).map { (x, y) -> mark.local(x, y) }
        a.left < box.right && a.right > box.left && a.top < box.bottom && a.bottom > box.top &&
            c.minOf { it.first } < w / 2 && c.maxOf { it.first } > -w / 2 && c.minOf { it.second } < h / 2 && c.maxOf { it.second } > -h / 2
    }
}

// ------------------------------------------------------------------------------------------------ pages

/** Where a page comes from. */
sealed interface PageFrom {
    /** Page [index] of the opened file [source]. */
    data class Pdf(val source: Int, val index: Int) : PageFrom
    /** An empty sheet; its size in points. */
    data class Blank(val width: Float, val height: Float) : PageFrom
    /** A picture that fills the page; [path] is filex's own copy, the size is in points. */
    data class Picture(val path: String, val width: Float, val height: Float) : PageFrom
}

/**
 * One page. [turn]: turned clockwise by the user. [crop]: cut off its edges, as fractions of the page as its file shows it.
 * [tone]: its photos are enhanced. [numberAt]: its number has a place of its own, whatever the others do.
 */
data class LivePage(val id: Long, val from: PageFrom, val turn: Int = 0, val crop: Margins? = null, val marks: List<LiveMark> = emptyList(), val tone: LiveTone? = null, val numberAt: NumberAt? = null)

/** An answer in a form: which file it's in, and the field's full name there. */
data class FieldKey(val source: Int, val name: String)

/** A place for a page number: its middle and the line it stands on, as parts of the page the way it's shown. The same on paper of any size. */
data class NumberAt(val x: Float, val y: Float)

/** [at]: moved by hand to there, instead of to its [anchor]. */
data class LiveNumbers(
    val format: String = "{n} / {total}", val anchor: Anchor = Anchor.BOTTOM_CENTER, val size: Float = 11f, val skipFirst: Boolean = false,
    val at: NumberAt? = null,
)

data class LiveLines(
    val header: String = "", val headerAlign: Int = 1, val footer: String = "", val footerAlign: Int = 1,
    val size: Float = 10f, val skipFirst: Boolean = false,
) { val empty get() = header.isBlank() && footer.isBlank() }

/** A bookmark to a page (by the page's id, so it follows when pages move). */
data class LiveBookmark(val title: String, val page: Long, val level: Int = 0)

data class LiveInfo(val title: String, val author: String, val subject: String, val keywords: String)

data class LiveDoc(
    val pages: List<LivePage>,
    /** Words blacked out wherever they are. */
    val words: List<String> = emptyList(),
    val watermark: WatermarkSpec? = null,
    val numbers: LiveNumbers? = null,
    val lines: LiveLines? = null,
    val form: Map<FieldKey, String> = emptyMap(),
    /** Null: as they are in the file. */
    val bookmarks: List<LiveBookmark>? = null,
    val info: LiveInfo? = null,
) {
    fun indexOf(id: Long) = pages.indexOfFirst { it.id == id }
    fun page(id: Long) = pages.firstOrNull { it.id == id }

    fun change(id: Long, how: (LivePage) -> LivePage): LiveDoc = change(setOf(id), how)
    fun change(ids: Set<Long>, how: (LivePage) -> LivePage): LiveDoc = copy(pages = pages.map { if (it.id in ids) how(it) else it })

    /** The page [id] taken out and put back in so that it ends up at [to]. */
    fun move(id: Long, to: Int): LiveDoc {
        val at = indexOf(id)
        if (at < 0) return this
        val l = pages.toMutableList()
        val p = l.removeAt(at)
        l.add(to.coerceIn(0, l.size), p)
        return if (at == to) this else copy(pages = l)
    }

    /** Never all of them: a PDF needs a page. Bookmarks to a page that goes, go too. */
    fun remove(ids: Set<Long>): LiveDoc {
        val left = pages.filter { it.id !in ids }
        if (left.isEmpty() || left.size == pages.size) return this
        return copy(pages = left, bookmarks = bookmarks?.filter { it.page !in ids })
    }

    fun insert(at: Int, new: List<LivePage>): LiveDoc = copy(pages = pages.toMutableList().apply { addAll(at.coerceIn(0, size), new) })

    /** A copy of page [id] right after it; [ids] gives new ids for the page and everything on it. */
    fun duplicate(id: Long, ids: () -> Long): LiveDoc {
        val at = indexOf(id)
        if (at < 0) return this
        val p = pages[at]
        return insert(at + 1, listOf(p.copy(id = ids(), marks = p.marks.map { it.withId(ids()) })))
    }

    fun turn(ids: Set<Long>, by: Int = 90): LiveDoc = change(ids) { it.copy(turn = quarter(it.turn + by)) }

    fun put(page: Long, mark: LiveMark): LiveDoc = change(page) { it.copy(marks = it.marks + mark) }
    fun replace(page: Long, mark: LiveMark): LiveDoc = change(page) { p -> p.copy(marks = p.marks.map { if (it.id == mark.id) mark else it }) }
    fun take(page: Long, marks: Set<Long>): LiveDoc = change(page) { p -> p.copy(marks = p.marks.filter { it.id !in marks }) }

    /** To the front (over everything else on the page) or to the back. */
    fun reorder(page: Long, mark: Long, front: Boolean): LiveDoc = change(page) { p ->
        val m = p.marks.firstOrNull { it.id == mark } ?: return@change p
        val rest = p.marks.filter { it.id != mark }
        p.copy(marks = if (front) rest + m else listOf(m) + rest)
    }

    fun mark(page: Long, mark: Long): LiveMark? = page(page)?.marks?.firstOrNull { it.id == mark }

    /** Something is blacked out: the pages concerned are saved as pictures. */
    val hides get() = words.isNotEmpty() || pages.any { p -> p.marks.any { it is LiveHide } }
}

/** The page to look at when [a] became [b] (after undo, say): the one that changed, moved or is new; null when the change isn't on a single page. */
fun whereChanged(a: LiveDoc, b: LiveDoc): Long? {
    val before = a.pages.associateBy { it.id }
    b.pages.firstOrNull { it.id !in before }?.let { return it.id }
    // Something that was done to several pages at once: there's no need to go anywhere.
    val other = b.pages.filter { before[it.id] !== it && before[it.id] != it }
    if (other.isNotEmpty()) return other.singleOrNull()?.id
    val x = a.pages.map { it.id }; val y = b.pages.map { it.id }
    if (x == y) return null
    val i = x.indices.firstOrNull { x[it] != y.getOrNull(it) } ?: return y.lastOrNull()
    // The same pages in another order: the one that jumped over the others.
    if (x.size == y.size && i < y.size) return if (x.getOrNull(i + 1) == y[i]) x[i] else y[i]
    // A page went: the one that's in its place now.
    return y.getOrNull(i) ?: y.lastOrNull()
}

/**
 * Undo and redo. A drag or a slider is one step however many moves it's made of: [live] changes go together until
 * [settle]. [changed] is told after everything that made a difference.
 */
class LiveHistory(start: LiveDoc, private val limit: Int = 200, private val changed: (LiveHistory) -> Unit = {}) {
    var doc: LiveDoc = start
        private set
    private val back = ArrayDeque<LiveDoc>()
    private val ahead = ArrayDeque<LiveDoc>()
    /** What it was before the move that's still going on. */
    private var before: LiveDoc? = null

    val canUndo get() = back.isNotEmpty() || (before != null && before != doc)
    val canRedo get() = ahead.isNotEmpty()
    /** How many steps back it goes; for giving up everything since then. */
    val depth get() = back.size

    /** Starts over with [d]: nothing to undo. */
    fun reset(d: LiveDoc) { back.clear(); ahead.clear(); before = null; doc = d; changed(this) }

    fun edit(how: (LiveDoc) -> LiveDoc): Boolean {
        settle()
        val now = how(doc)
        if (now == doc) return false
        push(doc)
        doc = now
        changed(this)
        return true
    }

    fun live(how: (LiveDoc) -> LiveDoc) {
        val now = how(doc)
        if (now == doc) return
        if (before == null) before = doc
        doc = now
        changed(this)
    }

    /** The move is over: from here on it's one step. */
    fun settle(): Boolean {
        val b = before ?: return false
        before = null
        if (b == doc) return false
        push(b)
        changed(this)
        return true
    }

    /** The move is given up: everything as before it. */
    fun giveUp() { before?.let { doc = it; before = null; changed(this) } }

    fun undo(): Boolean {
        settle()
        val d = back.removeLastOrNull() ?: return false
        ahead.addLast(doc)
        doc = d
        changed(this)
        return true
    }

    fun redo(): Boolean {
        settle()
        val d = ahead.removeLastOrNull() ?: return false
        back.addLast(doc)
        doc = d
        changed(this)
        return true
    }

    /** Back to when there were [to] steps, without a way forward again: a tool that's cancelled. */
    fun rewind(to: Int) {
        settle()
        if (back.size <= to) return
        while (back.size > to) doc = back.removeLast()
        ahead.clear()
        changed(this)
    }

    private fun push(d: LiveDoc) {
        back.addLast(d)
        while (back.size > limit) back.removeFirst()
        ahead.clear()
    }
}

/** What to do with the PDF while it's saved. */
data class LiveOutput(
    /** Make the pictures inside smaller, keep the text. */
    val shrink: CompressPreset? = null,
    /** Every page becomes one picture: smallest, but the text can't be selected any more. */
    val flatten: Boolean = false,
    val gray: Boolean = false,
    val lock: LiveLock? = null,
)

data class LiveLock(val password: String, val print: Boolean = true, val copy: Boolean = true, val edit: Boolean = true) {
    /** Never the password itself: this can end up in a crash report. */
    override fun toString() = "LiveLock"
}
