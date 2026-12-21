package com.filex.app.ui.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.NameCase
import com.filex.app.core.rename.RenamePreview
import com.filex.app.core.rename.RenameRule

/** Rename many files at once, with a live preview of every new name. */
@Composable
fun BatchRenameDialog(paths: List<String>, onDismiss: () -> Unit, onApply: (List<RenamePreview>) -> Unit) {
    var rule by remember { mutableStateOf(RenameRule()) }
    var changeExt by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // The app's file system (root / Shizuku where Android blocks the plain way); the rename itself uses it too.
    val fs = remember { runCatching { (ctx.applicationContext as? com.filex.app.FilexApp)?.graph?.fs }.getOrNull() }
    // Reading every file's date / folder flag (and APK labels) touches storage: built off the main thread.
    val snap by produceState<BatchRename.Snapshot?>(null, paths) {
        if (fs != null) BatchRename.defaultFs = fs
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BatchRename.Snapshot(paths, BatchRename.apkReader(ctx.applicationContext), fs) }
    }
    val effective = if (changeExt) rule else rule.copy(extension = null)
    // The preview (regex, APK lookups) runs in the background after typing pauses; it's tagged with the rule it was made for.
    val computed by produceState<Pair<RenameRule, List<RenamePreview>>?>(null, effective, snap) {
        val s = snap ?: return@produceState
        kotlinx.coroutines.delay(200)
        value = effective to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // One at a time: a run still going for an older rule shares the snapshot's APK cache.
            synchronized(s) { BatchRename.apply(paths, effective, s) }
        }
    }
    val current = computed
    val preview = current?.second.orEmpty()
    // Rename only applies a preview made for exactly what's on screen now.
    val upToDate = current != null && current.first == effective
    val changed = preview.count { it.changed && it.error == null }
    val errors = preview.count { it.error != null }
    val cs = MaterialTheme.colorScheme

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f)) {
            Column(Modifier.padding(20.dp)) {
                Text("Rename ${paths.size} items", style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // MT Manager style template: tap a token to add it.
                    OutlinedTextField(rule.template, { rule = rule.copy(template = it) }, label = { Text("Name template (optional)") },
                        placeholder = { Text("{P}{S}") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val tokens = listOf("{P}" to "name", "{S}" to ".ext", "{T}" to "date", "{1}" to "1, 2, 3", "{z1}" to "01, 02", "{AN}" to "app name", "{AP}" to "package", "{AV}" to "version", "{AC}" to "build")
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(tokens) { (t, hint) ->
                            AssistChip(onClick = { rule = rule.copy(template = rule.template + t) }, label = { Text("$t  $hint", maxLines = 1) })
                        }
                    }
                    if (rule.template.contains("{T}")) OutlinedTextField(rule.datePattern, { rule = rule.copy(datePattern = it) }, label = { Text("Date pattern") },
                        supportingText = { Text("yyyy year, MM month, dd day, HH hour, mm minute, ss second") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (rule.template.isBlank()) OutlinedTextField(rule.newName, { rule = rule.copy(newName = it) }, label = { Text("New name (optional)") },
                        supportingText = { Text("Replaces every name; use numbering below to tell them apart") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(rule.find, { rule = rule.copy(find = it) }, label = { Text("Find") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(rule.replace, { rule = rule.copy(replace = it) }, label = { Text("Replace with") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(rule.regex, { rule = rule.copy(regex = it) }); Text("Pattern (regex)", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(12.dp))
                        Checkbox(!rule.ignoreCase, { rule = rule.copy(ignoreCase = !it) }); Text("Match case", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(rule.prefix, { rule = rule.copy(prefix = it) }, label = { Text("Add before") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(rule.suffix, { rule = rule.copy(suffix = it) }, label = { Text("Add after") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Numbering", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Switch(rule.numbering, { rule = rule.copy(numbering = it) })
                    }
                    if (rule.numbering) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(rule.start.toString(), { v -> rule = rule.copy(start = v.filter(Char::isDigit).take(6).toIntOrNull() ?: 0) },
                                label = { Text("Start at") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                            OutlinedTextField(rule.digits.toString(), { v -> v.filter(Char::isDigit).takeLast(1).toIntOrNull()?.let { rule = rule.copy(digits = it.coerceIn(1, 6)) } },
                                label = { Text("Digits") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                            OutlinedTextField(rule.separator, { rule = rule.copy(separator = it.take(3)) }, label = { Text("Between") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        com.filex.app.ui.common.OptionGrid(listOf(false to "Number at end", true to "Number first"), rule.numberFirst) { rule = rule.copy(numberFirst = it) }
                    }
                    Text("Letters", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                    com.filex.app.ui.common.OptionGrid(NameCase.entries.map { it to it.label }, rule.case) { rule = rule.copy(case = it) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(changeExt, { changeExt = it }); Text("Change extension to", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(rule.extension.orEmpty(), { rule = rule.copy(extension = it.trimStart('.')) }, singleLine = true, enabled = changeExt,
                            placeholder = { Text("jpg") }, modifier = Modifier.width(110.dp))
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    if (current == null) Text(if (snap == null) "Reading the files…" else "Making the preview…", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    else Text(
                        "Preview · $changed will change" + (if (errors > 0) " · $errors problem${if (errors == 1) "" else "s"}" else "") + if (!upToDate) " · updating…" else "",
                        style = MaterialTheme.typography.labelLarge, color = if (errors > 0) cs.error else cs.primary,
                    )
                    preview.take(200).forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            Text(java.io.File(p.from).name, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.padding(horizontal = 6.dp).size(14.dp), tint = cs.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(p.to, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                                    color = if (p.error != null) cs.error else if (p.changed) cs.primary else cs.onSurface)
                                p.error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.error) }
                            }
                        }
                    }
                    if (preview.size > 200) Text("…and ${preview.size - 200} more", style = MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onApply(preview) }, enabled = upToDate && changed > 0) { Text("Rename $changed") }
                }
            }
        }
    }
}
