package com.filex.app.ui.download

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.PageList
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.AlertDialog
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.download.DlState
import com.filex.app.core.download.Download
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.TaskState
import com.filex.app.ui.browser.FileIcon
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.MorphTab
import com.filex.app.ui.common.MorphTabs
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.joinedShape
import com.filex.app.ui.common.wallpaper
import com.filex.app.ui.common.wallpaperContainer
import com.filex.app.ui.theme.Unfold
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class Show { ALL, ACTIVE, DONE, STOPPED }

/** From this much on, Cancel asks first: everything downloaded so far is deleted with it. */
private const val ASK_ABOVE = 10L * 1024 * 1024

/**
 * filex downloader. On top what's going on right now (speed, how far, time left), below it the files: the ones under way
 * as cards, the finished ones by day, and the ones that stopped with what can be done about it.
 */
@Composable
fun DownloaderScreen(initialUrl: String?, onClose: () -> Unit, onOpen: (String) -> Unit, onLocate: (String) -> Unit, onBrowser: () -> Unit = {}) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val dl = graph.downloads
    val scope = rememberCoroutineScope()
    val items by dl.items.collectAsState()
    val tasks by graph.operations.tasks.collectAsState()
    var adding by remember { mutableStateOf(initialUrl) }
    var sheetFor by remember { mutableStateOf<Long?>(null) }
    var relinking by remember { mutableStateOf<Long?>(null) }
    var cancelling by remember { mutableStateOf<Long?>(null) }
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var opened by remember { mutableStateOf<Long?>(null) }
    val cs = MaterialTheme.colorScheme
    BackHandler(onBack = onClose)

    val active = items.filter { it.active || it.state == DlState.PAUSED }
    val stopped = items.filter { it.state == DlState.FAILED || it.state == DlState.CANCELLED }
    val done = items.filter { it.state == DlState.DONE }.sortedByDescending { it.finished }
    fun task(d: Download): TaskState? = d.taskId?.let { id -> tasks.firstOrNull { it.id == id } }

    // Looked up off the main thread, and again whenever something finishes or is deleted.
    val missing by produceState(emptySet<Long>(), done.map { it.id to it.path }) {
        value = withContext(Dispatchers.IO) { done.filter { d -> d.path?.let { !File(it).exists() } == true }.mapTo(HashSet()) { it.id } }
    }
    fun cancel(d: Download) { if ((task(d)?.doneBytes ?: d.done) >= ASK_ABOVE) cancelling = d.id else dl.cancel(d.id) }

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = { Text("filex downloader") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    if (done.isNotEmpty() || items.any { it.state == DlState.CANCELLED }) {
                        TextButton(onClick = { dl.clearFinished() }) { Text("Clear finished") }
                    }
                },
            )
        },
        bottomBar = {
            com.filex.app.ui.common.FloatingActions {
                com.filex.app.ui.common.FloatingButton("Browser", Modifier.weight(1f), Icons.Rounded.Language, onClick = onBrowser)
                com.filex.app.ui.common.FloatingButton("New download", Modifier.weight(1.6f), Icons.Rounded.Add, main = true) { adding = clipboardUrl(context) ?: "" }
            }
        },
    ) { pad ->
        if (items.isEmpty()) { Welcome(Modifier.padding(pad)); return@Scaffold }
        com.filex.app.ui.common.UnderTray(pad) { rest ->
        PageList(Modifier.padding(rest).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp + com.filex.app.ui.common.LocalTrayRoom.current)) {
            item(key = "now") {
                if (active.isEmpty()) Rest(done, stopped.size)
                else Now(
                    active, ::task,
                    // The waiting ones first, or they'd start as soon as a running one makes room.
                    onPauseAll = {
                        active.filter { it.state == DlState.QUEUED }.forEach { dl.pause(it.id) }
                        active.filter { it.state == DlState.RUNNING && it.resumable }.forEach { dl.pause(it.id) }
                    },
                    onResumeAll = { active.filter { it.state == DlState.PAUSED }.reversed().forEach { dl.resume(it.id) } },
                )
            }
            item(key = "tabs") {
                MorphTabs(
                    listOf(
                        MorphTab(Show.ALL, Icons.Rounded.Layers, "All", "${items.size}"),
                        MorphTab(Show.ACTIVE, Icons.Rounded.Downloading, "Under way", "${active.size}"),
                        MorphTab(Show.DONE, Icons.Rounded.TaskAlt, "Finished", "${done.size}"),
                        MorphTab(Show.STOPPED, Icons.Rounded.ErrorOutline, "Stopped", "${stopped.size}"),
                    ),
                    show, { show = it }, Modifier.padding(top = 12.dp, bottom = 4.dp), fill = true,
                )
            }
            if (show == Show.ALL || show == Show.ACTIVE) items(active, key = { it.id }) { d ->
                ActiveCard(
                    d, task(d), open = opened == d.id, onToggle = { opened = if (opened == d.id) null else d.id },
                    onPause = { dl.pause(d.id) }, onResume = { dl.resume(d.id) }, onCancel = { cancel(d) },
                    onCopyLink = { Intents.copyText(context, "link", d.url); Intents.toast(context, "Link copied") }, Modifier.animateItem(),
                )
            }
            if ((show == Show.ALL || show == Show.STOPPED) && stopped.isNotEmpty()) {
                if (show == Show.ALL) item(key = "h:stopped") { Head("Stopped") } else item(key = "gap") { Spacer(Modifier.height(8.dp)) }
                items(stopped, key = { it.id }) { d ->
                    StoppedCard(
                        d, onRetry = { dl.resume(d.id) },
                        // Expired link or a new mirror: keep what's downloaded, continue from the new link.
                        onNewLink = { relinking = d.id }, onRemove = { dl.remove(d.id, false) }, Modifier.animateItem(),
                    )
                }
            }
            if (show == Show.ALL || show == Show.DONE) done.groupBy { day(it.finished) }.forEach { (date, list) ->
                item(key = "h:$date") { Head(dayName(date)) }
                itemsIndexed(list, key = { _, d -> d.id }) { i, d ->
                    DoneRow(
                        d, gone = d.id in missing, first = i == 0, last = i == list.lastIndex,
                        onOpen = { val p = d.path; if (p == null || d.id in missing) sheetFor = d.id else onOpen(p) }, onMore = { sheetFor = d.id }, Modifier.animateItem(),
                    )
                }
            }
            val none = when (show) {
                Show.ALL -> null
                Show.ACTIVE -> "Nothing is downloading right now".takeIf { active.isEmpty() }
                Show.DONE -> "No finished downloads in the list".takeIf { done.isEmpty() }
                Show.STOPPED -> "Nothing failed or was cancelled".takeIf { stopped.isEmpty() }
            }
            if (none != null) item(key = "none") {
                Text(none, Modifier.fillMaxWidth().padding(top = 40.dp), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        }
    }

    items.firstOrNull { it.id == sheetFor }?.let { d ->
        val path = d.path
        val here = path != null && d.id !in missing
        FileSheet(
            d, here, onDismiss = { sheetFor = null },
            onOpen = { path?.let(onOpen) }, onLocate = { path?.let(onLocate) }, onShare = { path?.let { Intents.share(context, listOf(it)) } },
            onCopyLink = { Intents.copyText(context, "link", d.url); Intents.toast(context, "Link copied") },
            onAgain = { dl.redownload(d.id) }, onRemove = { dl.remove(d.id, false) },
            onDelete = {
                val bin = graph.recycleBin
                if (path != null) scope.launch {
                    // File work off the main thread; the entry only goes once the file is really gone.
                    val gone = withContext(Dispatchers.IO) {
                        runCatching {
                            val f = File(path)
                            if (!f.exists() && java.nio.file.Files.notExists(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) true
                            else {
                                if (bin.canBin(path)) bin.moveOne(path) else f.delete()
                                !f.exists()
                            }
                        }.getOrDefault(false)
                    }
                    if (gone) dl.remove(d.id, false) else Intents.toast(context, "Couldn't delete ${File(path).name}")
                }
            },
        )
    }
    items.firstOrNull { it.id == cancelling }?.let { d ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text("Cancel this download?") },
            text = { Text("The ${Format.size(task(d)?.doneBytes ?: d.done)} already downloaded will be deleted." + if (d.resumable) " Pause keeps it." else "") },
            confirmButton = { TextButton(onClick = { cancelling = null; dl.cancel(d.id) }) { Text("Cancel download", color = cs.error) } },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text("Keep it") } },
        )
    }
    relinking?.let { id -> NewLinkSheet(id, onDismiss = { relinking = null }) }
    adding?.let { start ->
        AddDownloadDialog(start, onDismiss = { adding = null }, onStarted = { adding = null; show = Show.ALL },
            onOpenInBrowser = { u -> BrowserLaunch.url = u; adding = null; onBrowser() })
    }
}

// ------------------------------------------------------------------ top

/** Everything under way together: how far it is, how fast, and how long it still takes. */
@Composable
private fun Now(active: List<Download>, task: (Download) -> TaskState?, onPauseAll: () -> Unit, onResumeAll: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val running = active.filter { it.state == DlState.RUNNING }
    val waiting = active.count { it.state == DlState.QUEUED }
    val paused = active.count { it.state == DlState.PAUSED }
    val speed = running.sumOf { task(it)?.speed ?: 0L }
    val got = active.sumOf { task(it)?.doneBytes ?: it.done }
    val total = active.sumOf { it.total.coerceAtLeast(0) }
    // A share and a time only when the size of every file is known.
    val known = active.all { it.total > 0 }
    val part by animateFloatAsState(if (known && total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f, motionSpatial(), label = "part")
    val left = if (known && speed > 0) running.sumOf { (it.total - (task(it)?.doneBytes ?: it.done)).coerceAtLeast(0) } / speed else null
    val canPause = waiting > 0 || running.any { it.resumable }
    val buttons = active.size > 1 && (canPause || paused > 0)
    val low = com.filex.app.ui.common.lowWindow()
    Surface(shape = RoundedCornerShape(32.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(if (low) 14.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val ring = if (low) 68.dp else 92.dp
                Box(Modifier.size(ring), contentAlignment = Alignment.Center) {
                    val track = cs.onPrimaryContainer.copy(alpha = 0.16f)
                    if (known) CircularWavyProgressIndicator(progress = { part.coerceIn(0f, 1f) }, modifier = Modifier.size(ring), color = cs.primary, trackColor = track)
                    else if (running.isNotEmpty()) CircularWavyProgressIndicator(modifier = Modifier.size(ring), color = cs.primary, trackColor = track)
                    if (known) Text("${(part.coerceIn(0f, 1f) * 100).toInt()}%", style = if (low) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                    else Icon(Icons.Rounded.Download, null, Modifier.size(if (low) 24.dp else 32.dp))
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when { running.isEmpty() && waiting == 0 -> "Paused"; speed > 0 -> "${Format.size(speed)}/s"; running.isEmpty() -> "Waiting"; else -> "Connecting…" },
                        style = if (low) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull("${running.size} downloading".takeIf { running.isNotEmpty() }, "$waiting waiting".takeIf { waiting > 0 }, "$paused paused".takeIf { paused > 0 })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer.copy(alpha = 0.85f),
                    )
                    Text(
                        (if (known) "${Format.size(got)} of ${Format.size(total)}" else "${Format.size(got)} so far") + (left?.let { " · ${clock(it)} left" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.75f),
                    )
                }
                if (low && buttons) {
                    Spacer(Modifier.width(12.dp))
                    if (canPause) HeroButton(Icons.Rounded.Pause, "Pause all", Modifier.width(140.dp), onPauseAll)
                    if (canPause && paused > 0) Spacer(Modifier.width(8.dp))
                    if (paused > 0) HeroButton(Icons.Rounded.PlayArrow, "Resume all", Modifier.width(140.dp), onResumeAll)
                }
            }
            if (!low && buttons) BalancedGrid(columns = 2) {
                if (canPause) HeroButton(Icons.Rounded.Pause, "Pause all", Modifier.fillMaxWidth(), onPauseAll)
                if (paused > 0) HeroButton(Icons.Rounded.PlayArrow, "Resume all", Modifier.fillMaxWidth(), onResumeAll)
            }
        }
    }
}

@Composable
private fun HeroButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick, modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = cs.onPrimaryContainer.copy(alpha = 0.12f), contentColor = cs.onPrimaryContainer),
    ) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); com.filex.app.ui.common.WholeText(label, MaterialTheme.typography.labelLarge, Modifier.weight(1f, fill = false)) }
}

/** Nothing under way: what has come in, and the room that's left for more. */
@Composable
private fun Rest(done: List<Download>, stopped: Int) {
    val cs = MaterialTheme.colorScheme
    val free by produceState<Long?>(null, done.size) { value = withContext(Dispatchers.IO) { File(StorageRoots.internal).usableSpace.takeIf { it > 0 } } }
    Surface(shape = RoundedCornerShape(32.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Emblem(if (done.isEmpty()) Icons.Rounded.Download else Icons.Rounded.DownloadDone, 64)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when { done.isNotEmpty() -> "${Format.count(done.size, "file")} downloaded"; stopped > 0 -> "$stopped stopped"; else -> "Nothing under way" },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                Text(
                    listOfNotNull(
                        Format.size(done.sumOf { it.total.coerceAtLeast(it.done) }).takeIf { done.isNotEmpty() }, free?.let { "${Format.size(it)} free" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer.copy(alpha = 0.8f),
                )
            }
        }
    }
}

@Composable
private fun Emblem(icon: ImageVector, size: Int) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.primary), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size((size / 2).dp), tint = cs.onPrimary)
    }
}

@Composable
private fun Welcome(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    PageList(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Column(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Emblem(Icons.Rounded.Download, 112)
                Spacer(Modifier.height(22.dp))
                Text("No downloads yet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Three ways to start one", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
            }
        }
        val ways = listOf(
            Triple(Icons.Rounded.ContentPaste, "Paste a link", "Copy it, then tap New download: it's already filled in."),
            Triple(Icons.Rounded.Share, "Share a link", "In another app tap Share and pick \"filex downloader\"."),
            Triple(
                Icons.Rounded.Language, "Use a browser",
                "filex's own, or yours: if its download settings have \"External download manager\", turn it on and pick filex downloader when a download starts.",
            ),
        )
        itemsIndexed(ways) { i, (icon, title, text) ->
            Surface(shape = joinedShape(i == 0, i == ways.lastIndex), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = cs.primary)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ files

@Composable
private fun Head(t: String) =
    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp))

/** A file on its way. A tap opens the details: where it comes from, where it goes, and what each connection has done. */
@Composable
private fun ActiveCard(
    d: Download, t: TaskState?, open: Boolean, onToggle: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onCancel: () -> Unit, onCopyLink: () -> Unit,
    modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val got = t?.doneBytes ?: d.done
    val part = if (d.total > 0) (got.toFloat() / d.total).coerceIn(0f, 1f) else null
    val paused = d.state == DlState.PAUSED
    Surface(onClick = onToggle, shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileIcon(FileItem(d.name, d.name, false, d.total, 0), 44.dp, false)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        when (d.state) {
                            DlState.PAUSED -> "Paused"
                            DlState.QUEUED -> "Waiting for its turn"
                            else -> t?.speedText?.takeIf { it.isNotEmpty() } ?: "Connecting…"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = if (d.state == DlState.RUNNING) cs.primary else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (part != null) Text("${(part * 100).toInt()}%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (part != null) LinearWavyProgressIndicator(
                progress = { part }, modifier = Modifier.fillMaxWidth(), color = if (paused) cs.outline else cs.primary,
                // A flat line while nothing moves.
                amplitude = { if (d.state == DlState.RUNNING) 1f else 0f },
            ) else if (d.state == DlState.RUNNING) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (d.total > 0) "${Format.size(got)} of ${Format.size(d.total)}" else "${Format.size(got)} · size unknown",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                    if (!d.resumable && d.state == DlState.RUNNING) Text("This server doesn't allow pausing", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel", tint = cs.onSurfaceVariant) }
                Spacer(Modifier.width(4.dp))
                if (paused) FilledIconButton(onClick = onResume, modifier = Modifier.size(56.dp, 44.dp)) { Icon(Icons.Rounded.PlayArrow, "Resume") }
                else FilledTonalIconButton(onClick = onPause, enabled = d.resumable || d.state == DlState.QUEUED, modifier = Modifier.size(56.dp, 44.dp)) { Icon(Icons.Rounded.Pause, "Pause") }
            }
            Unfold(open) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (d.total > 0 && d.segments.size > 1) {
                        Parts(d)
                        Text("In ${d.segments.size} parts, up to ${Format.count(d.connections, "connection")} at once", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                    Fact(Icons.Rounded.Folder, StorageRoots.shown(d.dir))
                    Fact(Icons.Rounded.Public, host(d.url))
                    GridAction("Copy link", onCopyLink, Modifier.fillMaxWidth(), icon = Icons.Rounded.Link)
                }
            }
        }
    }
}

/** The whole file as one bar, filled where each connection has already been. */
@Composable
private fun Parts(d: Download) {
    val cs = MaterialTheme.colorScheme
    val track = cs.surfaceContainerLowest; val fill = cs.primary
    Canvas(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
        drawRoundRect(track, cornerRadius = CornerRadius(7.dp.toPx()))
        d.segments.forEach { s ->
            val x = (s.start.toDouble() / d.total * size.width).toFloat()
            val w = (s.done.toDouble() / d.total * size.width).toFloat()
            if (w > 0f) drawRect(fill, Offset(x, 0f), Size(w, size.height))
            // A gap where the next part begins.
            if (s.start > 0) drawRect(track, Offset(x - 1.dp.toPx(), 0f), Size(1.5.dp.toPx(), size.height))
        }
    }
}

@Composable
private fun Fact(icon: ImageVector, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(10.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
}

/** Failed or cancelled: why, and the ways on from here. */
@Composable
private fun StoppedCard(d: Download, onRetry: () -> Unit, onNewLink: () -> Unit, onRemove: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val failed = d.state == DlState.FAILED
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(if (failed) cs.errorContainer else cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    Icon(if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Block, null, tint = if (failed) cs.onErrorContainer else cs.onSurfaceVariant)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        if (!failed) "Cancelled" else if (d.done > 0 && d.resumable) "${Format.size(d.done)} downloaded and kept" else "Failed",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove from the list", tint = cs.onSurfaceVariant) }
            }
            if (failed) Text(d.error ?: "It failed without saying why", style = MaterialTheme.typography.bodyMedium, color = cs.error, maxLines = 6, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onRetry, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(18.dp)) { com.filex.app.ui.common.ButtonText(if (failed) "Try again" else "Download again") }
                if (failed) FilledTonalButton(onClick = onNewLink, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(18.dp)) { com.filex.app.ui.common.ButtonText("New link") }
            }
        }
    }
}

@Composable
private fun DoneRow(d: Download, gone: Boolean, first: Boolean, last: Boolean, onOpen: () -> Unit, onMore: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val path = d.path
    Surface(shape = joinedShape(first, last), color = cs.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Row(
            Modifier.combinedClickable(onClick = onOpen, onLongClick = onMore).padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).graphicsLayer { alpha = if (gone) 0.55f else 1f },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileIcon(FileItem(path ?: d.name, d.name, false, d.total, d.finished), 44.dp, !gone)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(path?.let { File(it).name } ?: d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    "${Format.size(d.total.coerceAtLeast(d.done))} · " + if (gone) "no longer there" else host(d.url),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onMore) { Icon(Icons.Rounded.MoreVert, "More", tint = cs.onSurfaceVariant) }
        }
    }
}

/** What can be done with a finished file; without the file itself only what the list still knows. */
@Composable
private fun FileSheet(
    d: Download, here: Boolean, onDismiss: () -> Unit, onOpen: () -> Unit, onLocate: () -> Unit, onShare: () -> Unit, onCopyLink: () -> Unit, onAgain: () -> Unit,
    onRemove: () -> Unit, onDelete: () -> Unit,
) {
    @Composable
    fun action(icon: ImageVector, label: String, run: () -> Unit) = GridAction(label, { onDismiss(); run() }, icon = icon)
    TaskSheet(
        d.path?.let { File(it).name } ?: d.name,
        listOfNotNull(Format.size(d.total.coerceAtLeast(d.done)), Format.date(d.finished), "no longer there".takeIf { !here }).joinToString(" · "), onDismiss,
    ) {
        BalancedGrid {
            if (here) {
                action(Icons.AutoMirrored.Rounded.OpenInNew, "Open", onOpen)
                action(Icons.Rounded.FolderOpen, "Show in folder", onLocate)
                action(Icons.Rounded.Share, "Share", onShare)
            }
            action(Icons.Rounded.Link, "Copy link", onCopyLink)
            action(Icons.Rounded.Refresh, "Download again", onAgain)
            action(Icons.Rounded.PlaylistRemove, "Remove from list", onRemove)
        }
        if (here) TextButton(onClick = { onDismiss(); onDelete() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Delete, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text("Delete file", color = MaterialTheme.colorScheme.error)
        }
    }
}

// ------------------------------------------------------------------ small things

internal fun host(url: String): String = runCatching { Uri.parse(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url

private fun clock(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayName(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
}

internal fun clipboardUrl(context: Context): String? = runCatching {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim()
}.getOrNull()?.let { Regex("https?://\\S+").find(it)?.value }
