package com.filex.app.ui.pdf.live

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.core.pdf.Tone
import com.filex.app.ui.common.ColorPickerDialog
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial

// What all panels of live editing are made of. Everything is one line high and as wide as there's room, so a panel shows
// all it has at once.

/** One line of text that gets a little smaller before it would be cut off. */
@Composable
internal fun OneLine(text: String, color: Color, modifier: Modifier = Modifier, size: TextUnit = 14.sp, strong: Boolean = false, align: TextAlign = TextAlign.Center) = BasicText(
    text, modifier, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = size),
    style = MaterialTheme.typography.labelLarge.copy(color = color, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium, textAlign = align),
)

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** One of a few choices. With an [icon] only that is seen, and [label] is what's read out. */
internal class Part<T>(val value: T, val label: String, val icon: ImageVector? = null)

/** What a few choices lie on: lighter than the panel around them in both themes, never a dark hole in it. */
@Composable
internal fun trackColor(): Color = MaterialTheme.colorScheme.let { if (it.surface.luminance() < 0.5f) it.surfaceContainerHighest else it.surfaceContainerLowest }

/** A few choices in one piece: equally wide, the chosen one filled. */
@Composable
internal fun <T> Segments(parts: List<Part<T>>, value: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val at = parts.indexOfFirst { it.value == value }
    val place by animateFloatAsState(at.coerceAtLeast(0).toFloat(), motionFastSpatial(), label = "place")
    val seen by animateFloatAsState(if (at < 0) 0f else 1f, motionFastEffects(), label = "seen")
    Row(
        modifier.fillMaxWidth().height(48.dp).pane(CircleShape, trackColor()).drawBehind {
            val pad = 4.dp.toPx()
            val w = (size.width - 2 * pad) / parts.size
            val h = size.height - 2 * pad
            drawRoundRect(cs.primaryContainer, Offset(pad + w * place, pad), Size(w, h), CornerRadius(h / 2), alpha = seen.coerceIn(0f, 1f))
        }.padding(4.dp).selectableGroup(),
    ) {
        parts.forEachIndexed { i, p ->
            val on = i == at
            val tint by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "tint")
            Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).selectable(on, role = Role.RadioButton) { onPick(p.value) }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                if (p.icon != null) Icon(p.icon, p.label, Modifier.size(22.dp), tint = tint) else OneLine(p.label, tint, strong = on)
            }
        }
    }
}

/** Something that's on or off. */
@Composable
internal fun Toggle(label: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onChange: (Boolean) -> Unit) = com.filex.app.ui.common.FxChip(
    label, on, modifier, leading = if (on) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null, enabled = enabled,
) { onChange(!on) }

/** A slider in one line: what it's for, and how far it is. Its whole move is one step to undo. */
@Composable
internal fun SlideRow(label: String, shown: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit, onChange: (Float) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OneLine(label, cs.onSurface, Modifier.width(74.dp), align = TextAlign.Start)
        Slider(value.coerceIn(range), onChange, Modifier.weight(1f).padding(horizontal = 6.dp).semantics { contentDescription = label }, valueRange = range, onValueChangeFinished = onDone)
        OneLine(shown, cs.onSurfaceVariant, Modifier.width(42.dp), size = 13.sp, align = TextAlign.End)
    }
}

/** An icon with its name below. [strong]: the one that's most likely wanted; [tile]: on a field of its own, in a grid of them. */
@Composable
internal fun LabelIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, strong: Boolean = false, tile: Boolean = false, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dim = if (enabled) 1f else 0.38f
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tile) 6.dp else 3.dp),
    ) {
        Box(
            Modifier.size(56.dp, if (tile) 48.dp else 34.dp).clip(RoundedCornerShape(17.dp)).background(if (strong) cs.secondaryContainer else if (tile) cs.surfaceContainerHighest else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(24.dp), tint = (if (danger) cs.error else if (strong) cs.onSecondaryContainer else cs.onSurface).copy(alpha = dim)) }
        OneLine(label, cs.onSurface.copy(alpha = dim), size = 12.sp)
    }
}

/** Colours to tap, and the wheel for any other. */
@Composable
internal fun Dots(colors: List<Int>, value: Int, onPick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var wheel by remember { mutableStateOf(false) }
    val other = value !in colors
    Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        for (c in colors) {
            val on = c == value
            Box(Modifier.weight(1f).height(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { onPick(c) }.semantics { contentDescription = "Color ${name(c)}" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (on) 34.dp else 28.dp).clip(CircleShape).background(Color(c)).border(if (on) 3.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, CircleShape))
            }
        }
        // A colour from the wheel is shown in its middle.
        Box(
            Modifier.weight(1f).height(48.dp).clip(CircleShape).selectable(other, role = Role.RadioButton) { wheel = true }
                .semantics { contentDescription = "Another color" + if (other) ", ${name(value)}" else "" }, contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(if (other) 34.dp else 28.dp).clip(CircleShape).background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                    .then(if (other) Modifier.border(3.dp, cs.primary, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) { if (other) Box(Modifier.size(18.dp).clip(CircleShape).background(Color(value)).border(1.5.dp, Color.White, CircleShape)) else Icon(Icons.Rounded.Palette, null, Modifier.size(16.dp), tint = Color.White) }
        }
    }
    if (wheel) ColorPickerDialog(value, onDismiss = { wheel = false }) { wheel = false; onPick(it or 0xFF000000.toInt()) }
}

private fun name(c: Int) = "%06X".format(c and 0xFFFFFF)

/** Ways to make a photo look better, each seen before it's chosen. [off]: those that would change nothing. */
@Composable
internal fun Looks(chosen: Tone?, off: Set<Tone>, onPick: (Tone?) -> Unit, preview: @Composable (Tone?, Modifier) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (look in listOf(null) + Tone.entries) {
            val on = look == chosen
            val works = look == null || look !in off
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).selectable(on, enabled = works, role = Role.RadioButton) { onPick(look) }.alpha(if (works) 1f else 0.38f).padding(bottom = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.fillMaxWidth().height(88.dp).clip(RoundedCornerShape(16.dp)).background(if (on) cs.primaryContainer else cs.surfaceContainerHighest)
                        .then(if (on) Modifier.border(2.5.dp, cs.primary, RoundedCornerShape(16.dp)) else Modifier),
                ) { preview(look, Modifier.fillMaxSize().padding(8.dp)) }
                OneLine(look?.label ?: "Original", if (on) cs.primary else cs.onSurface, size = 12.sp, strong = on)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ a panel

/** The way out on the left ([onDelete] for a thing on the page, else [onCancel]), what there is to choose in the [middle], and done. */
@Composable
internal fun PanelHead(title: String, onCancel: () -> Unit = {}, onDelete: (() -> Unit)? = null, onDone: () -> Unit, middle: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, "Delete $title", tint = MaterialTheme.colorScheme.error) }
        else IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel $title") }
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { middle() }
        FilledIconButton(onClick = onDone, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Check, "Done") }
    }
}

/** What to do, where there's nothing to choose. */
@Composable
internal fun PanelHint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2)

/** [side]: beside the page, where there's room for all of it. */
@Composable
internal fun ColumnScope.PanelBody(side: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val keyboard by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    // It never gets lower while it's open: otherwise the page would jump with every change between two groups of options.
    var tall by remember { mutableIntStateOf(0) }
    // The page has to stay in view, above the keyboard too.
    val high = if (side) Modifier.weight(1f) else Modifier.heightIn(max = if (keyboard) 168.dp else (LocalConfiguration.current.screenHeightDp * 0.42f).dp.coerceIn(120.dp, 300.dp))
    Column(high.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = with(density) { tall.toDp() }).onSizeChanged { if (it.height > tall) tall = it.height }.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
        )
    }
}
