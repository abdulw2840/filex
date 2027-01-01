package com.filex.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.teledrive.PendingUploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shown on start when filex was killed in the middle of work (e.g. swiped away from recents on phones
 * that stop apps that way): lists the TeleDrive uploads that never went out and the downloads that
 * stopped, and retries just the ones you tick.
 */
@Composable
fun InterruptedWorkDialog() {
    val ctx = LocalContext.current
    val graph = (ctx.applicationContext as FilexApp).graph
    var uploads by remember { mutableStateOf<List<PendingUploads.Item>>(emptyList()) }
    var downloads by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    // Uploads whose file still exists (checked once, off the main thread).
    var retryable by remember { mutableStateOf<Set<PendingUploads.Item>>(emptySet()) }
    val picked = remember { mutableStateListOf<Any>() }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val found = PendingUploads.leftOver(ctx)
            retryable = found.filter { it.path != null && File(it.path).isFile }.toSet()
            uploads = found
            val ids = runCatching { graph.downloads.interrupted() }.getOrDefault(emptyList())
            downloads = ids.mapNotNull { id -> graph.downloads.items.value.firstOrNull { it.id == id }?.let { id to it.name } }
        }
        picked.addAll(uploads.filter { it in retryable })
        picked.addAll(downloads.map { it.first })
        open = uploads.isNotEmpty() || downloads.isNotEmpty()
    }
    if (!open) return
    val close = { open = false; PendingUploads.forget(ctx, uploads); graph.downloads.forgetInterrupted() }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Didn't finish") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "filex was closed before these were done. Tick the ones to send again.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    if (uploads.isNotEmpty()) item { Header("Not uploaded to TeleDrive (${uploads.size})") }
                    items(uploads) { u ->
                        val canRetry = u in retryable
                        CheckRow(
                            u.name,
                            when {
                                u.path == null -> "Shared from another app: share it again"
                                !canRetry -> "File no longer there"
                                else -> "to TeleDrive${if (u.folder == "/") "" else u.folder}"
                            },
                            checked = u in picked, enabled = canRetry,
                        ) { if (u in picked) picked.remove(u) else picked.add(u) }
                    }
                    if (downloads.isNotEmpty()) item { Header("Downloads stopped (${downloads.size})") }
                    items(downloads) { (id, name) ->
                        CheckRow(name, "Picks up where it stopped", checked = id in picked, enabled = true) {
                            if (id in picked) picked.remove(id) else picked.add(id)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked.any { (it is PendingUploads.Item && it in retryable) || it is Long }, onClick = {
                val ups = picked.filterIsInstance<PendingUploads.Item>().filter { it in retryable }
                if (ups.isNotEmpty()) graph.operations.show(graph.driveTasks.retry(ups))
                picked.filterIsInstance<Long>().forEach { graph.downloads.resume(it) }
                close()
            }) { Text("Retry") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Dismiss") } },
    )
}

@Composable
private fun Header(t: String) = Text(
    t, Modifier.padding(top = 10.dp, bottom = 2.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun CheckRow(title: String, sub: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked && enabled, onCheckedChange = { onToggle() }, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
