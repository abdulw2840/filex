package com.filex.app.ui.browser

import com.filex.app.ui.common.scrolls
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.filex.app.util.Intents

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
                OutlinedTextField(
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
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    when {
                        allPermanent -> "Deleted for good, including everything inside folders. This can't be undone." +
                            if (!permanent && toBin) " (Android/data, system or root folders can't go to the recycle bin.)" else ""
                        forGood == null -> "Checking…"
                        forGood > 0 -> "$forGood of ${items.size} will be deleted permanently (Android/data, system or root folders can't go to the recycle bin). The rest are moved to the recycle bin."
                        else -> "Moved to the recycle bin. You can restore them from there."
                    },
                )
                if (toBin && forGood != items.size) CheckRow("Delete permanently instead", permanent) { permanent = it }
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

@Composable
fun SortDialog(current: SortOptions, onDismiss: () -> Unit, onApply: (SortOptions) -> Unit) {
    var opts by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort by") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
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
    // A saved server: its address and settings, never a walk through everything stored on it.
    items.singleOrNull()?.takeIf { com.filex.app.core.fs.RemotePaths.isServerRoot(it.path) }?.let { ServerPropertiesDialog(it, onDismiss); return }
    val measured = remember(items) { items.filterNot { com.filex.app.core.fs.RemotePaths.isServerRoot(it.path) || com.filex.app.core.fs.RemotePaths.isServerList(it.path) } }
    var stats by remember(items) { mutableStateOf<TreeStats?>(null) }
    var done by remember(items) { mutableStateOf(false) }
    LaunchedEffect(items) {
        stats = null; done = false
        TreeMeasure.measure(fs, measured) { stats = it }
        done = true
    }
    val single = items.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(single?.name ?: "${items.size} items", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (single != null) {
                        // On a server: the address to use elsewhere (sftp://…), and where it is in filex.
                        com.filex.app.core.fs.RemotePaths.url(single.path)?.let { Prop("Address", it) } ?: run {
                            Prop("Location", com.filex.app.core.fs.StorageRoots.shown(PathUtils.parent(single.path) ?: "/"))
                            Prop("Path", single.path)
                        }
                        Prop("Type", if (single.isDirectory) "Folder" else FileTypes.mimeOf(single))
                        Prop("Modified", Format.fullDate(single.lastModified))
                        com.filex.app.ui.browser.PermissionsProp(single)
                    } else {
                        Prop("Location", com.filex.app.core.fs.StorageRoots.shown(PathUtils.parent(items.firstOrNull()?.path ?: "") ?: "/"))
                    }
                    val s = stats
                    val sizeText = if (s == null) "Calculating…" else
                        "${Format.size(s.bytes)} (${"%,d".format(s.bytes)} bytes)" + if (!done) " …" else ""
                    Prop("Size", sizeText)
                    if (s != null && (single == null || single.isDirectory)) {
                        Prop("Contains", "${s.files} files, ${(s.folders - items.count { it.isDirectory }).coerceAtLeast(0)} folders")
                    }
                    if (s != null && s.unread > 0) Prop("Not counted", if (s.unread == 1) "1 folder that couldn't be read" else "${s.unread} folders that couldn't be read")
                    // Pictures, videos and music: resolution, camera, duration, location…
                    if (single != null && !single.isDirectory && !single.path.contains("!/") && !com.filex.app.core.fs.RemotePaths.isInside(single.path)) {
                        val media by androidx.compose.runtime.produceState<List<com.filex.app.core.media.MediaInfo.Section>>(emptyList(), single.path) {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.filex.app.core.media.MediaInfo.details(single.path).drop(1)
                            }
                        }
                        media.forEach { com.filex.app.ui.common.InfoSection(it) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** A saved server's details (from the list of servers): no connection is made to show them. */
@Composable
private fun ServerPropertiesDialog(item: FileItem, onDismiss: () -> Unit) {
    val graph = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.filex.app.FilexApp).graph
    val id = com.filex.app.core.fs.RemotePaths.split(item.path)?.first
    val servers by graph.remoteStore.servers.collectAsState()
    val s = servers.firstOrNull { it.id == id }
    val connected by androidx.compose.runtime.produceState(false, id) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { id != null && id in graph.remoteFs.connected() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Dns, null) },
        title = { Text(s?.title ?: item.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s == null) Text("This server isn't saved any more.")
                    else {
                        Prop("Address", s.baseUrl())
                        Prop("Type", s.protocol.label)
                        Prop("User", if (s.protocol.isFtp && s.anonymous) "anonymous" else s.user.ifEmpty { "-" })
                        Prop("Start folder", s.startPath.ifBlank { "The server's home folder" })
                        Prop("Status", if (connected) "Connected" else "Not connected")
                        s.trusted?.let { Prop(if (s.protocol == com.filex.app.core.net.RemoteProtocol.SFTP) "Host key" else "Certificate", it) }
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
private fun Section(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        androidx.compose.material3.Switch(checked, onCheckedChange = onChange)
    }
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
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

/** CRC32 / MD5 / SHA-1 / SHA-256 / SHA-512 of a file, with "paste a checksum to verify". */
@Composable
fun ChecksumDialog(path: String, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val file = remember(path) { java.io.File(path) }
    // Files filex can't read directly (on a server, root-only, inside an archive) are read through the file layer.
    val layer = remember { (ctx.applicationContext as com.filex.app.FilexApp).graph.fs }
    var done by remember(path) { mutableStateOf(0L) }
    var results by remember(path) { mutableStateOf<Map<String, String>?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    // Size read once, off the main thread (was File.length() on every recomposition).
    val fileSize by androidx.compose.runtime.produceState(0L, path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { if (!path.contains("!/") && file.canRead()) file.length() else layer.stat(path)?.size ?: 0L }.getOrDefault(0L)
        }
    }
    var compare by remember {
        // Pre-fill from the clipboard when it holds something that looks like a checksum.
        val clip = runCatching {
            (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        }.getOrNull()
        mutableStateOf(clip?.takeIf { it.length in 8..128 && it.all { c -> c.isLetterOrDigit() } }.orEmpty())
    }
    LaunchedEffect(path) {
        results = null; error = null; done = 0L
        try {
            results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.runInterruptible {
                    // Closing the dialog stops the reading (it used to go on to the end of a big file in the background).
                    val stop = { Thread.currentThread().isInterrupted }
                    if (!path.contains("!/") && file.canRead()) com.filex.app.core.util.Checksums.compute(file, { done = it }, stop)
                    else com.filex.app.core.util.Checksums.compute(layer.openRead(path), { done = it }, stop)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error = e.message ?: "Couldn't read the file"
        }
    }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Fingerprint, null) },
        title = { Text("Checksum") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${PathUtils.name(path)} · ${Format.size(fileSize)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                val r = results
                when {
                    error != null -> Text(error!!, color = cs.error)
                    r == null -> {
                        val p = if (fileSize > 0) (done.toFloat() / fileSize).coerceIn(0f, 1f) else 0f
                        androidx.compose.material3.LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Text("Reading… ${Format.size(done)}", style = MaterialTheme.typography.labelSmall)
                    }
                    else -> {
                        val matched = com.filex.app.core.util.Checksums.match(r, compare)
                        OutlinedTextField(
                            compare, { compare = it.trim() }, singleLine = true,
                            label = { Text("Verify: paste a checksum") },
                            trailingIcon = if (compare.isNotEmpty()) ({
                                androidx.compose.material3.IconButton(onClick = { compare = "" }) {
                                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, "Clear")
                                }
                            }) else null,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                            supportingText = {
                                if (compare.isNotBlank()) Text(
                                    if (matched != null) "Matches $matched. The file is intact." else "Doesn't match. The file differs or is damaged.",
                                    color = if (matched != null) cs.tertiary else cs.error,
                                )
                            },
                        )
                        r.forEach { (algo, value) ->
                            val hit = algo == matched
                            androidx.compose.material3.Surface(
                                shape = MaterialTheme.shapes.large,
                                color = if (hit) cs.tertiaryContainer else cs.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(algo, style = MaterialTheme.typography.labelLarge, color = if (hit) cs.onTertiaryContainer else cs.primary)
                                            if (hit) androidx.compose.material3.Icon(
                                                androidx.compose.material.icons.Icons.Rounded.CheckCircle, "Match",
                                                tint = cs.tertiary, modifier = Modifier.padding(start = 6.dp).size(16.dp),
                                            )
                                        }
                                        SelectionContainer {
                                            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 2.dp))
                                        }
                                    }
                                    androidx.compose.material3.IconButton(onClick = { Intents.copyText(ctx, algo, value); Intents.toast(ctx, "$algo copied") }) {
                                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.ContentCopy, "Copy $algo", modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** One "Extract" dialog: where to, into its own folder or not, and whether to delete the archive. */
@Composable
fun ExtractDialog(
    item: FileItem, here: String, other: String?, onDismiss: () -> Unit,
    onExtract: (dest: String, intoFolder: Boolean, deleteAfter: Boolean) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val graph = (ctx.applicationContext as com.filex.app.FilexApp).graph
    // 0 = this folder, 1 = other pane, 2 = chosen folder
    // With two panes it goes to the other pane unless you choose otherwise.
    var where by remember { mutableStateOf(if (other != null && other != here) 1 else 0) }
    var picked by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var intoFolder by remember { mutableStateOf(true) }
    var deleteAfter by remember { mutableStateOf(false) }
    val base = archiveBaseName(item.name)
    val dest = when (where) { 1 -> other ?: here; 2 -> picked ?: here; else -> here }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Extract") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.name, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis)
                @Composable
                fun choice(i: Int, title: String, sub: String?, onPick: () -> Unit = { where = i }) {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .background(if (where == i) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable(onClick = onPick).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = where == i, onClick = onPick)
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis) }
                        }
                    }
                }
                choice(0, "This folder", com.filex.app.core.fs.StorageRoots.friendlyName(here))
                if (other != null && other != here) choice(1, "Other pane", com.filex.app.core.fs.StorageRoots.friendlyName(other))
                choice(2, "Choose a folder…", picked?.let { com.filex.app.core.fs.StorageRoots.friendlyName(it) } ?: "Pick where to extract") { where = 2; picking = true }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 6.dp))
                CheckRow("Put it in a folder named \"$base\"", intoFolder) { intoFolder = it }
                CheckRow("Delete the archive afterwards", deleteAfter) { deleteAfter = it }
                Text(
                    "Goes to: " + (if (intoFolder) PathUtils.join(dest, base) else dest),
                    style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis, modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onExtract(dest, intoFolder, deleteAfter) }) { Text("Extract") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (picking) com.filex.app.ui.common.FolderPickerDialog(graph.fs, picked ?: here, { picking = false; if (picked == null) where = 0 }, memoryKey = "extract-to") { p ->
        picked = p; where = 2; picking = false
    }
}
