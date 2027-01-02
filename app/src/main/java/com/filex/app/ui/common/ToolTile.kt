package com.filex.app.ui.common

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Which colour family a tile uses; the same four are used by every tools home so they look related. */
enum class TileTone { PRIMARY, SECONDARY, TERTIARY, NEUTRAL }

/** A big tonal tile for a tools home screen: icon chip, title, one-line hint. Springs down slightly while pressed. [wide]: it has a row to itself. */
@Composable
fun ToolTile(title: String, hint: String, icon: ImageVector, tone: TileTone, modifier: Modifier = Modifier, wide: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) {
        TileTone.PRIMARY -> cs.primaryContainer to cs.onPrimaryContainer
        TileTone.SECONDARY -> cs.secondaryContainer to cs.onSecondaryContainer
        TileTone.TERTIARY -> cs.tertiaryContainer to cs.onTertiaryContainer
        TileTone.NEUTRAL -> cs.surfaceContainerHighest to cs.onSurface
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, com.filex.app.ui.theme.motionFastSpatial(), label = "tile")
    Surface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().heightIn(min = if (wide) 76.dp else 124.dp).graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        val chip = @Composable { Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(bg), contentAlignment = Alignment.Center) { Icon(icon, null, tint = fg) } }
        val words = @Composable {
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (wide) Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { chip(); words() }
        else Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { chip(); words() }
    }
}
