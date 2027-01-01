package com.filex.app.ui.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.NameCase
import com.filex.app.core.rename.RenamePreview
import com.filex.app.core.rename.RenameRule
import com.filex.app.ui.common.OptionGrid
import com.filex.app.util.Format

private enum class RenameMode(val label: String, val hint: String) {
    REPLACE("Replace", "Swaps one piece of text for another in every name."),
    ADD("Add", "Puts text before or after every name."),
    NUMBER("Number", "Counts the files up, in the order they're listed."),
    LETTERS("Letters", "Changes the names to small or capital letters."),
    ADVANCED("Advanced", "Everything together, plus patterns, name templates and extensions."),
}

/**
 * Rename many files at once. One thing at a time (replace, add, number, letters), with every new name shown right
 * below; Advanced has all of it together. Only what's on screen counts.
 */
@Composable
fun BatchRenameDialog(paths: List<String>, onDismiss: () -> Unit, onApply: (List<RenamePreview>) -> Unit) {
    val ruleState = remember { mutableStateOf(RenameRule()) }
    var rule by ruleState
    val changeExtState = remember { mutableStateOf(false) }
    val changeExt by changeExtState
    var mode by remember { mutableStateOf(RenameMode.REPLACE) }
    // Kept as typed, so the field can be emptied on the way to another number.
    var start by remember { mutableStateOf("1") }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // The app's file system (root / Shizuku where Android blocks the plain way); the rename itself uses it too.
    val fs = remember { runCatching { (ctx.applicationContext as? com.filex.app.FilexApp)?.graph?.fs }.getOrNull() }
    // Reading every file's date / folder flag (and APK labels) touches storage: built off the main thread.
    val snap by produceState<BatchRename.Snapshot?>(null, paths) {
        if (fs != null) BatchRename.defaultFs = fs
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BatchRename.Snapshot(paths, BatchRename.apkReader(ctx.applicationContext), fs) }
    }
    val effective = when (mode) {
        RenameMode.REPLACE -> RenameRule(find = rule.find, replace = rule.replace, ignoreCase = rule.ignoreCase)
        RenameMode.ADD -> RenameRule(prefix = rule.prefix, suffix = rule.suffix)
        RenameMode.NUMBER -> {
            val first = start.toIntOrNull() ?: 1
            RenameRule(
                newName = rule.newName, numbering = true, start = first, numberFirst = rule.numberFirst, separator = " ",
                // As many digits as the last number has, so the files sort in order.
                digits = (first + paths.size - 1).toString().length.coerceIn(1, 6),
            )
        }
        RenameMode.LETTERS -> RenameRule(case = rule.case)
        RenameMode.ADVANCED -> if (changeExt) rule else rule.copy(extension = null)
    }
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
                Text("Rename ${Format.count(paths.size, "item")}", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 14.dp))
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item(key = "mode") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OptionGrid(RenameMode.entries.map { it to it.label }, mode, columns = 3) { mode = it }
                            Text(mode.hint, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        }
                    }
                    item(key = "fields") {
                        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            when (mode) {
                                RenameMode.REPLACE -> {
                                    Field(rule.find, "Find") { rule = rule.copy(find = it) }
                                    Field(rule.replace, "Replace with", "Leave it empty to remove the text") { rule = rule.copy(replace = it) }
                                    com.filex.app.ui.common.FxSwitchRow("Match capital letters", null, !rule.ignoreCase) { rule = rule.copy(ignoreCase = !it) }
                                }
                                RenameMode.ADD -> {
                                    Field(rule.prefix, "Before the name") { rule = rule.copy(prefix = it) }
                                    Field(rule.suffix, "After the name") { rule = rule.copy(suffix = it) }
                                }
                                RenameMode.NUMBER -> {
                                    Field(rule.newName, "New name for all", "Leave it empty to keep each file's own name") { rule = rule.copy(newName = it) }
                                    OutlinedTextField(
                                        start, { v -> start = v.filter(Char::isDigit).take(6) }, label = { Text("First number") }, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                                    )
                                    OptionGrid(listOf(false to "Number at the end", true to "Number first"), rule.numberFirst) { rule = rule.copy(numberFirst = it) }
                                }
                                RenameMode.LETTERS -> OptionGrid(
                                    listOf(NameCase.LOWER to "all small", NameCase.UPPER to "ALL CAPITALS", NameCase.TITLE to "Each Word"), rule.case,
                                ) { rule = rule.copy(case = it) }
                                RenameMode.ADVANCED -> AdvancedFields(ruleState, changeExtState)
                            }
                        }
                    }
                    item(key = "head") {
                        Text(
                            when {
                                current == null -> if (snap == null) "Reading the files…" else "Making the preview…"
                                changed == 0 && errors == 0 -> "New names show here"
                                else -> "$changed will change" + (if (errors > 0) " · ${Format.count(errors, "problem")}" else "") + if (!upToDate) " · updating…" else ""
                            },
                            style = MaterialTheme.typography.titleSmall, color = if (errors > 0) cs.error else cs.primary, modifier = Modifier.padding(start = 4.dp, top = 10.dp),
                        )
                    }
                    items(preview, key = { "file:" + it.from }) { p -> PreviewRow(p) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onApply(preview) }, enabled = upToDate && changed > 0) { Text(if (changed > 0) "Rename $changed" else "Rename") }
                }
            }
        }
    }
}

@Composable
private fun Field(value: String, label: String, hint: String? = null, on: (String) -> Unit) = OutlinedTextField(
    value, on, label = { Text(label) }, supportingText = hint?.let { { Text(it) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
)

/** The old name small, the new one below it. */
@Composable
private fun PreviewRow(p: RenamePreview) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLow).padding(horizontal = 14.dp, vertical = 10.dp)) {
        val moves = p.changed || p.error != null
        if (moves) Text(java.io.File(p.from).name, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(
            p.to, style = MaterialTheme.typography.bodyMedium, fontWeight = if (moves) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            color = if (p.error != null) cs.error else if (moves) cs.onSurface else cs.onSurfaceVariant,
        )
        p.error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.error) }
    }
}

/** Every option at once, for the names the simple choices can't make. */
@Composable
private fun AdvancedFields(ruleState: MutableState<RenameRule>, changeExtState: MutableState<Boolean>) {
    var rule by ruleState
    var changeExt by changeExtState
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    }
}
