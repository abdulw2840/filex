package com.filex.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.data.TrayStyle
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial

/** How much of the bottom of a list a floating bar (and the system's own) covers. */
val LocalTrayRoom = compositionLocalOf { 0.dp }

/** [ON]: switched on, as shuffle can be. */
enum class TrayTone { PLAIN, MAIN, DANGER, ON }

/** A button of a [Tray]. [label] is also what a screen reader says; [short] is what's written under the icon. */
class TrayItem(
    val icon: ImageVector, val label: String, val short: String = label, val tone: TrayTone = TrayTone.PLAIN, val enabled: Boolean = true, val onClick: () -> Unit,
)

/** A screen's content that runs on behind its floating bar: gets the Scaffold's [padding] without the bottom, which becomes [LocalTrayRoom]. */
@Composable
fun UnderTray(padding: PaddingValues, content: @Composable (PaddingValues) -> Unit) {
    val dir = LocalLayoutDirection.current
    val rest = PaddingValues(start = padding.calculateStartPadding(dir), top = padding.calculateTopPadding(), end = padding.calculateEndPadding(dir))
    val behind = LocalBehind.current
    val layer = if (canBlur && (LocalLook.current.glass || LocalLook.current.tray == TrayStyle.GLASS)) rememberGraphicsLayer() else null
    DisposableEffect(behind, layer) {
        behind.layer = layer
        onDispose { if (behind.layer === layer) behind.layer = null }
    }
    Box(Modifier.fillMaxSize().nestedScroll(behind.scroll).then(if (layer != null) Modifier.keptFor(behind, layer) else Modifier)) {
        CompositionLocalProvider(LocalTrayRoom provides padding.calculateBottomPadding()) { content(rest) }
    }
}

/**
 * The buttons at the bottom of a screen, floating over the list with nothing drawn around them; how they look is the
 * user's choice ([TrayStyle]). The list leaves [LocalTrayRoom] free at its end, so its last row can always be scrolled
 * clear. [names]: the names stand under the icons. [place]: what the list shows; something else there unfolds the bar.
 */
@Composable
fun Tray(items: List<TrayItem>, names: Boolean, modifier: Modifier = Modifier, place: Any? = null) {
    val style = LocalLook.current.tray
    val behind = LocalBehind.current
    LaunchedEffect(place) { behind.folded = false }
    // Two of the styles lift the main button out of the bar. A bar without one (files are selected) is a plain pill there.
    val main = if (style == TrayStyle.NEW_BUTTON || style == TrayStyle.FOLDING) items.firstOrNull { it.tone == TrayTone.MAIN } else null
    val folded = main != null && style == TrayStyle.FOLDING && behind.folded
    val widest = if (style == TrayStyle.SMALL) (items.size * (if (names) 62 else 54) + 30).dp else 560.dp
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        if (style == TrayStyle.SEPARATE) Row(Modifier.widthIn(max = widest).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { LoneButton(it, names, Modifier.weight(if (it.tone == TrayTone.MAIN) 1.3f else 1f)) }
        } else Row(Modifier.widthIn(max = widest).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            // Folds into the button beside it.
            val side = TransformOrigin(1f, 0.5f)
            AnimatedVisibility(
                !folded, Modifier.weight(1f), label = "tray",
                enter = scaleIn(motionFastSpatial(), 0.5f, side) + fadeIn(motionFastEffects()), exit = scaleOut(motionFastSpatial(), 0.5f, side) + fadeOut(motionFastEffects()),
            ) { Pill(if (main != null) items - main else items, names, style) }
            if (main != null) LoneButton(main, names = false, Modifier.size(56.dp))
        }
    }
}

@Composable
private fun Pill(items: List<TrayItem>, names: Boolean, style: TrayStyle) {
    val shape = RoundedCornerShape(28.dp)
    val row = @Composable {
        Row(Modifier.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEach { TrayButton(it, names, Modifier.weight(if (it.tone == TrayTone.MAIN) 1.4f else 1f), strong = style == TrayStyle.SMALL) }
        }
    }
    BarPane(shape, row)
}

/** The face of the button bar, and of what floats with it. */
@Composable
internal fun BarPane(shape: Shape, content: @Composable () -> Unit) {
    val look = LocalLook.current
    // Touches between the buttons must not reach the files behind.
    if (look.tray == TrayStyle.GLASS || look.glass) Box(Modifier.fillMaxWidth().glass(shape).pointerInput(Unit) { }) { content() }
    else Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth(), content = content)
}

/** A button that floats by itself. */
@Composable
private fun LoneButton(item: TrayItem, names: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val main = item.tone == TrayTone.MAIN
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 12.dp else if (main) 20.dp else 28.dp, motionFastSpatial(), label = "corner")
    val shape = RoundedCornerShape(corner.coerceAtLeast(0.dp))
    if (!main && item.tone != TrayTone.ON && LocalLook.current.glass) Box(modifier.glass(shape)) { TrayFace(item, names, source, inkOf(item), Modifier.height(56.dp)) }
    else Surface(
        shape = shape, color = if (main) cs.primary else if (item.tone == TrayTone.ON) cs.primaryContainer else cs.surfaceContainerHigh, shadowElevation = 6.dp, modifier = modifier,
    ) { TrayFace(item, names, source, if (main) cs.onPrimary else inkOf(item), Modifier.height(56.dp)) }
}

@Composable
private fun TrayButton(item: TrayItem, names: Boolean, modifier: Modifier, strong: Boolean) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val main = item.tone == TrayTone.MAIN
    // Squares off under the finger, like the other buttons.
    val corner by animateDpAsState(if (pressed) 12.dp else 23.dp, motionFastSpatial(), label = "corner")
    val bg by animateColorAsState(
        when { main && strong -> cs.primary; main || item.tone == TrayTone.ON -> cs.primaryContainer; pressed -> cs.surfaceContainerHighest; else -> cs.surfaceContainerHighest.copy(alpha = 0f) },
        motionFastEffects(), label = "bg",
    )
    TrayFace(
        item, names, source, if (main && strong) cs.onPrimary else inkOf(item),
        modifier.height(if (names) 52.dp else 46.dp).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(bg),
    )
}

@Composable
private fun inkOf(item: TrayItem): Color {
    val cs = MaterialTheme.colorScheme
    return when { !item.enabled -> cs.onSurface.copy(alpha = 0.35f); item.tone == TrayTone.MAIN || item.tone == TrayTone.ON -> cs.onPrimaryContainer; item.tone == TrayTone.DANGER -> cs.error; else -> cs.onSurface }
}

@Composable
private fun TrayFace(item: TrayItem, names: Boolean, source: MutableInteractionSource, ink: Color, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().clickable(source, ripple(), enabled = item.enabled, role = Role.Button, onClick = item.onClick)
            .semantics(mergeDescendants = true) { contentDescription = item.label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            Icon(item.icon, null, Modifier.size(if (names) 22.dp else 24.dp))
            if (names) Text(
                item.short, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
