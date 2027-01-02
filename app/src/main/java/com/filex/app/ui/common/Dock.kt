package com.filex.app.ui.common

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.ripple
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.filex.app.data.TrayStyle
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.motionFastSpatial

/**
 * A smaller bar above a [Tray]: quick actions for what's selected, made of the same stuff as the bar. Only as wide as its
 * buttons; with more of them than fit, it scrolls sideways. What doesn't apply to these files is dimmed instead of left
 * out, so a button is always where it was. Without [names] under the icons, holding one shows its name.
 */
@Composable
fun Dock(items: List<TrayItem>, names: Boolean, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(if (names) 24.dp else 27.dp)
    Box(modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), contentAlignment = Alignment.Center) {
        val row = @Composable {
            val scroll = rememberScrollState()
            Row(Modifier.fadesAtEnds(scroll).horizontalScroll(scroll).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(if (names) 0.dp else 4.dp)) {
                items.forEach { DockButton(it, names) }
            }
        }
        // Touches between the buttons must not reach the files behind.
        if (look.glass || look.tray == TrayStyle.GLASS) Box(Modifier.glass(shape).pointerInput(Unit) { }) { row() }
        else Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) { row() }
    }
}

@Composable
private fun DockButton(item: TrayItem, names: Boolean) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // Round, and squarer under the finger, like the buttons of the bar below.
    val corner by animateDpAsState(if (pressed) 12.dp else 21.dp, motionFastSpatial(), label = "corner")
    val face = @Composable {
        Box(
            Modifier.size(if (names) 40.dp else 42.dp).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(cs.secondaryContainer)
                .then(if (names) Modifier else Modifier.clickable(source, ripple(), enabled = item.enabled, role = Role.Button, onClick = item.onClick).semantics { contentDescription = item.label }),
            contentAlignment = Alignment.Center,
        ) { Icon(item.icon, null, Modifier.size(21.dp), tint = cs.onSecondaryContainer) }
    }
    val dim = Modifier.alpha(if (item.enabled) 1f else 0.38f)
    if (names) Column(
        // As wide as its name, so none is cut off.
        dim.widthIn(min = 58.dp).clip(RoundedCornerShape(18.dp)).clickable(source, null, enabled = item.enabled, role = Role.Button, onClick = item.onClick)
            .semantics(mergeDescendants = true) { contentDescription = item.label }.padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        face()
        Text(item.short, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1)
    } else TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), state = rememberTooltipState(),
        tooltip = { PlainTooltip { Text(item.label) } }, modifier = dim,
    ) { face() }
}
