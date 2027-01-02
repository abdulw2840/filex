package com.filex.app.ui.media

import androidx.compose.material.icons.rounded.HideSource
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
import com.filex.app.ui.common.pane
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
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.TopAppBar
import com.filex.app.ui.common.FloatingActions
import com.filex.app.ui.common.FloatingButton
import com.filex.app.ui.common.MorphTab
import com.filex.app.ui.common.MorphTabs
import com.filex.app.ui.common.UnderTray
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.filex.app.ui.common.FilledField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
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
    LaunchedEffect(Unit) { MediaJobs.started.collect { shown = it; MediaResult.current = null } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { MediaResult.current = null } }
    tasks.firstOrNull { it.id == shown && it.isActive }?.let { t ->
        com.filex.app.ui.browser.TaskDialog(t, onBackground = { shown = null }, onCancel = { app.graph.operations.cancel(t.id) })
    }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        // Above the tab's floating button (measured, so it fits whatever is there), which covers the system's bar too.
        snackbarHost = {
            val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            com.filex.app.ui.common.FxSnackbarHost(snackbar, Modifier.padding(bottom = (actionRoom() - inset).coerceAtLeast(0.dp)))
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
        UnderTray(pad) { rest -> Column(Modifier.padding(rest).consumeWindowInsets(rest).fillMaxSize()) {
            MorphTabs(
                listOf(
                    MorphTab(0, Icons.Rounded.Image, "Images"), MorphTab(1, Icons.Rounded.Movie, "Video"),
                    MorphTab(2, Icons.Rounded.MusicNote, "Audio"), MorphTab(3, Icons.Rounded.PhotoLibrary, "Recent"),
                ),
                tab, { tab = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), fill = true,
            )
            tabStates.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> ImageTab(images, snackbar, onShowFolder)
                    1 -> VideoTab(videos.firstOrNull(), snackbar, onShowFolder)
                    2 -> AudioTab(audios.firstOrNull(), snackbar, onShowFolder)
                    else -> com.filex.app.ui.common.RecentGallery("media", onOpen, onLocate, onShowFolder)
                }
            }
        } }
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
private fun OutputRow(dir: String?, onPick: () -> Unit) =
    com.filex.app.ui.common.FolderRow(dir?.let(StorageRoots::shown) ?: "Same folder as each file", onPick, title = "Folder")

/** Waits for a task and reports how it went, with a "Show" action. */
private suspend fun report(id: Long, snackbar: SnackbarHostState, folder: String?, ok: String, onShowFolder: (String) -> Unit, ctxApp: FilexApp, file: String? = null, locate: ((String) -> Unit)? = null) =
    report(id, snackbar, folder, { ok }, onShowFolder, ctxApp, file, locate)

/** [ok] is worked out once the task has finished (so it can count what was really saved). */
private suspend fun report(id: Long, snackbar: SnackbarHostState, folder: String?, ok: () -> String, onShowFolder: (String) -> Unit, ctxApp: FilexApp, file: String? = null, locate: ((String) -> Unit)? = null) {
    val ops = ctxApp.graph.operations
    val t = ops.awaitEnd(id)
    val msg = when {
        t == null || (t.errors.isEmpty() && t.status is com.filex.app.core.ops.TaskStatus.Done) -> ok()
        t.status is com.filex.app.core.ops.TaskStatus.Failed -> "Failed: ${(t.status as com.filex.app.core.ops.TaskStatus.Failed).message}"
        t.status is com.filex.app.core.ops.TaskStatus.Cancelled -> "Cancelled"
        else -> "Finished with ${Format.count(t.errors.size, "problem")}: ${t.errors.first()}"
    }
    // Done only when that's what happened: a task that's gone from the list counts by its file, and "0 of 5 saved" is no success.
    val done = when {
        t == null -> file == null || File(file).length() > 0
        t.status is com.filex.app.core.ops.TaskStatus.Failed || t.status is com.filex.app.core.ops.TaskStatus.Cancelled -> false
        else -> !ok().startsWith("Saved 0 ")
    }
    val title = when {
        done -> ok()
        t == null -> "The result can't be found"
        t.status is com.filex.app.core.ops.TaskStatus.Failed || t.status is com.filex.app.core.ops.TaskStatus.Cancelled -> msg
        else -> "Nothing was saved"
    }
    val detail = when {
        !done -> t?.errors?.firstOrNull()
        !t?.errors.isNullOrEmpty() -> "${Format.count(t?.errors.orEmpty().size, "problem")}: ${t?.errors?.first()}"
        else -> folder?.let(StorageRoots::shown)
    }
    // Shown right above the button that started the job (see ActionBar).
    MediaResult.current = MediaDone(com.filex.app.ui.common.ToolResult(id, done, title, detail), if (done) folder else null, if (done) file else null, onShowFolder, locate)
}

/** The last finished job of the media tools, and how high the floating button and what's above it are. */
private object MediaResult {
    var current by mutableStateOf<MediaDone?>(null)
    var barHeight by mutableIntStateOf(0)
}

private class MediaDone(
    val result: com.filex.app.ui.common.ToolResult, val folder: String?, val file: String?,
    val onShowFolder: (String) -> Unit, val locate: ((String) -> Unit)?,
)

// ---------------------------------------------------------------------------------------- images

@Composable
private fun ImageTab(initial: List<String>, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var files by rememberSaveable(stateSaver = pathListSaver) { mutableStateOf(initial) }
    var mode by rememberSaveable { mutableStateOf(ImgMode.CONVERT) }
    // Removing info: which kind.
    val stripMode = when (mode) { ImgMode.LOCATION -> ImageTools.Strip.LOCATION; ImgMode.ALL_INFO -> ImageTools.Strip.ALL_BUT_DATE; else -> null }
    val stripOnly = stripMode != null
    var targetKb by rememberSaveable { mutableIntStateOf(500) }
    var cropRatio by rememberSaveable { mutableStateOf(0f) }
    var turn by rememberSaveable { mutableIntStateOf(0) }
    var mirror by rememberSaveable { mutableStateOf(false) }
    var markText by rememberSaveable { mutableStateOf("") }
    var markCorner by rememberSaveable { mutableStateOf(com.filex.app.core.media.Corner.BOTTOM_RIGHT) }
    var markSize by rememberSaveable { mutableStateOf(0.04f) }
    var markOpacity by rememberSaveable { mutableStateOf(0.85f) }
    var vertical by rememberSaveable { mutableStateOf(true) }
    var gap by rememberSaveable { mutableIntStateOf(0) }
    // Photo details: the first image's values, and what the user changed.
    val details = remember { mutableStateMapOf<String, String>() }
    var detailsOf by remember { mutableStateOf<String?>(null) }
    var original by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var about by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(mode, files.firstOrNull()) {
        val first = files.firstOrNull()
        if (mode != ImgMode.DETAILS || first == null || first == detailsOf) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.media.MediaEdits.readDetails(File(first)) }.getOrNull() }
        details.clear(); r?.first?.let { details.putAll(it) }
        original = r?.first ?: emptyMap(); about = r?.second ?: emptyList(); detailsOf = first
    }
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
    Box(Modifier.weight(1f)) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + actionRoom()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.filex.app.ui.common.HeroCard(Icons.Rounded.Image, if (files.isEmpty()) "Images" else "${files.size} image${if (files.size == 1) "" else "s"}", if (files.isEmpty()) "Resize, convert or clean up photos" else Format.size(totalSize)) {
            if (files.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(files, key = { it }) { p ->
                    Box {
                        AsyncImage(model = File(p), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(72.dp).pane(RoundedCornerShape(14.dp), MaterialTheme.colorScheme.surfaceContainerHighest))
                        Icon(Icons.Rounded.Cancel, "Remove", tint = MaterialTheme.colorScheme.onSurface,
                            // The whole top-right corner (48 dp) is tappable, not just the small icon.
                            modifier = Modifier.align(Alignment.TopEnd).size(48.dp).clickableNoRipple { files = files - p }.padding(12.dp)
                                .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(1.dp))
                    }
                }
            }
            FilledTonalButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Rounded.AddPhotoAlternate, null); Spacer(Modifier.width(8.dp)); Text("Add images") }
        }
        Card("What to do") {
            com.filex.app.ui.common.ActionTiles(listOf(
                com.filex.app.ui.common.TileOption(ImgMode.CONVERT, Icons.Rounded.PhotoSizeSelectLarge, "Resize & convert", "Smaller, or JPG / PNG / WebP; HEIC → JPG"),
                com.filex.app.ui.common.TileOption(ImgMode.TARGET, Icons.Rounded.Compress, "Fit a size", "Under 500 KB, 1 MB…"),
                com.filex.app.ui.common.TileOption(ImgMode.CROP, Icons.Rounded.Crop, "Crop & rotate", "Square, turn, mirror"),
                com.filex.app.ui.common.TileOption(ImgMode.WATERMARK, Icons.Rounded.BrandingWatermark, "Watermark", "Your name on every photo"),
                com.filex.app.ui.common.TileOption(ImgMode.STITCH, Icons.Rounded.ViewAgenda, "Stitch", "Join into one picture"),
                com.filex.app.ui.common.TileOption(ImgMode.DETAILS, Icons.Rounded.EditNote, "Photo details", "Date, description, artist"),
                com.filex.app.ui.common.TileOption(ImgMode.LOCATION, Icons.Rounded.LocationOff, "Remove location", "Where it was taken"),
                com.filex.app.ui.common.TileOption(ImgMode.ALL_INFO, Icons.Rounded.HideSource, "Remove all info", "Everything except the date"),
            ), mode) { mode = it }
            if (stripOnly) Text(
                (if (stripMode == ImageTools.Strip.LOCATION) "Removes where it was taken."
                else "Removes everything hidden in the picture (location, phone and lens, camera settings, serial numbers, software, owner) except the date and time it was taken.") +
                    " JPG, PNG and WebP stay exactly as they are (no quality loss); HEIC and others are saved as a JPG copy.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (mode) {
            ImgMode.TARGET -> Card("Largest file size") {
                Choices(listOf(100 to "100 KB", 200 to "200 KB", 500 to "500 KB", 1024 to "1 MB", 2048 to "2 MB"), targetKb) { targetKb = it }
                Text("Saved as JPG at the best quality that fits; only if that isn't enough, the picture gets smaller too.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ImgMode.CROP -> Card("Crop & rotate") {
                Text("Shape", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(0f to "Keep", 1f to "1:1", 4f / 3f to "4:3", 3f / 4f to "3:4", 16f / 9f to "16:9", 9f / 16f to "9:16"), cropRatio) { cropRatio = it }
                Text("Turn", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(0 to "None", 90 to "Right 90°", 180 to "180°", 270 to "Left 90°"), turn) { turn = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mirror left to right", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(mirror, { mirror = it })
                }
                Text("A new shape keeps the middle of the picture.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ImgMode.WATERMARK -> Card("Watermark") {
                FilledField(markText, { markText = it.take(80) }, singleLine = true, label = { Text("Text, e.g. © Your name") }, modifier = Modifier.fillMaxWidth())
                Text("Where", style = MaterialTheme.typography.labelMedium)
                Choices(com.filex.app.core.media.Corner.entries.map { it to it.label }, markCorner) { markCorner = it }
                Text("Size", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(0.03f to "Small", 0.04f to "Medium", 0.06f to "Large"), markSize) { markSize = it }
                Text("Opacity ${(markOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(markOpacity, { markOpacity = it }, valueRange = 0.2f..1f)
            }
            ImgMode.STITCH -> Card("Stitch") {
                Choices(listOf(true to "One under another", false to "Side by side"), vertical) { vertical = it }
                Text("Gap", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(0 to "None", 12 to "Thin", 40 to "Wide"), gap) { gap = it }
                Text(if (files.size < 2) "Add at least two images" else "Joins the ${files.size} images in the order shown into one JPG.",
                    style = MaterialTheme.typography.bodySmall, color = if (files.size < 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ImgMode.DETAILS -> Card("Photo details") {
                com.filex.app.core.media.MediaEdits.DETAIL_TAGS.forEach { (tag, label) ->
                    FilledField(details[tag] ?: "", { details[tag] = it }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
                }
                about.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    (if (files.size > 1) "Shown: the first image. What you change is written to all ${files.size}. " else "") +
                        "Empty a field to remove that detail. Saved as copies; JPG, PNG and WebP only, the picture isn't re-saved.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> Unit
        }
        if (mode == ImgMode.CONVERT) {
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
            FilledField(suffix, { suffix = it.take(30) }, label = { Text("Add to file names") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(if (mode == ImgMode.STITCH) "Saved as first-image$suffix.jpg" else "photo.jpg → photo$suffix.${when (mode) { ImgMode.CONVERT -> if (job.format == ImageFormat.SAME) "jpg" else job.format.ext; ImgMode.TARGET -> "jpg"; else -> "jpg" }}") })
        }
    }
    ActionBar(Modifier.align(Alignment.BottomCenter)) {
        val n = Format.count(files.size, "image")
        FloatingButton(
            when (mode) {
                ImgMode.LOCATION -> "Remove location"; ImgMode.ALL_INFO -> "Remove info"; ImgMode.TARGET -> "Shrink $n"
                ImgMode.CROP -> if (cropRatio == 0f) "Turn $n" else "Crop $n"; ImgMode.WATERMARK -> "Mark $n"; ImgMode.STITCH -> "Stitch $n"
                ImgMode.DETAILS -> "Save details"; ImgMode.CONVERT -> "Convert $n"
            },
            enabled = files.isNotEmpty() && !(mode == ImgMode.STITCH && files.size < 2) && !(mode == ImgMode.WATERMARK && markText.isBlank()) &&
                !(mode == ImgMode.CROP && cropRatio == 0f && turn == 0 && !mirror),
            modifier = Modifier.weight(1f), icon = Icons.Rounded.AutoFixHigh, main = true,
            onClick = go@{
                val list = files
                val j = job; val strip = stripOnly; val stripKind = stripMode; val dir = outDir; val sfx = suffix
                val m = mode; val kb = targetKb; val rt = cropRatio.takeIf { it > 0f }; val tn = turn; val mr = mirror
                val wt = markText.trim(); val wc = markCorner; val wsz = markSize; val wo = markOpacity; val vt = vertical; val gp = gap
                val changes = details.filter { (k, v) -> v != (original[k] ?: "") }
                if (m == ImgMode.DETAILS && changes.isEmpty()) { scope.launch { snackbar.showSnackbar("Change a detail first") }; return@go }
                if (m == ImgMode.STITCH) {
                    val folder = File(dir ?: File(list.first()).parent ?: StorageRoots.internal)
                    val dest = DriveTasks.freeName(folder, File(list.first()).nameWithoutExtension + sfx + ".jpg")
                    val id = app.graph.operations.custom(OpKind.MEDIA, "Stitch ${list.size} images", folder.path, origin = "media") {
                        setTotals(1, 0)
                        runInterruptible(Dispatchers.IO) { com.filex.app.core.media.MediaEdits.stitch(list.map(::File), dest, vt, gp) }
                        com.filex.app.core.media.RecentEdits.add(app, dest.path)
                        touched(folder.path)
                        step(dest.name)
                    }
                    MediaJobs.started.tryEmit(id)
                    scope.launch { report(id, snackbar, folder.path, "Saved ${dest.name}", onShowFolder, app, dest.path) }
                    return@go
                }
                // Counted as they really land on disk, so the message never says "saved" for a skipped file.
                val saved = java.util.concurrent.atomic.AtomicInteger(0)
                val id = app.graph.operations.custom(OpKind.MEDIA, "${list.size} image${if (list.size == 1) "" else "s"}", dir, origin = "media") {
                    setTotals(list.size, list.sumOf { File(it).length() })
                    // A few at a time, as many as this phone has room for (very big ones still go one by one).
                    val queue = java.util.concurrent.ConcurrentLinkedQueue(list)
                    val lock = kotlinx.coroutines.sync.Mutex()
                    kotlinx.coroutines.coroutineScope { repeat(minOf(com.filex.app.core.pdf.Hands.few.coerceAtLeast(2), list.size)) { launch {
                    while (true) {
                        val p = queue.poll() ?: break
                        currentCoroutineContext().ensureActive()
                        val src = File(p)
                        lock.withLock { status(src.name) }
                        try {
                            val folder = File(dir ?: src.parent ?: StorageRoots.internal)
                            val writable = src.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
                            val ext = when (m) {
                                ImgMode.LOCATION, ImgMode.ALL_INFO -> if (ImageTools.canStripInPlace(src.name)) src.extension else "jpg"
                                ImgMode.TARGET -> "jpg"
                                ImgMode.CROP, ImgMode.WATERMARK -> if (writable) src.extension else "jpg"
                                ImgMode.DETAILS -> src.extension
                                else -> (if (j.format == ImageFormat.SAME) ImageTools.formatOf(src.name) else j.format).ext
                            }
                            // Reserve the name so the other worker can't pick the same one.
                            val dest = lock.withLock { DriveTasks.freeName(folder, src.nameWithoutExtension + sfx + "." + ext).also { runCatching { it.createNewFile() } } }
                            try {
                                runInterruptible(Dispatchers.IO) {
                                    when (m) {
                                        ImgMode.LOCATION, ImgMode.ALL_INFO -> ImageTools.strip(src, dest, stripKind!!)
                                        ImgMode.TARGET -> com.filex.app.core.media.MediaEdits.toSize(src, dest, kb * 1024L)
                                        ImgMode.CROP -> com.filex.app.core.media.MediaEdits.cropRotate(src, dest, rt, tn, mr)
                                        ImgMode.WATERMARK -> com.filex.app.core.media.MediaEdits.watermarkImage(src, dest, wt, wc, wsz, wo)
                                        ImgMode.DETAILS -> com.filex.app.core.media.MediaEdits.writeDetails(src, dest, changes)
                                        else -> ImageTools.convert(src, dest, j)
                                    }
                                }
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
        )
    }
    }
    }
    }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif"), multiple = true,
        title = "Choose images", onDismiss = { picking = false }, memoryKey = "media-images") { picked -> picking = false; files = (files + picked).distinct() }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit) = this.clickable(onClick = onClick)

private enum class ImgMode { CONVERT, TARGET, CROP, WATERMARK, STITCH, DETAILS, LOCATION, ALL_INFO }

// ---------------------------------------------------------------------------------------- video

private enum class VideoAction(val label: String) {
    TRIM("Trim"), COMPRESS("Compress"), AUDIO("Extract audio"), SPEED("Change speed"), ROTATE("Rotate"), MUTE("Remove sound"), FRAME("Save frame"),
    CROP("Crop"), FILTER("Apply filter"), WATERMARK("Add watermark"), JOIN("Join clips")
}

@Composable
private fun VideoTab(initial: String?, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val locate = com.filex.app.ui.common.LocalLocate.current
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var file by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    /** Damaged, or a kind Android doesn't know: said, instead of a button that just stays grey. */
    var unread by remember { mutableStateOf(false) }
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
    var ratio by rememberSaveable { mutableStateOf(1f) }
    var look by rememberSaveable { mutableStateOf(com.filex.app.core.media.VideoFilter.BW) }
    var markText by rememberSaveable { mutableStateOf("") }
    var markPic by rememberSaveable { mutableStateOf<String?>(null) }
    var markCorner by rememberSaveable { mutableStateOf(com.filex.app.core.media.Corner.BOTTOM_RIGHT) }
    var markSize by rememberSaveable { mutableStateOf(0.05f) }
    var clips by rememberSaveable(stateSaver = pathListSaver) { mutableStateOf(listOf<String>()) }
    var pickingClips by remember { mutableStateOf(false) }
    var pickingMark by remember { mutableStateOf(false) }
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
        unread = info == null
        thumb = withContext(Dispatchers.IO) {
            runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(f.path)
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
    Box(Modifier.weight(1f)) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + actionRoom()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.filex.app.ui.common.HeroCard(Icons.Rounded.Movie, "Video", "Trim, shrink or take the sound out", tone = com.filex.app.ui.common.TileTone.TERTIARY) {
            val f = file
            if (f == null) Text("Pick a video to work on", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(96.dp, 72.dp).pane(RoundedCornerShape(14.dp), MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Rounded.Movie, null)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(File(f).name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                    if (unread) Text("This file can't be read: it may be damaged, or a kind this phone doesn't know", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    info?.let { Text("${time(it.durationMs)} · ${it.width}×${it.height} · ${Format.size(fileSize)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            FilledTonalButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Rounded.VideoLibrary, null); Spacer(Modifier.width(8.dp)); Text(if (f == null) "Choose video" else "Choose another") }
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
                com.filex.app.ui.common.TileOption(VideoAction.CROP, Icons.Rounded.Crop, "Crop", "Square, portrait or wide"),
                com.filex.app.ui.common.TileOption(VideoAction.FILTER, Icons.Rounded.FilterVintage, "Filter", "Black & white, warm…"),
                com.filex.app.ui.common.TileOption(VideoAction.WATERMARK, Icons.Rounded.BrandingWatermark, "Watermark", "Text or a logo"),
                com.filex.app.ui.common.TileOption(VideoAction.JOIN, Icons.Rounded.VideoLibrary, "Join", "Several clips into one"),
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
                                val r = android.media.MediaMetadataRetriever()
                                try {
                                    r.setDataSource(path)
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
                VideoAction.CROP -> {
                    Choices(listOf(1f to "Square 1:1", 9f / 16f to "Portrait 9:16", 4f / 5f to "4:5", 16f / 9f to "Wide 16:9", 4f / 3f to "4:3"), ratio) { ratio = it }
                    Text(
                        if (i != null && com.filex.app.core.media.MediaEdits.crop(ratio, i.width, i.height) == null) "The video already has this shape"
                        else "Keeps the middle of the picture and cuts the sides (or the top and bottom).",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (i != null && com.filex.app.core.media.MediaEdits.crop(ratio, i.width, i.height) == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                VideoAction.FILTER -> Choices(com.filex.app.core.media.VideoFilter.entries.map { it to it.label }, look) { look = it }
                VideoAction.WATERMARK -> {
                    FilledField(markText, { markText = it.take(80) }, singleLine = true, label = { Text(if (markPic != null) "Text (a picture is chosen)" else "Watermark text") },
                        enabled = markPic == null, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(markPic?.let { File(it).name } ?: "Or use a picture (a logo)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        if (markPic != null) TextButton(onClick = { markPic = null }) { Text("Use text") }
                        TextButton(onClick = { pickingMark = true }) { Text(if (markPic == null) "Choose picture" else "Change") }
                    }
                    Text("Where", style = MaterialTheme.typography.labelMedium)
                    Choices(com.filex.app.core.media.Corner.entries.map { it to it.label }, markCorner) { markCorner = it }
                    Text("Size", style = MaterialTheme.typography.labelMedium)
                    Choices(listOf(0.035f to "Small", 0.05f to "Medium", 0.075f to "Large"), markSize) { markSize = it }
                }
                VideoAction.JOIN -> {
                    (listOfNotNull(file) + clips).forEachIndexed { k, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${k + 1}.", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.width(8.dp))
                            Text(File(p).name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                            if (k > 0) IconButton(onClick = { clips = clips - p }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    }
                    FilledTonalButton(onClick = { pickingClips = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add clips") }
                    Text("Played in this order. Every clip is fitted to the first one's size.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                VideoAction.MUTE -> if (i != null && !i.hasAudio) Text("This video already has no sound", color = MaterialTheme.colorScheme.error)
                    else Text("Saves a copy with no sound; the picture stays as it is.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Card("Save to") { OutputRow(outDir) { pickingDir = true } }
        Text("Runs in the background: progress shows in Tasks and the notification.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ActionBar(Modifier.align(Alignment.BottomCenter)) {
        FloatingButton(
            action.label,
            // "This video has no sound": extracting it would only make an empty file.
            enabled = file != null && info != null && !((action == VideoAction.AUDIO || action == VideoAction.MUTE) && info?.hasAudio == false) &&
                !(action == VideoAction.ROTATE && turn == 0 && !flip) &&
                !(action == VideoAction.CROP && info?.let { com.filex.app.core.media.MediaEdits.crop(ratio, it.width, it.height) } == null) &&
                !(action == VideoAction.WATERMARK && markText.isBlank() && markPic == null) &&
                !(action == VideoAction.JOIN && clips.isEmpty()),
            modifier = Modifier.weight(1f), icon = Icons.Rounded.AutoFixHigh, main = true,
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
                    VideoAction.CROP -> "_crop" to "mp4"
                    VideoAction.FILTER -> "_" + look.name.lowercase() to "mp4"
                    VideoAction.WATERMARK -> "_watermark" to "mp4"
                    VideoAction.JOIN -> "_joined" to "mp4"
                }
                val dest = DriveTasks.freeName(folder, src.nameWithoutExtension + suffix + "." + ext)
                val a = action; val r = range; val p = preset; val toMp3 = mp3; val sp = speed; val tn = turn; val fl = flip; val fa = (frameAt * i.durationMs).toLong()
                val rt = ratio; val lk = look; val mt = markText.trim(); val mp = markPic?.let(::File); val mc = markCorner; val ms = markSize
                val joined = clips.map(::File)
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
                        VideoAction.CROP -> VideoTools.export(context, src, dest, videoEffects = listOfNotNull(com.filex.app.core.media.MediaEdits.crop(rt, i.width, i.height)), onProgress = prog)
                        VideoAction.FILTER -> VideoTools.export(context, src, dest, videoEffects = com.filex.app.core.media.MediaEdits.filter(lk), onProgress = prog)
                        VideoAction.WATERMARK -> {
                            val mark = withContext(Dispatchers.IO) { com.filex.app.core.media.MediaEdits.watermark(mt, mp, mc, ms, i.width, i.height) }
                            VideoTools.export(context, src, dest, videoEffects = listOf(mark), onProgress = prog)
                        }
                        VideoAction.JOIN -> {
                            // The first clip's size, at most Full HD, in even numbers (video encoders need them).
                            val s = minOf(1f, 1920f / maxOf(i.width, i.height).coerceAtLeast(1))
                            val w = ((i.width * s).toInt() / 2) * 2; val h = ((i.height * s).toInt() / 2) * 2
                            com.filex.app.core.media.MediaEdits.join(context, listOf(src) + joined, dest, audioOnly = false, w, h, prog)
                        }
                    }
                    com.filex.app.core.media.RecentEdits.add(app, dest.path)
                    touched(folder.path)
                    step(dest.name)
                }
                MediaJobs.started.tryEmit(id)
                scope.launch { report(id, snackbar, folder.path, "Saved ${dest.name}", onShowFolder, app, dest.path, locate) }
            },
        )
    }
    }
    }
    }
    if (pickingClips) FilePickerDialog(app.graph.fs, file?.let { File(it).parent } ?: StorageRoots.internal, setOf("mp4", "mkv", "webm", "mov", "3gp", "m4v"), multiple = true,
        title = "Choose clips to add (tap in order)", onDismiss = { pickingClips = false }, memoryKey = "media-video") { picked -> pickingClips = false; clips = (clips + picked).distinct() - listOfNotNull(file) }
    if (pickingMark) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("png", "jpg", "jpeg", "webp"), multiple = false,
        title = "Choose the watermark picture", onDismiss = { pickingMark = false }, memoryKey = "media-images") { picked -> pickingMark = false; picked.firstOrNull()?.let { markPic = it } }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("mp4", "mkv", "webm", "mov", "3gp", "m4v", "avi", "ts"), multiple = false,
        title = "Choose a video", onDismiss = { picking = false }, memoryKey = "media-video") { picked -> picking = false; picked.firstOrNull()?.let { file = it } }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}

private fun time(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** The button that starts the job floats at the bottom, the same place on every tab; how the last one went stands above it. */
@Composable
private fun ActionBar(modifier: Modifier, button: @Composable RowScope.() -> Unit) {
    val context = LocalContext.current
    // Kept while the result panel slides away, so its buttons don't vanish first.
    var lastDone by remember { mutableStateOf(MediaResult.current) }
    androidx.compose.runtime.SideEffect { MediaResult.current?.let { lastDone = it } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { MediaResult.barHeight = 0 } }
    FloatingActions(
        modifier.onSizeChanged { MediaResult.barHeight = it.height },
        above = {
            com.filex.app.ui.common.ResultStrip(MediaResult.current?.result, onDismiss = { MediaResult.current = null }) { _ ->
                val d = MediaResult.current ?: lastDone ?: return@ResultStrip
                val folder = d.folder ?: return@ResultStrip
                val file = d.file?.takeIf { File(it).isFile }
                com.filex.app.ui.common.BalancedGrid(columns = if (file != null) 3 else 1) {
                    com.filex.app.ui.common.GridAction("Show", {
                        MediaResult.current = null
                        // One saved file: jump to it (highlighted); several: open their folder.
                        if (file != null && d.locate != null) d.locate.invoke(file) else d.onShowFolder(folder)
                    }, icon = Icons.Rounded.FolderOpen)
                    if (file != null) {
                        com.filex.app.ui.common.GridAction("Open", { com.filex.app.util.Intents.open(context, file) }, icon = Icons.Rounded.PlayArrow)
                        com.filex.app.ui.common.GridAction("Share", { com.filex.app.util.Intents.share(context, listOf(file)) }, icon = Icons.Rounded.Share)
                    }
                }
            }
        },
        buttons = button,
    )
}

/** How much of a tab's end its floating button covers (and the system's own bar). */
@Composable
private fun actionRoom() = with(androidx.compose.ui.platform.LocalDensity.current) { MediaResult.barHeight.toDp() }

/** Tells the screen which job to show progress for. */
private object MediaJobs {
    val started = kotlinx.coroutines.flow.MutableSharedFlow<Long>(extraBufferCapacity = 4)
}

/** Files shared from other apps are temporary copies: save results to Download instead of next to them. */
/** Results go to Internal storage/FileX/<kind> unless another folder is picked. */
internal fun defaultOut(kind: String): String = com.filex.app.util.Outputs.dir(kind).path

// ---------------------------------------------------------------------------------------- audio

private enum class AudioAction(val label: String) {
    TRIM("Trim"), CONVERT("Convert"), VIDEO("To video"), JOIN("Join"), VOLUME("Change volume"), FADE("Add fades"), SPLIT("Split"), RINGTONE("Make ringtone")
}

@Composable
private fun AudioTab(initial: String?, snackbar: SnackbarHostState, onShowFolder: (String) -> Unit) {
    val locate = com.filex.app.ui.common.LocalLocate.current
    val context = LocalContext.current
    val app = context.applicationContext as FilexApp
    val scope = rememberCoroutineScope()
    var file by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    /** Damaged, or a kind Android doesn't know: said, instead of a button that just stays grey. */
    var unread by remember { mutableStateOf(false) }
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
    var clips by rememberSaveable(stateSaver = pathListSaver) { mutableStateOf(listOf<String>()) }
    var volume by rememberSaveable { mutableIntStateOf(0) }
    var fadeIn by rememberSaveable { mutableIntStateOf(2) }
    var fadeOut by rememberSaveable { mutableIntStateOf(3) }
    var parts by rememberSaveable { mutableIntStateOf(2) }
    var setDefault by rememberSaveable { mutableStateOf(false) }
    var pickingClips by remember { mutableStateOf(false) }
    var outDir by rememberSaveable { mutableStateOf<String?>(defaultOut(com.filex.app.util.Outputs.AUDIO)) }
    var picking by remember { mutableStateOf(false) }
    var pickingPic by remember { mutableStateOf(false) }
    var pickingDir by remember { mutableStateOf(false) }
    // File size is read off the main thread.
    val fileSize by produceState(0L, file) { value = file?.let { withContext(Dispatchers.IO) { File(it).length() } } ?: 0L }
    LaunchedEffect(file) {
        if (rangeFor != file) { range = 0f..1f; rangeFor = file }
        info = null; unread = false; file?.let { info = withContext(Dispatchers.IO) { VideoTools.info(File(it)) }; unread = info == null }
    }

    Column(Modifier.fillMaxSize()) {
    if (file == null) EmptyHero(Icons.Rounded.LibraryMusic, "Edit audio", listOf(
            Icons.Rounded.Transform to "Convert to MP3 or M4A",
            Icons.Rounded.ContentCut to "Trim a ringtone or clip",
            Icons.Rounded.Movie to "Turn it into a video with a picture",
        ), "Choose audio") { picking = true } else {
    Box(Modifier.weight(1f)) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + actionRoom()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                    if (unread) Text("This file can't be read: it may be damaged, or a kind this phone doesn't know", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    info?.let { Text("${time(it.durationMs)} · ${Format.size(fileSize)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            FilledTonalButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Rounded.LibraryMusic, null); Spacer(Modifier.width(8.dp)); Text(if (f == null) "Choose audio" else "Choose another") }
        }
        Card("What to do") {
            com.filex.app.ui.common.ActionTiles(listOf(
                com.filex.app.ui.common.TileOption(AudioAction.TRIM, Icons.Rounded.ContentCut, "Trim", "A ringtone or a clip"),
                com.filex.app.ui.common.TileOption(AudioAction.CONVERT, Icons.Rounded.Transform, "Convert", "To MP3 or M4A"),
                com.filex.app.ui.common.TileOption(AudioAction.VIDEO, Icons.Rounded.Movie, "To video", "With a picture or black"),
                com.filex.app.ui.common.TileOption(AudioAction.JOIN, Icons.Rounded.QueueMusic, "Join", "Several files into one"),
                com.filex.app.ui.common.TileOption(AudioAction.VOLUME, Icons.Rounded.VolumeUp, "Volume", "Louder, quieter or even"),
                com.filex.app.ui.common.TileOption(AudioAction.FADE, Icons.Rounded.GraphicEq, "Fades", "Fade in and out"),
                com.filex.app.ui.common.TileOption(AudioAction.SPLIT, Icons.Rounded.CallSplit, "Split", "Into equal parts"),
                com.filex.app.ui.common.TileOption(AudioAction.RINGTONE, Icons.Rounded.RingVolume, "Ringtone", "Cut it and set it"),
            ), action) { action = it }
            val i = info
            when (action) {
                AudioAction.TRIM, AudioAction.RINGTONE -> if (i != null && i.durationMs > 0) {
                    RangeSlider(range, { range = it }, valueRange = 0f..1f)
                    if (action == AudioAction.RINGTONE) {
                        val len = ((range.endInclusive - range.start) * i.durationMs).toLong()
                        Text(
                            "Length ${time(len)}" + (if (len > 40_000) " · only the first 40 seconds are kept" else "") + " · fades out at the end · saved in Ringtones",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Set as the phone's ringtone", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(setDefault, { setDefault = it })
                        }
                    }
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
                AudioAction.JOIN -> {
                    (listOfNotNull(file) + clips).forEachIndexed { k, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${k + 1}.", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.width(8.dp))
                            Text(File(p).name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                            if (k > 0) IconButton(onClick = { clips = clips - p }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    }
                    FilledTonalButton(onClick = { pickingClips = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add files") }
                    Text("Played in this order, one after the other.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AudioAction.VOLUME -> {
                    Choices(listOf(0 to "Normalize", 3 to "+3 dB", 6 to "+6 dB", 10 to "+10 dB", -3 to "−3 dB", -6 to "−6 dB"), volume) { volume = it }
                    Text(
                        if (volume == 0) "Makes the loudest moment just reach full volume: quiet recordings get louder, nothing distorts."
                        else if (volume > 0) "Louder. Very loud moments may clip (distort) at +10 dB." else "Quieter.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AudioAction.FADE -> {
                    Text("Fade in", style = MaterialTheme.typography.labelMedium)
                    Choices(listOf(0 to "None", 1 to "1 s", 2 to "2 s", 3 to "3 s", 5 to "5 s"), fadeIn) { fadeIn = it }
                    Text("Fade out", style = MaterialTheme.typography.labelMedium)
                    Choices(listOf(0 to "None", 1 to "1 s", 2 to "2 s", 3 to "3 s", 5 to "5 s", 10 to "10 s"), fadeOut) { fadeOut = it }
                }
                AudioAction.SPLIT -> {
                    Choices(listOf(2 to "2 parts", 3 to "3", 4 to "4", 5 to "5", 6 to "6", 8 to "8", 10 to "10"), parts) { parts = it }
                    if (i != null && i.durationMs > 0) Text("$parts files of about ${time(i.durationMs / parts)} each", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (action != AudioAction.VIDEO) {
                Text("Format", style = MaterialTheme.typography.labelMedium)
                Choices(listOf(true to "MP3", false to "M4A"), mp3) { mp3 = it }
                if (mp3) Choices(listOf(128 to "128 kbps", 192 to "192 kbps", 320 to "320 kbps"), kbps) { kbps = it }
            }
        }
        Card("Save to") { OutputRow(outDir) { pickingDir = true } }
    }
    ActionBar(Modifier.align(Alignment.BottomCenter)) {
        FloatingButton(
            action.label,
            enabled = file != null && info != null && !(action == AudioAction.JOIN && clips.isEmpty()) && !(action == AudioAction.FADE && fadeIn == 0 && fadeOut == 0),
            modifier = Modifier.weight(1f), icon = Icons.Rounded.AutoFixHigh, main = true,
            onClick = go@{
                val src = File(file!!)
                val i = info!!
                val trims = action == AudioAction.TRIM || action == AudioAction.RINGTONE
                if (trims && (range.endInclusive * i.durationMs).toLong() <= (range.start * i.durationMs).toLong()) {
                    scope.launch { snackbar.showSnackbar("Choose an end that is after the start") }
                    return@go
                }
                // Setting the ringtone needs "Modify system settings": asked for before anything is made.
                if (action == AudioAction.RINGTONE && setDefault && !android.provider.Settings.System.canWrite(context)) {
                    com.filex.app.util.Intents.start(context, android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    scope.launch { snackbar.showSnackbar("Allow filex to modify system settings, then tap Make ringtone again") }
                    return@go
                }
                val a = action; val r = range; val toMp3 = mp3; val rate = kbps; val pic = picture?.let(::File)
                val folder = if (a == AudioAction.RINGTONE) android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_RINGTONES).apply { mkdirs() }
                    else File(outDir ?: src.parent ?: StorageRoots.internal)
                val ext = if (a == AudioAction.VIDEO) "mp4" else if (toMp3 || a == AudioAction.RINGTONE) "mp3" else "m4a"
                val suffix = when (a) {
                    AudioAction.TRIM -> "_trim"; AudioAction.VIDEO -> "_video"; AudioAction.JOIN -> "_joined"; AudioAction.FADE -> "_fades"
                    AudioAction.VOLUME -> if (volume == 0) "_normalized" else if (volume > 0) "_louder" else "_quieter"
                    AudioAction.RINGTONE -> "_ringtone"; AudioAction.SPLIT -> "_part01"
                    else -> if (src.extension.equals(ext, true)) "_converted" else ""
                }
                val dest = DriveTasks.freeName(folder, src.nameWithoutExtension + suffix + "." + ext)
                var startMs = if (trims) (r.start * i.durationMs).toLong() else 0L
                var endMs = if (trims) (r.endInclusive * i.durationMs).toLong() else 0L
                if (a == AudioAction.RINGTONE && endMs - startMs > 40_000) endMs = startMs + 40_000
                val vol = volume; val fi = fadeIn; val fo = fadeOut; val n = parts; val more = clips.map(::File); val makeDefault = setDefault
                val saved = java.util.concurrent.atomic.AtomicInteger(0)
                val ringSet = java.util.concurrent.atomic.AtomicBoolean(false)
                val id = app.graph.operations.custom(OpKind.MEDIA, src.name, folder.path, origin = "media") {
                    val len = src.length().coerceAtLeast(1)
                    setTotals(1, len)
                    var last = 0L
                    val prog = { f: Float -> val now = (f * len).toLong(); if (now > last) { progressBytes(now - last); last = now } }
                    val stop = { Thread.currentThread().isInterrupted }
                    /** One file out: MP3 through the encoder, M4A through the converter; same volume and fades either way. */
                    suspend fun encode(out: File, s: Long, e: Long, gain: Float, inMs: Long, outMs: Long, p: (Float) -> Unit) {
                        if (ext == "mp3") runInterruptible(Dispatchers.IO) { VideoTools.audioToMp3(src, out, rate, p, stop, s, e, gain, inMs, outMs) }
                        else {
                            val total = ((if (e > 0) e else i.durationMs) - s).coerceAtLeast(1) * 1000
                            val fx = if (gain != 1f || inMs > 0 || outMs > 0) listOf(com.filex.app.core.media.GainFade(gain, inMs * 1000, outMs * 1000, total)) else emptyList()
                            VideoTools.export(context, src, out, startMs = s, endMs = e, audioOnly = true, audioProcessors = fx, onProgress = p)
                        }
                        saved.incrementAndGet()
                    }
                    when (a) {
                        AudioAction.VIDEO -> { VideoTools.audioToVideo(context, src, pic, dest, i.durationMs, prog); saved.incrementAndGet() }
                        AudioAction.JOIN -> {
                            if (ext == "mp3") {
                                val joined = File(context.cacheDir, "join_${System.nanoTime()}.m4a")
                                try {
                                    com.filex.app.core.media.MediaEdits.join(context, listOf(src) + more, joined, audioOnly = true, 0, 0) { prog(it * 0.6f) }
                                    runInterruptible(Dispatchers.IO) { VideoTools.audioToMp3(joined, dest, rate, { prog(0.6f + it * 0.4f) }, stop) }
                                } finally { joined.delete() }
                            } else com.filex.app.core.media.MediaEdits.join(context, listOf(src) + more, dest, audioOnly = true, 0, 0, prog)
                            saved.incrementAndGet()
                        }
                        AudioAction.VOLUME -> {
                            val gain = if (vol == 0) {
                                status("Measuring the loudest moment")
                                val peak = runInterruptible(Dispatchers.IO) { com.filex.app.core.media.MediaEdits.peak(src, 0, 0, stop) }
                                if (peak <= 0.0001f) throw IllegalStateException("${src.name} is silent")
                                if (peak >= 0.97f) throw IllegalStateException("${src.name} is already as loud as it can be without distorting")
                                (0.98f / peak).coerceAtMost(8f)
                            } else Math.pow(10.0, vol / 20.0).toFloat()
                            encode(dest, 0, 0, gain, 0, 0, prog)
                        }
                        AudioAction.FADE -> encode(dest, 0, 0, 1f, fi * 1000L, fo * 1000L, prog)
                        AudioAction.RINGTONE -> {
                            val length = endMs - startMs
                            encode(dest, startMs, endMs, 1f, 0, if (length > 4000) 1500 else 0, prog)
                            val uri = com.filex.app.core.media.MediaEdits.scan(context, dest)
                            if (makeDefault) {
                                if (uri != null && com.filex.app.core.media.MediaEdits.setRingtone(context, uri)) ringSet.set(true)
                                else warn("Saved in Ringtones, but it couldn't be set as the ringtone: pick it in Settings → Sound")
                            }
                        }
                        AudioAction.SPLIT -> {
                            // Unknown length: every "part" would be the whole file.
                            if (i.durationMs <= 0) throw IllegalStateException("${src.name}: its length is unknown, so it can't be split")
                            setTotals(n, len)
                            for (k in 0 until n) {
                                val out = if (k == 0) dest else DriveTasks.freeName(folder, src.nameWithoutExtension + "_part" + (k + 1).toString().padStart(2, '0') + "." + ext)
                                encode(out, i.durationMs * k / n, i.durationMs * (k + 1) / n, 1f, 0, 0) { f -> prog((k + f) / n) }
                                com.filex.app.core.media.RecentEdits.add(app, out.path)
                                step(out.name)
                            }
                        }
                        else -> encode(dest, startMs, endMs, 1f, 0, 0, prog)
                    }
                    com.filex.app.core.media.RecentEdits.add(app, dest.path)
                    touched(folder.path)
                    if (a != AudioAction.SPLIT) step(dest.name)
                }
                MediaJobs.started.tryEmit(id)
                scope.launch {
                    report(id, snackbar, folder.path, {
                        when (a) {
                            AudioAction.SPLIT -> "Saved ${saved.get()} parts"
                            AudioAction.RINGTONE -> "Saved ${dest.name} in Ringtones" + if (ringSet.get()) " and set it as the ringtone" else ""
                            else -> "Saved ${dest.name}"
                        }
                    }, onShowFolder, app, dest.path, locate)
                }
            },
        )
    }
    }
    }
    }
    if (picking) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "wma", "mp4", "mkv", "webm"), multiple = false,
        title = "Choose a sound file", onDismiss = { picking = false }, memoryKey = "media-audio") { p -> picking = false; p.firstOrNull()?.let { file = it } }
    if (pickingClips) FilePickerDialog(app.graph.fs, file?.let { File(it).parent } ?: StorageRoots.internal, setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr"), multiple = true,
        title = "Choose files to add (tap in order)", onDismiss = { pickingClips = false }, memoryKey = "media-audio") { picked -> pickingClips = false; clips = (clips + picked).distinct() - listOfNotNull(file) }
    if (pickingPic) FilePickerDialog(app.graph.fs, StorageRoots.internal, setOf("jpg", "jpeg", "png", "webp", "heic"), multiple = false,
        title = "Choose a picture", onDismiss = { pickingPic = false }, memoryKey = "media-images") { p -> pickingPic = false; p.firstOrNull()?.let { picture = it } }
    if (pickingDir) FolderPickerDialog(app.graph.fs, outDir ?: StorageRoots.internal, { pickingDir = false }, memoryKey = "media-out") { outDir = it; pickingDir = false }
}


/** Fills the empty tool page: a big shaped icon, what the tool can do, and one centred button to start. */
@Composable
private fun ColumnScope.EmptyHero(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, points: List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>, button: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val angle = com.filex.app.ui.theme.endless(0f, 360f, 24_000)
    // Smaller on a low screen, so the button is in sight without scrolling.
    val art = if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 640) 92.dp else 148.dp
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 16.dp + com.filex.app.ui.common.LocalTrayRoom.current),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.weight(1f, fill = false).height(8.dp))
        Box(Modifier.size(art), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle.value }.clip(androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape()).background(cs.primaryContainer))
            Icon(icon, null, Modifier.size(art * 0.38f), tint = cs.onPrimaryContainer)
        }
        Spacer(Modifier.height(if (art < 100.dp) 12.dp else 20.dp))
        Text(title, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.headlineSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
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
