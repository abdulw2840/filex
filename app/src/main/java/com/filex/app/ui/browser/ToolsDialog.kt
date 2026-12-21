package com.filex.app.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.util.Format

private enum class FxTool { SPLIT, MERGE, ENCRYPT, DECRYPT, SWAP, LINK, SHORTCUT, LIST }

/** MT-style "Tools" for the selection; each entry is available only when it makes sense for what's selected. */
@Composable
fun ToolsDialog(items: List<FileItem>, vm: BrowserViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var step by remember(items) { mutableStateOf<FxTool?>(null) }
    val files = items.filter { !it.isDirectory }
    val allFiles = items.isNotEmpty() && files.size == items.size
    when (step) {
        null -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Tools") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    @Composable fun entry(t: FxTool, icon: ImageVector, label: String, hint: String, enabled: Boolean, run: () -> Unit = { step = t }) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = run)
                                .alpha(if (enabled) 1f else 0.38f).padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.bodyLarge)
                                Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    entry(FxTool.SPLIT, Icons.Rounded.CallSplit, "Split file", "Cut one file into numbered parts", files.size == 1 && items.size == 1)
                    entry(FxTool.MERGE, Icons.Rounded.CallMerge, "Merge files", "Join parts back in name order", allFiles && files.size >= 2) {
                        onDismiss(); vm.mergeFiles(files.map { it.path })
                    }
                    entry(FxTool.ENCRYPT, Icons.Rounded.Lock, "Encrypt file", "Make a password-locked .enc copy", allFiles)
                    entry(FxTool.DECRYPT, Icons.Rounded.LockOpen, "Decrypt file", "Unlock a .enc file made by filex", allFiles && files.all { it.name.endsWith(".enc") })
                    entry(FxTool.SWAP, Icons.Rounded.SwapHoriz, "Swap file names", "Exchange the names of two items", items.size == 2) {
                        onDismiss(); vm.swapNames(items[0].path, items[1].path)
                    }
                    entry(FxTool.LINK, Icons.Rounded.Link, "Create soft link", "A link that points to this item", items.size == 1)
                    entry(FxTool.SHORTCUT, Icons.Rounded.AddToHomeScreen, "Create shortcut", "Open it from the home screen", items.size == 1) {
                        onDismiss(); vm.createShortcut(context, items[0].path)
                    }
                    entry(FxTool.LIST, Icons.Rounded.ListAlt, "Export file list", "Names, sizes and dates as a text file", items.isNotEmpty()) {
                        onDismiss(); vm.exportFileList(items.map { it.path })
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
        FxTool.SPLIT -> files.firstOrNull()?.let { f -> SplitDialog(f, onDismiss) { bytes -> onDismiss(); vm.splitFile(f.path, bytes) } } ?: Unit
        FxTool.ENCRYPT, FxTool.DECRYPT -> PasswordToolDialog(step == FxTool.DECRYPT, files.size, onDismiss) { pw ->
            onDismiss(); vm.encryptFiles(files.map { it.path }, pw, step == FxTool.DECRYPT)
        }
        FxTool.LINK -> items.firstOrNull()?.let { first ->
            NameDialog("Create soft link", first.name + " link", "Create", onDismiss) { name ->
                onDismiss(); vm.createSymlink(first.path, name)
            }
        } ?: Unit
        else -> Unit
    }
}

@Composable
private fun SplitDialog(item: FileItem, onDismiss: () -> Unit, onSplit: (Long) -> Unit) {
    val mb = 1024L * 1024
    val presets = listOf("10 MB" to 10 * mb, "25 MB" to 25 * mb, "100 MB" to 100 * mb, "700 MB" to 700 * mb, "1 GB" to 1024 * mb, "4 GB" to 4095 * mb)
    var custom by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf<Long?>(null) }
    // A typed size replaces the preset (a "0" must not silently fall back to the old preset).
    val bytes = if (custom.isNotEmpty()) custom.toLongOrNull()?.takeIf { it > 0 }?.times(mb) else pick
    val problem = when {
        custom.isNotEmpty() && bytes == null -> "Enter a size of at least 1 MB"
        bytes != null && bytes >= item.size -> "Part size must be smaller than the file (${Format.size(item.size)})"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${item.name} · ${Format.size(item.size)}", maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                Text("Part size", style = MaterialTheme.typography.labelLarge)
                com.filex.app.ui.common.OptionGrid(presets.map { (label, b) -> b as Long? to label }, if (custom.isEmpty()) pick else null, columns = 3, showCheck = false) { pick = it; custom = "" }
                OutlinedTextField(
                    custom, { custom = it.filter(Char::isDigit).take(7) }, singleLine = true, label = { Text("Or size in MB") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                if (problem != null) Text(problem, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                else if (bytes != null) {
                    val n = (item.size + bytes - 1) / bytes
                    Text("$n parts: ${item.name}.001 …  The original stays.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = { bytes?.let(onSplit) }, enabled = bytes != null && problem == null) { Text("Split") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordToolDialog(decrypt: Boolean, count: Int, onDismiss: () -> Unit, onGo: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ok = pw.length >= 4 && (decrypt || pw == again)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (decrypt) "Decrypt file" else "Encrypt file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (decrypt) "Enter the password used to encrypt ${if (count == 1) "this file" else "these $count files"}."
                    else "Makes a locked .enc copy of ${if (count == 1) "this file" else "each of the $count files"}. The original stays. Without the password the copy can't be opened.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text("Password") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (!decrypt) OutlinedTextField(again, { again = it }, singleLine = true, label = { Text("Repeat password") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                    isError = again.isNotEmpty() && again != pw, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                // Why the button is still greyed out.
                val why = when {
                    pw.isEmpty() -> null
                    pw.length < 4 -> "Use at least 4 characters"
                    !decrypt && again.isNotEmpty() && again != pw -> "The passwords don't match"
                    else -> null
                }
                why?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { onGo(pw) }, enabled = ok) { Text(if (decrypt) "Decrypt" else "Encrypt") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
