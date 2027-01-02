package com.filex.app.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.ConflictRequest
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.ui.common.AlertDialog
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.BusyIndicator
import com.filex.app.ui.common.Fact
import com.filex.app.ui.common.FactPair
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.ModalBottomSheet
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.common.scrolls
import com.filex.app.ui.common.sheetSides
import com.filex.app.util.Format

/** What a task does, as a picture. */
private fun OpKind.icon(): ImageVector = when (this) {
    OpKind.COPY -> Icons.Rounded.ContentCopy
    OpKind.MOVE -> Icons.Rounded.ContentCut
    OpKind.DELETE, OpKind.TRASH -> Icons.Rounded.Delete
    OpKind.EXTRACT -> Icons.Rounded.Unarchive
    OpKind.COMPRESS -> Icons.Rounded.FolderZip
    OpKind.INSTALL -> Icons.Rounded.Android
    OpKind.UPDATE -> Icons.Rounded.SystemUpdate
    OpKind.EXPORT -> Icons.Rounded.SaveAlt
    OpKind.CONVERT, OpKind.MEDIA -> Icons.Rounded.AutoFixHigh
    OpKind.PDF -> Icons.Rounded.PictureAsPdf
    OpKind.CLEAN -> Icons.Rounded.CleaningServices
    OpKind.UPLOAD -> Icons.Rounded.CloudUpload
    OpKind.DOWNLOAD -> Icons.Rounded.Download
    OpKind.SEND -> Icons.AutoMirrored.Rounded.Send
    OpKind.RECEIVE -> Icons.Rounded.MoveToInbox
    OpKind.RESTORE -> Icons.Rounded.Restore
    OpKind.RENAME -> Icons.Rounded.DriveFileRenameOutline
    OpKind.TOOL -> Icons.Rounded.Build
    OpKind.VAULT_IN -> Icons.Rounded.Lock
    OpKind.VAULT_OUT -> Icons.Rounded.LockOpen
}

/** "312.00 MB of 1.00 GB · 3 of 20 items": only what there is to say. */
private fun TaskState.amounts(): String = listOfNotNull(
    "${Format.size(doneBytes)} of ${Format.size(totalBytes)}".takeIf { kind != OpKind.DELETE && totalBytes > 0 },
    "$doneItems of ${Format.count(totalItems, "item")}".takeIf { totalItems > 1 },
).joinToString(" · ")

/** What a task is, [hint] under it, and at the end how far it has come. */
@Composable
private fun TaskHead(t: TaskState, hint: String?, lines: Int = 1, end: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val failed = t.status is TaskStatus.Failed
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(if (failed) cs.errorContainer else cs.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(
                when { failed -> Icons.Rounded.PriorityHigh; t.isActive -> t.kind.icon(); t.status is TaskStatus.Cancelled -> Icons.Rounded.Block; else -> Icons.Rounded.Check },
                null, tint = if (failed) cs.onErrorContainer else cs.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.headline, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = lines, overflow = if (lines == 1) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
            if (!hint.isNullOrEmpty()) Text(
                hint, style = MaterialTheme.typography.bodyMedium, color = if (failed) cs.error else cs.onSurfaceVariant, maxLines = if (failed) 4 else 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        val part = t.progress
        when {
            end != null -> end()
            !t.isActive -> Unit
            part == null -> BusyIndicator()
            else -> Text("${(part * 100).toInt()}%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = cs.onSurface, maxLines = 1)
        }
    }
}

/** How far a task has come, the file it's at, and [facts] under that. */
@Composable
private fun TaskBar(t: TaskState, facts: List<String>, end: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        t.progress?.let { p -> LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    t.currentName.ifEmpty { if (t.status is TaskStatus.Preparing) "Counting files…" else " " },
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                facts.filter { it.isNotEmpty() }.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            end?.invoke()
        }
    }
}

/** The progress of a running task, over whatever page is open. "Background" hides it; the task keeps going. */
@Composable
fun TaskDialog(t: TaskState, onBackground: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBackground,
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                TaskHead(t, t.destination?.let { "to ${StorageRoots.shown(it)}" }, lines = 2)
                TaskBar(t, listOf(t.amounts(), t.speedText))
            }
        },
        confirmButton = { TextButton(onClick = onBackground) { Text("Background") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** The day and the time below each other: side by side there's no room for both. */
private fun dayAndTime(ms: Long) = Format.date(ms).replaceFirst(' ', '\n').ifEmpty { null }

/** Two files or folders want the same name: both side by side, and what can be done about it. */
@Composable
fun ConflictDialog(
    req: ConflictRequest,
    onAnswer: (ConflictChoice, Boolean) -> Unit,
    onCancelTask: () -> Unit,
) {
    // Keyed on the request: a new conflict starts unchecked, so the last choice isn't applied silently.
    var all by remember(req) { mutableStateOf(false) }
    val folders = req.sourceIsDir && req.targetIsDir
    val files = !req.sourceIsDir && !req.targetIsDir
    // Memory cards keep time in steps of two seconds.
    val age = if (files && req.sourceModified > 0 && req.targetModified > 0) req.sourceModified - req.targetModified else 0L
    AlertDialog(
        onDismissRequest = {},
        title = { Text("\"${req.name}\" already exists", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("in " + StorageRoots.shown(req.targetDir), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                FactPair(
                    Fact("Coming in", if (req.sourceIsDir) "Folder" else Format.size(req.sourceSize), dayAndTime(req.sourceModified), mark = if (age > 2000) "Newer" else null),
                    Fact("Already there", if (req.targetIsDir) "Folder" else Format.size(req.targetSize), dayAndTime(req.targetModified), mark = if (age < -2000) "Newer" else null),
                )
                if (folders) Text("Merging puts both together. Files with the same name are asked about.", style = MaterialTheme.typography.bodySmall)
                JoinedRow(
                    Icons.Rounded.DoneAll, "Do this for all conflicts",
                    when { files -> "All files that are already there"; folders -> "All folders that are already there"; else -> null },
                    first = true, last = true, on = all, onClick = { all = !all },
                )
            }
        },
        confirmButton = {
            BalancedGrid {
                FilledTonalButton(onClick = { onAnswer(ConflictChoice.SKIP, all) }) { Text("Skip") }
                FilledTonalButton(onClick = { onAnswer(ConflictChoice.KEEP_BOTH, all) }) { Text("Keep both") }
                TextButton(onClick = onCancelTask) { Text("Stop") }
                Button(onClick = { onAnswer(ConflictChoice.OVERWRITE, all) }) { Text(if (folders) "Merge" else "Replace") }
            }
        },
    )
}

/** Everything that runs, and what didn't go well. [onOpen] brings the progress window of a running one back. */
@Composable
fun TasksSheet(
    tasks: List<TaskState>, onDismiss: () -> Unit, onOpen: (Long) -> Unit, onCancel: (Long) -> Unit, onRemove: (Long) -> Unit, onClearFinished: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, behindBar = true) {
        Column(Modifier.sheetSides()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tasks", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (tasks.any { !it.isActive }) TextButton(onClick = onClearFinished) { Text("Clear finished") }
            }
            val end = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp
            if (tasks.isEmpty()) Column(
                Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 20.dp, bottom = end + 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.TaskAlt, null, Modifier.size(48.dp), tint = cs.primary)
                Text("Nothing is running", style = MaterialTheme.typography.titleMedium)
                Text("Copying, moving, packing and the like show here while they're at it.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            else LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = end),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tasks.sortedWith(compareByDescending<TaskState> { it.isActive }.thenByDescending { it.id }), key = { it.id }) { t ->
                    TaskCard(t, { onOpen(t.id) }, { onCancel(t.id) }, { onRemove(t.id) })
                }
            }
        }
    }
}

@Composable
private fun TaskCard(t: TaskState, onOpen: () -> Unit, onCancel: () -> Unit, onRemove: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onOpen, enabled = t.isActive, shape = RoundedCornerShape(24.dp), color = fieldColor(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (t.isActive) {
                TaskHead(t, when (t.status) { is TaskStatus.Conflict -> "Waiting for your answer"; is TaskStatus.Preparing -> "Getting ready"; else -> t.speedText.ifEmpty { "Working…" } })
                TaskBar(t, listOf(t.amounts())) { IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel", tint = cs.onSurfaceVariant) } }
            } else {
                val how = when (val s = t.status) {
                    is TaskStatus.Failed -> s.message
                    is TaskStatus.Cancelled -> "Cancelled"
                    else -> if (t.errors.isEmpty()) "Done" else "Done, with ${Format.count(t.errors.size, "problem")}"
                }
                TaskHead(t, how) { IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove from the list", tint = cs.onSurfaceVariant) } }
                if (t.errors.isNotEmpty()) {
                    var all by remember { mutableStateOf(false) }
                    val few = 3; val most = 40
                    Column(Modifier.padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        t.errors.take(if (all) most else few).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.error) }
                        if (all && t.errors.size > most) Text("…and ${t.errors.size - most} more", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        if (!all && t.errors.size > few) TextButton(onClick = { all = true }) { Text("Show all ${t.errors.size}") }
                    }
                }
            }
        }
    }
}
