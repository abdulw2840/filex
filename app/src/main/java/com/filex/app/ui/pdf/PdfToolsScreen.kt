package com.filex.app.ui.pdf

import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.ui.graphics.graphicsLayer
import com.filex.app.ui.common.wallpaper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PostAdd
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.HideSource
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FilterBAndW
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Reorder
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.TextButton
import com.filex.app.ui.common.TopAppBar
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.pdf.PdfTool
import com.filex.app.core.pdf.PdfTools
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Intents
import java.io.File

private val imageExt = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif")

private fun PdfTool.icon(): ImageVector = when (this) {
    PdfTool.MERGE -> Icons.Rounded.CallMerge
    PdfTool.SPLIT -> Icons.AutoMirrored.Rounded.CallSplit
    PdfTool.ORGANIZE -> Icons.Rounded.Reorder
    PdfTool.SIGN -> Icons.Rounded.Draw
    PdfTool.WATERMARK -> Icons.Rounded.BrandingWatermark
    PdfTool.PAGE_NUMBERS -> Icons.Rounded.FormatListNumbered
    PdfTool.COMPRESS -> Icons.Rounded.Compress
    PdfTool.GRAYSCALE -> Icons.Rounded.FilterBAndW
    PdfTool.PROTECT -> Icons.Rounded.Lock
    PdfTool.UNLOCK -> Icons.Rounded.LockOpen
    PdfTool.METADATA -> Icons.Rounded.EditNote
    PdfTool.PDF_TO_IMAGES -> Icons.Rounded.PhotoLibrary
    PdfTool.IMAGES_TO_PDF -> Icons.Rounded.Image
    PdfTool.PDF_TO_TEXT -> Icons.Rounded.Description
    PdfTool.EXTRACT_IMAGES -> Icons.Rounded.Collections
    PdfTool.PAGES_PER_SHEET -> Icons.Rounded.GridView
    PdfTool.INSERT_PAGES -> Icons.Rounded.PostAdd
    PdfTool.PAGE_SIZE -> Icons.Rounded.Crop
    PdfTool.HEADER_FOOTER -> Icons.Rounded.Title
    PdfTool.ANNOTATE -> Icons.Rounded.Brush
    PdfTool.FILL_FORM -> Icons.Rounded.Checklist
    PdfTool.BOOKMARKS -> Icons.Rounded.Bookmarks
    PdfTool.REDACT -> Icons.Rounded.HideSource
    PdfTool.COMPARE -> Icons.Rounded.Compare
    PdfTool.TEXT_TO_PDF -> Icons.Rounded.Article
}

private fun categoryIcon(category: String): ImageVector = when (category) {
    "Edit" -> Icons.Rounded.EditNote
    "Optimize" -> Icons.Rounded.Compress
    "Secure" -> Icons.Rounded.Lock
    else -> Icons.Rounded.SwapHoriz
}

private enum class Pick { PRIMARY, MORE, STAMP, EXTRA, FOLDER }

private val textExt = setOf("txt", "md", "markdown", "log", "csv", "json", "xml", "ini", "conf", "yaml", "yml")

/**
 * PDF workshop: a grid of tools; each opens a workspace with input, options and "Save as" (name + folder).
 * Jobs run as normal background tasks; the result card offers Open / Share when done.
 */
@Composable
fun PdfToolsScreen(
    preselected: List<String>, startDir: String, onClose: () -> Unit, onShowFolder: (String) -> Unit = {},
    onOpen: (List<String>, Int) -> Unit = { _, _ -> }, onLocate: (String) -> Unit = {}, onLive: () -> Unit = {},
) {
    /** Which tools are shown; null = all of them, in their groups. */
    var group by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var homeTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    var ws by remember { mutableStateOf<PdfWorkspace?>(null) }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var runId by remember { mutableStateOf<Long?>(null) }
    var results by remember { mutableStateOf<List<File>>(emptyList()) }
    var askSave by remember { mutableStateOf(false) }
    /** The finished task whose result dialog is showing (cleared when dismissed). */
    var shownResult by remember { mutableStateOf<Long?>(null) }
    val tasks by graph.operations.tasks.collectAsState()
    val running = runId?.let { id -> tasks.firstOrNull { it.id == id } }
    var finished by remember { mutableStateOf<com.filex.app.core.ops.TaskState?>(null) }

    fun open(tool: PdfTool) {
        val pre = preselected.map(::File).filter { f ->
            val e = f.extension.lowercase()
            if (tool.imageInput) e in imageExt else if (tool.textInput) e in textExt else e == "pdf" || e.isEmpty()
        }
        val initial = if (tool.multiInput) pre else pre.take(1)
        ws = PdfWorkspace(tool, initial, startDir)
        StampPick.image = null
        ExtraPdf.file = null
        error = null; runId = null; results = emptyList()
        if (initial.isEmpty()) pick = if (tool.multiInput) Pick.MORE else Pick.PRIMARY
    }

    fun close() { if (ws != null) { ws = null; runId = null } else if (homeTab == 1) homeTab = 0 else onClose() }
    BackHandler(onBack = ::close)

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column(horizontalAlignment = com.filex.app.ui.common.barSide()) {
                        Text(ws?.tool?.title ?: if (homeTab == 1) "Recent" else "PDF tools", maxLines = 1)
                        Text(
                            ws?.tool?.subtitle ?: if (preselected.isNotEmpty()) "${com.filex.app.util.Format.count(preselected.size, "file")} selected" else "Offline, nothing leaves your phone",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                },
            )
        },
        bottomBar = { ws?.let { w ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    // The finished job's result, right above the button that started it.
                    PdfResult(
                        finished?.takeIf { it.id == runId && shownResult != it.id && !(running?.isActive ?: false) }, results, context,
                        onShowFolder = { dir -> shownResult = finished?.id; onShowFolder(dir) },
                    ) { shownResult = finished?.id }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp)) }
                    val r = running
                    if (r != null && r.isActive) {
                        // Progress lives here, always visible, however long the page list is.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.currentName.ifEmpty { "Working…" }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(6.dp))
                                LinearWavyProgressIndicator(progress = { r.progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                            }
                            TextButton(onClick = { graph.operations.cancel(r.id) }) { Text("Cancel") }
                        }
                    } else Button(
                        modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(20.dp),
                        onClick = {
                            error = null
                            // Validate the options first (same factory, throwaway target), then ask where to save.
                            try {
                                (w.factory ?: throw IllegalArgumentException("Not ready")).invoke(File(w.outDir, "check.pdf"), File(w.outDir), "check")
                                askSave = true
                            } catch (e: IllegalArgumentException) {
                                error = e.message
                            }
                        },
                    ) { Text(w.tool.title) }
                }
            }
        } },
    ) { padding ->
        val w = ws
        if (w == null) Column(Modifier.padding(padding).fillMaxSize()) {
            if (homeTab == 1) com.filex.app.ui.common.RecentGallery("pdf", onOpen, onLocate, onShowFolder)
            else LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(span = { GridItemSpan(2) }) { LiveCard(onLive) }
                item(span = { GridItemSpan(2) }) {
                    Surface(onClick = { homeTab = 1 }, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.PhotoLibrary, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Recent", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("PDFs you made or edited here", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.graphicsLayer { rotationZ = 180f })
                        }
                    }
                }
                val groups = PdfTool.entries.groupBy { it.category }
                item(span = { GridItemSpan(2) }) {
                    com.filex.app.ui.common.MorphTabs(
                        listOf(com.filex.app.ui.common.MorphTab<String?>(null, Icons.Rounded.GridView, "All", "${PdfTool.entries.size}")) +
                            groups.map { (cat, tools) -> com.filex.app.ui.common.MorphTab<String?>(cat, categoryIcon(cat), cat, "${tools.size}") },
                        group, { group = it }, fill = true,
                    )
                }
                groups.filterKeys { group == null || it == group }.forEach { (cat, tools) ->
                    if (group == null) item(span = { GridItemSpan(2) }) {
                        Text(cat, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 8.dp))
                    }
                    items(tools) { t -> ToolCard(t) { open(t) } }
                }
            }
        } else {
            w.Observe()
            Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!w.tool.multiInput) SingleInputCard(w) { pick = Pick.PRIMARY }
                ToolPanel(w) { pick = when (w.tool) { PdfTool.WATERMARK -> Pick.STAMP; PdfTool.INSERT_PAGES -> Pick.EXTRA; else -> Pick.MORE } }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    val w = ws
    if (w != null && askSave) SaveAsDialog(w, onBrowse = { pick = Pick.FOLDER }, onDismiss = { askSave = false }) {
        error = null
        try {
            w.nameError()?.let { throw IllegalArgumentException(it) }
            val dir = File(w.outDir)
            if (!dir.isDirectory) throw IllegalArgumentException("Save folder doesn't exist")
            val base = w.baseName().ifEmpty { w.defaultName() }
            val job = (w.factory ?: throw IllegalArgumentException("Not ready")).invoke(w.outFile(), dir, base)
            results = emptyList()
            askSave = false
            runId = graph.operations.custom(OpKind.PDF, "${w.tool.title}: ${w.primary?.name ?: base}", dir.path, origin = "pdf") {
                val made = kotlinx.coroutines.runInterruptible { PdfTools.run(job, this) } // Cancel stops it mid-job
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { results = made }
                made.filter { it.isFile }.forEach { com.filex.app.core.media.RecentEdits.add(context, it.path, "pdf") }
                touched(dir.path)
            }
            shownResult = null
        } catch (e: IllegalArgumentException) {
            error = e.message; askSave = false
        }
    }
    // Asked for, not watched: a task that ends cleanly leaves the list at once, and the result was then never shown.
    LaunchedEffect(runId) { finished = null; runId?.let { finished = graph.operations.awaitEnd(it) } }
    when (pick) {
        Pick.PRIMARY, Pick.MORE -> if (w != null) FilePickerDialog(
            fs = graph.fs, start = w.primary?.parent ?: startDir,
            extensions = if (w.tool.imageInput) imageExt else if (w.tool.textInput) textExt else setOf("pdf"),
            multiple = w.tool.multiInput && !w.replaceB,
            title = when {
                w.tool.imageInput -> "Choose images (tap in order)"; w.tool.textInput -> "Choose a text or Markdown file"
                w.tool == PdfTool.COMPARE -> if (w.replaceB) "Choose another PDF B" else "Choose the PDFs to compare"; w.tool.multiInput -> "Choose PDFs (tap in order)"; else -> "Choose a PDF"
            },
            onDismiss = { pick = null; w.replaceB = false; if (w.inputs.isEmpty()) ws = null },
            memoryKey = if (w.tool.imageInput) "pdf.images" else if (w.tool.textInput) "pdf.text" else "pdf.input",
        ) { paths ->
            val files = paths.map(::File)
            if (w.replaceB) {
                files.firstOrNull()?.let { w.inputs = w.inputs.take(1) + it; w.passwordB = "" }
                w.replaceB = false
            } else if (w.tool.multiInput) w.inputsChanged((w.inputs + files).distinct()) else w.inputsChanged(files.take(1))
            pick = null
        }
        Pick.STAMP -> if (w != null) FilePickerDialog(graph.fs, w.primary?.parent ?: startDir, imageExt, false, "Choose stamp image", onDismiss = { pick = null }, memoryKey = "pdf.stamp") {
            StampPick.image = it.firstOrNull()?.let(::File); pick = null
        }
        Pick.EXTRA -> if (w != null) FilePickerDialog(graph.fs, w.primary?.parent ?: startDir, setOf("pdf"), false, "Choose the PDF to insert", onDismiss = { pick = null }, memoryKey = "pdf.insert") {
            ExtraPdf.file = it.firstOrNull()?.let(::File); pick = null
        }
        Pick.FOLDER -> if (w != null) FolderPickerDialog(graph.fs, w.outDir, onDismiss = { pick = null }) { w.outDir = it; pick = null }
        null -> Unit
    }
}

/** The way into live editing, above the single tools. */
@Composable
private fun LiveCard(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(32.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape()).background(cs.primary), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.AutoAwesomeMotion, null, Modifier.size(30.dp), tint = cs.onPrimary) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Live editing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Everything on one screen: move pages, write, sign, black out, read", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ToolCard(t: PdfTool, onClick: () -> Unit) {
    val tone = when (t.category) {
        "Edit" -> com.filex.app.ui.common.TileTone.PRIMARY
        "Optimize" -> com.filex.app.ui.common.TileTone.TERTIARY
        "Secure" -> com.filex.app.ui.common.TileTone.SECONDARY
        else -> com.filex.app.ui.common.TileTone.NEUTRAL
    }
    com.filex.app.ui.common.ToolTile(t.title, t.subtitle, t.icon(), tone, onClick = onClick)
}

@Composable
private fun PdfResult(
    task: com.filex.app.core.ops.TaskState?, results: List<File>, context: android.content.Context,
    onShowFolder: (String) -> Unit, onDismiss: () -> Unit,
) {
    // File checks off the main thread (a split can leave a folder of hundreds of pages).
    val facts by androidx.compose.runtime.produceState<ResultFacts?>(null, results) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val first = results.firstOrNull()
            ResultFacts(
                files = results.flatMap { if (it.isDirectory) it.listFiles()?.sorted().orEmpty() else listOf(it) },
                firstIsDir = first?.isDirectory == true,
                firstIsFile = first?.isFile == true,
                firstSize = first?.takeIf { it.isFile }?.length() ?: 0L,
            )
        }
    }
    val files = facts?.files.orEmpty()
    val res = task?.let { t ->
        val failed = t.status as? TaskStatus.Failed
        when {
            failed != null -> com.filex.app.ui.common.ToolResult(t.id, false, "Failed", failed.message)
            t.status == TaskStatus.Done -> {
                val first = results.firstOrNull()
                val where = first?.let { f -> (if (facts?.firstIsDir == true) f.path else f.parent) }
                    ?.let(com.filex.app.core.fs.StorageRoots::shown)
                val size = if (facts?.firstIsFile == true && results.size == 1) com.filex.app.util.Format.size(facts?.firstSize ?: 0L) else null
                com.filex.app.ui.common.ToolResult(
                    t.id, true,
                    if (results.size == 1) "Saved ${results[0].name}" else "Saved ${files.size.takeIf { it > 0 } ?: results.size} files",
                    (listOf(listOfNotNull(size, where).joinToString(" · ")) + t.errors.distinct()).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null },
                )
            }
            else -> com.filex.app.ui.common.ToolResult(t.id, false, "Cancelled", "Nothing was saved")
        }
    }
    val locate = com.filex.app.ui.common.LocalLocate.current
    com.filex.app.ui.common.ResultStrip(res, onDismiss) { r ->
        if (!r.ok || task?.status != TaskStatus.Done) return@ResultStrip
        val single = results.singleOrNull()?.takeIf { facts?.firstIsFile == true }
        // Actions as an even grid (3 = two on top, one wide below).
        com.filex.app.ui.common.BalancedGrid(columns = 3) {
            results.firstOrNull()?.let { f ->
                com.filex.app.ui.common.GridAction("Show", {
                    when {
                        facts?.firstIsDir == true -> onShowFolder(f.path)
                        results.size == 1 && locate != null -> { onDismiss(); locate(f.path) }
                        else -> onShowFolder(f.parent ?: "/")
                    }
                }, icon = Icons.Rounded.FolderOpen)
            }
            if (single != null) com.filex.app.ui.common.GridAction("Open", { Intents.open(context, single.path) }, icon = Icons.AutoMirrored.Rounded.OpenInNew)
            if (files.isNotEmpty()) com.filex.app.ui.common.GridAction("Share", { Intents.share(context, files.map { it.path }) }, icon = Icons.Rounded.Share)
        }
    }
}

private class ResultFacts(val files: List<File>, val firstIsDir: Boolean, val firstIsFile: Boolean, val firstSize: Long)

/** Name + folder, asked after the user taps the action (not buried under the options). */
@Composable
private fun SaveAsDialog(ws: PdfWorkspace, onBrowse: () -> Unit, onDismiss: () -> Unit, onSave: () -> Unit) {
    com.filex.app.ui.common.TaskSheet("Save as", ws.tool.title, onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { OutputFields(ws, onBrowse) }
        com.filex.app.ui.common.SheetActions("Save", ws.nameError() == null, onDismiss, onSave)
    }
}
