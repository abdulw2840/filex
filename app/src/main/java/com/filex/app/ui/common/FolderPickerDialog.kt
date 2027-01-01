package com.filex.app.ui.common

import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.CreateNewFolder
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.browser.PaneController

/** In-app folder chooser (no system picker). Reuses [PaneController] for loading/sorting. */
@Composable
fun FolderPickerDialog(fs: FileSystem, start: String, onDismiss: () -> Unit, memoryKey: String? = null, onPick: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pane = remember(fs, start, memoryKey) { PaneController(fs, scope, start) {} }
    LaunchedEffect(pane) { pane.navigate(PickerMemory.get(ctx, memoryKey, fs) ?: start) }
    val state by pane.state.collectAsState()
    // The list of saved servers is only passed through: nothing can be saved or made in it.
    val servers = com.filex.app.core.fs.RemotePaths.isServerList(state.path)
    var naming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (naming) NewFolderDialog(onDismiss = { naming = false }) { name ->
        naming = false
        val parent = state.path
        scope.launch {
            val target = PathUtils.join(parent, name)
            val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if (fs.exists(target)) error("\"$name\" already exists") else fs.mkdirs(target) }.exceptionOrNull()
            }
            if (err == null) pane.navigate(target)
            else android.widget.Toast.makeText(ctx, "Couldn't create folder: ${err.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Choose folder", Modifier.weight(1f))
                androidx.compose.material3.IconButton(onClick = { naming = true }, enabled = !servers) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.CreateNewFolder, "New folder")
                }
                androidx.compose.material3.IconButton(onClick = { pane.navigate(com.filex.app.core.fs.StorageRoots.internal) }) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.Home, "Internal storage")
                }
            }
        },
        text = {
            Column {
                PickerPlaces(state.path, top = servers, onUp = { pane.up() }) { pane.navigate(it) }
                Text(com.filex.app.core.fs.StorageRoots.shown(state.path), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                // Up to 360 dp, less on short / landscape screens so the buttons stay visible.
                LazyColumn(Modifier.fillMaxWidth().weight(1f).heightIn(max = 360.dp)) {
                    // The list of servers is a top level of its own: "up" from it isn't the phone's root.
                    if (PathUtils.parent(state.path) != null && !servers) {
                        item { Row1(Icons.Rounded.ArrowUpward, "..") { pane.up() } }
                    }
                    val dirs = state.items.filter { it.isDirectory }
                    items(dirs, key = { it.path }) { d ->
                        Row1(Icons.Rounded.Folder, d.name) { pane.navigate(d.path) }
                    }
                    if (state.error != null) item { Text(state.error!!, color = MaterialTheme.colorScheme.error) }
                    // Never a blank list: say it's loading, or that there are no folders here.
                    else if (dirs.isEmpty()) item {
                        Text(
                            if (state.loading) "Loading…" else if (servers) "No servers saved yet." else "No folders here. Select this one, or make a new folder.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = state.error == null && !servers, onClick = { PickerMemory.set(ctx, memoryKey, state.path); onPick(state.path) }) { Text("Select") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Row1(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val clean = name.trim()
    val ok = clean.isNotEmpty() && clean != "." && clean != ".." && '/' !in clean && '\u0000' !in clean
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New folder") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                name, { name = it }, singleLine = true, label = { Text("Folder name") },
                isError = clean.isNotEmpty() && !ok, modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onCreate(clean) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
