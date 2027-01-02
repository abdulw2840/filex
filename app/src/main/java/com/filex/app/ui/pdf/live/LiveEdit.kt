package com.filex.app.ui.pdf.live

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.inWidths
import com.filex.app.ui.theme.LocalMotion
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionSpatial
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The PDF as a row of pages, like the pages of a home screen: swipe from one to the next, hold one and carry it
 * somewhere else (the row moves on by itself at the edges), and work on the one in the middle.
 */
@Composable
internal fun LiveEdit(s: LiveSession, stage: LiveStage, modifier: Modifier = Modifier, onAdd: () -> Unit, onSpot: (PageFrom.Pdf, com.filex.app.core.pdf.PdfEdits.Spot) -> Unit) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val view = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val spatial = motionSpatial<Float>()
    val list = stage.list
    stage.gap = with(density) { 10.dp.toPx() }
    stage.head = with(density) { 46.dp.toPx() }
    val touch = remember(density, view) { Touch(density.density, view.touchSlop, view.longPressTimeoutMillis) }
    val spot by rememberUpdatedState(onSpot)
    val hands = remember(s, stage, touch) {
        LiveHands(s, stage, touch, tick = { haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }) { page, at ->
            val out = stage.zoom > 1.05f
            val z = if (out) 1f else 2.5f
            val f = stage.fit(page)
            val mid = Offset(stage.area.width / 2f, f.top + f.height / 2)
            val (zoom, pan) = stage.bounded(page, z, if (out) Offset.Zero else (mid - at) * (z - 1f))
            scope.launch { stage.zoomTo(zoom, pan, spatial) }
        }.also { it.onSpot = { f, p -> spot(f, p) } }
    }
    SideEffect { s.middle = { s.page?.let { stage.middle(it) } ?: Offset(0.5f, 0.6f) } }

    // Text of the page, for marking it line by line.
    val page = s.page
    LaunchedEffect(page?.from, s.tool == LiveTool.MARK, s.renderer.look) {
        hands.layer = null
        if (s.tool == LiveTool.MARK && page != null) hands.layer = s.text(page.from)?.takeIf { it.hasText }
    }

    // Work on the page and a closer look give it the whole width.
    val wide = s.focused || stage.zoom > 1.02f
    LaunchedEffect(wide) { stage.wide.animateTo(if (wide) 1f else 0f, spatial) }
    // While places change their width, the page being looked at stays where it is.
    LaunchedEffect(stage) {
        snapshotFlow { Triple(stage.wide.value, stage.small.value, stage.area) }.collect {
            if (stage.wide.isRunning || stage.small.isRunning) { val i = s.doc.indexOf(stage.lifted?.page ?: s.current); if (i >= 0) list.requestScrollToItem(i) }
        }
    }
    LaunchedEffect(stage) {
        snapshotFlow { if (stage.resting) stage.centredPage() else null }.collect { id ->
            if (id != null && id != s.current && s.doc.indexOf(id) >= 0) { s.finishTyping(); s.selected = null; stage.zoom = 1f; stage.pan = Offset.Zero; s.current = id }
        }
    }
    LaunchedEffect(s.go) {
        val g = s.go ?: return@LaunchedEffect
        val i = s.doc.indexOf(g.page)
        stage.zoom = 1f; stage.pan = Offset.Zero
        stage.going = g
        // A finger can stop it halfway: then the page it stopped at is the one that counts.
        try {
            if (i >= 0) { if (g.soft && motion && abs(i - (stage.centred() ?: i)) in 0..8) list.animateScrollToItem(i) else list.scrollToItem(i) }
        } finally {
            if (stage.going === g) stage.going = null
            if (s.go === g) s.go = null
        }
    }
    LaunchedEffect(s.current) { stage.zoom = 1f; stage.pan = Offset.Zero; stage.draft = null }
    // The pages one goes to next are drawn while nothing else is going on.
    val near = listOf(1, -1, 2).mapNotNull { s.doc.pages.getOrNull(s.index + it) }.map { it.from to it.tone }
    LaunchedEffect(near, s.renderer.look) { delay(250); for ((from, tone) in near) s.renderer.picture(from, s.renderer.wide, tone) }

    var carrying by remember { mutableStateOf<Job?>(null) }
    fun lift(at: Offset) {
        val p = s.page ?: return
        val f = stage.placed(p)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        s.finishTyping()
        s.selected = null
        val held = Lifted(p.id, s.index, at, 24 * density.density, (at - Offset(f.left + f.width / 2, f.top + f.height / 2)) / f.width)
        stage.zoom = 1f; stage.pan = Offset.Zero
        stage.lifted = held
        carrying?.cancel()
        carrying = scope.launch {
            launch { held.height.animateTo(1f, spatial) }
            launch { stage.small.animateTo(1f, spatial) }
            carry(s, stage, held, density.density) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        }
    }
    fun drop() {
        val held = stage.lifted ?: return
        carrying?.cancel()
        carrying = scope.launch {
            held.released = heldAt(s, stage, held)
            // Where the finger is now counts, also when it was quicker than the pages.
            if (held.carried) target(s, stage, held)?.let { put(s, stage, held, it) }
            haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
            val to = s.doc.indexOf(held.page)
            s.current = held.page
            launch { held.height.animateTo(0f, spatial) }
            launch { stage.small.animateTo(0f, spatial) }
            held.landing.animateTo(1f, spatial)
            stage.lifted = null
            s.settle()
            if (to != held.from) s.say("Page ${held.from + 1} is now page ${to + 1}", "Undo") { s.undo() }
        }
    }
    val settle: () -> Unit = {
        s.page?.let { p ->
            val (z, at) = stage.bounded(p, if (stage.zoom < 1.08f) 1f else stage.zoom, stage.pan, s.tool == LiveTool.CROP)
            if (z != stage.zoom || at != stage.pan) scope.launch { stage.zoomTo(z, at, spatial) }
        }
    }

    Box(modifier.clipToBounds().onSizeChanged { stage.area = it }) {
        if (stage.area.width == 0) return@Box
        val cell = with(density) { stage.cell.toDp() }
        val side = with(density) { ((stage.area.width - stage.cell) / 2).coerceAtLeast(0f).toDp() }
        Box(Modifier.fillMaxSize().pointerInput(s, stage, hands) { liveTouches(s, stage, hands, touch, ::lift, ::drop, settle) }) {
            LazyRow(
                state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = side),
                flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Center),
                userScrollEnabled = s.tool == null && s.typing == null && stage.zoom <= 1.02f && stage.lifted == null,
            ) {
                items(s.doc.pages, key = { it.id }) { p ->
                    val moving = stage.lifted?.page == p.id
                    PageCell(
                        s, stage, p,
                        (if (motion && !moving) Modifier.animateItem(placementSpec = motionSpatial()) else Modifier)
                            .width(cell).fillMaxHeight().zIndex(if (p.id == s.current) 1f else 0f),
                    )
                }
                item(key = "add") { AddCell(stage.flat, Modifier.width(cell).fillMaxHeight().graphicsLayer { alpha = 1f - maxOf(stage.wide.value, stage.small.value) }, onAdd) }
            }
        }
        if (page != null && stage.lifted == null) {
            PageButtons(s, stage, page)
            SelectionFrame(s, stage, page, touch)
            if (s.tool == LiveTool.CROP) CropFrame(stage, page)
        }
        PageArrows(s, stage)
        stage.lifted?.let { LiftedPage(s, stage, it) }
    }
}

/** Middle of the held page: where the finger holds it, or on its way down into its new place. */
private fun heldAt(s: LiveSession, stage: LiveStage, held: Lifted): Offset {
    val p = s.doc.page(held.page) ?: return held.at
    val f = stage.fit(p)
    val from = held.released ?: return held.at - held.hold * (f.width * 1.08f)
    val to = Offset(stage.area.width / 2f, f.top + f.height / 2)
    return from + (to - from) * held.landing.value
}

/** The place the held page is over; null: none. */
private fun target(s: LiveSession, stage: LiveStage, held: Lifted): Int? {
    if (stage.small.value >= 0.95f) return stage.placeAt(held.at.x)
    // The pages are still getting small, with the held one's place in the middle: where the finger will be once they are.
    val at = s.doc.indexOf(held.page)
    if (at < 0) return null
    return (at + ((held.at.x - stage.area.width / 2f) / stage.smallCell).roundToInt()).coerceIn(0, s.doc.pages.size - 1)
}

/** Puts the held page at place [to]. False: it's there already. */
private fun put(s: LiveSession, stage: LiveStage, held: Lifted, to: Int): Boolean {
    val at = s.doc.indexOf(held.page)
    if (at < 0 || to == at) return false
    // Without this the row would follow the page that's taken out of its first place.
    stage.list.requestScrollToItem(stage.list.firstVisibleItemIndex, stage.list.firstVisibleItemScrollOffset)
    s.live { it.move(held.page, to) }
    return true
}

/** While a page is held: the place under the finger opens for it, and near the edges the row moves on, faster the longer it stays there. */
private suspend fun carry(s: LiveSession, stage: LiveStage, held: Lifted, dp: Float, tick: () -> Unit) {
    val edge = 72 * dp
    var before = withFrameNanos { it }
    var pushing = 0f
    while (true) {
        val now = withFrameNanos { it }
        val dt = ((now - before) / 1e9f).coerceAtMost(0.05f)
        before = now
        if (!held.carried) continue
        val x = held.at.x
        val w = stage.area.width.toFloat()
        val deep = when { x < edge -> -(1f - (x / edge).coerceAtLeast(0f)); x > w - edge -> 1f - ((w - x) / edge).coerceAtLeast(0f); else -> 0f }
        if (deep != 0f && !stage.small.isRunning) {
            pushing += dt
            val speed = (260 + 1500 * (pushing / 2.2f).coerceAtMost(1f)) * dp * deep
            val by = stage.room(speed * dt)
            if (by != 0f) stage.list.scrollBy(by)
        } else if (deep == 0f) pushing = 0f
        // Not while the pages are still getting small: everything moves under the finger then.
        if (stage.small.value < 0.95f) continue
        if (target(s, stage, held)?.let { put(s, stage, held, it) } == true) tick()
    }
}

/** Where the paper lies within the area of the pages: tests put their fingers on exact spots of it. */
internal val SheetPlace = SemanticsPropertyKey<() -> Placed>("SheetPlace")

@Composable
private fun PageCell(s: LiveSession, stage: LiveStage, p: LivePage, modifier: Modifier) {
    val index = s.doc.indexOf(p.id)
    val cs = MaterialTheme.colorScheme
    val here = p.id == s.current
    val picture by pagePicture(s, p, stage.widest(p, held = stage.small.value > 0.5f))
    val whole = here && s.tool == LiveTool.CROP
    val sharp = if (here) sharpPart(s, p, stage.zoom, stage.pan, stage.area, stage.wide.value, whole) { seenPart(stage, p, whole) } else null
    val held = stage.lifted?.page == p.id
    val place = remember(stage, p, whole) { { stage.placed(p, whole) } }
    Canvas(modifier.semantics {
        contentDescription = "Page ${index + 1}"
        this[SheetPlace] = place
        // The same without holding and carrying, for those who can't.
        customActions = listOfNotNull(
            if (index > 0) CustomAccessibilityAction("Move one place back") { s.edit { it.move(p.id, index - 1) }; s.show(p.id); true } else null,
            if (index < s.doc.pages.size - 1) CustomAccessibilityAction("Move one place on") { s.edit { it.move(p.id, index + 1) }; s.show(p.id); true } else null,
        )
    }) {
        val offset = (stage.area.width - size.width) / 2
        val at = if (here && !held) stage.placed(p, whole).let { Placed(it.map, it.scale, it.left - offset, it.top) } else stage.fit(p)
        if (held) {
            // The place that's kept free for it.
            val r = CornerRadius(8.dp.toPx())
            drawRoundRect(cs.primary.copy(alpha = 0.12f), Offset(at.left, at.top), Size(at.width, at.height), r)
            drawRoundRect(cs.primary, Offset(at.left, at.top), Size(at.width, at.height), r, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))))
            return@Canvas
        }
        shadow(at)
        val draft: LiveMark? = if (here) stage.draft else null
        drawSheet(s, if (draft != null) p.copy(marks = p.marks + draft) else p, index, at, picture, sharp, bare = whole)
        if (s.renderer.isBroken(p.from)) note("This page can't be shown", at)
        if (here && s.tool == LiveTool.FORM) fields(s, p, at, cs.primary)
        if (here) stage.eraser?.let { drawCircle(Color.Gray.copy(alpha = 0.35f), 14.dp.toPx(), Offset(it.x - offset, it.y)) }
        if (here) stage.guides.forEach { (a, b) -> drawLine(cs.tertiary, a - Offset(offset, 0f), b - Offset(offset, 0f), 1.5.dp.toPx()) }
    }
}

/** The part of a page that's in view and how many pixels it covers; null when its ordinary picture is sharp enough. */
private fun seenPart(stage: LiveStage, p: LivePage, whole: Boolean): Triple<PdfBox, Int, Int>? {
    if (stage.zoom < 1.15f) return null
    val at = stage.placed(p, whole)
    val w = stage.area.width.toFloat(); val h = stage.area.height.toFloat()
    val a = at.toPage(Offset(maxOf(at.left, 0f), maxOf(at.top, 0f)))
    val b = at.toPage(Offset(minOf(at.left + at.width, w), minOf(at.top + at.height, h)))
    val r = at.map.ratio
    val box = PdfBox(minOf(a.x, b.x).coerceIn(0f, 1f), (minOf(a.y, b.y) / r).coerceIn(0f, 1f), maxOf(a.x, b.x).coerceIn(0f, 1f), (maxOf(a.y, b.y) / r).coerceIn(0f, 1f))
    if (box.right <= box.left || box.bottom <= box.top) return null
    return Triple(box, ((box.right - box.left) * at.unit).roundToInt().coerceIn(1, 4096), ((box.bottom - box.top) * r * at.unit).roundToInt().coerceIn(1, 4096))
}

internal fun DrawScope.shadow(at: Placed, strength: Float = 1f) {
    // Two soft edges: paper lying on a table.
    drawRoundRect(Color.Black.copy(alpha = 0.05f * strength), Offset(at.left - 3.dp.toPx(), at.top - 1.dp.toPx()), Size(at.width + 6.dp.toPx(), at.height + 6.dp.toPx()), CornerRadius(4.dp.toPx()))
    drawRoundRect(Color.Black.copy(alpha = 0.10f * strength), Offset(at.left - 1.dp.toPx(), at.top), Size(at.width + 2.dp.toPx(), at.height + 2.dp.toPx()), CornerRadius(2.dp.toPx()))
}

internal fun DrawScope.note(text: String, at: Placed) {
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.GRAY; textSize = 14.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER }
    drawContext.canvas.nativeCanvas.drawText(text, at.left + at.width / 2, at.top + at.height / 2, p)
}

private fun DrawScope.fields(s: LiveSession, p: LivePage, at: Placed, color: Color) {
    val from = p.from as? PageFrom.Pdf ?: return
    for (spot in s.spots[from].orEmpty()) {
        val b = at.toScreen(spot.box.inWidths(at.map.ratio))
        drawRoundRect(color.copy(alpha = 0.10f), Offset(b.left, b.top), Size(b.right - b.left, b.bottom - b.top), CornerRadius(3.dp.toPx()))
        drawRoundRect(color.copy(alpha = 0.65f), Offset(b.left, b.top), Size(b.right - b.left, b.bottom - b.top), CornerRadius(3.dp.toPx()), style = Stroke(1.dp.toPx()))
    }
}

/** The page in the hand: a little bigger than the others, tilted, following the finger. */
@Composable
private fun LiftedPage(s: LiveSession, stage: LiveStage, held: Lifted) {
    val p = s.doc.page(held.page) ?: return
    val cs = MaterialTheme.colorScheme
    val picture by pagePicture(s, p, stage.widest(p, held = true))
    val to = s.doc.indexOf(p.id)
    Canvas(Modifier.fillMaxSize()) {
        val f = stage.fit(p)
        val k = f.scale * (1f + 0.08f * held.height.value)
        val mid = heldAt(s, stage, held)
        val at = Placed(f.map, k, mid.x - f.map.width * k / 2, mid.y - f.map.height * k / 2)
        // The row goes on past both edges.
        val edge = 40.dp.toPx() * held.height.value
        if (edge > 0f && held.released == null) {
            val c = cs.primary.copy(alpha = 0.16f)
            drawRect(Brush.horizontalGradient(listOf(c, Color.Transparent), 0f, edge), Offset.Zero, Size(edge, size.height))
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c), size.width - edge, size.width), Offset(size.width - edge, 0f), Size(edge, size.height))
        }
        rotate(-2.2f * held.height.value, mid) {
            shadow(at, 1f + 2.5f * held.height.value)
            drawSheet(s, p, to, at, picture)
        }
    }
    if (held.released == null) Box(Modifier.fillMaxSize().padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
        Surface(shape = CircleShape, color = cs.primary, contentColor = cs.onPrimary) {
            Text(if (to == held.from) "Page ${held.from + 1}" else "Page ${held.from + 1} → ${to + 1}", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** What lies on the table beside the paper: lighter than the table, in both themes. */
@Composable
private fun onTable(): Color = MaterialTheme.colorScheme.let { if (it.surface.luminance() < 0.5f) it.secondaryContainer else it.surface }

/** A round button that lies on the table next to the paper: quiet, so the page is what's seen first. [above]: it can be over the paper too. */
@Composable
private fun TableButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, danger: Boolean = false, above: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick, modifier.size(40.dp), shape = CircleShape, color = if (above) com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh else onTable(), contentColor = if (danger) cs.error else cs.onSurface,
        shadowElevation = if (above) 3.dp else 0.dp,
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(20.dp)) } }
}

/** What's done to a page most, on top of it. Its number in between leads to all pages. */
@Composable
private fun PageButtons(s: LiveSession, stage: LiveStage, page: LivePage) {
    // Out of the way while the page has the whole width.
    val gone by remember(stage) { derivedStateOf { stage.wide.value >= 0.5f } }
    if (gone) return
    val f = stage.fit(page)
    val cs = MaterialTheme.colorScheme
    val width = with(LocalDensity.current) { maxOf(f.width.toDp(), 252.dp) }
    val at = s.index + 1
    Row(
        Modifier.offset {
            val x = (stage.middleOf(s.index) ?: (stage.area.width / 2f)) - stage.area.width / 2f
            IntOffset((stage.area.width / 2f - width.toPx() / 2 + x).roundToInt(), (f.top - 46.dp.toPx()).roundToInt())
        }.width(width).graphicsLayer { alpha = (1f - stage.wide.value * 2).coerceIn(0f, 1f) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TableButton(Icons.AutoMirrored.Rounded.RotateRight, "Rotate page $at") { s.turnPages(setOf(page.id)) }
            TableButton(Icons.Rounded.AutoFixHigh, "Enhance page $at") { s.start(LiveTool.ENHANCE) }
        }
        Surface(onClick = { s.see(LiveView.PAGES) }, shape = CircleShape, color = onTable(), contentColor = cs.onSurface) {
            Row(Modifier.height(40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.GridView, "Pages", Modifier.size(18.dp))
                Text("$at of ${s.doc.pages.size}", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        TableButton(Icons.Rounded.DeleteOutline, "Remove page $at", danger = true) { s.removePages(setOf(page.id)) }
    }
}

/** From page to page while a tool has the finger. */
@Composable
private fun PageArrows(s: LiveSession, stage: LiveStage) {
    // A crop is finished first: it belongs to the page it was started on.
    val show = s.tool != null && s.tool != LiveTool.CROP && s.doc.pages.size > 1 && stage.zoom < 1.05f
    AnimatedVisibility(show, Modifier.fillMaxSize(), enter = fadeIn(motionEffects()), exit = fadeOut(motionEffects())) {
        Box(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
            val i = s.index
            if (i > 0) TableButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous page", Modifier.align(Alignment.CenterStart), above = true) { s.show(s.doc.pages[i - 1].id) }
            if (i < s.doc.pages.size - 1) TableButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next page", Modifier.align(Alignment.CenterEnd), above = true) { s.show(s.doc.pages[i + 1].id) }
        }
    }
}

/** After the last page: more of them. */
@Composable
private fun AddCell(low: Boolean, modifier: Modifier, onAdd: () -> Unit) {
    Box(modifier.padding(horizontal = 12.dp, vertical = if (low) 8.dp else 56.dp), contentAlignment = Alignment.Center) {
        Surface(onClick = onAdd, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(horizontal = if (low) 16.dp else 28.dp, vertical = if (low) 14.dp else 26.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Add pages", style = MaterialTheme.typography.titleMedium)
                Text("Another PDF, pictures or empty pages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}

private val GripInk = Color(0xFF2B2D36)
private val GripBad = Color(0xFFBA1A1A)

/** The frame around what's selected, with its buttons. Touches are handled by [LiveHands]. */
@Composable
private fun SelectionFrame(s: LiveSession, stage: LiveStage, page: LivePage, touch: Touch) {
    val m = s.selection ?: return
    if (s.typing != null) return
    val cs = MaterialTheme.colorScheme
    val icons = mapOf(
        Grip.DELETE to rememberVectorPainter(Icons.Rounded.Close),
        Grip.COPY to rememberVectorPainter(Icons.Rounded.ContentCopy),
        Grip.EDIT to rememberVectorPainter(Icons.Rounded.Edit),
        Grip.SIZE to rememberVectorPainter(Icons.Rounded.OpenInFull),
    )
    Canvas(Modifier.fillMaxSize()) {
        val at = stage.placed(page, s.tool == LiveTool.CROP)
        val c = frame(m, at, touch)
        val line = Stroke(1.5.dp.toPx())
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(c[0].x, c[0].y); for (i in 1..3) lineTo(c[i].x, c[i].y); close() }
        drawPath(path, Color.White.copy(alpha = 0.7f), style = Stroke(3.dp.toPx()))
        drawPath(path, cs.primary, style = line)
        for ((grip, p) in grips(m, c)) {
            if (grip == Grip.WIDE || grip == Grip.TALL) {
                drawCircle(Color.White, 7.dp.toPx(), p); drawCircle(cs.primary, 7.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                continue
            }
            // White like the paper, in every theme: only the frame has a colour.
            drawCircle(Color.Black.copy(alpha = 0.08f), 15.5.dp.toPx(), p + Offset(0f, 1.dp.toPx()))
            drawCircle(Color.Black.copy(alpha = 0.16f), 14.dp.toPx(), p + Offset(0f, 0.5.dp.toPx()))
            drawCircle(Color.White, 13.5.dp.toPx(), p)
            val icon = icons[grip] ?: continue
            val z = 16.dp.toPx()
            translate(p.x - z / 2, p.y - z / 2) { with(icon) { draw(Size(z, z), colorFilter = ColorFilter.tint(if (grip == Grip.DELETE) GripBad else GripInk)) } }
        }
    }
}

/** What stays of the page, with everything around it dimmed. */
@Composable
private fun CropFrame(stage: LiveStage, page: LivePage) {
    val cs = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val at = stage.placed(page, whole = true)
        val m = stage.crop
        val l = at.left + m.left * at.width; val r = at.left + at.width * (1 - m.right)
        val t = at.top + m.top * at.height; val b = at.top + at.height * (1 - m.bottom)
        val dim = Color.Black.copy(alpha = 0.5f)
        drawRect(dim, Offset(at.left, at.top), Size(at.width, t - at.top))
        drawRect(dim, Offset(at.left, b), Size(at.width, at.top + at.height - b))
        drawRect(dim, Offset(at.left, t), Size(l - at.left, b - t))
        drawRect(dim, Offset(r, t), Size(at.left + at.width - r, b - t))
        // In the colour of the frame: white lines would only show where the page is dark, like a fault in it.
        val thin = 1.dp.toPx()
        for (i in 1..2) {
            drawLine(cs.primary.copy(alpha = 0.28f), Offset(l + (r - l) * i / 3, t), Offset(l + (r - l) * i / 3, b), thin)
            drawLine(cs.primary.copy(alpha = 0.28f), Offset(l, t + (b - t) * i / 3), Offset(r, t + (b - t) * i / 3), thin)
        }
        drawRect(cs.primary, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
        val arm = 20.dp.toPx().coerceAtMost(minOf(r - l, b - t) / 3); val w = 5.dp.toPx()
        for ((x, dx) in listOf(l to 1f, r to -1f)) for ((y, dy) in listOf(t to 1f, b to -1f)) {
            drawLine(cs.primary, Offset(x, y), Offset(x + dx * arm, y), w, StrokeCap.Round)
            drawLine(cs.primary, Offset(x, y), Offset(x, y + dy * arm), w, StrokeCap.Round)
        }
        val mx = (l + r) / 2; val my = (t + b) / 2
        for ((x, y, down) in listOf(Triple(mx, t, false), Triple(mx, b, false), Triple(l, my, true), Triple(r, my, true)))
            if (down) drawLine(cs.primary, Offset(x, y - arm / 2), Offset(x, y + arm / 2), w, StrokeCap.Round)
            else drawLine(cs.primary, Offset(x - arm / 2, y), Offset(x + arm / 2, y), w, StrokeCap.Round)
    }
}
