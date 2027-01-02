package com.filex.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val far = 26.dp
private val near = 8.dp

/** Round where the joined pieces end, nearly square where they meet. */
private fun corners(topStart: Dp = near, topEnd: Dp = near, bottomEnd: Dp = near, bottomStart: Dp = near): Shape = RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)

/**
 * Finding words in what's open: the field, and joined to it the way to the match before and after ([onMove]; without it the
 * page only shows what fits). [says]: how it's going, below. With [onReplace] there's a second row to replace them.
 */
@Composable
fun FindBar(
    text: String, onText: (String) -> Unit, placeholder: String, onClose: () -> Unit, modifier: Modifier = Modifier, says: String? = null, found: Boolean = false,
    onMove: ((Int) -> Unit)? = null, replacement: String = "", onReplacement: (String) -> Unit = {}, onReplace: ((all: Boolean) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val end = if (onReplace == null) far else near
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            FilledField(
                text, onText, Modifier.weight(1f), singleLine = true, placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                // First the words go, then the bar.
                trailingIcon = { IconButton(onClick = { if (text.isEmpty()) onClose() else onText("") }) { Icon(Icons.Rounded.Close, if (text.isEmpty()) "Close find" else "Clear") } },
                shape = if (onMove == null) corners(far, far, end, end) else corners(topStart = far, bottomStart = end),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onMove?.invoke(1) }),
            )
            if (onMove != null) {
                Piece("Previous match", corners(), found, Icons.Rounded.KeyboardArrowUp) { onMove(-1) }
                Piece("Next match", corners(topEnd = far, bottomEnd = end), found, Icons.Rounded.KeyboardArrowDown) { onMove(1) }
            }
        }
        if (onReplace != null) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            FilledField(
                replacement, onReplacement, Modifier.weight(1f), singleLine = true, placeholder = { Text("Replace with", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                shape = corners(bottomStart = far),
            )
            Piece("Replace", corners(), found) { onReplace(false) }
            Piece("All", corners(bottomEnd = far), found) { onReplace(true) }
        }
        if (says != null) Text(says, Modifier.padding(start = 20.dp, top = 2.dp), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
    }
}

/** One of the joined buttons, as high as the field beside it. */
@Composable
private fun Piece(label: String, shape: Shape, enabled: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ink = (if (icon == null) cs.primary else cs.onSurface).let { if (enabled) it else cs.onSurface.copy(alpha = 0.38f) }
    Box(
        Modifier.fillMaxHeight().widthIn(min = 48.dp).clip(shape).background(cs.surfaceContainerHigh).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (icon != null) Modifier.semantics { contentDescription = label } else Modifier.padding(horizontal = 14.dp)),
        contentAlignment = Alignment.Center,
    ) { if (icon != null) Icon(icon, null, tint = ink) else Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}
