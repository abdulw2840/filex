package com.filex.app.ui.common

import androidx.compose.material.icons.rounded.Home
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.browser.FileIcon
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f))
                androidx.compose.material3.IconButton(onClick = { pane.navigate(com.filex.app.core.fs.StorageRoots.internal) }) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.Home, "Internal storage")
                }
            }
        },
        text = {
            Column {
                PickerPlaces(state.path, top = com.filex.app.core.fs.RemotePaths.isServerList(state.path), onUp = { pane.up() }) { pane.navigate(it) }
                Text(com.filex.app.core.fs.StorageRoots.shown(state.path), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (picked.isNotEmpty()) Text(
                    "${picked.size} selected: " + picked.joinToString { PathUtils.name(it) },
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                // Up to 380 dp, less on short / landscape screens so the buttons stay visible.
                LazyColumn(Modifier.fillMaxWidth().weight(1f).heightIn(max = 380.dp)) {
                    // The list of servers is a top level of its own: "up" from it isn't the phone's root.
                    if (PathUtils.parent(state.path) != null && !com.filex.app.core.fs.RemotePaths.isServerList(state.path)) item {
                        Row(Modifier.fillMaxWidth().clickable { pane.up() }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ArrowUpward, null); Spacer(Modifier.width(12.dp)); Text("..")
                        }
                    }
                    val visible = state.items.filter { it.isDirectory || extensions.isEmpty() || it.extension in extensions }
                    items(visible, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                when {
                                    f.isDirectory -> pane.navigate(f.path)
                                    !multiple -> { PickerMemory.set(ctx, memoryKey, state.path); onPick(listOf(f.path)) }
                                    f.path in picked -> picked = picked - f.path
                                    else -> picked = picked + f.path
                                }
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (f.isDirectory) Icon(Icons.Rounded.Folder, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                            else FileIcon(f, 32.dp, thumbnails = true)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                                if (!f.isDirectory) Text(Format.size(f.size), style = MaterialTheme.typography.labelSmall)
                            }
                            if (multiple && !f.isDirectory) {
                                val n = picked.indexOf(f.path)
                                if (n >= 0) Text("${n + 1}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                Checkbox(n >= 0, onCheckedChange = null, modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (multiple) TextButton(onClick = { PickerMemory.set(ctx, memoryKey, state.path); onPick(picked) }, enabled = picked.isNotEmpty()) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
