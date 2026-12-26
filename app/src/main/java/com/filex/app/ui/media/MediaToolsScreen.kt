package com.filex.app.ui.media

import androidx.compose.material.icons.rounded.HideSource
import androidx.compose.animation.core.animateFloat
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.height
import androidx.compose.material3.toShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.Transform
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Add
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.rounded.Check
import androidx.compose.animation.animateContentSize
import kotlinx.coroutines.sync.withLock
import com.filex.app.ui.common.wallpaper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.media.ImageFormat
import com.filex.app.core.media.ImageJob
import com.filex.app.core.media.ImageTools
import com.filex.app.core.media.VideoInfo
import com.filex.app.core.media.VideoTools
import com.filex.app.core.ops.OpKind
import com.filex.app.core.teledrive.DriveTasks
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/** Saves a picked-images list across tab switches; very long lists aren't saved (they'd overflow the saved state). */
private val pathListSaver = androidx.compose.runtime.saveable.Saver<List<String>, ArrayList<String>>(
    save = { if (it.size <= 300) ArrayList(it) else null },
    restore = { it },
)

private fun kind(p: String) = FileTypes.kindOf(FileItem(p, File(p).name, false, 0, 0))

@Composable
fun MediaToolsScreen(
    paths: List<String>, onClose: () -> Unit, onShowFolder: (String) -> Unit,
    onOpen: (List<String>, Int) -> Unit = { _, _ -> }, onLocate: (String) -> Unit = {},
) {
    val images = remember { paths.filter { kind(it) == FileKind.IMAGE } }
    val videos = remember { paths.filter { kind(it) == FileKind.VIDEO } }
    val audios = remember { paths.filter { kind(it) == FileKind.AUDIO } }
    var tab by rememberSaveable {
        mutableIntStateOf(when { images.isNotEmpty() -> 0; videos.isNotEmpty() -> 1; audios.isNotEmpty() -> 2; else -> 0 })
    }
    val snackbar = remember { SnackbarHostState() }
    val goBack = onClose
    BackHandler(onBack = goBack)
    // Progress dialog for the job just started (Background hides it; it keeps running).
    val app = LocalContext.current.applicationContext as FilexApp
    val tasks by app.graph.operations.tasks.collectAsState()
    var shown by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { MediaJobs.started.collect { shown = it } }
    tasks.firstOrNull { it.id == shown && it.isActive }?.let { t ->
        com.filex.app.ui.browser.TaskDialog(t, onBackground = { shown = null }, onCancel = { app.graph.operations.cancel(t.id) })
    }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        // Lifted above each tab's bottom action button (52 dp + 24 dp padding) so it never hides it.
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = if (tab == 3) 0.dp else 76.dp)) },
        // Big bottom tabs: easy to reach with a thumb.
        bottomBar = {
            androidx.compose.material3.NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                listOf(
                    Triple("Images", Icons.Rounded.Image, 0), Triple("Video", Icons.Rounded.Movie, 1),
                    Triple("Audio", Icons.Rounded.MusicNote, 2), Triple("Recent", Icons.Rounded.PhotoLibrary, 3),
                ).forEach { (name, icon, i) ->
                    NavigationBarItem(tab == i, { tab = i }, icon = { Icon(icon, null) }, label = { Text(name) })
                }
            }
        },
        topBar = {
            TopAppBar(
                title = { Text("Media tools") },
                navigationIcon = { IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        // Each tab keeps its picked files and options while another tab is shown.
        val tabStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
            tabStates.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> ImageTab(images, snackbar, onShowFolder)
                    1 -> VideoTab(videos.firstOrNull(), snackbar, onShowFolder)
                    2 -> AudioTab(audios.firstOrNull(), snackbar, onShowFolder)
                    else -> com.filex.app.ui.common.RecentGallery("media", onOpen, onLocate, onShowFolder)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- shared bits

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) = com.filex.app.ui.common.FxCard(title, content = content)

@Composable
private fun <T> Choices(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) {
    // Even rows, same-size buttons: 3 choices = two on top, one wide below (no ragged gaps).
    com.filex.app.ui.common.OptionGrid(options, value) { onPick(it) }
}

@Composable
private fun OutputRow(dir: String?, onPick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(dir?.removePrefix(StorageRoots.internal)?.ifEmpty { "Internal storage" } ?: "Same folder as each file",
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
        TextButton(onClick = onPick) { Text("Change") }
    }
}

/** Waits for a task and reports how it went, with a "Show" action. */
private suspend fun report(id: Long, snackbar: SnackbarHostState, folder: String?, ok: String, onShowFolder: (String) -> Unit, ctxApp: FilexApp, file: String? = null, locate: ((String) -> Unit)? = null) =
    report(id, snackbar, folder, { ok }, onShowFolder, ctxApp, file, locate)

/** [ok] is worked out once the task has finished (so it can count what was really saved). */
private suspend fun report(id: Long, snackbar: SnackbarHostState, folder: String?, ok: () -> String, onShowFolder: (String) -> Unit, ctxApp: FilexApp, file: String? = null, locate: ((String) -> Unit)? = null) {
    val ops = ctxApp.graph.operations
    val t = ops.tasks.first { l -> l.none { it.id == id && it.isActive } }.firstOrNull { it.id == id }
    val msg = when {
        t == null || (t.errors.isEmpty() && t.status is com.filex.app.core.ops.TaskStatus.Done) -> ok()
        t.status is com.filex.app.core.ops.TaskStatus.Failed -> "Failed: ${(t.status as com.filex.app.core.ops.TaskStatus.Failed).message}"
        t.status is com.filex.app.core.ops.TaskStatus.Cancelled -> "Cancelled"
        else -> "Finished with ${t.errors.size} problem(s): ${t.errors.first()}"
    }
    val r = snackbar.showSnackbar(msg, actionLabel = if (folder != null) "Show" else null, duration = SnackbarDuration.Long)
    // One saved file: jump to it (highlighted); several: open their folder.
    if (r == SnackbarResult.ActionPerformed && folder != null) {
        if (file != null && locate != null && File(file).exists()) locate(file) else onShowFolder(folder)
    }
}

// ---------------------------------------------------------------------------------------- images

@Composable
private fun ImageTab(initial: List<String>, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var files by rememberSaveable(stateSaver = pathListSaver) { mutableStateOf(initial) }
    // null = resize & convert; otherwise what info to remove.
    var stripMode by rememberSaveable { mutableStateOf<ImageTools.Strip?>(null) }
    val stripOnly = stripMode != null
    var job by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.listSaver(
            save = { listOf(it.maxSide, it.format.name, it.quality, it.removeLocation) },
            restore = {
                ImageJob(
                    maxSide = it[0] as Int,
                    format = runCatching { ImageFormat.valueOf(it[1] as String) }.getOrDefault(ImageFormat.SAME),
                    quality = it[2] as Int,
                    removeLocation = it[3] as Boolean,
                )
            },
        ),
    ) { mutableStateOf(ImageJob()) }
    var outDir by rememberSaveable { mutableStateOf<String?>(defaultOut(com.filex.app.util.Outputs.IMAGES)) }
    var suffix by rememberSaveable { mutableStateOf("_edited") }
    var picking by remember { mutableStateOf(false) }
    var pickingDir by remember { mutableStateOf(false) }
    // File sizes are read off the main thread.
    val totalSize by produceState(0L, files) { value = withContext(Dispatchers.IO) { files.sumOf { File(it).length() } } }

    Column(Modifier.fillMaxSize()) {
    if (files.isEmpty()) EmptyHero(Icons.Rounded.AddPhotoAlternate, "Edit pictures", listOf(
            Icons.Rounded.PhotoSizeSelectLarge to "Make them smaller to send or save space",
            Icons.Rounded.Transform to "Change format: JPG, PNG or WebP",
            Icons.Rounded.LocationOff to "Remove where a photo was taken",
        ), "Add images") { picking = true } else {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.filex.app.ui.common.HeroCard(Icons.Rounded.Image, if (files.isEmpty()) "Images" else "${files.size} image${if (files.size == 1) "" else "s"}", if (files.isEmpty()) "Resize, convert or clean up photos" else Format.size(totalSize)) {
            if (files.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(files, key = { it }) { p ->
                    Box {
                        AsyncImage(model = File(p), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                        Icon(Icons.Rounded.Cancel, "Remove", tint = MaterialTheme.colorScheme.onSurface,
                            // The whole top-right corner (48 dp) is tappable, not just the small icon.
                            modifier = Modifier.align(Alignment.TopEnd).size(48.dp).clickableNoRipple { files = files - p }.padding(12.dp)
                                .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(1.dp))
                    }
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Icon(Icons.Rounded.AddPhotoAlternate, null); Spacer(Modifier.width(8.dp)); Text("Add images") }
        }
        Card("What to do") {
            com.filex.app.ui.common.ActionTiles(listOf(
                com.filex.app.ui.common.TileOption<ImageTools.Strip?>(null, Icons.Rounded.PhotoSizeSelectLarge, "Resize & convert", "Smaller, or JPG / PNG / WebP"),
                com.filex.app.ui.common.TileOption(ImageTools.Strip.LOCATION, Icons.Rounded.LocationOff, "Remove location", "Where it was taken"),
                com.filex.app.ui.common.TileOption(ImageTools.Strip.ALL_BUT_DATE, Icons.Rounded.HideSource, "Remove all info", "Everything except the date"),
            ), stripMode) { stripMode = it }
            if (stripOnly) Text(
                (if (stripMode == ImageTools.Strip.LOCATION) "Removes where it was taken."
                else "Removes everything hidden in the picture (location, phone and lens, camera settings, serial numbers, software, owner) except the date and time it was taken.") +
                    " JPG, PNG and WebP stay exactly as they are (no quality loss); HEIC and others are saved as a JPG copy.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!stripOnly) {
            Card("Size") {
                Choices(listOf(0 to "Original", 2560 to "Large", 1600 to "Medium", 1080 to "Small"), job.maxSide) { job = job.copy(maxSide = it) }
                Text(if (job.maxSide == 0) "Keeps the size" else "Longest side at most ${job.maxSide} px", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Card("Format") {
                Choices(ImageFormat.entries.map { it to it.label }, job.format) { job = job.copy(format = it) }
                if (job.format != ImageFormat.PNG) {
                    Text("Quality ${job.quality}%", style = MaterialTheme.typography.bodyMedium)
                    Slider(job.quality.toFloat(), { job = job.copy(quality = it.toInt()) }, valueRange = 40f..100f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Remove location data", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(job.removeLocation, { job = job.copy(removeLocation = it) })
                }
            }
        }
        Card("Save to") {
            OutputRow(outDir) { pickingDir = true }
            OutlinedTextField(suffix, { suffix = it.take(30) }, label = { Text("Add to file names") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("photo.jpg → photo$suffix.${if (stripOnly || job.format == ImageFormat.SAME) "jpg" else job.format.ext}") })
        }
    }
    ActionBar {
        Button(
            enabled = files.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = {
                val list = files
                val j = job; val strip = stripOnly; val mode = stripMode; val dir = outDir; val sfx = suffix
                // Counted as they really land on disk, so the message never says "saved" for a skipped file.
                val saved = java.util.concurrent.atomic.AtomicInteger(0)
                val id = app.graph.operations.custom(OpKind.MEDIA, "${list.size} image${if (list.size == 1) "" else "s"}", dir, origin = "media") {
                    setTotals(list.size, list.sumOf { File(it).length() })
                    // Two images at a time: about twice as fast, without holding many big photos in memory.
                    val queue = java.util.concurrent.ConcurrentLinkedQueue(list)
                    val lock = kotlinx.coroutines.sync.Mutex()
                    kotlinx.coroutines.coroutineScope { repeat(minOf(2, list.size)) { launch {
                    while (true) {
                        val p = queue.poll() ?: break
                        currentCoroutineContext().ensureActive()
                        val src = File(p)
                        lock.withLock { status(src.name) }
                        try {
                            val folder = File(dir ?: src.parent ?: StorageRoots.internal)
                            val ext = if (strip) (if (ImageTools.canStripInPlace(src.name)) src.extension else "jpg") else (if (j.format == ImageFormat.SAME) ImageTools.formatOf(src.name) else j.format).ext
                            // Reserve the name so the other worker can't pick the same one.
                            val dest = lock.withLock { DriveTasks.freeName(folder, src.nameWithoutExtension + sfx + "." + ext).also { runCatching { it.createNewFile() } } }
                            try {
                                runInterruptible(Dispatchers.IO) { if (strip) ImageTools.strip(src, dest, mode!!) else ImageTools.convert(src, dest, j) }
                                if (!dest.isFile || dest.length() == 0L) throw java.io.IOException("the result wasn't written")
                                saved.incrementAndGet()
                            } catch (e: Throwable) {
                                if (dest.length() == 0L) dest.delete()
                                throw e
                            }
                            lock.withLock {
                                com.filex.app.core.media.RecentEdits.add(app, dest.path)
                                touched(folder.path)
                            }
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            lock.withLock { warn("${src.name}: ${e.message}") }
                        }
                        lock.withLock { progressBytes(src.length()); step(src.name) }
                    }
                    } } }
                }
                MediaJobs.started.tryEmit(id)
                scope.launch {
                    report(id, snackbar, dir ?: list.firstOrNull()?.let { File(it).parent }, {
                        val n = saved.get()
                        if (n == list.size) "Saved ${n} image${if (n == 1) "" else "s"}" else "Saved $n of ${list.size} images"
                    }, onShowFolder, app)
                }
            },
        ) { Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text(when (stripMode) { ImageTools.Strip.LOCATION -> "Remove location"; ImageTools.Strip.ALL_BUT_DATE -> "Remove info"; null -> "Convert ${files.size}" }) }
    }
    }
    }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif"), multiple = true,
        title = "Choose images", onDismiss = { picking = false }, memoryKey = "media-images") { picked -> picking = false; files = (files + picked).distinct() }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit) = this.clickable(onClick = onClick)

// ---------------------------------------------------------------------------------------- video

private enum class VideoAction(val label: String) {
    TRIM("Trim"), COMPRESS("Compress"), AUDIO("Extract audio"), SPEED("Change speed"), ROTATE("Rotate"), MUTE("Remove sound"), FRAME("Save frame")
}

@Composable
private fun VideoTab(initial: String?, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val locate = com.filex.app.ui.common.LocalLocate.current
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var file by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var thumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var action by rememberSaveable { mutableStateOf(VideoAction.COMPRESS) }
    var range by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.listSaver(
            save = { listOf(it.start, it.endInclusive) },
            restore = { (it[0] as Float)..(it[1] as Float) },
        ),
    ) { mutableStateOf(0f..1f) }
    var rangeFor by rememberSaveable { mutableStateOf(initial) }
    var preset by rememberSaveable { mutableIntStateOf(720) }
    var mp3 by rememberSaveable { mutableStateOf(false) }
    var speed by rememberSaveable { mutableStateOf(2f) }
    var turn by rememberSaveable { mutableIntStateOf(90) }
    var flip by rememberSaveable { mutableStateOf(false) }
    var frameAt by rememberSaveable { mutableStateOf(0f) }
    var outDir by rememberSaveable { mutableStateOf<String?>(defaultOut(com.filex.app.util.Outputs.VIDEOS)) }
    var picking by remember { mutableStateOf(false) }
    var pickingDir by remember { mutableStateOf(false) }
    // File size is read off the main thread.
    val fileSize by produceState(0L, file) { value = file?.let { withContext(Dispatchers.IO) { File(it).length() } } ?: 0L }

    LaunchedEffect(file) {
        if (rangeFor != file) { range = 0f..1f; rangeFor = file }
        info = null; thumb = null
        val f = file?.let(::File) ?: return@LaunchedEffect
        info = withContext(Dispatchers.IO) { VideoTools.info(f) }
        thumb = withContext(Dispatchers.IO) {
            runCatching {
                val r = android.media.MediaMetadataRetriever(); r.setDataSource(f.path)
                try {
                    (if (android.os.Build.VERSION.SDK_INT >= 27) {
                        r.getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
                    } else {
                        r.getFrameAtTime(1_000_000)
                    })?.asImageBitmap()
                } finally { r.release() }
            }.getOrNull()
        }
    }

    Column(Modifier.fillMaxSize()) {
    if (file == null) EmptyHero(Icons.Rounded.VideoLibrary, "Edit a video", listOf(
            Icons.Rounded.Compress to "Shrink it for WhatsApp or email",
            Icons.Rounded.ContentCut to "Trim the start and end",
            Icons.Rounded.MusicNote to "Save just the sound as MP3 or M4A",
        ), "Choose video") { picking = true } else {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.filex.app.ui.common.HeroCard(Icons.Rounded.Movie, "Video", "Trim, shrink or take the sound out", tone = com.filex.app.ui.common.TileTone.TERTIARY) {
            val f = file
            if (f == null) Text("Pick a video to work on", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Rounded.Movie, null)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(File(f).name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                    info?.let { Text("${time(it.durationMs)} · ${it.width}×${it.height} · ${Format.size(fileSize)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Icon(Icons.Rounded.VideoLibrary, null); Spacer(Modifier.width(8.dp)); Text(if (f == null) "Choose video" else "Choose another") }
        }
        Card("What to do") {
            com.filex.app.ui.common.ActionTiles(listOf(
                com.filex.app.ui.common.TileOption(VideoAction.TRIM, Icons.Rounded.ContentCut, "Trim", "Keep just a part"),
                com.filex.app.ui.common.TileOption(VideoAction.COMPRESS, Icons.Rounded.Compress, "Compress", "Shrink it for sending"),
                com.filex.app.ui.common.TileOption(VideoAction.AUDIO, Icons.Rounded.MusicNote, "Extract audio", "Save only the sound"),
                com.filex.app.ui.common.TileOption(VideoAction.SPEED, Icons.Rounded.Speed, "Speed", "Faster or slow motion"),
                com.filex.app.ui.common.TileOption(VideoAction.ROTATE, Icons.Rounded.Rotate90DegreesCw, "Rotate", "Turn or mirror it"),
                com.filex.app.ui.common.TileOption(VideoAction.MUTE, Icons.Rounded.VolumeOff, "Mute", "Remove the sound"),
                com.filex.app.ui.common.TileOption(VideoAction.FRAME, Icons.Rounded.PhotoCamera, "Frame", "Save a still picture"),
            ), action) { action = it }
            val i = info
            when (action) {
                VideoAction.TRIM -> if (i != null && i.durationMs > 0) {
                    RangeSlider(range, { range = it }, valueRange = 0f..1f)
                    Row {
                        Text("Start ${time((range.start * i.durationMs).toLong())}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        Text("End ${time((range.endInclusive * i.durationMs).toLong())}", style = MaterialTheme.typography.labelMedium)
                    }
                    Text("New length ${time(((range.endInclusive - range.start) * i.durationMs).toLong())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                VideoAction.COMPRESS -> {
                    Choices(listOf(720 to "WhatsApp 720p", 480 to "Small 480p", 1080 to "Full HD"), preset) { preset = it }
                    Text(
                        when (preset) { 480 -> "Smallest file, fine on phones"; 1080 -> "Sharp, still much smaller than camera files"; else -> "Good quality, small enough to send" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                VideoAction.AUDIO -> {
                    Choices(listOf(false to "M4A", true to "MP3"), mp3) { mp3 = it }
                    if (i != null && !i.hasAudio) Text("This video has no sound", color = MaterialTheme.colorScheme.error)
                }
                VideoAction.SPEED -> {
                    Choices(listOf(0.25f to "0.25×", 0.5f to "0.5×", 1.5f to "1.5×", 2f to "2×", 4f to "4×"), speed) { speed = it }
                    Text(
                        (if (speed < 1f) "Slow motion" else "Faster") + (i?.let { " · new length ${time((it.durationMs / speed).toLong())}" } ?: "") +
                            ". The sound changes speed with it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                VideoAction.ROTATE -> {
                    Choices(listOf(90 to "Right 90°", 180 to "180°", 270 to "Left 90°", 0 to "No turn"), turn) { turn = it }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Mirror left to right", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(flip, { flip = it })
                    }
                    if (turn == 0 && !flip) Text("Choose a turn or mirror it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                VideoAction.FRAME -> if (i != null && i.durationMs > 0) {
                    val at = (frameAt * i.durationMs).toLong()
                    // A small preview of the chosen moment (read after the slider settles).
                    val preview by produceState<ImageBitmap?>(null, file, at / 250) {
                        kotlinx.coroutines.delay(150)
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                val path = file ?: return@runCatching null
                                val r = android.media.MediaMetadataRetriever(); r.setDataSource(path)
                                try {
                                    (if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 640, 640)
                                    else r.getFrameAtTime(at * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST))?.asImageBitmap()
                                } finally { r.release() }
                            }.getOrNull()
                        }
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(if (i.height > 0) i.width.toFloat() / i.height else 16f / 9f).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                        preview?.let { Image(it, "Frame at ${time(at)}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Icon(Icons.Rounded.Movie, null)
                    }
                    androidx.compose.material3.Slider(frameAt, { frameAt = it })
                    Text("At ${time(at)} · saved full size (${i.width}×${i.height}) as JPG", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                VideoAction.MUTE -> if (i != null && !i.hasAudio) Text("This video already has no sound", color = MaterialTheme.colorScheme.error)
                    else Text("Saves a copy with no sound; the picture stays as it is.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Card("Save to") { OutputRow(outDir) { pickingDir = true } }
        Text("Runs in the background: progress shows in Tasks and the notification.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ActionBar {
        Button(
            // "This video has no sound": extracting it would only make an empty file.
            enabled = file != null && info != null && !((action == VideoAction.AUDIO || action == VideoAction.MUTE) && info?.hasAudio == false) &&
                !(action == VideoAction.ROTATE && turn == 0 && !flip),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = go@{
                val src = File(file!!)
                val i = info!!
                if (action == VideoAction.TRIM && (range.endInclusive * i.durationMs).toLong() <= (range.start * i.durationMs).toLong()) {
                    scope.launch { snackbar.showSnackbar("Choose an end that is after the start") }
                    return@go
                }
                val folder = File(outDir ?: src.parent ?: StorageRoots.internal)
                val (suffix, ext) = when (action) {
                    VideoAction.TRIM -> "_trim" to "mp4"
                    VideoAction.COMPRESS -> "_${preset}p" to "mp4"
                    VideoAction.AUDIO -> "" to (if (mp3) "mp3" else "m4a")
                    VideoAction.SPEED -> "_${speed.toString().removeSuffix(".0")}x" to "mp4"
                    VideoAction.ROTATE -> (if (turn != 0) "_rotated" else "_mirrored") to "mp4"
                    VideoAction.MUTE -> "_muted" to "mp4"
                    VideoAction.FRAME -> "_frame_" + time((frameAt * i.durationMs).toLong()).replace(':', '-') to "jpg"
                }
                val dest = DriveTasks.freeName(folder, src.nameWithoutExtension + suffix + "." + ext)
                val a = action; val r = range; val p = preset; val toMp3 = mp3; val sp = speed; val tn = turn; val fl = flip; val fa = (frameAt * i.durationMs).toLong()
                val id = app.graph.operations.custom(OpKind.MEDIA, src.name, folder.path, origin = "media") {
                    val len = src.length().coerceAtLeast(1)
                    setTotals(1, len)
                    var last = 0L
                    val prog = { f: Float -> val now = (f * len).toLong(); if (now > last) { progressBytes(now - last); last = now } }
                    when (a) {
                        VideoAction.TRIM -> VideoTools.export(context, src, dest, startMs = (r.start * i.durationMs).toLong(), endMs = (r.endInclusive * i.durationMs).toLong(), onProgress = prog)
                        VideoAction.COMPRESS -> {
                            // Bitrate chosen for the size: ~1.6 Mbit/s at 720p, scaled by pixel count.
                            val br = (1_600_000L * p * p / (720L * 720L)).toInt()
                            VideoTools.export(context, src, dest, shortSide = if (minOf(i.width, i.height) > p) p else 0, bitrate = br, maxFps = 30f, onProgress = prog)
                        }
                        VideoAction.AUDIO -> if (toMp3) runInterruptible(Dispatchers.IO) {
                            VideoTools.audioToMp3(src, dest, onProgress = prog, cancelled = { Thread.currentThread().isInterrupted })
                        } else VideoTools.export(context, src, dest, audioOnly = true, onProgress = prog)
                        VideoAction.SPEED -> VideoTools.export(context, src, dest, speed = sp, onProgress = prog)
                        VideoAction.ROTATE -> VideoTools.export(context, src, dest, rotateCw = tn, flip = fl, onProgress = prog)
                        VideoAction.MUTE -> VideoTools.export(context, src, dest, removeAudio = true, onProgress = prog)
                        VideoAction.FRAME -> runInterruptible(Dispatchers.IO) { VideoTools.frame(src, dest, fa) }.also { prog(1f) }
                    }
                    com.filex.app.core.media.RecentEdits.add(app, dest.path)
                    touched(folder.path)
                    step(dest.name)
                }
                MediaJobs.started.tryEmit(id)
                scope.launch { report(id, snackbar, folder.path, "Saved ${dest.name}", onShowFolder, app, dest.path, locate) }
            },
        ) { Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text(action.label) }
    }
    }
    }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("mp4", "mkv", "webm", "mov", "3gp", "m4v", "avi", "ts"), multiple = false,
        title = "Choose a video", onDismiss = { picking = false }, memoryKey = "media-video") { picked -> picking = false; picked.firstOrNull()?.let { file = it } }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}

private fun time(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** The action button stays at the bottom, the same place on every tab. */
@Composable
private fun ActionBar(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) { content() }
    }
}


/** Tells the screen which job to show progress for. */
private object MediaJobs {
    val started = kotlinx.coroutines.flow.MutableSharedFlow<Long>(extraBufferCapacity = 4)
}

/** Files shared from other apps are temporary copies: save results to Download instead of next to them. */
/** Results go to Internal storage/FileX/<kind> unless another folder is picked. */
internal fun defaultOut(kind: String): String = com.filex.app.util.Outputs.dir(kind).path

// ---------------------------------------------------------------------------------------- audio

private enum class AudioAction(val label: String) { TRIM("Trim"), CONVERT("Convert"), VIDEO("To video") }

@Composable
private fun AudioTab(initial: String?, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val locate = com.filex.app.ui.common.LocalLocate.current
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var file by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var action by rememberSaveable { mutableStateOf(AudioAction.CONVERT) }
    var range by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.listSaver(
            save = { listOf(it.start, it.endInclusive) },
            restore = { (it[0] as Float)..(it[1] as Float) },
        ),
    ) { mutableStateOf(0f..1f) }
    var rangeFor by rememberSaveable { mutableStateOf(initial) }
    var mp3 by rememberSaveable { mutableStateOf(true) }
    var kbps by rememberSaveable { mutableIntStateOf(192) }
    var picture by rememberSaveable { mutableStateOf<String?>(null) }
    var outDir by rememberSaveable { mutableStateOf<String?>(defaultOut(com.filex.app.util.Outputs.AUDIO)) }
    var picking by remember { mutableStateOf(false) }
    var pickingPic by remember { mutableStateOf(false) }
    var pickingDir by remember { mutableStateOf(false) }
    // File size is read off the main thread.
    val fileSize by produceState(0L, file) { value = file?.let { withContext(Dispatchers.IO) { File(it).length() } } ?: 0L }
    LaunchedEffect(file) {
        if (rangeFor != file) { range = 0f..1f; rangeFor = file }
        info = null; file?.let { info = withContext(Dispatchers.IO) { VideoTools.info(File(it)) } }
    }

    Column(Modifier.fillMaxSize()) {
    if (file == null) EmptyHero(Icons.Rounded.LibraryMusic, "Edit audio", listOf(
            Icons.Rounded.Transform to "Convert to MP3 or M4A",
            Icons.Rounded.ContentCut to "Trim a ringtone or clip",
            Icons.Rounded.Movie to "Turn it into a video with a picture",
        ), "Choose audio") { picking = true } else {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.filex.app.ui.common.HeroCard(Icons.Rounded.MusicNote, "Audio", "Convert, trim or turn into a video", tone = com.filex.app.ui.common.TileTone.SECONDARY) {
            val f = file
            if (f == null) Text("Pick a sound file to work on", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(File(f).name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                    info?.let { Text("${time(it.durationMs)} · ${Format.size(fileSize)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Icon(Icons.Rounded.LibraryMusic, null); Spacer(Modifier.width(8.dp)); Text(if (f == null) "Choose audio" else "Choose another") }
        }
        Card("What to do") {
            com.filex.app.ui.common.ActionTiles(listOf(
                com.filex.app.ui.common.TileOption(AudioAction.TRIM, Icons.Rounded.ContentCut, "Trim", "A ringtone or a clip"),
                com.filex.app.ui.common.TileOption(AudioAction.CONVERT, Icons.Rounded.Transform, "Convert", "To MP3 or M4A"),
                com.filex.app.ui.common.TileOption(AudioAction.VIDEO, Icons.Rounded.Movie, "To video", "With a picture or black"),
            ), action) { action = it }
            val i = info
            when (action) {
                AudioAction.TRIM -> if (i != null && i.durationMs > 0) {
                    RangeSlider(range, { range = it }, valueRange = 0f..1f)
                    Row {
                        Text("Start ${time((range.start * i.durationMs).toLong())}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        Text("End ${time((range.endInclusive * i.durationMs).toLong())}", style = MaterialTheme.typography.labelMedium)
                    }
                }
                AudioAction.VIDEO -> {
                    Choices(listOf(false to "Black background", true to "With a picture"), picture != null) { if (it) pickingPic = true else picture = null }
                    picture?.let { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(model = File(p), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                            Spacer(Modifier.width(10.dp))
                            Text(File(p).name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { pickingPic = true }) { Text("Change") }
                        }
                    }
                    Text("Makes an MP4 you can post where only videos are allowed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AudioAction.CONVERT -> Unit
            }
            if (action != AudioAction.VIDEO) {
                Text("Format", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(true to "MP3", false to "M4A"), mp3) { mp3 = it }
                if (mp3) Choices(listOf(128 to "128 kbps", 192 to "192 kbps", 320 to "320 kbps"), kbps) { kbps = it }
            }
        }
        Card("Save to") { OutputRow(outDir) { pickingDir = true } }
    }
    ActionBar {
        Button(
            enabled = file != null && info != null,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = go@{
                val src = File(file!!)
                val i = info!!
                if (action == AudioAction.TRIM && (range.endInclusive * i.durationMs).toLong() <= (range.start * i.durationMs).toLong()) {
                    scope.launch { snackbar.showSnackbar("Choose an end that is after the start") }
                    return@go
                }
                val folder = File(outDir ?: src.parent ?: StorageRoots.internal)
                val a = action; val r = range; val toMp3 = mp3; val rate = kbps; val pic = picture?.let(::File)
                val ext = if (a == AudioAction.VIDEO) "mp4" else if (toMp3) "mp3" else "m4a"
                val suffix = when (a) { AudioAction.TRIM -> "_trim"; AudioAction.VIDEO -> "_video"; else -> if (src.extension.equals(ext, true)) "_converted" else "" }
                val dest = DriveTasks.freeName(folder, src.nameWithoutExtension + suffix + "." + ext)
                val startMs = if (a == AudioAction.TRIM) (r.start * i.durationMs).toLong() else 0L
                val endMs = if (a == AudioAction.TRIM) (r.endInclusive * i.durationMs).toLong() else 0L
                val id = app.graph.operations.custom(OpKind.MEDIA, src.name, folder.path, origin = "media") {
                    val len = src.length().coerceAtLeast(1)
                    setTotals(1, len)
                    var last = 0L
                    val prog = { f: Float -> val now = (f * len).toLong(); if (now > last) { progressBytes(now - last); last = now } }
                    when {
                        a == AudioAction.VIDEO -> VideoTools.audioToVideo(context, src, pic, dest, i.durationMs, prog)
                        toMp3 -> runInterruptible(Dispatchers.IO) {
                            VideoTools.audioToMp3(src, dest, rate, prog, { Thread.currentThread().isInterrupted }, startMs, endMs)
                        }
                        else -> VideoTools.export(context, src, dest, startMs = startMs, endMs = endMs, audioOnly = true, onProgress = prog)
                    }
                    com.filex.app.core.media.RecentEdits.add(app, dest.path)
                    touched(folder.path)
                    step(dest.name)
                }
                MediaJobs.started.tryEmit(id)
                scope.launch { report(id, snackbar, folder.path, "Saved ${dest.name}", onShowFolder, app, dest.path, locate) }
            },
        ) { Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text(action.label) }
    }
    }
    }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "wma", "mp4", "mkv", "webm"), multiple = false,
        title = "Choose a sound file", onDismiss = { picking = false }, memoryKey = "media-audio") { p -> picking = false; p.firstOrNull()?.let { file = it } }
    if (pickingPic) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("jpg", "jpeg", "png", "webp", "heic"), multiple = false,
        title = "Choose a picture", onDismiss = { pickingPic = false }, memoryKey = "media-images") { p -> pickingPic = false; p.firstOrNull()?.let { picture = it } }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}


/** Fills the empty tool page: a big shaped icon, what the tool can do, and one centred button to start. */
@Composable
private fun ColumnScope.EmptyHero(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, points: List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>, button: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "hero")
    val angle by spin.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(24000, easing = androidx.compose.animation.core.LinearEasing)), label = "spin")
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.weight(1f, fill = false).height(8.dp))
        Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }.clip(androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape()).background(cs.primaryContainer))
            Icon(icon, null, Modifier.size(56.dp), tint = cs.onPrimaryContainer)
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                points.forEach { (ic, text) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                            Icon(ic, null, Modifier.size(20.dp), tint = cs.onSecondaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onClick, modifier = Modifier.height(56.dp)) {
            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text(button, style = MaterialTheme.typography.titleSmall)
        }
    }
}
