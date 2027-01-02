package com.filex.app.ui.browser

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.filex.app.R
import com.filex.app.ui.common.BusyIndicator
import com.filex.app.ui.common.FilledField
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial

/**
 * Searching a folder: the field, and joined to it below the two switches that say how it searches. [found]: what the list
 * shows now, null while nothing is typed.
 */
@Composable
internal fun SearchBar(
    text: String, onText: (String) -> Unit, found: String?, running: Boolean,
    deep: Boolean, onDeep: () -> Unit, fuzzy: Boolean, onFuzzy: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        FilledField(
            text, onText, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(if (deep) "Search here and in subfolders" else "Filter this folder", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            // A subfolder search still running shows here, where the eyes are.
            leadingIcon = { if (running) BusyIndicator(Modifier.size(24.dp)) else Icon(Icons.Rounded.Search, null) },
            // Always there, if empty: the field never shows one that's only given to it later.
            suffix = { if (found != null) Text(found, style = MaterialTheme.typography.labelMedium, color = cs.primary, maxLines = 1) },
            trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { onText("") }) { Icon(Icons.Rounded.Close, "Clear") } }),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            SearchSwitch(Icons.Rounded.AccountTree, "Subfolders", deep, outer = true, Modifier.weight(1f), onDeep)
            SearchSwitch(Icons.Rounded.Spellcheck, stringResource(R.string.search_fuzzy_chip), fuzzy, outer = false, Modifier.weight(1f), onFuzzy)
        }
    }
}

/** One half below the field. Switched on it takes colour and rounds off all around; its icon becomes a tick. */
@Composable
private fun SearchSwitch(icon: ImageVector, label: String, on: Boolean, outer: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val bg by animateColorAsState(if (on) cs.primaryContainer else fieldColor(), motionFastEffects(), label = "bg")
    val ink by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "ink")
    val far by animateDpAsState(if (pressed) 14.dp else 23.dp, motionFastSpatial(), label = "far")
    val near by animateDpAsState(if (pressed) 14.dp else if (on) 23.dp else 8.dp, motionFastSpatial(), label = "near")
    fun Dp.safe() = coerceAtLeast(0.dp)
    val shape = if (outer) RoundedCornerShape(topStart = near.safe(), topEnd = near.safe(), bottomEnd = near.safe(), bottomStart = far.safe())
    else RoundedCornerShape(topStart = near.safe(), topEnd = near.safe(), bottomStart = near.safe(), bottomEnd = far.safe())
    Row(
        modifier.pane(shape, bg).toggleable(on, touch, ripple(), role = Role.Switch) { onClick() }.heightIn(min = 46.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (on) Icons.Rounded.Check else icon, null, Modifier.size(19.dp), tint = ink)
        Spacer(Modifier.width(8.dp))
        Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
