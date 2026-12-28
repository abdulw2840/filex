package com.filex.app.ui.pdf.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import com.filex.app.core.pdf.Affine
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.SheetMap
import kotlin.math.max
import kotlin.math.min

/** Where a page is on the screen: [map] says how it's turned and cropped, [scale] is pixels per point, [left]/[top] its corner. */
class Placed(val map: SheetMap, val scale: Float, val left: Float, val top: Float) {
    val width get() = map.width * scale
    val height get() = map.height * scale
    /** Pixels per page width. */
    val unit get() = map.baseW * scale
    private val to: Affine = map.toShown.then(Affine.scale(scale)).then(Affine.move(left, top))
    private val from: Affine = to.inverse()

    fun toPage(p: Offset) = Offset(from.x(p.x, p.y), from.y(p.x, p.y))
    fun toScreen(x: Float, y: Float) = Offset(to.x(x, y), to.y(x, y))
    fun toScreen(p: Offset) = toScreen(p.x, p.y)

    /** The upright box on the screen around [b]. */
    fun toScreen(b: PdfBox): PdfBox {
        val a = toScreen(b.left, b.top); val c = toScreen(b.right, b.bottom)
        return PdfBox(min(a.x, c.x), min(a.y, c.y), max(a.x, c.x), max(a.y, c.y))
    }
}

/** A page that's held and being carried somewhere else. */
@Stable
internal class Lifted(val page: Long, val from: Int, /** Where the finger took hold of it. */ private val start: Offset, /** From here on it's being carried. */ private val far: Float, /** Where on the page it's held: from its middle, in widths of the page. */ val hold: Offset) {
    /** The finger. */
    var at by mutableStateOf(start)
        private set
    /** The finger went somewhere: a page that's only held stays where it is, wherever it's held. */
    var carried = false
        private set
    fun follow(p: Offset) { at = p; if (kotlin.math.abs(p.x - start.x) > far) carried = true }
    /** 1 while it's held, back to 0 when it lands. */
    val height = Animatable(0f)
    /** Where its middle was when it was let go; null while it's held. */
    var released by mutableStateOf<Offset?>(null)
    /** 0 where it was let go, 1 in its new place. */
    val landing = Animatable(0f)
}

/**
 * The edit view's own state: how far the page is zoomed in, which page is held, and where everything is on the screen.
 * All places are in pixels of the area the pages are shown in.
 */
@Stable
internal class LiveStage(val session: LiveSession, val list: LazyListState) {
    var area by mutableStateOf(IntSize.Zero)

    /** 1 = the whole page is in view. */
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)

    /** 0: neighbours peek in from both sides. 1: the page has the whole area (a tool is open, or it's zoomed in). */
    val wide = Animatable(0f)
    /** 1: pages are small, so there's something to see while one is carried around. */
    val small = Animatable(0f)
    var lifted by mutableStateOf<Lifted?>(null)

    /** What's being drawn or marked right now, not part of the document yet. */
    var draft by mutableStateOf<LiveMark?>(null)
    var eraser by mutableStateOf<Offset?>(null)
    /** Lines through the middle of the page (places in the area), shown while something is lined up with them. */
    var guides by mutableStateOf<List<Pair<Offset, Offset>>>(emptyList())
    /** What's being cropped off, as fractions of the page as it's shown. */
    var crop by mutableStateOf(Margins(0f, 0f, 0f, 0f))
    /** The row is on its way to a page that was asked for: what passes by meanwhile isn't "the current page". */
    var going by mutableStateOf<LiveGo?>(null)
    /** Everything has come to rest: the page in the middle is the one that's meant. */
    val resting get() = lifted == null && going == null && !wide.isRunning && !small.isRunning

    /** Margins around a page, in pixels; set by the view. */
    var gap = 0f
    /** Room for the buttons above the page while it isn't in full view. */
    var head = 0f

    /** Wider than high: the phone lies on its side, or it's a tablet. */
    val flat get() = area.width > area.height
    /** A page's place while its neighbours peek in. Where there's room for several next to each other, it's as wide as it's high. */
    private val narrow get() = min(area.width * PEEK, (area.height - head).coerceAtLeast(area.width * 0.2f))
    /** Width of a page's place while pages are carried around. */
    val smallCell get() = narrow * SMALL
    /** Width of one page's place in the row. */
    val cell: Float get() {
        val normal = narrow + (area.width - narrow) * wide.value
        return normal + (smallCell - normal) * small.value
    }

    /** About how many pixels wide [page] is at most, not zoomed in: its picture is drawn for that. [held]: while pages are small. */
    fun widest(page: LivePage, held: Boolean): Int {
        val w = area.width * if (held) PEEK * SMALL else 1f
        val h = area.height * if (held) SMALL else 1f
        return (if (flat) session.map(page).let { min(w, h * it.width / it.height) } else w).toInt()
    }

    /** How [page] lies in a place [cell] wide and as high as the area, before any zooming. */
    fun fit(page: LivePage, whole: Boolean = false): Placed {
        val map = session.map(page, whole)
        val room = Size((cell - 2 * gap).coerceAtLeast(1f), (area.height - 2 * gap - head * (1f - wide.value)).coerceAtLeast(1f))
        val k = min(room.width / map.width, room.height / map.height)
        return Placed(map, k, (cell - map.width * k) / 2, (area.height + head * (1f - wide.value) - map.height * k) / 2)
    }

    /** Where the current page is in the area, zoomed and moved as it is now. It's the one in the middle. */
    fun placed(page: LivePage, whole: Boolean = false): Placed {
        val f = fit(page, whole)
        val k = f.scale * zoom
        val mid = Offset(area.width / 2f, f.top + f.height / 2)
        return Placed(f.map, k, mid.x + pan.x - f.map.width * k / 2, mid.y + pan.y - f.map.height * k / 2)
    }

    /** [zoom] and [pan] within what makes sense: the page never leaves the screen. */
    fun bounded(page: LivePage, zoom: Float, pan: Offset, whole: Boolean = false): Pair<Float, Offset> {
        val z = zoom.coerceIn(1f, MAX)
        val f = fit(page, whole)
        val x = max(0f, (f.width * z - area.width) / 2 + gap * 2)
        val y = max(0f, (f.height * z - area.height) / 2 + gap * 2)
        return z to Offset(if (f.width * z <= area.width) 0f else pan.x.coerceIn(-x, x), if (f.height * z <= area.height) 0f else pan.y.coerceIn(-y, y))
    }

    suspend fun zoomTo(zoom: Float, pan: Offset, spec: AnimationSpec<Float>) {
        val z0 = this.zoom; val p0 = this.pan
        val a = Animatable(0f)
        a.animateTo(1f, spec) {
            this@LiveStage.zoom = z0 + (zoom - z0) * value
            this@LiveStage.pan = p0 + (pan - p0) * value
        }
        this.zoom = zoom; this.pan = pan
    }

    /** Zooming by [by] around [at] (a place in the area). */
    fun zoomBy(page: LivePage, by: Float, at: Offset, moved: Offset, whole: Boolean = false) {
        val f = fit(page, whole)
        val mid = Offset(area.width / 2f, f.top + f.height / 2)
        // A little further than allowed, so the edge can be felt; it eases back when the fingers let go.
        val z = (zoom * by).coerceIn(0.7f, MAX * 1.2f)
        val k = z / zoom
        pan = at - mid - (at - moved - mid - pan) * k
        zoom = z
    }

    /** The middle of what's in view, as a place on the page: where new things go. */
    fun middle(page: LivePage): Offset {
        val p = placed(page)
        val l = max(p.left, 0f); val r = min(p.left + p.width, area.width.toFloat())
        val t = max(p.top, 0f); val b = min(p.top + p.height, area.height.toFloat())
        return p.toPage(Offset((l + r) / 2, (t + b) / 2))
    }

    /** Which place of the row is at [x]. */
    fun placeAt(x: Float): Int? {
        val info = list.layoutInfo
        val at = x + info.viewportStartOffset
        val items = info.visibleItemsInfo.filter { it.index < session.doc.pages.size }
        return (items.firstOrNull { at >= it.offset && at < it.offset + it.size } ?: items.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - at) })?.index
    }

    /** The place exactly under [x], the one for adding pages (behind the last) included. */
    fun placeOn(x: Float): Int? {
        val info = list.layoutInfo
        val at = x + info.viewportStartOffset
        return info.visibleItemsInfo.firstOrNull { at >= it.offset && at < it.offset + it.size }?.index
    }

    /**
     * How much of [by] the row moves on while a page is carried: only until the first or last place is in full view. Any
     * further, and the place that's kept free for the page would move away from the finger, out of sight.
     */
    fun room(by: Float): Float {
        val info = list.layoutInfo
        val n = session.doc.pages.size
        return if (by > 0) {
            val last = info.visibleItemsInfo.firstOrNull { it.index == n - 1 } ?: return by
            min(by, last.offset + last.size - info.viewportStartOffset - area.width.toFloat()).coerceAtLeast(0f)
        } else {
            val first = info.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return by
            max(by, (first.offset - info.viewportStartOffset).toFloat()).coerceAtMost(0f)
        }
    }

    /** The current page is the one in the middle, not one that's scrolled away from it. */
    val settled get() = centred() == session.index

    /** The place nearest to the middle. */
    fun centred(): Int? {
        val info = list.layoutInfo
        val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
        return info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index
    }

    /** The page nearest to the middle, the way they lie on the screen right now; null for the place behind the last one. */
    fun centredPage(): Long? {
        val info = list.layoutInfo
        val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
        return info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.key as? Long
    }

    /** Middle of place [index] in the area, or null when it isn't on the screen. */
    fun middleOf(index: Int): Float? {
        val info = list.layoutInfo
        return info.visibleItemsInfo.firstOrNull { it.index == index }?.let { it.offset + it.size / 2f - info.viewportStartOffset }
    }

    companion object {
        const val PEEK = 0.8f
        /** Of the place it has otherwise, while pages are carried around. */
        const val SMALL = 0.55f
        const val MAX = 8f
    }
}
