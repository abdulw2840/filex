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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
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
    var deleting by remember { mutableStateOf<File?>(null) }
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
            listOf(RecorderService.recordingsDir(), RecorderService.oldRecordingsDir()).distinctBy { it.canonicalPath }
                .flatMap { d -> d.listFiles { f -> f.isFile && !f.name.startsWith(".") }.orEmpty().toList() }
                .sortedByDescending { it.lastModified() }
        }
    }
    val msgScope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(state.saved, state.error) {
        // Take the messages and clear them first, so they can't replay after leaving the screen and coming back.
        val saved = state.saved; val err = state.error
        if (saved != null || err != null) {
            RecorderService.clearMessages()
            saved?.let { msgScope.launch { snackbar.showSnackbar("Saved ${PathUtils.name(it)}") } }
            err?.let { msgScope.launch { snackbar.showSnackbar(it) } }
        }
    }

    val start = {
        prefs.edit().putInt("format", format.ordinal).putInt("quality", quality.ordinal).apply()
        RecorderService.start(context, format, quality)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
    }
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

    BackHandler(onBack = onClose)
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Voice recorder") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { RecorderService.recordingsDir().mkdirs(); onShowFolder(RecorderService.recordingsDir().path) }) { Icon(Icons.Rounded.FolderOpen, "Open recordings folder") }
                },
            )
        },
    ) { pad ->
        // One scrolling page: the recorder card scrolls away and the recordings get the whole screen
        // (they used to scroll inside the small space left under the card).
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            // ---------------------------------------------------------------- recorder card
            item(key = "recorder") {
            Surface(
                shape = RoundedCornerShape(32.dp), color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).animateContentSize(),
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
                            FilledTonalIconButton(onClick = { RecorderService.send(context, RecorderService.ACTION_DISCARD) }, modifier = Modifier.size(56.dp)) {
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
                    Row(
                        Modifier.fillMaxWidth().clickable { onPlay(files.map { it.path }, files.indexOf(f)) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = CircleShape, color = cs.secondaryContainer, modifier = Modifier.size(42.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PlayArrow, "Play", tint = cs.onSecondaryContainer) }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.nameWithoutExtension, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${f.extension.uppercase()} · ${Format.size(f.length())} · ${Format.date(f.lastModified())}",
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                            )
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = false; Intents.share(context, listOf(f.path)) })
                                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { menu = false; renaming = f })
                                DropdownMenuItem(text = { Text("Show in folder") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = { menu = false; onLocate(f.path) })
                                DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; deleting = f })
                            }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { f ->
        NameDialog("Rename", f.nameWithoutExtension, "Rename", { renaming = null }) { name ->
            val dest = File(f.parentFile, if (name.contains('.')) name else "$name.${f.extension}")
            val why = PathUtils.validateName(dest.name)
                ?: if (dest.exists() && dest.absolutePath != f.absolutePath) "A recording named \"${dest.name}\" already exists"
                else if (dest.absolutePath != f.absolutePath && !f.renameTo(dest)) "Couldn't rename it"
                else null
            if (why == null) reload++ else msgScope.launch { snackbar.showSnackbar(why) }
            renaming = null
        }
    }
    deleting?.let { f ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null) },
            title = { Text("Delete recording?") },
            text = { Text("\"${f.nameWithoutExtension}\" will be deleted for good.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    msgScope.launch {
                        val gone = withContext(Dispatchers.IO) { f.delete() || !f.exists() }
                        reload++
                        snackbar.showSnackbar(if (gone) "Deleted ${f.name}" else "Couldn't delete ${f.name}")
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
