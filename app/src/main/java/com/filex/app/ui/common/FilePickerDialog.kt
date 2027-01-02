package com.filex.app.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.browser.PaneController
import com.filex.app.util.Format

/**
 * In-app file chooser (never the system picker). Selection order is kept — it matters for "Merge".
 * [extensions] filters files (lowercase, no dot); empty = all files.
 */
@Composable
fun FilePickerDialog(
    fs: FileSystem,
    start: String,
    extensions: Set<String>,
    multiple: Boolean,
    title: String,
    onDismiss: () -> Unit,
    memoryKey: String? = null,
    onPick: (List<String>) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pane = remember(fs, start, memoryKey) { PaneController(fs, scope, start) {} }
    LaunchedEffect(pane) { pane.navigate(PickerMemory.get(ctx, memoryKey, fs) ?: start) }
    val state by pane.state.collectAsState()
    var picked by remember { mutableStateOf(listOf<String>()) }
    PickerSheet(
        title, pane, state, shown = state.items.filter { it.isDirectory || extensions.isEmpty() || it.extension in extensions },
        empty = if (state.items.isEmpty()) "This folder is empty." else "No matching files in this folder.",
        onDismiss = onDismiss, place = if (multiple) ({ f -> picked.indexOf(f.path).takeIf { it >= 0 } }) else null,
        onItem = { f ->
            when {
                f.isDirectory -> pane.navigate(f.path)
                !multiple -> { PickerMemory.set(ctx, memoryKey, state.path); onPick(listOf(f.path)) }
                f.path in picked -> picked = picked - f.path
                else -> picked = picked + f.path
            }
        },
    ) {
        if (multiple) {
            // Chosen files of other folders aren't in the list: here they all are.
            if (picked.isNotEmpty()) Text(
                picked.joinToString { PathUtils.name(it) }, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            SheetActions(if (picked.isEmpty()) "Choose files" else "Use ${Format.count(picked.size, "file")}", picked.isNotEmpty(), onDismiss) {
                PickerMemory.set(ctx, memoryKey, state.path); onPick(picked)
            }
        } else TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Cancel") }
    }
}
