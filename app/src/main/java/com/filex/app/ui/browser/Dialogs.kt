package com.filex.app.ui.browser

import androidx.compose.material.icons.rounded.DeleteForever
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.scrolls
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.NoteAdd
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.FilledField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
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
    /** New folder or file, chosen inside the dialog. */
    data object New : BrowserDialog
    data class ExtractTo(val item: FileItem) : BrowserDialog
    data class Checksum(val item: FileItem) : BrowserDialog
    data class Tools(val items: List<FileItem>) : BrowserDialog
    data class BatchRename(val items: List<FileItem>) : BrowserDialog
}

/** One centred dialog for "New": pick Folder or File, type the name. */
@Composable
fun NewItemDialog(onDismiss: () -> Unit, onFolder: (String) -> Unit, onFile: (String) -> Unit) {
    var folder by remember { mutableStateOf(true) }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val error = PathUtils.validateName(value.text.trim())
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = { if (error == null) (if (folder) onFolder else onFile)(value.text.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            androidx.compose.material3.Icon(
                if (folder) androidx.compose.material.icons.Icons.Rounded.CreateNewFolder else androidx.compose.material.icons.Icons.Rounded.NoteAdd,
                null,
            )
        },
        title = { Text(if (folder) "New folder" else "New file") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                com.filex.app.ui.common.OptionGrid(listOf(true to "Folder", false to "File"), folder) { folder = it }
                FilledField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(if (folder) "Folder name" else "File name (e.g. notes.txt)") },
                    isError = error != null && value.text.isNotEmpty(),
                    supportingText = { if (error != null && value.text.isNotEmpty()) Text(error) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = submit, enabled = error == null) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // Pre-select the base name (without extension), like every desktop file manager.
    val dot = initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, dot))) }
    val error = PathUtils.validateName(value.text.trim())
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = { if (error == null) onConfirm(value.text.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            FilledField(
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
fun DeleteDialog(items: List<FileItem>, toBin: Boolean, canBin: (String) -> Boolean, onDismiss: () -> Unit, onConfirm: (permanent: Boolean) -> Unit) {
    var permanent by remember { mutableStateOf(!toBin) }
    // How many can't go to the bin (Android/data, system or root folders): those are deleted for good even with the bin on.
    // null while checking (it reads the storage list, so off the main thread).
    val notBinnable by androidx.compose.runtime.produceState<Int?>(if (toBin) null else items.size, items, toBin) {
        value = if (!toBin) items.size else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { items.count { !canBin(it.path) } }
    }
    val forGood = notBinnable
    val allPermanent = permanent || forGood == items.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${if (items.size == 1) "\"${items[0].name}\"" else "${items.size} items"}?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    when {
                        allPermanent -> "Deleted for good, including everything inside folders. This can't be undone." +
                            if (!permanent && toBin) " (Android/data, system or root folders can't go to the recycle bin.)" else ""
                        forGood == null -> "Checking…"
                        forGood > 0 -> "$forGood of ${items.size} will be deleted permanently (Android/data, system or root folders can't go to the recycle bin). The rest are moved to the recycle bin."
                        else -> "Moved to the recycle bin. You can restore them from there."
                    },
                )
                if (toBin && forGood != items.size) JoinedRow(
                    androidx.compose.material.icons.Icons.Rounded.DeleteForever, "Delete permanently", "Skips the recycle bin and frees the space now", first = true, last = true,
                    on = permanent, onClick = { permanent = !permanent },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(permanent) }, enabled = permanent || forGood != null) {
                Text(if (allPermanent || (forGood ?: 0) > 0) "Delete" else "Move to bin", color = MaterialTheme.colorScheme.error)
            }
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
        title = { Text("$verb ${com.filex.app.util.Format.count(d.count, "item")}?") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("To the other pane:")
                Text(com.filex.app.core.fs.StorageRoots.shown(d.dest), style = MaterialTheme.typography.bodyMedium)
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

/** Everything the Compress dialog can set. */
data class CompressOptions(
    val name: String,
    val format: com.filex.app.core.archive.ArchiveFormat,
    val level: com.filex.app.core.archive.ZipLevel,
    val password: String?,
    /** Split into parts of this many bytes (0 = one file). */
    val splitBytes: Long,
    val eachSeparately: Boolean,
    val deleteAfter: Boolean,
    val toOtherPane: Boolean,
    /** Slider value 0–9 (7z, gz, bz2, xz, lzma); ZIP uses [level]. */
    val levelValue: Int = level.value,
    val zipEncryption: com.filex.app.core.archive.ZipEncryption = com.filex.app.core.archive.ZipEncryption.AES_256,
    /** 7z: hide the file names too (needs a password). */
    val headerEncryption: Boolean = false,
    /** 7z: one block for all files (smaller). */
    val solid: Boolean = true,
    /** 7z: worker threads, 0 = automatic. */
    val threads: Int = 0,
    /** A folder chosen in the sheet; null = the current pane (or the other pane). */
    val outputDir: String? = null,
)

@Composable
fun PasswordDialog(archive: String, error: String?, checking: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember(archive) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Password required") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(PathUtils.name(archive), style = MaterialTheme.typography.bodyMedium)
                FilledField(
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
