package com.filex.app.ui.pdf.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.LivePage
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionSpatial
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

/** All pages at once: hold one to move it far, tick several to turn, copy, remove or save them as a PDF of their own. */
@Composable
internal fun LiveGrid(s: LiveSession, side: Boolean, modifier: Modifier = Modifier, onSavePages: (Set<Long>) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    var ticked by remember { mutableStateOf(emptySet<Long>()) }
    val picked = ticked.filterTo(LinkedHashSet()) { s.doc.indexOf(it) >= 0 }
    val state = rememberLazyGridState()
    val reorder = rememberReorderableLazyGridState(state) { from, to ->
        s.live { it.move(from.key as Long, to.index) }
        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    LaunchedEffect(Unit) { state.scrollToItem((s.index - 3).coerceAtLeast(0)) }
    BackHandler(enabled = picked.isNotEmpty()) { ticked = emptySet() }
    // Behind the last row, unless the buttons are there: the phone's own bar.
    val under = if (picked.isEmpty()) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (picked.isEmpty()) "Hold a page to move it" else "${picked.size} of ${s.doc.pages.size} chosen", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            TextButton(onClick = { ticked = if (picked.size == s.doc.pages.size) emptySet() else s.doc.pages.map { it.id }.toSet() }) { Text(if (picked.size == s.doc.pages.size) "None" else "All") }
        }
        Box(Modifier.weight(1f)) {
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 12.dp + under),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(s.doc.pages, key = { _, p -> p.id }) { i, p ->
                    ReorderableItem(reorder, key = p.id) { dragging ->
                        val lift by animateDpAsState(if (dragging) 10.dp else 0.dp, motionSpatial(), label = "lift")
                        val on = p.id in picked
                        Column(
                            Modifier.longPressDraggableHandle(
                                onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragStopped = { s.settle(); haptic.performHapticFeedback(HapticFeedbackType.GestureEnd) },
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box {
                                Surface(
                                    onClick = { if (picked.isEmpty()) { s.show(p.id, soft = false); s.view = LiveView.EDIT } else ticked = if (on) picked - p.id else picked + p.id },
                                    shape = RoundedCornerShape(10.dp), color = if (on) cs.primaryContainer else cs.surfaceContainerHigh, shadowElevation = lift,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(0.76f).then(if (on) Modifier.border(3.dp, cs.primary, RoundedCornerShape(10.dp)) else Modifier)
                                        .semantics { contentDescription = "Page ${i + 1}" + if (on) ", chosen" else "" },
                                ) { SmallPage(s, p, i, Modifier.fillMaxSize().padding(8.dp)) }
                                Box(
                                    Modifier.align(Alignment.TopEnd).size(44.dp).clip(CircleShape).clickable { ticked = if (on) picked - p.id else picked + p.id }.semantics { contentDescription = "Choose page ${i + 1}" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) cs.primary else cs.surface.copy(alpha = 0.85f)).border(1.5.dp, if (on) cs.primary else cs.outline, CircleShape), contentAlignment = Alignment.Center) {
                                        if (on) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = cs.onPrimary)
                                    }
                                }
                            }
                            Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = if (p.id == s.current) cs.primary else cs.onSurfaceVariant)
                        }
                    }
                }
            }
            LiveNotices(s, Modifier.align(Alignment.BottomCenter).padding(bottom = under))
        }
        AnimatedVisibility(picked.isNotEmpty(), enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects())) {
            Surface(color = cs.surfaceContainer) {
                BalancedGrid(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(), columns = if (side) 4 else 2) {
                    GridAction("Rotate", { s.turnPages(picked) }, icon = Icons.AutoMirrored.Rounded.RotateRight)
                    GridAction("Copy", { s.duplicatePages(picked) }, icon = Icons.Rounded.LibraryAdd)
                    GridAction("Save as a new PDF", { onSavePages(picked) }, icon = Icons.Rounded.Save)
                    GridAction("Remove", { if (s.removePages(picked)) ticked = emptySet() }, icon = Icons.Rounded.DeleteOutline)
                }
            }
        }
    }
}

/** A page fitted into whatever room there is. */
@Composable
internal fun SmallPage(s: LiveSession, p: LivePage, index: Int, modifier: Modifier) {
    val width = with(LocalDensity.current) { 120.dp.roundToPx() }
    val picture by pagePicture(s, p, width)
    Canvas(modifier) {
        val map = s.map(p)
        val k = minOf(size.width / map.width, size.height / map.height)
        val at = Placed(map, k, (size.width - map.width * k) / 2, (size.height - map.height * k) / 2)
        shadow(at, 0.7f)
        drawSheet(s, p, index, at, picture)
    }
}
