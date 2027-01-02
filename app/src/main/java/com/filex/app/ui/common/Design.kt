package com.filex.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp

/*
 * filex's one design language for tool and settings screens:
 *  - FxCard: every group of options sits in the same rounded tonal card with a primary title
 *  - FxLabel: small grey label above a group inside a card
 *  - FxSwitchRow: title, optional hint, switch; the whole row is tappable
 *  - OptionGrid / OptionButton (OptionGrid.kt): choices in even rows (3 = two + one wide)
 *  - GridAction: one-off actions in the same even rows
 *  - IconOption: icon-only choices that show their name when picked
 *  - sheetSides: goes on the content of a bottom sheet
 */

/**
 * For what's inside a bottom sheet: room at the sides only as far as a button bar or a camera hole really covers it.
 * The sheet leaves room at the top and the bottom by itself, and it sits in the middle, [BottomSheetDefaults.SheetMaxWidth] wide at most.
 */
@Composable
fun Modifier.sheetSides(): Modifier {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val free = ((window - BottomSheetDefaults.SheetMaxWidth) / 2).coerceAtLeast(0.dp)
    return windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).exclude(WindowInsets(left = free, right = free)))
}

/** A phone held sideways: much width and little height. */
@Composable
fun lowWindow(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { it.height.toDp() < 480.dp && it.width.toDp() >= 560.dp } }

/** Room for two columns side by side. */
@Composable
fun wideWindow(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }

@Composable
fun FxCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize(com.filex.app.ui.theme.motionSpatial()).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun FxLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun FxSwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** Icon-only choice: just the icon until it's picked, then its name slides in beside it. */
@Composable
fun IconOption(selected: Boolean, icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) cs.primaryContainer else fieldColor(), com.filex.app.ui.theme.motionFastEffects(), label = "bg")
    val fg by animateColorAsState(if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant, com.filex.app.ui.theme.motionFastEffects(), label = "fg")
    val corner by animateDpAsState(if (selected) 14.dp else 24.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "corner")
    Surface(
        onClick = onClick, shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)), color = bg, contentColor = fg, modifier = modifier.heightIn(min = 48.dp),
    ) {
        // As high as with its name, so with large letters it isn't lower than the picked one next to it.
        val line = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.let { if (it.isSp) it.toDp() else 20.dp } }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 12.dp).heightIn(min = line), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, label, Modifier.size(22.dp))
            AnimatedVisibility(selected, enter = fadeIn(com.filex.app.ui.theme.motionFastEffects()) + expandHorizontally(com.filex.app.ui.theme.motionFastSpatial()), exit = fadeOut(com.filex.app.ui.theme.motionFastEffects()) + shrinkHorizontally(com.filex.app.ui.theme.motionFastSpatial())) {
                Row {
                    Spacer(Modifier.width(6.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
