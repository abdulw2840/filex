package com.filex.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionSpatial

/** [count]: how many there are, or what it's set to. [folded]: what stands under the icon while another tab is open. */
class MorphTab<T>(val value: T, val icon: ImageVector, val label: String, val count: String = "", val folded: String = count.ifEmpty { label })

/**
 * Categories as pills: the chosen one opens up with its name, the others fold to their icon and how many there are.
 * [fill]: they share the whole width (a few of them); otherwise the row scrolls and the chosen one comes into view.
 */
@Composable
fun <T> MorphTabs(tabs: List<MorphTab<T>>, selected: T, onPick: (T) -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Row(
        if (fill) modifier.fillMaxWidth() else modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tabs.forEach { t ->
            val on = t.value == selected
            val share by animateFloatAsState(if (on) 2.6f else 1f, motionSpatial(), label = "share")
            val corner by animateDpAsState(if (on) 18.dp else 27.dp, motionSpatial(), label = "corner")
            val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, motionFastEffects(), label = "bg")
            val fg by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "fg")
            val view = remember { BringIntoViewRequester() }
            // Once it has opened: before that it would only come into view folded.
            if (!fill) LaunchedEffect(on) { if (on) { kotlinx.coroutines.delay(250); view.bringIntoView() } }
            Row(
                (if (fill) Modifier.weight(share.coerceAtLeast(0.5f)) else Modifier.widthIn(min = 54.dp)).bringIntoViewRequester(view).height(54.dp)
                    .pane(RoundedCornerShape(corner.coerceAtLeast(0.dp)), bg)
                    .selectable(on, role = Role.Tab) { onPick(t.value) }
                    .semantics { contentDescription = if (t.count.isEmpty()) t.label else "${t.label}, ${t.count}" }
                    .padding(horizontal = if (fill) 2.dp else if (on) 16.dp else 6.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(t.icon, null, Modifier.size(22.dp), tint = fg)
                    if (!on) Text(t.folded, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AnimatedVisibility(
                    on, enter = fadeIn(motionFastEffects()) + expandHorizontally(motionSpatial()),
                    exit = fadeOut(motionFastEffects()) + shrinkHorizontally(motionSpatial()),
                ) {
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(t.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (t.count.isNotEmpty()) Text(t.count, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
