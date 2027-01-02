package com.filex.app.ui.trash

import com.filex.app.ui.common.wallpaper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.AlertDialog
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.trash.TrashEntry
import com.filex.app.ui.browser.FileIcon
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RecycleBinScreen(onClose: () -> Unit, onLocate: (String) -> Unit) {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val bin = graph.recycleBin
    val ops = graph.operations
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var entries by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(reload) {
        val fresh = withContext(Dispatchers.IO) { bin.list() }
        entries = fresh
        // Forget selected items that are gone after a reload.
        val ids = fresh.map { it.id }.toSet()
        if (selected.any { it !in ids }) selected = selected.filter { it in ids }.toSet()
    }
    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else onClose() }

    /** Runs a bin task, then reloads and reports. */
    fun run(kind: OpKind, list: List<TrashEntry>, msg: String, body: suspend com.filex.app.core.ops.TaskContext.() -> Unit) {
        if (running) return
        running = true
        selected = emptySet()
        val id = ops.custom(kind, if (list.size == 1) list[0].name else "${list.size} items", null, body = body)
        ops.show(id)
        scope.launch {
            val t = try {
                ops.awaitEnd(id)
            } finally { running = false }
            reload++
            // Say what really happened, not what was asked for.
            val result = when {
                t == null || (t.errors.isEmpty() && t.status is TaskStatus.Done) -> msg
                t.status is TaskStatus.Failed -> "Failed: ${(t.status as TaskStatus.Failed).message}"
                t.status is TaskStatus.Cancelled -> "Cancelled"
                else -> "Finished with ${Format.count(t.errors.size, "problem")}: ${t.errors.first()}"
            }
            snackbar.showSnackbar(result)
        }
    }

    val list = entries.orEmpty()
    val sel = list.filter { it.id in selected }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    if (selected.isNotEmpty()) Text("${selected.size} selected")
                    else Column(horizontalAlignment = com.filex.app.ui.common.barSide()) {
                        Text("Recycle bin")
                        Text(
                            "${list.size} item${if (list.size == 1) "" else "s"} · ${Format.size(list.sumOf { it.size })}" +
                                (if (bin.retentionDays > 0) " · kept ${Format.count(bin.retentionDays, "day")}" else ""),
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    if (selected.isNotEmpty()) IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Rounded.Close, "Clear selection") }
                    else IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    if (selected.isNotEmpty()) IconButton(onClick = { selected = list.map { it.id }.toSet() }) { Icon(Icons.Rounded.SelectAll, "Select all") }
                    else if (list.isNotEmpty()) TextButton(onClick = { confirm = list }, enabled = !running) { Text("Empty bin", color = cs.error) }
                },
            )
        },
        bottomBar = {
            if (selected.isNotEmpty()) Surface(color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { confirm = sel }, enabled = !running, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.DeleteForever, null); Spacer(Modifier.width(6.dp)); Text("Delete")
                    }
                    Button(onClick = { run(OpKind.RESTORE, sel, "Restored ${Format.count(sel.size, "item")}") { bin.restore(sel, this) } }, enabled = !running, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Restore, null); Spacer(Modifier.width(6.dp)); Text("Restore")
                    }
                }
            }
        },
    ) { pad ->
        when {
            entries == null -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
            list.isEmpty() -> Column(
                Modifier.padding(pad).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(64.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text("The recycle bin is empty", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (bin.enabled == true) "Files you delete land here first." else "The recycle bin is off: deleted files are removed right away. Turn it on in Settings.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            else -> LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(list, key = { it.id }) { e ->
                    val on = e.id in selected
                    val toggle = { selected = if (on) selected - e.id else selected + e.id }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 1.dp).clip(MaterialTheme.shapes.medium)
                            .background(if (on) cs.secondaryContainer else Color.Transparent)
                            .combinedClickable(onClick = toggle, onLongClick = toggle)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FileIcon(FileItem(e.file.path, e.name, e.isDir, e.size, e.deletedAt), 42.dp, !e.isDir)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "from ${com.filex.app.core.fs.StorageRoots.friendlyName(e.origin.substringBeforeLast('/'))} · ${ago(e.deletedAt)}" +
                                    (if (e.size > 0) " · ${Format.size(e.size)}" else ""),
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = !running) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Restore") }, leadingIcon = { Icon(Icons.Rounded.Restore, null) }, onClick = {
                                    menu = false; run(OpKind.RESTORE, listOf(e), "Restored ${e.name}") { bin.restore(listOf(e), this) }
                                })
                                DropdownMenuItem(text = { Text("Show original folder") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = {
                                    menu = false; onLocate(e.origin.substringBeforeLast('/').ifEmpty { "/" })
                                })
                                DropdownMenuItem(text = { Text("Delete for good") }, leadingIcon = { Icon(Icons.Rounded.DeleteForever, null) }, onClick = {
                                    menu = false; confirm = listOf(e)
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null) },
            title = { Text(if (c.size == list.size && c.size > 1) "Empty the recycle bin?" else "Delete ${if (c.size == 1) "\"${c[0].name}\"" else "${c.size} items"} for good?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { Text("${Format.size(c.sumOf { it.size })} will be freed. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    run(OpKind.DELETE, c, "Deleted ${Format.count(c.size, "item")} for good") { bin.deleteForever(c, this) }
                }) { Text("Delete", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

private fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 1440 -> "${m / 60} h ago"
        else -> "${Format.count((m / 1440).toInt(), "day")} ago"
    }
}
