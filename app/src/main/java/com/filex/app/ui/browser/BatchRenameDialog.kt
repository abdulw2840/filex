package com.filex.app.ui.browser

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.NameCase
import com.filex.app.core.rename.RenamePreview
import com.filex.app.core.rename.RenameRule
import com.filex.app.ui.common.FxChip
import com.filex.app.ui.common.FxField
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.joinedShape
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial
import com.filex.app.util.Format

private enum class RenameMode(val label: String, val icon: ImageVector, val hint: String) {
    REPLACE("Replace", Icons.Rounded.FindReplace, "Swaps one piece of text for another in every name."),
    ADD("Add", Icons.Rounded.Add, "Puts text before or after every name."),
    NUMBER("Number", Icons.Rounded.FormatListNumbered, "Counts the files up, in the order they're listed."),
    LETTERS("Letters", Icons.Rounded.TextFields, "Changes the names to small or capital letters."),
    ADVANCED("Advanced", Icons.Rounded.Tune, "Everything together, plus patterns, name templates and extensions."),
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

    TaskSheet("Rename ${Format.count(paths.size, "item")}", mode.hint, onDismiss) {
        ModeBar(mode) { mode = it }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "fields") {
                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (mode) {
                        RenameMode.REPLACE -> {
                            FxField(rule.find, "Find", { rule = rule.copy(find = it) })
                            FxField(rule.replace, "Replace with", { rule = rule.copy(replace = it) }, placeholder = "Empty removes the text")
                            FxSwitchRow("Match capital letters", null, !rule.ignoreCase) { rule = rule.copy(ignoreCase = !it) }
                        }
                        RenameMode.ADD -> {
                            FxField(rule.prefix, "Before the name", { rule = rule.copy(prefix = it) })
                            FxField(rule.suffix, "After the name", { rule = rule.copy(suffix = it) })
                        }
                        RenameMode.NUMBER -> {
                            FxField(rule.newName, "New name for all", { rule = rule.copy(newName = it) }, placeholder = "Empty keeps each name")
                            FxField(start, "First number", { v -> start = v.filter(Char::isDigit).take(6) }, keyboard = KeyboardType.Number)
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
                        changed == 0 && errors == 0 -> "Names now"
                        else -> "$changed of ${preview.size} will change" + (if (errors > 0) " · ${Format.count(errors, "problem")}" else "") + if (!upToDate) " · updating…" else ""
                    },
                    style = MaterialTheme.typography.labelLarge, color = if (errors > 0) cs.error else cs.primary, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp),
                )
            }
            itemsIndexed(preview, key = { _, p -> "file:" + p.from }) { i, p -> PreviewRow(p, i == 0, i == preview.lastIndex) }
        }
        SheetActions(if (changed > 0) "Rename $changed" else "Rename", upToDate && changed > 0, onDismiss) { onApply(preview) }
    }
}

/** What to do with the names: five icons with their names, the picked one lit up. */
@Composable
private fun ModeBar(mode: RenameMode, onPick: (RenameMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        RenameMode.entries.forEach { m ->
            val on = m == mode
            val bg by animateColorAsState(if (on) cs.primaryContainer else cs.primaryContainer.copy(alpha = 0f), motionFastEffects(), label = "bg")
            val wide by animateDpAsState(if (on) 54.dp else 36.dp, motionFastSpatial(), label = "wide")
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).selectable(on, role = Role.Tab) { onPick(m) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(wide.coerceAtLeast(0.dp), 34.dp).background(bg, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                    Icon(m.icon, null, Modifier.size(22.dp), tint = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant)
                }
                Text(
                    m.label, style = MaterialTheme.typography.labelSmall, fontWeight = if (on) FontWeight.Bold else null,
                    color = if (on) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A name that stays is one quiet line; one that changes has the old name small above the new one. */
@Composable
private fun PreviewRow(p: RenamePreview, first: Boolean, last: Boolean) {
    val cs = MaterialTheme.colorScheme
    val old = java.io.File(p.from).name
    Column(Modifier.fillMaxWidth().pane(joinedShape(first, last), cs.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (!p.changed && p.error == null) Text(old, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        else {
            Text(
                old, style = MaterialTheme.typography.bodySmall.copy(textDecoration = TextDecoration.LineThrough), color = cs.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                p.to, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (p.error != null) cs.error else cs.primary,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
            p.error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.error) }
        }
    }
}

/** Every option at once, for the names the simple choices can't make. */
@Composable
private fun AdvancedFields(ruleState: MutableState<RenameRule>, changeExtState: MutableState<Boolean>) {
    var rule by ruleState
    var changeExt by changeExtState
    @Composable
    fun head(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
    head("Template")
    FxField(rule.template, "Name template", { rule = rule.copy(template = it) }, placeholder = "{P}{S}", hint = "Tap a piece to add it")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("{P}" to "name", "{S}" to ".ext", "{T}" to "date", "{1}" to "1, 2, 3", "{z1}" to "01, 02", "{AN}" to "app name", "{AP}" to "package", "{AV}" to "version", "{AC}" to "build").forEach { (t, hint) ->
            FxChip("$t  $hint") { rule = rule.copy(template = rule.template + t) }
        }
    }
    if (rule.template.contains("{T}")) FxField(
        rule.datePattern, "Date pattern", { rule = rule.copy(datePattern = it) }, hint = "yyyy year, MM month, dd day, HH hour, mm minute, ss second",
    )
    if (rule.template.isBlank()) FxField(rule.newName, "Or one new name for all", { rule = rule.copy(newName = it) }, hint = "Number them below to tell them apart")
    head("Find and replace")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FxField(rule.find, "Find", { rule = rule.copy(find = it) }, Modifier.weight(1f))
        FxField(rule.replace, "Replace with", { rule = rule.copy(replace = it) }, Modifier.weight(1f))
    }
    FxSwitchRow("Pattern (regex)", null, rule.regex) { rule = rule.copy(regex = it) }
    FxSwitchRow("Match capital letters", null, !rule.ignoreCase) { rule = rule.copy(ignoreCase = !it) }
    head("Add")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FxField(rule.prefix, "Before", { rule = rule.copy(prefix = it) }, Modifier.weight(1f))
        FxField(rule.suffix, "After", { rule = rule.copy(suffix = it) }, Modifier.weight(1f))
    }
    head("Number")
    FxSwitchRow("Number the files", null, rule.numbering) { rule = rule.copy(numbering = it) }
    if (rule.numbering) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FxField(rule.start.toString(), "Start at", { v -> rule = rule.copy(start = v.filter(Char::isDigit).take(6).toIntOrNull() ?: 0) }, Modifier.weight(1f), keyboard = KeyboardType.Number)
            FxField(
                rule.digits.toString(), "Digits", { v -> v.filter(Char::isDigit).takeLast(1).toIntOrNull()?.let { rule = rule.copy(digits = it.coerceIn(1, 6)) } },
                Modifier.weight(1f), keyboard = KeyboardType.Number,
            )
            FxField(rule.separator, "Between", { rule = rule.copy(separator = it.take(3)) }, Modifier.weight(1f))
        }
        OptionGrid(listOf(false to "Number at the end", true to "Number first"), rule.numberFirst) { rule = rule.copy(numberFirst = it) }
    }
    head("Letters")
    OptionGrid(NameCase.entries.map { it to it.label }, rule.case) { rule = rule.copy(case = it) }
    head("Extension")
    FxSwitchRow("Change the extension", null, changeExt) { changeExt = it }
    if (changeExt) FxField(rule.extension.orEmpty(), "New extension", { rule = rule.copy(extension = it.trimStart('.')) }, placeholder = "jpg")
}
