package com.filex.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.download.Download
import com.filex.app.core.fs.FileItem
import com.filex.app.core.teledrive.PendingUploads
import com.filex.app.ui.browser.FileIcon
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Put off by a tap beside the sheet: it comes again when filex starts next, not each time the phone is turned. */
private var putOff = false

/**
 * Shown on start when filex was killed in the middle of work (e.g. swiped away from recents on phones that stop apps that
 * way): the TeleDrive uploads that never went out and the downloads that stopped, to go on with the ones that are ticked.
 */
@Composable
fun InterruptedWorkSheet() {
    val ctx = LocalContext.current
    val graph = (ctx.applicationContext as FilexApp).graph
    var uploads by remember { mutableStateOf<List<PendingUploads.Item>>(emptyList()) }
    var downloads by remember { mutableStateOf<List<Download>>(emptyList()) }
    // Uploads whose file still exists (checked once, off the main thread).
    var there by remember { mutableStateOf<Set<PendingUploads.Item>>(emptySet()) }
    val ups = remember { mutableStateListOf<PendingUploads.Item>() }
    val downs = remember { mutableStateListOf<Long>() }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (putOff) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val found = PendingUploads.leftOver(ctx)
            there = found.filter { it.path != null && File(it.path).isFile }.toSet()
            uploads = found
            val ids = runCatching { graph.downloads.interrupted() }.getOrDefault(emptyList())
            downloads = ids.mapNotNull { id -> graph.downloads.items.value.firstOrNull { it.id == id } }
        }
        ups.addAll(uploads.filter { it in there })
        downs.addAll(downloads.map { it.id })
        open = uploads.isNotEmpty() || downloads.isNotEmpty()
    }
    if (!open) return
    val close = { open = false; PendingUploads.forget(ctx, uploads); graph.downloads.forgetInterrupted() }
    TaskSheet("Didn't finish", "filex was closed before these were done", onDismiss = { putOff = true; open = false }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (uploads.isNotEmpty()) item { Group("To TeleDrive") }
            itemsIndexed(uploads) { i, u ->
                JoinedTick(
                    u.name,
                    when {
                        u.path == null -> "Came from another app: share it again"
                        u !in there -> "The file is no longer there"
                        else -> "To " + if (u.folder == "/") "TeleDrive" else "TeleDrive${u.folder}"
                    },
                    on = u in ups, first = i == 0, last = i == uploads.lastIndex, enabled = u in there, icon = { FileIcon(FileItem(u.path ?: u.name, u.name, false, 0, 0), 40.dp, u in there) },
                ) { on -> if (on) ups.add(u) else ups.remove(u) }
            }
            if (downloads.isNotEmpty()) item { Group("Downloads") }
            itemsIndexed(downloads) { i, d ->
                JoinedTick(
                    d.name,
                    when {
                        !d.resumable || d.done <= 0 -> "Starts from the beginning"
                        d.total > 0 -> "Continues at ${Format.size(d.done)} of ${Format.size(d.total)}"
                        else -> "Continues at ${Format.size(d.done)}"
                    },
                    on = d.id in downs, first = i == 0, last = i == downloads.lastIndex, icon = { FileIcon(FileItem(d.name, d.name, false, d.total, 0), 40.dp, false) },
                ) { on -> if (on) downs.add(d.id) else downs.remove(d.id) }
            }
        }
        FxLabel(
            when {
                downloads.isEmpty() -> "Uploads you leave out are forgotten."
                uploads.isEmpty() -> "Downloads you leave out stay paused in the downloader."
                else -> "Uploads you leave out are forgotten. Downloads stay paused in the downloader."
            },
            Modifier.padding(start = 4.dp, top = 12.dp),
        )
        SheetActions("Continue", enabled = ups.isNotEmpty() || downs.isNotEmpty(), onCancel = close, cancel = "Dismiss") {
            if (ups.isNotEmpty()) graph.operations.show(graph.driveTasks.retry(ups.toList()))
            downs.forEach { graph.downloads.resume(it) }
            close()
        }
    }
}

@Composable
private fun Group(name: String) =
    Text(name, Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
