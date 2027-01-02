package com.filex.app.ui.browser

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.common.scrolls
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.ConflictRequest
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.util.Format

@Composable
fun TaskProgress(t: TaskState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val p = t.progress
        if (p == null) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
        else LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        Text(
            t.currentName.ifEmpty { if (t.status is TaskStatus.Preparing) "Counting files…" else " " },
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        )
        val counts = if (t.kind == OpKind.DELETE || t.totalBytes == 0L) "${t.doneItems} / ${t.totalItems} items"
        else "${Format.size(t.doneBytes)} / ${Format.size(t.totalBytes)}  ·  ${t.doneItems} / ${t.totalItems} items"
        Text(counts + if (t.speedText.isNotEmpty()) "  ·  ${t.speedText}" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Foreground progress dialog for a running task. "Background" hides it; the task keeps going. */
@Composable
fun TaskDialog(t: TaskState, onBackground: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBackground,
        title = { Text("${t.kind.ing} ${t.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                t.destination?.let {
                    Text("to ${com.filex.app.core.fs.StorageRoots.shown(it)}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                }
                TaskProgress(t)
            }
        },
        confirmButton = { TextButton(onClick = onBackground) { Text("Background") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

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
        title = { Text("“${req.name}” already exists", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("in " + com.filex.app.core.fs.StorageRoots.shown(req.targetDir), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Rival("Coming in", req.sourceIsDir, req.sourceSize, req.sourceModified, newer = age > 2000, left = true, Modifier.weight(1f).fillMaxHeight())
                    Rival("Already there", req.targetIsDir, req.targetSize, req.targetModified, newer = age < -2000, left = false, Modifier.weight(1f).fillMaxHeight())
                }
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

/** One of the two: how big it is and from when. */
@Composable
private fun Rival(label: String, folder: Boolean, size: Long, modified: Long, newer: Boolean, left: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val l = if (left) 20.dp else 5.dp; val r = if (left) 5.dp else 20.dp
    Surface(shape = RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r), color = fieldColor(), modifier = modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(if (folder) "Folder" else Format.size(size), style = MaterialTheme.typography.titleMedium)
            if (modified > 0) Text(Format.date(modified), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            if (newer) Text("Newer", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        }
    }
}

@Composable
fun TasksSheet(
    tasks: List<TaskState>,
    onDismiss: () -> Unit,
    /** Brings a running task's progress dialog back. */
    onOpen: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onClearFinished: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tasks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (tasks.any { !it.isActive }) TextButton(onClick = onClearFinished) { Text("Clear finished") }
        }
        if (tasks.isEmpty()) {
            Text("Nothing is being copied, moved or packed right now.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(tasks.sortedWith(compareByDescending<TaskState> { it.isActive }.thenByDescending { it.id }), key = { it.id }) { t ->
                com.filex.app.ui.common.Surface(
                    onClick = { if (t.isActive) onOpen(t.id) }, enabled = t.isActive, shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${t.kind.verb} ${t.title}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (val s = t.status) {
                            is TaskStatus.Done -> Text(if (t.errors.isEmpty()) "Done" else "Done with ${com.filex.app.util.Format.count(t.errors.size, "problem")}")
                            is TaskStatus.Failed -> Text("Failed: ${s.message}", color = MaterialTheme.colorScheme.error)
                            is TaskStatus.Cancelled -> Text("Cancelled")
                            else -> TaskProgress(t)
                        }
                        t.errors.take(20).forEach {
                            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (t.errors.size > 20) Text("…and ${t.errors.size - 20} more", style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (t.isActive) {
                                TextButton(onClick = { onOpen(t.id) }) { Text("Show") }
                                TextButton(onClick = { onCancel(t.id) }) { Text("Cancel") }
                            }
                            else TextButton(onClick = { onRemove(t.id) }) { Text("Remove") }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
