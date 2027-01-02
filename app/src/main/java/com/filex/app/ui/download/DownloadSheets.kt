package com.filex.app.ui.download

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.download.Probe
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.ui.browser.FileIcon
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.ui.common.FxField
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.joinedShape
import com.filex.app.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** New download: paste a link; filex checks it (name, size, resumable) before you start. */
@Composable
internal fun AddDownloadDialog(
    initial: String, onDismiss: () -> Unit, onStarted: () -> Unit,
    headers: Map<String, String> = emptyMap(), suggestedName: String? = null,
    onOpenInBrowser: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val graph = (context.applicationContext as FilexApp).graph
    val prefs = remember { context.getSharedPreferences("downloader", Context.MODE_PRIVATE) }
    var url by remember { mutableStateOf(initial) }
    var name by remember { mutableStateOf(suggestedName.orEmpty()) }
    /** The user typed a name: the link check never replaces it. */
    var nameEdited by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<Probe?>(null) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var dir by remember { mutableStateOf(prefs.getString("dir", null) ?: File(StorageRoots.internal, "Download").path) }
    var conns by remember { mutableIntStateOf(prefs.getInt("conns", 8)) }
    var picking by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    val valid = Regex("^https?://\\S+$").matches(url.trim())

    LaunchedEffect(url) {
        probe = null; error = null; checking = false
        if (!valid) return@LaunchedEffect
        // Also while it still waits for the typing to end: the button must not take an unchecked link in that moment.
        checking = true
        try {
            delay(500)
            val p = graph.downloads.probe(url.trim(), headers)
            probe = p
            if (!nameEdited && (suggestedName.isNullOrBlank() || name.isBlank())) name = p.name
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = "Couldn't check the link: ${e.message}"
            if (name.isBlank()) name = url.trim().substringAfterLast('/').substringBefore('?').ifBlank { "download" }
        } finally {
            // Also when the link is edited mid-check (this effect is cancelled): no spinner stuck forever.
            checking = false
        }
    }

    TaskSheet("New download", if (valid) host(url.trim()) else "Paste a link to a file", onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FxField(
                url, "Link", { url = it }, keyboard = KeyboardType.Uri, placeholder = "https://",
                trailing = {
                    if (url.isEmpty()) IconButton(onClick = { clipboardUrl(context)?.let { url = it } }) { Icon(Icons.Rounded.ContentPaste, "Paste") }
                    else IconButton(onClick = { url = "" }) { Icon(Icons.Rounded.Close, "Clear the link") }
                },
            )
            if (valid) {
                Found(name, probe, checking, error)
                if (probe?.page == true && onOpenInBrowser != null) GridAction("Open in filex's browser", { onOpenInBrowser(url.trim()) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Language)
            }
            FxField(name, "File name", { name = it; nameEdited = it.isNotBlank() })
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Surface(onClick = { picking = true }, shape = joinedShape(true, false), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(22.dp), tint = cs.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Save to", style = MaterialTheme.typography.bodyLarge)
                            Text(StorageRoots.shown(dir), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text("Change", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                    }
                }
                JoinedRow(
                    Icons.Rounded.Speed, "Speed", "${Format.count(conns, "connection")} at once", first = false, last = true, open = tuning, onClick = { tuning = !tuning },
                ) {
                    OptionGrid(listOf(1, 4, 8, 16).map { it to "$it" }, conns, columns = 4, showCheck = false) { conns = it }
                    Text("More connections are faster on servers that allow it.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        SheetActions("Download", valid && name.isNotBlank() && !checking, onDismiss) {
            prefs.edit().putString("dir", dir).putInt("conns", conns).apply()
            graph.downloads.add(url.trim(), name.trim(), dir, conns, probe, headers)
            onStarted()
        }
    }
    if (picking) FolderPickerDialog(graph.fs, dir, { picking = false }, memoryKey = "downloads") { dir = it; picking = false }
}

/** What the server says about the link: the file's size and whether it can be paused, or what's wrong with it. */
@Composable
private fun Found(name: String, probe: Probe?, checking: Boolean, error: String?) {
    val cs = MaterialTheme.colorScheme
    val bad = error != null || probe?.page == true
    val fg = if (bad) cs.onErrorContainer else cs.onPrimaryContainer
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (bad) cs.errorContainer else cs.primaryContainer).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            when {
                checking || (probe == null && error == null) -> LoadingIndicator(Modifier.size(40.dp), color = fg)
                bad -> Icon(if (error != null) Icons.Rounded.LinkOff else Icons.Rounded.Language, null, Modifier.size(28.dp), tint = fg)
                else -> FileIcon(FileItem(name, name, false, probe?.size ?: 0, 0), 40.dp, false)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val p = probe
            when {
                error != null -> Text(error, style = MaterialTheme.typography.bodyMedium, color = fg)
                checking || p == null -> Text("Checking the link…", style = MaterialTheme.typography.titleSmall, color = fg)
                p.page -> {
                    Text("This is a web page, not the file", style = MaterialTheme.typography.titleSmall, color = fg)
                    Text(
                        "The site probably needs its page first (login, countdown or captcha); links handed over by another browser don't carry its login.",
                        style = MaterialTheme.typography.bodySmall, color = fg,
                    )
                }
                else -> {
                    Text(if (p.size > 0) Format.size(p.size) else "Size unknown", style = MaterialTheme.typography.titleMedium, color = fg)
                    Text(if (p.resumable) "Can be paused and resumed" else "Can't be paused: the server doesn't allow it", style = MaterialTheme.typography.bodySmall, color = fg)
                }
            }
        }
    }
}

/** A fresh link for a download that failed: it goes on from where it stopped. */
@Composable
internal fun NewLinkSheet(id: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val dl = (context.applicationContext as FilexApp).graph.downloads
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(clipboardUrl(context).orEmpty()) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    TaskSheet("New link", "Get a fresh link to the same file from its website. What's already downloaded is kept.", onDismiss) {
        FxField(link, "Link", { link = it; err = null }, keyboard = KeyboardType.Uri, error = err != null, hint = err)
        SheetActions(if (busy) "Checking…" else "Continue download", !busy && link.trim().startsWith("http"), onDismiss) {
            scope.launch {
                busy = true
                val e = dl.changeLink(id, link)
                busy = false
                if (e == null) { onDismiss(); dl.resume(id) } else err = e
            }
        }
    }
}
