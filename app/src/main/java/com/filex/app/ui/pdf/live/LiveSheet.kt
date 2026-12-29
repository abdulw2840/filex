package com.filex.app.ui.pdf.live

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import com.filex.app.core.pdf.Affine
import com.filex.app.core.pdf.FieldKind
import com.filex.app.core.pdf.LiveLayers
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.inWidths
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

internal fun Affine.android() = Matrix().apply { setValues(floatArrayOf(a, c, e, b, d, f, 0f, 0f, 1f)) }

/** The page's picture, about [width] pixels wide; the best one there is while a better one is being made. */
@Composable
internal fun pagePicture(s: LiveSession, page: LivePage, width: Int): State<Bitmap?> {
    val r = s.renderer
    val from = page.from
    val tone by rememberUpdatedState(page.tone)
    // Where its photos are only matters when they're to look different.
    val found = page.tone == null || r.photos(from) != null
    if (width > 400) SideEffect { r.wide = width }
    val shown = remember(from) { mutableStateOf(r.ready(from, width, page.tone)) }
    LaunchedEffect(from, width, r.look, found) {
        r.measure(from)
        // While a slider moves, each picture is finished and shown, and the next one is for where the slider is by then.
        snapshotFlow { tone }.conflate().collect { t ->
            // First something quickly, then sharp: a long scroll doesn't draw every page it passes in full.
            if (shown.value == null) shown.value = r.ready(from, width, t) ?: if (width > 400) r.picture(from, 200, t) else null
            if (width <= 0) return@collect
            if (!r.sharpEnough(from, width)) delay(30)
            r.picture(from, width, t)?.let { shown.value = it }
        }
    }
    return shown
}

/** A piece of a page drawn for exactly the size it's shown at. [box] is in fractions of the page. */
internal class Sharp(val from: PageFrom, val tone: LiveTone?, val box: PdfBox, val bitmap: Bitmap)

/**
 * Once things are still ([still] says what mustn't change), the visible piece of a page that's zoomed in is drawn anew
 * at full sharpness. [seen]: that piece and its size on the screen, or null when the page's picture is sharp enough.
 */
@Composable
internal fun sharpPart(s: LiveSession, page: LivePage?, vararg still: Any?, seen: () -> Triple<PdfBox, Int, Int>?): Sharp? {
    var part by remember { mutableStateOf<Sharp?>(null) }
    LaunchedEffect(page?.from, page?.tone, s.renderer.look, page?.tone != null && s.renderer.photos(page.from) != null, *still) {
        val p = page ?: run { part = null; return@LaunchedEffect }
        delay(140)
        val (box, w, h) = seen() ?: run { part = null; return@LaunchedEffect }
        s.renderer.part(p.from, box, w, h, p.tone)?.let { part = Sharp(p.from, p.tone, box, it) }
    }
    return part?.takeIf { it.from == page?.from && it.tone == page?.tone }
}

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
private val plain = Paint()

/**
 * Draws a page as it will be saved: its picture, everything put on it, and what goes on every page. [at] says where and
 * how big. [bare]: without what goes on every page (while cropping, say). [night]: light on dark, only to read.
 */
internal fun DrawScope.drawSheet(s: LiveSession, page: LivePage, index: Int, at: Placed, picture: Bitmap?, sharp: Sharp? = null, bare: Boolean = false, night: Boolean = false) =
    paintSheet(drawContext.canvas.nativeCanvas, s, page, index, at, picture, sharp, bare, night)

internal fun paintSheet(c: Canvas, s: LiveSession, page: LivePage, index: Int, at: Placed, picture: Bitmap?, sharp: Sharp? = null, bare: Boolean = false, night: Boolean = false) {
    val map = at.map
    val k = at.scale
    c.save()
    c.translate(at.left, at.top)
    c.clipRect(0f, 0f, at.width, at.height)
    if (night && android.os.Build.VERSION.SDK_INT < 29) c.saveLayer(0f, 0f, at.width, at.height, inverted)
    c.drawColor(android.graphics.Color.WHITE)

    // The page as its file shows it, in points → turned and cropped, in pixels.
    c.save()
    c.concat(map.fromPoints.then(Affine.scale(k)).android())
    if (picture != null) c.drawBitmap(picture, null, RectF(0f, 0f, map.baseW, map.baseH), smooth)
    if (sharp != null) c.drawBitmap(sharp.bitmap, null, RectF(sharp.box.left * map.baseW, sharp.box.top * map.baseH, sharp.box.right * map.baseW, sharp.box.bottom * map.baseH), smooth)
    c.restore()

    // What's put on it, drawn at its real size in pixels so lines and letters stay sharp.
    val unit = map.baseW * k
    c.save()
    c.concat(Affine.scale(1f / k).then(map.fromPoints).then(Affine.scale(k)).android())
    answers(c, s, page, unit)
    s.painter.draw(c, page.marks, unit)
    val from = page.from
    if (from is PageFrom.Pdf && s.hidden.isNotEmpty()) {
        plain.color = android.graphics.Color.BLACK
        for (w in s.doc.words) s.hidden[w]?.get(from)?.forEach { b -> c.drawRect(b.left * unit, b.top * unit, b.right * unit, b.bottom * unit, plain) }
    }
    c.restore()
    // What goes on every page belongs to the page as it's seen: turned and cropped.
    if (!bare) s.painter.draw(c, LiveLayers.of(s.doc, index, map.width, map.height, s.name, s::ratio), at.width)
    // Turned inside out, a little softer than pure black and white.
    if (night) { if (android.os.Build.VERSION.SDK_INT >= 29) c.drawRect(0f, 0f, at.width, at.height, over) else c.restore() }
    c.restore()
}

private val over by lazy { Paint().apply { color = 0xFFE4E4E4.toInt(); if (android.os.Build.VERSION.SDK_INT >= 29) blendMode = android.graphics.BlendMode.DIFFERENCE } }

/** The same for phones that can't draw a difference: the finished page goes through a filter. Black → E4, white → 1B. */
private val inverted by lazy {
    val r = floatArrayOf(-0.788f, 0f, 0f, 0f, 228f); val g = floatArrayOf(0f, -0.788f, 0f, 0f, 228f); val b = floatArrayOf(0f, 0f, -0.788f, 0f, 228f)
    Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(r + g + b + floatArrayOf(0f, 0f, 0f, 1f, 0f)) }
}

private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

/** Answers that were just typed, until the page's own picture has them. */
private fun answers(c: Canvas, s: LiveSession, page: LivePage, unit: Float) {
    val from = page.from as? PageFrom.Pdf ?: return
    val spots = s.spots[from] ?: return
    val ratio = s.renderer.size(from).ratio
    for (spot in spots) {
        if (!s.pending(from.source, spot)) continue
        val b = spot.box.inWidths(ratio)
        val l = b.left * unit; val t = b.top * unit; val r = b.right * unit; val m = b.bottom * unit
        // The old answer is still in the picture underneath.
        plain.color = 0xFFF3F6FF.toInt()
        c.drawRect(l, t, r, m, plain)
        val now = s.answerOf(from.source, spot)
        ink.color = android.graphics.Color.BLACK
        ink.style = Paint.Style.FILL
        when (spot.field.kind) {
            FieldKind.TEXT, FieldKind.CHOICE -> {
                val lines = now.split('\n')
                val size = if (spot.field.multiline) minOf((m - t) / lines.size * 0.8f, unit * 0.02f) else (m - t) * 0.66f
                ink.textSize = size.coerceAtMost(unit * 0.03f).coerceAtLeast(1f)
                c.save()
                c.clipRect(l, t, r, m)
                val step = ink.textSize * 1.2f
                val first = if (spot.field.multiline) t + step else (t + m) / 2 + ink.textSize * 0.36f
                lines.forEachIndexed { i, line -> c.drawText(line, l + ink.textSize * 0.2f, first + i * step, ink) }
                c.restore()
            }
            FieldKind.CHECK -> if (now == "true") cross(c, l, t, r, m)
            FieldKind.RADIO -> if (now == spot.on && now.isNotEmpty()) c.drawCircle((l + r) / 2, (t + m) / 2, minOf(r - l, m - t) * 0.28f, ink)
        }
    }
}

private fun cross(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
    val dx = (r - l) * 0.24f; val dy = (b - t) * 0.24f
    ink.style = Paint.Style.STROKE
    ink.strokeWidth = minOf(r - l, b - t) * 0.12f
    c.drawLine(l + dx, t + dy, r - dx, b - dy, ink)
    c.drawLine(l + dx, b - dy, r - dx, t + dy, ink)
}
