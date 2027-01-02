package com.filex.app.ui.recorder

import kotlinx.coroutines.launch
import com.filex.app.ui.common.wallpaper
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.AlertDialog
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.recorder.RecordFormat
import com.filex.app.core.recorder.RecordQuality
import com.filex.app.core.recorder.RecorderService
import com.filex.app.ui.browser.NameDialog
import com.filex.app.ui.common.showSaved
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun RecorderScreen(onClose: () -> Unit, onPlay: (List<String>, Int) -> Unit, onLocate: (String) -> Unit, onShowFolder: (String) -> Unit) {
    val context = LocalContext.current
    val state by RecorderService.state.collectAsState()
    val prefs = remember { context.getSharedPreferences("recorder", 0) }
    var format by remember { mutableStateOf(RecordFormat.entries.getOrElse(prefs.getInt("format", 0)) { RecordFormat.M4A }) }
    var quality by remember { mutableStateOf(RecordQuality.entries.getOrElse(prefs.getInt("quality", 1)) { RecordQuality.STANDARD }) }
    var files by remember { mutableStateOf(listOf<File>()) }
    var reload by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<List<File>?>(null) }
    // Long-press starts selecting; taps then add or remove recordings.
    var selected by remember { mutableStateOf(setOf<String>()) }
    val selecting = selected.isNotEmpty()
    val snackbar = remember { SnackbarHostState() }
    // Where new recordings really go (read off the main thread: it creates the folder).
    val recordingsLabel by androidx.compose.runtime.produceState("FileX/Recordings") {
        value = withContext(Dispatchers.IO) {
            runCatching { RecorderService.recordingsDir().path.removePrefix(com.filex.app.core.fs.StorageRoots.internal).trimStart('/') }.getOrNull()
        } ?: value
    }
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(reload, state.saved) {
        files = withContext(Dispatchers.IO) {
            // New ones in FileX/Recordings, older ones still in Recordings/filex.
            listOf(RecorderService.recordingsDir(), RecorderService.oldRecordingsDir()).distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.path) }
                .flatMap { d -> d.listFiles { f -> f.isFile && !f.name.startsWith(".") }.orEmpty().toList() }
                .sortedByDescending { it.lastModified() }
        }
        // Drop selections of recordings that are gone.
        selected = selected.filterTo(HashSet()) { p -> files.any { it.path == p } }
    }
    val msgScope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(state.saved, state.error) {
        // Take the messages and clear them first, so they can't replay after leaving the screen and coming back.
        val saved = state.saved; val err = state.error
        if (saved != null || err != null) {
            RecorderService.clearMessages()
            saved?.let { msgScope.launch { snackbar.showSaved("Saved ${PathUtils.name(it)}", it, onLocate) } }
            err?.let { msgScope.launch { snackbar.showSnackbar(it) } }
        }
    }

    val start = {
        prefs.edit().putInt("format", format.ordinal).putInt("quality", quality.ordinal).apply()
        RecorderService.start(context, format, quality)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
        else msgScope.launch {
            // Refused twice, Android doesn't ask any more: only its settings help then.
            val r = snackbar.showSnackbar("Recording needs the microphone", actionLabel = "Settings", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) Intents.start(
                context, android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    var discarding by remember { mutableStateOf(false) }
    val micScope = androidx.compose.runtime.rememberCoroutineScope()
    // A quick double tap on Record would start the service twice.
    var lastRecordTap by remember { mutableStateOf(0L) }
    fun record() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRecordTap < 1500L) return
        lastRecordTap = now
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else micScope.launch {
            // Root or Shizuku allows the microphone without a prompt; otherwise ask the normal way.
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.filex.app.core.apps.AutoGrant.grant(context.packageName, com.filex.app.core.apps.AutoGrant.Key.MICROPHONE)
            }
            if (ok && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    BackHandler { if (selecting) selected = emptySet() else onClose() }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            if (selecting) TopAppBar(
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Rounded.Close, "Clear selection") } },
                actions = {
                    val all = selected.size >= files.size
                    IconButton(onClick = { selected = if (all) emptySet() else files.mapTo(HashSet()) { it.path } }) {
                        Icon(if (all) Icons.Rounded.Deselect else Icons.Rounded.SelectAll, if (all) "Deselect all" else "Select all")
                    }
                    IconButton(onClick = { Intents.share(context, files.filter { it.path in selected }.map { it.path }) }) { Icon(Icons.Rounded.Share, "Share") }
                    IconButton(onClick = { deleting = files.filter { it.path in selected } }) { Icon(Icons.Rounded.Delete, "Delete") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.secondaryContainer),
            ) else TopAppBar(
                title = { Text("Voice recorder") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { RecorderService.recordingsDir().mkdirs(); onShowFolder(RecorderService.recordingsDir().path) }) { Icon(Icons.Rounded.FolderOpen, "Open recordings folder") }
                },
            )
        },
    ) { pad -> com.filex.app.ui.common.UnderTray(pad) { rest ->
        // One scrolling page: the recorder card scrolls away and the recordings get the whole screen
        // (they used to scroll inside the small space left under the card).
        LazyColumn(Modifier.padding(rest).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp + com.filex.app.ui.common.LocalTrayRoom.current)) {
            // ---------------------------------------------------------------- recorder card
            item(key = "recorder") {
            Surface(
                shape = RoundedCornerShape(32.dp), color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).animateContentSize(com.filex.app.ui.theme.motionSpatial()),
            ) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        RecorderService.formatElapsed(state.elapsedMs),
                        fontSize = 56.sp, fontWeight = FontWeight.Light, fontFamily = FontFamily.Monospace,
                        color = if (state.recording && !state.paused) cs.primary else cs.onSurface,
                    )
                    Waveform(state.levels, state.recording && !state.paused, Modifier.fillMaxWidth().height(72.dp))
                    if (!state.recording) {
                        com.filex.app.ui.common.OptionGrid(RecordFormat.entries.map { it to it.label }, format) { format = it }
                        // Three qualities: two on top, one wide below, each with its hint.
                        com.filex.app.ui.common.BalancedGrid {
                            RecordQuality.entries.forEach { q -> com.filex.app.ui.common.OptionButton(quality == q, q.label, { quality = q }, hint = q.hint) }
                        }
                    } else {
                        Text(
                            state.file?.let { PathUtils.name(it) } ?: "", style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        if (state.recording) {
                            FilledTonalIconButton(onClick = { discarding = true }, modifier = Modifier.size(56.dp)) {
                                Icon(Icons.Rounded.Close, "Discard")
                            }
                        }
                        val big = Modifier.size(84.dp)
                        when {
                            !state.recording -> FilledIconButton(
                                onClick = ::record, modifier = big, shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = cs.error, contentColor = cs.onError),
                            ) { Icon(Icons.Rounded.Mic, "Record", Modifier.size(40.dp)) }
                            state.paused -> FilledIconButton(onClick = { RecorderService.send(context, RecorderService.ACTION_RESUME) }, modifier = big, shape = CircleShape) {
                                Icon(Icons.Rounded.Mic, "Resume", Modifier.size(40.dp))
                            }
                            else -> FilledIconButton(onClick = { RecorderService.send(context, RecorderService.ACTION_PAUSE) }, modifier = big, shape = RoundedCornerShape(28.dp)) {
                                Icon(Icons.Rounded.Pause, "Pause", Modifier.size(40.dp))
                            }
                        }
                        if (state.recording) {
                            FilledTonalIconButton(onClick = { RecorderService.send(context, RecorderService.ACTION_STOP) }, modifier = Modifier.size(56.dp)) {
                                Icon(Icons.Rounded.Check, "Stop and save")
                            }
                        }
                    }
                    if (!state.recording) Text("Keeps recording with the screen off. Saved to $recordingsLabel.", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }

            }
            // ---------------------------------------------------------------- recordings
            item(key = "header") {
                Text(
                    "Recordings (${files.size})", style = MaterialTheme.typography.titleSmall, color = cs.primary,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            if (files.isEmpty()) item(key = "empty") {
                Text("Nothing recorded yet", color = cs.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
            run {
                items(files, key = { it.path }) { f ->
                    var menu by remember { mutableStateOf(false) }
                    val isSel = f.path in selected
                    fun toggle() { selected = if (isSel) selected - f.path else selected + f.path }
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (isSel) cs.secondaryContainer.copy(alpha = 0.6f) else androidx.compose.ui.graphics.Color.Transparent)
                            .combinedClickable(
                                onClick = { if (selecting) toggle() else onPlay(files.map { it.path }, files.indexOf(f)) },
                                onLongClick = { toggle() },
                            ).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = CircleShape, color = if (isSel) cs.primary else cs.secondaryContainer, modifier = Modifier.size(42.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isSel) Icon(Icons.Rounded.Check, "Selected", tint = cs.onPrimary)
                                else Icon(Icons.Rounded.PlayArrow, "Play", tint = cs.onSecondaryContainer)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.nameWithoutExtension, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${f.extension.uppercase()} · ${Format.size(f.length())} · ${Format.date(f.lastModified())}",
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                            )
                        }
                        if (!selecting) Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = false; Intents.share(context, listOf(f.path)) })
                                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { menu = false; renaming = f })
                                DropdownMenuItem(text = { Text("Show in folder") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = { menu = false; onLocate(f.path) })
                                DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; deleting = listOf(f) })
                            }
                        }
                    }
                }
            }
        }
    } }

    renaming?.let { f ->
        NameDialog("Rename", f.nameWithoutExtension, "Rename", { renaming = null }) { name ->
            // It stays the kind of file it is, also when the name has a dot in it ("Meeting 12.5").
            val dest = File(f.parentFile, if (name.endsWith(".${f.extension}", ignoreCase = true)) name else "$name.${f.extension}")
            // Only small and capital letters differ: Android says such a name exists already.
            val other = !dest.absolutePath.equals(f.absolutePath, ignoreCase = true)
            val why = PathUtils.validateName(dest.name)
                ?: if (dest.exists() && other) "A recording named \"${dest.name}\" already exists"
                else if (dest.absolutePath != f.absolutePath && !f.renameTo(dest)) "Couldn't rename it"
                else null
            if (why == null) reload++ else msgScope.launch { snackbar.showSnackbar(why) }
            renaming = null
        }
    }
    if (discarding && state.recording) AlertDialog(
        onDismissRequest = { discarding = false },
        icon = { Icon(Icons.Rounded.DeleteForever, null) },
        title = { Text("Discard this recording?") },
        text = { Text("What was recorded so far is deleted for good.") },
        confirmButton = { TextButton(onClick = { discarding = false; RecorderService.send(context, RecorderService.ACTION_DISCARD) }) { Text("Discard", color = cs.error) } },
        dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep recording") } },
    )
    deleting?.let { list ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null) },
            title = { Text(if (list.size == 1) "Delete recording?" else "Delete ${list.size} recordings?") },
            text = { Text(if (list.size == 1) "\"${list[0].nameWithoutExtension}\" will be deleted for good." else "${list.size} recordings (${Format.size(list.sumOf { it.length() })}) will be deleted for good.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    msgScope.launch {
                        val failed = withContext(Dispatchers.IO) { list.filterNot { it.delete() || !it.exists() } }
                        selected = emptySet()
                        reload++
                        snackbar.showSnackbar(
                            when {
                                failed.isEmpty() -> if (list.size == 1) "Deleted ${list[0].name}" else "Deleted ${list.size} recordings"
                                failed.size == list.size -> "Couldn't delete ${if (list.size == 1) list[0].name else "them"}"
                                else -> "Deleted ${list.size - failed.size} of ${list.size}; couldn't delete ${failed.first().name}"
                            },
                        )
                    }
                }) { Text("Delete", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Scrolling bar waveform of recent loudness. */
@Composable
private fun Waveform(levels: List<Float>, live: Boolean, modifier: Modifier) {
    val active = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val bar = 3.dp.toPx()
        val gap = 2.dp.toPx()
        val count = (size.width / (bar + gap)).toInt()
        val shown = levels.takeLast(count)
        val start = size.width - shown.size * (bar + gap)
        // Empty part: a faint baseline of dots.
        for (i in 0 until count - shown.size) {
            val x = i * (bar + gap)
            drawRoundRect(idle, Offset(x, size.height / 2 - bar / 2), Size(bar, bar), CornerRadius(bar / 2))
        }
        shown.forEachIndexed { i, v ->
            val h = (v * size.height).coerceAtLeast(bar)
            val x = start + i * (bar + gap)
            drawRoundRect(if (live) active else idle, Offset(x, (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}
