package com.filex.app.ui.common

import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material3.IconButton
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
    PickerSheet(
        "Choose a folder", pane, state, shown = state.items.filter { it.isDirectory }, empty = "No folders in here.\nUse this one, or make a new folder.",
        onDismiss = onDismiss, onItem = { pane.navigate(it.path) },
        tools = { IconButton(onClick = { naming = true }, enabled = !servers) { Icon(Icons.Rounded.CreateNewFolder, "New folder") } },
    ) {
        SheetActions("Use this folder", state.error == null && !servers, onDismiss) { PickerMemory.set(ctx, memoryKey, state.path); onPick(state.path) }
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
            FilledField(
                name, { name = it }, singleLine = true, label = { Text("Folder name") },
                isError = clean.isNotEmpty() && !ok, modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onCreate(clean) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
