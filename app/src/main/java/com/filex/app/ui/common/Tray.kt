package com.filex.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial

/** How much of the bottom of a list a floating bar (and the system's own) covers. */
val LocalTrayRoom = androidx.compose.runtime.compositionLocalOf { 0.dp }

enum class TrayTone { PLAIN, MAIN, DANGER }

/** A button of a [Tray]. [label] is also what a screen reader says; [short] is what's written under the icon. */
class TrayItem(
    val icon: ImageVector, val label: String, val short: String = label, val tone: TrayTone = TrayTone.PLAIN, val enabled: Boolean = true, val onClick: () -> Unit,
)

/** A screen's content that runs on behind its floating bar: gets the Scaffold's [padding] without the bottom, which becomes [LocalTrayRoom]. */
@Composable
fun UnderTray(padding: androidx.compose.foundation.layout.PaddingValues, content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit) {
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    val rest = androidx.compose.foundation.layout.PaddingValues(
        start = padding.calculateLeftPadding(dir).takeIf { dir == androidx.compose.ui.unit.LayoutDirection.Ltr } ?: padding.calculateRightPadding(dir),
        top = padding.calculateTopPadding(),
        end = padding.calculateRightPadding(dir).takeIf { dir == androidx.compose.ui.unit.LayoutDirection.Ltr } ?: padding.calculateLeftPadding(dir),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalTrayRoom provides padding.calculateBottomPadding()) { content(rest) }
}

/**
 * The buttons at the bottom of a screen: one rounded bar that floats over the list, with nothing drawn around it. The list
 * leaves [LocalTrayRoom] free at its end, so its last row can always be scrolled clear. [names]: the names stand under the icons.
 */
@Composable
fun Tray(items: List<TrayItem>, names: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            Row(Modifier.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                items.forEach { TrayButton(it, names, Modifier.weight(if (it.tone == TrayTone.MAIN) 1.4f else 1f)) }
            }
        }
    }
}

@Composable
private fun TrayButton(item: TrayItem, names: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val main = item.tone == TrayTone.MAIN
    // Squares off under the finger, like the other buttons.
    val corner by animateDpAsState(if (pressed) 12.dp else 23.dp, motionFastSpatial(), label = "corner")
    val bg by animateColorAsState(
        when { main -> cs.primaryContainer; pressed -> cs.surfaceContainerHighest; else -> cs.surfaceContainerHighest.copy(alpha = 0f) }, motionFastEffects(), label = "bg",
    )
    val base = when { main -> cs.onPrimaryContainer; item.tone == TrayTone.DANGER -> cs.error; else -> cs.onSurface }
    val fg: Color = if (item.enabled) base else cs.onSurface.copy(alpha = 0.35f)
    Column(
        modifier.height(if (names) 52.dp else 46.dp).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(bg)
            .clickable(source, ripple(), enabled = item.enabled, role = Role.Button, onClick = item.onClick)
            .semantics(mergeDescendants = true) { contentDescription = item.label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides fg) {
            Icon(item.icon, null, Modifier.size(if (names) 22.dp else 24.dp))
            if (names) Text(
                item.short, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
