package com.filex.app.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.TreeMeasure
import com.filex.app.core.ops.TreeStats
import com.filex.app.data.SortBy
import com.filex.app.data.SortOptions
import com.filex.app.util.Format

/** Everything the browser can pop up. One at a time. */
sealed interface BrowserDialog {
    data object NewFolder : BrowserDialog
    data object NewFile : BrowserDialog
    data class Rename(val item: FileItem) : BrowserDialog
    data class Delete(val items: List<FileItem>) : BrowserDialog
    data class Transfer(val move: Boolean, val count: Int, val dest: String) : BrowserDialog
    data class Properties(val items: List<FileItem>) : BrowserDialog
    data object Sort : BrowserDialog
    data class Compress(val items: List<FileItem>) : BrowserDialog
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // Pre-select the base name (without extension), like every desktop file manager.
    val dot = initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, dot))) }
    val error = PathUtils.validateName(value.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = { if (error == null) onConfirm(value.text.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                isError = error != null && value.text.isNotEmpty(),
                supportingText = { if (error != null && value.text.isNotEmpty()) Text(error) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = submit, enabled = error == null) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DeleteDialog(items: List<FileItem>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${if (items.size == 1) "\"${items[0].name}\"" else "${items.size} items"}?") },
        text = { Text("This permanently deletes the selected items, including everything inside folders.") },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TransferDialog(
    d: BrowserDialog.Transfer,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onClipboard: () -> Unit,
) {
    val verb = if (d.move) "Move" else "Copy"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$verb ${d.count} item(s)?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("To the other pane:")
                Text(d.dest, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(verb) } },
        dismissButton = {
            Row {
                TextButton(onClick = onClipboard) { Text("Clipboard") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
fun SortDialog(current: SortOptions, onDismiss: () -> Unit, onApply: (SortOptions) -> Unit) {
    var opts by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort by") },
        text = {
            Column {
                SortBy.entries.forEach { by ->
                    Row(
                        Modifier.fillMaxWidth().clickable { opts = opts.copy(by = by) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = opts.by == by, onClick = { opts = opts.copy(by = by) })
                        Text(by.name.lowercase().replaceFirstChar { it.uppercase() })
                    }
                }
                CheckRow("Descending", !opts.ascending) { opts = opts.copy(ascending = !it) }
                CheckRow("Folders first", opts.foldersFirst) { opts = opts.copy(foldersFirst = it) }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(opts) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = onChange)
        Text(label)
    }
}

@Composable
fun PropertiesDialog(fs: FileSystem, items: List<FileItem>, onDismiss: () -> Unit) {
    var stats by remember { mutableStateOf<TreeStats?>(null) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(items) {
        TreeMeasure.measure(fs, items) { stats = it }
        done = true
    }
    val single = items.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(single?.name ?: "${items.size} items") },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (single != null) {
                        Prop("Path", single.path)
                        Prop("Type", if (single.isDirectory) "Folder" else FileTypes.mimeOf(single))
                        Prop("Modified", Format.fullDate(single.lastModified))
                        Prop("Access", (if (single.canRead) "r" else "-") + (if (single.canWrite) "w" else "-") + if (single.isSymlink) " (symlink)" else "")
                    } else {
                        Prop("Location", PathUtils.parent(items.first().path) ?: "/")
                    }
                    val s = stats
                    val sizeText = if (s == null) "Calculating…" else
                        "${Format.size(s.bytes)} (${"%,d".format(s.bytes)} bytes)" + if (!done) " …" else ""
                    Prop("Size", sizeText)
                    if (s != null && (single == null || single.isDirectory)) {
                        Prop("Contains", "${s.files} files, ${(s.folders - items.count { it.isDirectory }).coerceAtLeast(0)} folders")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun Prop(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun CompressDialog(
    items: List<FileItem>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, password: String?, level: com.filex.app.core.archive.ZipLevel, storeCompressed: Boolean) -> Unit,
) {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("zip", android.content.Context.MODE_PRIVATE)
    var level by remember {
        mutableStateOf(runCatching { com.filex.app.core.archive.ZipLevel.valueOf(prefs.getString("level", null)!!) }
            .getOrDefault(com.filex.app.core.archive.ZipLevel.NORMAL))
    }
    var storeCompressed by remember { mutableStateOf(prefs.getBoolean("storeCompressed", true)) }
    val default = (items.singleOrNull()?.let { if (it.isDirectory) it.name else it.name.substringBeforeLast('.').ifEmpty { it.name } }
        ?: PathUtils.name(PathUtils.parent(items.first().path) ?: "archive").ifEmpty { "archive" }) + ".zip"
    var name by remember { mutableStateOf(default) }
    var usePassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val error = PathUtils.validateName(name)
    val valid = error == null && (!usePassword || password.isNotEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compress to ZIP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true, label = { Text("File name") },
                    isError = error != null, supportingText = { error?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Compression level", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.filex.app.core.archive.ZipLevel.entries.forEach { l ->
                        androidx.compose.material3.FilterChip(
                            selected = level == l, onClick = { level = l },
                            label = { Text(l.label) },
                        )
                    }
                }
                Text(level.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (level != com.filex.app.core.archive.ZipLevel.STORE) {
                    CheckRow("Don't re-compress photos, videos, music & archives", storeCompressed) { storeCompressed = it }
                }
                CheckRow("Password (AES-256)", usePassword) { usePassword = it }
                if (usePassword) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it }, singleLine = true, label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit().putString("level", level.name).putBoolean("storeCompressed", storeCompressed).apply()
                onConfirm(name.trim(), password.takeIf { usePassword }, level, storeCompressed)
            }, enabled = valid) { Text("Compress") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PasswordDialog(archive: String, error: String?, checking: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember(archive) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Password required") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(PathUtils.name(archive), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty() && !checking) onConfirm(password) }),
                    isError = error != null,
                    supportingText = { Text(error ?: if (checking) "Checking…" else "") },
                    enabled = !checking,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) }, enabled = password.isNotEmpty() && !checking) { Text("Unlock") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
