package com.filex.app.ui.download

import com.filex.app.ui.common.scrolls
import kotlinx.coroutines.launch
import com.filex.app.ui.common.wallpaper
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.download.DlState
import com.filex.app.core.download.Download
import com.filex.app.core.download.Probe
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.ui.browser.FileIcon
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun DownloaderScreen(initialUrl: String?, onClose: () -> Unit, onOpen: (String) -> Unit, onLocate: (String) -> Unit, onBrowser: () -> Unit = {}) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val dl = graph.downloads
    val deleteScope = androidx.compose.runtime.rememberCoroutineScope()
    val items by dl.items.collectAsState()
    val tasks by graph.operations.tasks.collectAsState()
    var adding by remember { mutableStateOf(initialUrl) }
    var menuFor by remember { mutableStateOf<Long?>(null) }
    var relinking by remember { mutableStateOf<Long?>(null) }
    val cs = MaterialTheme.colorScheme
    BackHandler(onBack = onClose)

    val active = items.filter { it.state == DlState.RUNNING || it.state == DlState.QUEUED || it.state == DlState.PAUSED }
    val failed = items.filter { it.state == DlState.FAILED }
    val done = items.filter { it.state == DlState.DONE }

    Scaffold(

        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("filex downloader")
                        Text(
                            if (active.isEmpty()) "${done.size} finished" else "${active.count { it.state == DlState.RUNNING }} downloading · ${active.count { it.state != DlState.RUNNING }} waiting",
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = onBrowser) { Icon(Icons.Rounded.Language, "Browser") }
                    if (done.isNotEmpty()) TextButton(onClick = { dl.clearFinished() }) { Text("Clear finished") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = clipboardUrl(context) ?: "" }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New download") })
        },
    ) { pad ->
        if (items.isEmpty()) {
            Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.Download, null, Modifier.size(64.dp), tint = cs.primary)
                Spacer(Modifier.height(12.dp))
                Text("No downloads yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                androidx.compose.material3.FilledTonalButton(onClick = { adding = clipboardUrl(context) ?: "" }) {
                    Icon(Icons.Rounded.ContentPaste, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Paste from clipboard")
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Tap New download and paste a link, or share a link to \"filex downloader\".\n\n" +
                        "If your browser has an \"External download manager\" option in its download settings, turn it on, then pick filex downloader when a download starts.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (active.isNotEmpty()) item { Header("In progress") }
            items(active, key = { it.id }) { d ->
                val t = d.taskId?.let { id -> tasks.firstOrNull { it.id == id } }
                Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FileIcon(FileItem(d.name, d.name, false, d.total, 0), 36.dp, false)
                            Spacer(Modifier.width(10.dp))
                            Text(d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                            when (d.state) {
                                DlState.PAUSED -> IconButton(onClick = { dl.resume(d.id) }) { Icon(Icons.Rounded.PlayArrow, "Resume") }
                                else -> IconButton(onClick = { dl.pause(d.id) }, enabled = d.resumable || d.state == DlState.QUEUED) { Icon(Icons.Rounded.Pause, "Pause") }
                            }
                            IconButton(onClick = { dl.cancel(d.id) }) { Icon(Icons.Rounded.Close, "Cancel") }
                        }
                        val doneBytes = t?.doneBytes ?: d.done
                        val frac = if (d.total > 0) (doneBytes.toFloat() / d.total).coerceIn(0f, 1f) else null
                        if (frac != null) LinearWavyProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        else if (d.state == DlState.RUNNING) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                        Text(
                            buildString {
                                append(Format.size(doneBytes))
                                if (d.total > 0) append(" of ").append(Format.size(d.total)).append(" · ").append((frac!! * 100).toInt()).append('%')
                                when (d.state) {
                                    DlState.PAUSED -> append(" · Paused")
                                    DlState.QUEUED -> append(" · Waiting")
                                    else -> t?.speedText?.takeIf { it.isNotEmpty() }?.let { append(" · ").append(it) }
                                }
                                if (d.state == DlState.RUNNING) append(" · ${d.segments.size.coerceAtLeast(1)} connection${if (d.segments.size > 1) "s" else ""}")
                                if (!d.resumable) append(" · can't pause")
                            },
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
            if (failed.isNotEmpty()) item { Header("Failed") }
            items(failed, key = { it.id }) { d ->
                Surface(shape = RoundedCornerShape(24.dp), color = cs.errorContainer.copy(alpha = 0.4f)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(d.error ?: "Failed", style = MaterialTheme.typography.labelSmall, color = cs.error, maxLines = 5, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { dl.resume(d.id) }) { Text("Retry") }
                        // Expired link or a new mirror: keep what's downloaded, continue from the new link.
                        TextButton(onClick = { relinking = d.id }) { Text("New link") }
                        IconButton(onClick = { dl.remove(d.id, false) }) { Icon(Icons.Rounded.Close, "Remove") }
                    }
                }
            }
            if (done.isNotEmpty()) item { Header("Finished") }
            items(done, key = { it.id }) { d ->
                val path = d.path
                Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, onClick = { path?.let(onOpen) }) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        FileIcon(FileItem(path ?: d.name, d.name, false, d.total, d.finished), 40.dp, true)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(path?.let { File(it).name } ?: d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(
                                "${Format.size(d.total.coerceAtLeast(d.done))} · ${Format.date(d.finished)}" + if (path != null && !File(path).exists()) " · file deleted" else "",
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                            )
                        }
                        Box {
                            IconButton(onClick = { menuFor = d.id }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menuFor == d.id, { menuFor = null }) {
                                path?.let { p ->
                                    DropdownMenuItem(text = { Text("Show in folder") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = { menuFor = null; onLocate(p) })
                                    DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menuFor = null; Intents.share(context, listOf(p)) })
                                }
                                DropdownMenuItem(text = { Text("Copy link") }, leadingIcon = { Icon(Icons.Rounded.Link, null) }, onClick = { menuFor = null; Intents.copyText(context, "link", d.url); Intents.toast(context, "Link copied") })
                                DropdownMenuItem(text = { Text("Download again") }, leadingIcon = { Icon(Icons.Rounded.Refresh, null) }, onClick = { menuFor = null; dl.redownload(d.id) })
                                DropdownMenuItem(text = { Text("Remove from list") }, leadingIcon = { Icon(Icons.Rounded.PlaylistRemove, null) }, onClick = { menuFor = null; dl.remove(d.id, false) })
                                DropdownMenuItem(text = { Text("Delete file") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = {
                                    menuFor = null
                                    val bin = graph.recycleBin
                                    if (path == null) dl.remove(d.id, false)
                                    else deleteScope.launch {
                                        // File work off the main thread; the entry only goes once the file is really gone.
                                        val gone = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            val f = File(path)
                                            if (!f.exists() && java.nio.file.Files.notExists(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) true
                                            else {
                                                if (bin.canBin(path)) bin.moveOne(path) else f.delete()
                                                !f.exists()
                                            }
                                        }
                                        if (gone) dl.remove(d.id, false)
                                        else Intents.toast(context, "Couldn't delete ${File(path).name}")
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    relinking?.let { id ->
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var link by remember { mutableStateOf(clipboardUrl(context).orEmpty()) }
        var err by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { relinking = null },
            title = { Text("New link") },
            text = {
                Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste a fresh link to the same file (get it again from the website). What's already downloaded is kept.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(link, { link = it; err = null }, singleLine = true, label = { Text("Link") }, modifier = Modifier.fillMaxWidth())
                    if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && link.trim().startsWith("http"), onClick = {
                    scope.launch {
                        busy = true
                        val e = dl.changeLink(id, link)
                        busy = false
                        if (e == null) { relinking = null; dl.resume(id) } else err = e
                    }
                }) { Text("Continue download") }
            },
            dismissButton = { TextButton(onClick = { relinking = null }) { Text("Cancel") } },
        )
    }
    adding?.let { start ->
        AddDownloadDialog(start, onDismiss = { adding = null }, onStarted = { adding = null },
            onOpenInBrowser = { u -> BrowserLaunch.url = u; adding = null; onBrowser() })
    }
}

@Composable
private fun Header(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 8.dp))

private fun clipboardUrl(context: Context): String? = runCatching {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim()
}.getOrNull()?.let { Regex("https?://\\S+").find(it)?.value }

/** New download: paste a link; filex checks it (name, size, resumable) before you start. */
@Composable
internal fun AddDownloadDialog(
    initial: String, onDismiss: () -> Unit, onStarted: () -> Unit,
    headers: Map<String, String> = emptyMap(), suggestedName: String? = null,
    onOpenInBrowser: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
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
    val valid = Regex("^https?://\\S+$").matches(url.trim())

    LaunchedEffect(url) {
        probe = null; error = null; checking = false
        if (!valid) return@LaunchedEffect
        delay(500)
        checking = true
        try {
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

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Download, null) },
        title = { Text("New download") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(url, { url = it }, label = { Text("Link") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { if (url.isEmpty()) IconButton(onClick = { clipboardUrl(context)?.let { url = it } }) { Icon(Icons.Rounded.ContentPaste, "Paste") } })
                if (checking) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(name, { name = it; nameEdited = it.isNotBlank() }, label = { Text("File name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                probe?.let { p ->
                    Text(
                        (if (p.size > 0) Format.size(p.size) else "Size unknown") + " · " + (if (p.resumable) "can pause and resume" else "can't pause (server doesn't allow it)"),
                        style = MaterialTheme.typography.labelMedium, color = if (p.resumable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (probe?.page == true) {
                    Text(
                        "This link opens a web page, not the file. The site probably needs its page first (login, countdown or captcha); " +
                            "links handed over by another browser don't carry its login.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium,
                    )
                    if (onOpenInBrowser != null) com.filex.app.ui.common.GridAction("Open in filex's browser", { onOpenInBrowser(url.trim()) },
                        Modifier.fillMaxWidth(), icon = Icons.Rounded.Language)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(dir.removePrefix(StorageRoots.internal).ifEmpty { "Internal storage" }, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { picking = true }) { Text("Change") }
                }
                Text("Connections", style = MaterialTheme.typography.labelMedium)
                com.filex.app.ui.common.OptionGrid(listOf(1, 4, 8, 16).map { it to "$it" }, conns, columns = 4, showCheck = false) { conns = it }
                Text("More connections = faster on servers that allow it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = valid && name.isNotBlank() && !checking, onClick = {
                prefs.edit().putString("dir", dir).putInt("conns", conns).apply()
                graph.downloads.add(url.trim(), name.trim(), dir, conns, probe, headers)
                onStarted()
            }) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (picking) FolderPickerDialog(graph.fs, dir, { picking = false }, memoryKey = "downloads") { dir = it; picking = false }
}
