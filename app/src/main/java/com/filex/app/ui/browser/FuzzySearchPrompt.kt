package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.R
import com.filex.app.core.search.NameMatcher

/** What the question shows: typed → found. A test checks the real matcher finds each one. */
internal val FUZZY_EXAMPLES = listOf(
    "inv24" to "Invoice_2024.pdf",
    "reciept" to "Receipt_March.pdf",
    "bp" to "Boarding pass.pdf",
)

/**
 * Asked once, on the first tap on search: should search be fuzzy? Each example is matched and highlighted by the
 * same code the search uses. Closing it without an answer keeps exact search (the chip under the bar switches).
 */
@Composable
fun FuzzySearchPrompt(onAnswer: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val labels = listOf(R.string.search_fuzzy_skipped, R.string.search_fuzzy_typos, R.string.search_fuzzy_initials)
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        icon = { Icon(Icons.Rounded.AutoAwesome, null) },
        title = { Text(stringResource(R.string.search_fuzzy_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.search_fuzzy_intro), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        FUZZY_EXAMPLES.forEachIndexed { i, (typed, file) -> Example(stringResource(labels[i]), typed, file) }
                    }
                }
                Text(stringResource(R.string.search_fuzzy_off), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onAnswer(true) }) { Text(stringResource(R.string.search_fuzzy_on), maxLines = 1) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.search_fuzzy_no), maxLines = 1) } },
    )
}

@Composable
private fun Example(label: String, typed: String, file: String) {
    val cs = MaterialTheme.colorScheme
    val at = remember(typed, file) { NameMatcher.compile(typed, fuzzy = true).positions(file) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(8.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer) {
                Text(
                    typed, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.padding(horizontal = 8.dp).size(16.dp), tint = cs.onSurfaceVariant)
            Text(
                if (at != null) highlighted(file, at, cs.primary) else AnnotatedString(file),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
