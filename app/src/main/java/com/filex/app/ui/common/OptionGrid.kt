package com.filex.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Buttons in even rows with no ragged gaps: [columns] per row, all the same width and height; when
 * the last row is short, its buttons share the whole row. With 2 columns: 2 → side by side,
 * 3 → two on top and one wide below, 4 → 2 + 2, 5 → 2 + 2 + one wide.
 */
@Composable
fun BalancedGrid(modifier: Modifier = Modifier, columns: Int = 2, gap: Dp = 8.dp, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else 360.dp.roundToPx()
        val rows = measurables.chunked(columns.coerceAtLeast(1))
        val placed = rows.map { row ->
            val w = ((width - gapPx * (row.size - 1)) / row.size).coerceAtLeast(0)
            // Same height across the row, so a label that wraps doesn't leave its neighbours short.
            val h = row.maxOf { it.minIntrinsicHeight(w) }
            row.map { it.measure(Constraints.fixed(w, h)) }
        }
        val height = placed.sumOf { r -> r.maxOfOrNull { it.height } ?: 0 } + gapPx * (placed.size - 1).coerceAtLeast(0)
        layout(width, height) {
            var y = 0
            placed.forEach { row ->
                var x = 0
                row.forEach { p -> p.place(x, y); x += p.width + gapPx }
                y += (row.maxOfOrNull { it.height } ?: 0) + gapPx
            }
        }
    }
}

/**
 * One choice of a group. Selected: filled tonal colour, a tick, and squarer corners (Material 3
 * Expressive shape change); otherwise a quiet outlined pill. Text is centred.
 */
@Composable
fun OptionButton(
    selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: ImageVector? = null, hint: String? = null, showCheck: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) cs.secondaryContainer else cs.surfaceContainerHigh, com.filex.app.ui.theme.motionFastEffects(), label = "bg")
    val fg by animateColorAsState(if (selected) cs.onSecondaryContainer else cs.onSurface, com.filex.app.ui.theme.motionFastEffects(), label = "fg")
    val corner by animateDpAsState(if (selected) 14.dp else 24.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "corner")
    Surface(
        onClick = onClick, shape = RoundedCornerShape(corner), color = bg, contentColor = fg,
        border = if (selected) null else BorderStroke(1.dp, cs.outlineVariant),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility((selected && showCheck) || icon != null, enter = fadeIn(com.filex.app.ui.theme.motionFastEffects()) + expandHorizontally(com.filex.app.ui.theme.motionFastSpatial()), exit = fadeOut(com.filex.app.ui.theme.motionFastEffects()) + shrinkHorizontally(com.filex.app.ui.theme.motionFastSpatial())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if ((selected && showCheck) || icon == null) Icons.Rounded.Check else icon, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (hint != null) Text(hint, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2,
                    color = if (selected) cs.onSecondaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant)
            }
        }
    }
}

/** A one-off action in a [BalancedGrid] (Reverse, Rotate all…): tonal, centred icon and text. */
@Composable
fun GridAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerHighest, contentColor = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.38f),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A whole single-choice group laid out by [BalancedGrid]. */
@Composable
/** In 3+ columns the ✓ is left out: there's no room for it, and words like "Maximum" were broken in two. */
fun <T> OptionGrid(options: List<Pair<T, String>>, value: T, columns: Int = 2, showCheck: Boolean = columns < 3, onPick: (T) -> Unit) {
    BalancedGrid(columns = columns) {
        options.forEach { (v, label) -> OptionButton(value == v, label, { onPick(v) }, showCheck = showCheck) }
    }
}

/**
 * Where on the page something goes: a little page with a dot for each spot. Only the chosen spot
 * shows its name (below), so seven long labels don't crowd the screen. [spots] maps (column, row)
 * on a 3 × 3 grid to a choice; missing cells stay empty.
 */
@Composable
fun <T> PositionPicker(spots: Map<Pair<Int, Int>, T>, value: T, label: (T) -> String, onPick: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(132.dp, 168.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest)
                .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp)).padding(10.dp),
        ) {
            Column(Modifier.matchParentSizeCompat(), verticalArrangement = Arrangement.SpaceBetween) {
                for (row in 0..2) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        for (col in 0..2) {
                            val spot = spots[col to row]
                            val selected = spot != null && spot == value
                            Box(Modifier.size(36.dp).clip(CircleShape).then(if (spot != null) Modifier.clickable { onPick(spot) } else Modifier),
                                contentAlignment = Alignment.Center) {
                                if (spot != null) {
                                    val d by animateDpAsState(if (selected) 22.dp else 12.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "dot")
                                    Box(Modifier.size(d).clip(CircleShape).background(if (selected) cs.primary else cs.outline))
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(label(value), style = MaterialTheme.typography.labelLarge, color = cs.primary)
    }
}

private fun Modifier.matchParentSizeCompat() = this.fillMaxWidth().height(148.dp)
