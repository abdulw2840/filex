package com.filex.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * The App manager's look, shared: a coloured hero card at the top of a tool, and choices shown as
 * tiles with an icon and a one-line explanation (the picked one fills with colour).
 */

/** Big tonal header: icon badge, title, subtitle, then whatever the tool puts below. */
@Composable
fun HeroCard(
    icon: ImageVector, title: String, subtitle: String?, modifier: Modifier = Modifier, tone: TileTone = TileTone.PRIMARY,
    trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg, badge, onBadge) = when (tone) {
        TileTone.PRIMARY -> listOf(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimary)
        TileTone.SECONDARY -> listOf(cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary, cs.onSecondary)
        TileTone.TERTIARY -> listOf(cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiary)
        TileTone.NEUTRAL -> listOf(cs.surfaceContainerHigh, cs.onSurface, cs.primary, cs.onPrimary)
    }
    Surface(shape = RoundedCornerShape(28.dp), color = bg, contentColor = fg, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(badge), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(28.dp), tint = onBadge)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelLarge, color = fg.copy(alpha = 0.8f), maxLines = 5, overflow = TextOverflow.Ellipsis)
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

/** A second button on a card in a strong color: a shade of that card's own ink, so it can be seen on all of them. */
@Composable
fun HeroButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, shape: Shape = ButtonDefaults.shape, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), shape = shape, contentPadding = PaddingValues(horizontal = 12.dp), colors = heroButtonColors(),
) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); WholeText(label, MaterialTheme.typography.labelLarge, Modifier.weight(1f, fill = false)) }

/** The colors of a [HeroButton]. */
@Composable
fun heroButtonColors() = LocalContentColor.current.let { ink ->
    ButtonDefaults.buttonColors(containerColor = ink.copy(alpha = 0.12f), contentColor = ink, disabledContainerColor = ink.copy(alpha = 0.06f), disabledContentColor = ink.copy(alpha = 0.38f))
}

/** One choice shown as a tile. */
data class TileOption<T>(val value: T, val icon: ImageVector, val title: String, val hint: String? = null)

/** Choices as icon tiles in even rows (3 = two + one wide). The picked tile fills with colour and squares off a little. */
@Composable
fun <T> ActionTiles(options: List<TileOption<T>>, value: T, columns: Int = 2, onPick: (T) -> Unit) {
    BalancedGrid(columns = columns, gap = 8.dp) {
        // Three or more across: icon above the name, so narrow tiles don't cut words.
        options.forEach { o -> ActionTile(o, o.value == value, vertical = columns >= 3) { onPick(o.value) } }
    }
}

@Composable
private fun <T> ActionTile(o: TileOption<T>, selected: Boolean, vertical: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) cs.primaryContainer else fieldColor(), com.filex.app.ui.theme.motionFastEffects(), label = "tile")
    val fg by animateColorAsState(if (selected) cs.onPrimaryContainer else cs.onSurface, com.filex.app.ui.theme.motionFastEffects(), label = "tilefg")
    val chip by animateColorAsState(if (selected) cs.primary else cs.secondaryContainer, com.filex.app.ui.theme.motionFastEffects(), label = "chip")
    val onChip by animateColorAsState(if (selected) cs.onPrimary else cs.onSecondaryContainer, com.filex.app.ui.theme.motionFastEffects(), label = "onchip")
    val corner by animateDpAsState(if (selected) 16.dp else 22.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "corner")
    Surface(onClick = onClick, shape = RoundedCornerShape(corner), color = bg, contentColor = fg, modifier = Modifier.heightIn(min = 64.dp)) {
        if (vertical) Column(Modifier.padding(horizontal = 6.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(chip), contentAlignment = Alignment.Center) {
                Icon(o.icon, null, Modifier.size(20.dp), tint = onChip)
            }
            Spacer(Modifier.size(6.dp))
            androidx.compose.foundation.text.BasicText(
                o.title, maxLines = 1,
                style = MaterialTheme.typography.labelLarge.copy(color = fg, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp), maxFontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)),
            )
        } else Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(chip), contentAlignment = Alignment.Center) {
                Icon(o.icon, null, Modifier.size(20.dp), tint = onChip)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(o.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (o.hint != null) Text(o.hint, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.75f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Suppress("unused")
private val keepColorImport: Color = Color.Unspecified
