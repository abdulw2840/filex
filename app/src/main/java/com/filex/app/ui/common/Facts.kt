package com.filex.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.filex.app.util.Intents

/**
 * Something to know: what it's called and what it says. [note]: a line below it. [mark]: a word that stands out.
 * [lit]: the whole row stands out. [end]: what can be done about it.
 */
class Fact(
    val label: String, val value: String, val note: String? = null, val mark: String? = null, val mono: Boolean = false, val lit: Boolean = false,
    val end: (@Composable () -> Unit)? = null,
)

/** Two facts next to each other, joined in the middle. */
@Composable
fun FactPair(left: Fact, right: Fact) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        FactTile(left, RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 5.dp, bottomEnd = 5.dp), Modifier.weight(1f).fillMaxHeight())
        FactTile(right, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp, topEnd = 20.dp, bottomEnd = 20.dp), Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun FactTile(f: Fact, shape: Shape, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = shape, color = fieldColor(), modifier = modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(f.value, style = MaterialTheme.typography.titleMedium)
            if (f.note != null) Text(f.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            if (f.mark != null) Text(f.mark, style = MaterialTheme.typography.labelLarge, color = cs.primary)
        }
    }
}

/** Facts below each other as a joined list. */
@Composable
fun FactList(facts: List<Fact>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        facts.forEachIndexed { i, f -> FactRow(f, first = i == 0, last = i == facts.lastIndex) }
    }
}

@Composable
private fun FactRow(f: Fact, first: Boolean, last: Boolean) {
    val cs = MaterialTheme.colorScheme
    val soft = if (f.lit) cs.onPrimaryContainer else cs.onSurfaceVariant
    Surface(shape = joinedShape(first, last), color = if (f.lit) cs.primaryContainer else fieldColor(), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = if (f.end == null) 16.dp else 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (f.mark != null) "${f.label} · ${f.mark}" else f.label, style = MaterialTheme.typography.labelMedium, color = soft)
                Text(f.value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (f.mono) FontFamily.Monospace else null)
                if (f.note != null) Text(f.note, style = MaterialTheme.typography.bodySmall, color = soft)
            }
            if (f.end != null) DisableSelection { f.end.invoke() }
        }
    }
}

/** Copies [text]. [what]: said to those who can't see the button. */
@Composable
fun CopyButton(what: String, text: String) {
    val ctx = LocalContext.current
    IconButton(onClick = { Intents.copyText(ctx, what, text) }) { Icon(Icons.Rounded.ContentCopy, "Copy $what", Modifier.size(20.dp)) }
}
