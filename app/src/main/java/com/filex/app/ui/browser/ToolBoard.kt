package com.filex.app.ui.browser

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.filex.app.FilexApp
import com.filex.app.core.fs.StorageRoot
import com.filex.app.core.recorder.RecorderService
import com.filex.app.data.ToolsLayout
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.Unfold
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** One tool on the board and how many cells it takes. */
internal data class ToolTile(val id: String, val w: Int = 1, val h: Int = 1)

/** The top left cell of each tile: one after the other, and with [fill] later ones also go into gaps left further up. */
internal fun placeTiles(tiles: List<ToolTile>, columns: Int, fill: Boolean): List<Pair<Int, Int>> {
    val taken = HashSet<Int>()
    var next = 0
    return tiles.map { t ->
        val w = t.w.coerceIn(1, columns)
        var at = if (fill) 0 else next
        while (at % columns + w > columns || (0 until t.h).any { y -> (0 until w).any { x -> at + y * columns + x in taken } }) at++
        for (y in 0 until t.h) for (x in 0 until w) taken += at + y * columns + x
        next = at + w
        at % columns to at / columns
    }
}

internal fun saveTiles(tiles: List<ToolTile>) = tiles.joinToString(",") { "${it.id}:${it.w}x${it.h}" }

/** The saved tiles; tools that are gone are left out, new ones come at the end, and a size that doesn't exist is the small one. */
internal fun readTiles(saved: String, default: List<ToolTile>, sizes: List<Pair<Int, Int>>): List<ToolTile> {
    val known = default.associateBy { it.id }
    val read = saved.split(',').mapNotNull { s ->
        val id = s.substringBefore(':')
        if (id !in known) return@mapNotNull null
        val (w, h) = sizes.firstOrNull { "${it.first}x${it.second}" == s.substringAfter(':', "") } ?: sizes.first()
        ToolTile(id, w, h)
    }.distinctBy { it.id }
    val there = read.mapTo(HashSet()) { it.id }
    return read + default.filter { it.id !in there }
}

/** What a tool is doing right now; [part] = how far (0..1). [busy] lights the tile up. */
private class ToolNow(val text: String, val part: Float? = null, val busy: Boolean = false)

private class Geo(val cell: Float, val row: Float, val gap: Float) {
    fun rect(at: Pair<Int, Int>, t: ToolTile) = Rect(
        Offset(at.first * (cell + gap), at.second * (row + gap)),
        Size(t.w * cell + (t.w - 1) * gap, t.h * row + (t.h - 1) * gap),
    )
}

/**
 * All tools as tiles that can be moved and resized, like the phone's quick settings. Hold a tile (or tap the pencil) to
 * arrange: drag moves it, and the handle of the chosen one changes its size. Each layout remembers its own arrangement.
 */
@Composable
internal fun ToolBoard(
    tools: List<Tool>, layout: ToolsLayout, roots: List<StorageRoot>, visible: Boolean, arranging: MutableState<Boolean>, onLayout: (ToolsLayout) -> Unit,
) {
    val live = layout == ToolsLayout.TILES
    val columns = if (live) 3 else 4
    val gap = if (live) 6.dp else 8.dp
    val sizes = if (live) listOf(1 to 1, 2 to 1, 2 to 2) else listOf(1 to 1, 2 to 1)
    // Taller with a bigger font, so the names still fit.
    val rowHeight = (if (live) 68 else 64).dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val prefs = remember { ctx.getSharedPreferences("drawer", Context.MODE_PRIVATE) }
    val store = if (live) "tilesLive" else "tilesBoard"
    val default = remember(layout) {
        if (live) listOf(ToolTile("analyzer", 2, 2)) + tools.filter { it.id != "analyzer" }.map { ToolTile(it.id) }
        else listOf("pdf", "media", "apps", "analyzer").let { wide -> wide.map { ToolTile(it, 2) } + tools.filter { it.id !in wide }.map { ToolTile(it.id) } }
    }
    val tilesState = remember(layout) { mutableStateOf(readTiles(prefs.getString(store, "").orEmpty(), default, sizes)) }
    var tiles by tilesState
    var editing by arranging
    var chosen by remember(layout) { mutableStateOf<String?>(null) }
    var pressed by remember(layout) { mutableStateOf<String?>(null) }
    var dragged by remember(layout) { mutableStateOf<String?>(null) }
    // Top left corner of the dragged tile.
    var dragAt by remember(layout) { mutableStateOf(Offset.Zero) }
    val byId by rememberUpdatedState(tools.associateBy { it.id })
    val now = toolsNow(roots, visible)
    fun save() = prefs.edit().putString(store, saveTiles(tiles)).apply()
    LaunchedEffect(editing) { if (!editing) chosen = null }
    // A hold starts arranging with the tile already in the air: what goes above the board waits until it's put down,
    // or the board would slide away under the finger.
    var panel by remember { mutableStateOf(false) }
    LaunchedEffect(editing, dragged == null) { if (!editing) panel = false else if (dragged == null) panel = true }

    ToolsHeader(arranging) { tiles = default; chosen = null; prefs.edit().remove(store).apply() }
    ArrangePanel(panel, layout, "Drag to move. Tap a tile, then pull its handle to resize.", onLayout)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp)) {
        val density = LocalDensity.current
        val width = maxWidth
        val cell = (width - gap * (columns - 1)) / columns
        val geo = with(density) { Geo(cell.toPx(), rowHeight.toPx(), gap.toPx()) }
        val spots = placeTiles(tiles, columns, live)
        val rows = tiles.indices.maxOfOrNull { spots[it].second + tiles[it].h } ?: 0
        val height by animateDpAsState(rowHeight * rows + gap * (rows - 1).coerceAtLeast(0), motionSpatial(), label = "height")
        val frame by animateColorAsState(if (editing) cs.surfaceContainerHighest else Color.Transparent, motionFastEffects(), label = "frame")
        val line by animateColorAsState(if (editing) cs.primary else Color.Transparent, motionFastEffects(), label = "line")
        Box(
            Modifier.fillMaxWidth().height(height.coerceAtLeast(0.dp))
                // The frame reaches past the tiles, so nothing shifts when arranging starts.
                .drawBehind {
                    val out = 7.dp.toPx()
                    val corner = CornerRadius(if (live) 26.dp.toPx() else 34.dp.toPx())
                    val area = Size(size.width + out * 2, size.height + out * 2)
                    drawRoundRect(frame, Offset(-out, -out), area, corner)
                    drawRoundRect(line, Offset(-out, -out), area, corner, style = Stroke(2.dp.toPx()))
                }
                .pointerInput(layout, geo.cell, geo.row) {
                    fun rects() = placeTiles(tiles, columns, live).mapIndexed { i, at -> tiles[i].id to geo.rect(at, tiles[i]) }
                    fun under(p: Offset) = rects().firstOrNull { it.second.contains(p) }?.first
                    fun handle(r: Rect) = if (live) r.bottomRight - Offset(6.dp.toPx(), 6.dp.toPx()) else r.centerRight
                    awaitEachGesture {
                        // Handles everything itself: a tap opens, a hold lifts the tile, and a scroll stays a scroll.
                        val down = awaitFirstDown()
                        val grip = chosen?.takeIf { editing }?.let { id -> rects().firstOrNull { it.first == id } }
                            ?.takeIf { (handle(it.second) - down.position).getDistance() < 24.dp.toPx() }
                        if (grip != null) {
                            val id = grip.first
                            down.consume()
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (c.changedToUpIgnoreConsumed()) break
                                val from = rects().first { it.first == id }.second.topLeft
                                val w = (c.position.x - from.x) / (geo.cell + geo.gap)
                                val h = (c.position.y - from.y) / (geo.row + geo.gap)
                                // The size whose edge is nearest to the finger.
                                val best = sizes.minBy { s -> (s.first - w) * (s.first - w) + if (live) (s.second - h) * (s.second - h) else 0f }
                                val t = tiles.first { it.id == id }
                                if (t.w != best.first || t.h != best.second) {
                                    tiles = tiles.map { if (it.id == id) ToolTile(id, best.first, best.second) else it }
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                }
                            }
                            save()
                            return@awaitEachGesture
                        }
                        val id = under(down.position) ?: return@awaitEachGesture
                        pressed = id
                        try {
                            // true = tapped, false = something else took over, null = held, or dragged while arranging.
                            var pulled = false
                            val tapped = withTimeoutOrNull(if (editing) 220L else viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                    if (c.isConsumed) return@withTimeoutOrNull false
                                    if (c.changedToUpIgnoreConsumed()) { c.consume(); return@withTimeoutOrNull true }
                                    if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                        if (!editing) return@withTimeoutOrNull false
                                        c.consume(); pulled = true
                                        return@withTimeoutOrNull false
                                    }
                                }
                                false
                            }
                            if (tapped == true) {
                                if (editing) chosen = if (chosen == id) null else id else byId[id]?.onClick?.invoke()
                                return@awaitEachGesture
                            }
                            if (tapped == false && !pulled) return@awaitEachGesture
                            val start = rects().first { it.first == id }.second.topLeft
                            val grab = down.position - start
                            if (!editing) editing = true
                            chosen = id
                            dragAt = start; dragged = id
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            var last: String? = null
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (c.changedToUpIgnoreConsumed()) break
                                dragAt = c.position - grab
                                val all = rects()
                                val over = all.firstOrNull { it.second.contains(c.position) }?.first
                                val end = all.last()
                                val past = over == null && end.first != id && c.position.y > end.second.top && (c.position.x > end.second.right || c.position.y > end.second.bottom)
                                val target = if (past) end.first else over?.takeIf { it != id }
                                // Once per tile: after trading places with a bigger one the finger may still be over it.
                                if (target != null && target != last) {
                                    val to = tiles.indexOfFirst { it.id == target }
                                    tiles = tiles.toMutableList().apply { add(to, removeAt(indexOfFirst { it.id == id })) }
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                }
                                last = target
                            }
                            save()
                        } finally {
                            pressed = null
                            dragged = null
                        }
                    }
                },
        ) {
            tiles.forEachIndexed { i, t ->
                key(t.id) {
                    val tool = byId[t.id]
                    if (tool != null) {
                        val r = geo.rect(spots[i], t)
                        val lifted = dragged == t.id
                        val at = remember { Animatable(r.topLeft, Offset.VectorConverter) }
                        val glide = motionSpatial<Offset>()
                        LaunchedEffect(r.topLeft, lifted) {
                            if (lifted) snapshotFlow { dragAt }.collect { at.snapTo(it) } else at.animateTo(r.topLeft, glide)
                        }
                        val w by animateDpAsState(cell * t.w + gap * (t.w - 1), motionFastSpatial(), label = "w")
                        val h by animateDpAsState(rowHeight * t.h + gap * (t.h - 1), motionFastSpatial(), label = "h")
                        fun move(by: Int): Boolean {
                            val from = tiles.indexOfFirst { it.id == t.id }; val to = from + by
                            if (to !in tiles.indices) return false
                            tiles = tiles.toMutableList().apply { add(to, removeAt(from)) }; save()
                            return true
                        }
                        Tile(
                            tool, t, now[t.id], live, editing, chosen = editing && chosen == t.id, pressed = pressed == t.id && !lifted, lifted = lifted,
                            Modifier.zIndex(if (lifted) 2f else if (chosen == t.id) 1f else 0f)
                                .offset { androidx.compose.ui.unit.IntOffset(at.value.x.toInt(), at.value.y.toInt()) }
                                .size(w.coerceAtLeast(0.dp), h.coerceAtLeast(0.dp))
                                .clearAndSetSemantics {
                                    role = Role.Button
                                    contentDescription = listOfNotNull(tool.label, now[t.id]?.text).joinToString(", ")
                                    onClick { tool.onClick(); true }
                                    customActions = listOf(
                                        CustomAccessibilityAction("Move earlier") { move(-1) },
                                        CustomAccessibilityAction("Move later") { move(1) },
                                        CustomAccessibilityAction("Change size") {
                                            val s = sizes[(sizes.indexOf(t.w to t.h) + 1) % sizes.size]
                                            tiles = tiles.map { if (it.id == t.id) ToolTile(t.id, s.first, s.second) else it }; save()
                                            true
                                        },
                                    )
                                },
                        )
                    }
                }
            }
        }
    }
}

/** "Tools" with the pencil; while arranging, Reset (if there is something to reset) and Done. */
@Composable
internal fun ToolsHeader(arranging: MutableState<Boolean>, onReset: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Tools", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = cs.primary)
        if (arranging.value) {
            if (onReset != null) TextButton(onClick = onReset) { Text("Reset") }
            Button(onClick = { arranging.value = false }) { Text("Done") }
        } else IconButton(onClick = { arranging.value = true }) { Icon(Icons.Rounded.Edit, "Arrange the tools", Modifier.size(20.dp), tint = cs.onSurfaceVariant) }
    }
}

/** While arranging: the three layouts to choose from (the same choice as in Settings), and how moving works. */
@Composable
internal fun ArrangePanel(visible: Boolean, layout: ToolsLayout, hint: String, onLayout: (ToolsLayout) -> Unit) = Unfold(visible) {
    Column(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionGrid(ToolsLayout.entries.map { it to it.label }, layout, columns = 3, onPick = onLayout)
        Text(hint, Modifier.fillMaxWidth().padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** What the tools are doing, read only while the menu is open. */
@Composable
private fun toolsNow(roots: List<StorageRoot>, visible: Boolean): Map<String, ToolNow> {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val downloads by produceState<Pair<Int, Int?>>(0 to null, visible) {
        if (visible) graph.downloads.items.map { all ->
            val on = all.filter { it.active }
            // A share only when every size is known.
            on.size to if (on.isNotEmpty() && on.all { it.total > 0 }) (on.sumOf { it.done } * 100 / on.sumOf { it.total }).toInt().coerceIn(0, 100) else null
        }.distinctUntilChanged().collect { value = it }
    }
    val recording by produceState<Pair<Long, Boolean>?>(null, visible) {
        if (visible) RecorderService.state.map { s -> if (s.recording) s.elapsedMs / 1000 to s.paused else null }.distinctUntilChanged().collect { value = it }
    }
    return buildMap {
        roots.firstOrNull { !it.removable && it.total > 0 }?.let { r -> put("analyzer", ToolNow("${Format.size(r.free)} free", 1f - r.free.toFloat() / r.total)) }
        val (files, percent) = downloads
        if (files > 0) put("downloader", ToolNow(Format.count(files, "file") + if (percent != null) " · $percent%" else "", percent?.let { it / 100f }, busy = true))
        recording?.let { (s, paused) -> put("recorder", ToolNow((if (paused) "Paused" else "Recording") + " · %d:%02d".format(s / 60, s % 60), busy = true)) }
    }
}

@Composable
private fun Tile(
    tool: Tool, size: ToolTile, now: ToolNow?, live: Boolean, editing: Boolean, chosen: Boolean, pressed: Boolean, lifted: Boolean, modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val busy = now?.busy == true
    val bg by animateColorAsState(
        when { lifted -> cs.secondaryContainer; busy -> cs.primaryContainer; editing -> cs.surfaceContainerLow; else -> cs.surfaceContainerHigh }, motionFastEffects(), label = "bg",
    )
    val fg = when { lifted -> cs.onSecondaryContainer; busy -> cs.onPrimaryContainer; else -> cs.onSurface }
    val tint = if (lifted || busy) fg else cs.primary
    val rest = if (live) 20.dp else 30.dp
    val corner by animateDpAsState(if (pressed) (if (live) 30.dp else 16.dp) else rest, motionFastSpatial(), label = "corner")
    val mark = cs.onSurface
    Box(
        modifier.drawWithContent {
            drawContent()
            if (chosen) {
                val r = CornerRadius(corner.coerceAtLeast(0.dp).toPx())
                drawRoundRect(mark, cornerRadius = r, style = Stroke(2.5.dp.toPx()))
                if (live) drawCircle(mark, 8.dp.toPx(), Offset(this.size.width - 6.dp.toPx(), this.size.height - 6.dp.toPx()))
                else drawRoundRect(mark, Offset(this.size.width - 5.dp.toPx(), this.size.height / 2 - 11.dp.toPx()), Size(10.dp.toPx(), 22.dp.toPx()), CornerRadius(5.dp.toPx()))
            }
        }.pane(RoundedCornerShape(corner.coerceAtLeast(0.dp)), bg),
    ) {
        when {
            size.h == 2 -> Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Bubble(tool, tint, if (lifted || busy) Color.Transparent else cs.surfaceContainerHighest)
                    now?.part?.let { Ring(it, tint) }
                }
                Column {
                    Text(tool.label, style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(now?.text ?: tool.hint, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            size.w == 2 -> Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Bubble(tool, tint, if (lifted || busy) Color.Transparent else cs.surfaceContainerHighest)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    // The extra line is there where there's room for it, and always while the tool is busy.
                    val line = if (live || busy) now?.text ?: tool.hint else null
                    Text(tool.label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = if (line == null) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (line != null) Text(line, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            live -> Column(Modifier.fillMaxSize().padding(horizontal = 11.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Icon(tool.icon, null, Modifier.size(22.dp), tint = tint)
                Text(tool.short, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            else -> Column(Modifier.fillMaxSize().padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(tool.icon, null, Modifier.size(22.dp), tint = tint)
                Spacer(Modifier.height(3.dp))
                Text(tool.short, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Bubble(tool: Tool, tint: Color, bg: Color, size: Dp = 42.dp) =
    Box(Modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) { Icon(tool.icon, null, Modifier.size(22.dp), tint = tint) }

@Composable
private fun Ring(part: Float, color: Color) = Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(
        progress = { part.coerceIn(0f, 1f) }, modifier = Modifier.size(48.dp), strokeWidth = 5.dp,
        color = color, trackColor = color.copy(alpha = 0.18f), strokeCap = StrokeCap.Round,
    )
    Text("${(part * 100).toInt().coerceIn(0, 100)}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
}
