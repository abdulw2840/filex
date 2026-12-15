package com.filex.app.ui.pdf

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
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Compress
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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
}

private enum class Pick { PRIMARY, MORE, STAMP, FOLDER }

/**
 * PDF workshop: a grid of tools; each opens a workspace with input, options and "Save as" (name + folder).
 * Jobs run as normal background tasks; the result card offers Open / Share when done.
 */
@Composable
fun PdfToolsScreen(preselected: List<String>, startDir: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    var ws by remember { mutableStateOf<PdfWorkspace?>(null) }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var runId by remember { mutableStateOf<Long?>(null) }
    var results by remember { mutableStateOf<List<File>>(emptyList()) }
    val tasks by graph.operations.tasks.collectAsState()
    val running = runId?.let { id -> tasks.firstOrNull { it.id == id } }

    fun open(tool: PdfTool) {
        val pre = preselected.map(::File).filter { f ->
            val e = f.extension.lowercase()
            if (tool.imageInput) e in imageExt else e == "pdf" || (e.isEmpty() && !tool.imageInput)
        }
        val initial = if (tool.multiInput) pre else pre.take(1)
        ws = PdfWorkspace(tool, initial, startDir)
        StampPick.image = null
        error = null; runId = null; results = emptyList()
        if (initial.isEmpty()) pick = if (tool.multiInput) Pick.MORE else Pick.PRIMARY
    }

    fun close() { if (ws != null) { ws = null; runId = null } else onClose() }
    BackHandler(onBack = ::close)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(ws?.tool?.title ?: "PDF tools", maxLines = 1)
                        Text(
                            ws?.tool?.subtitle ?: if (preselected.isNotEmpty()) "${preselected.size} file(s) selected" else "Offline, nothing leaves your phone",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                },
            )
        },
        bottomBar = { ws?.let { w ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp)) }
                    Button(
                        enabled = running?.isActive != true,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        onClick = {
                            error = null
                            try {
                                w.nameError()?.let { throw IllegalArgumentException(it) }
                                val dir = File(w.outDir)
                                if (!dir.isDirectory) throw IllegalArgumentException("Save folder doesn't exist")
                                val base = w.outName.trim().removeSuffix(".${w.tool.outputExt}")
                                val job = (w.factory ?: throw IllegalArgumentException("Not ready")).invoke(w.outFile(), dir, base)
                                results = emptyList()
                                runId = graph.operations.custom(OpKind.PDF, "${w.tool.title}: ${w.primary?.name ?: base}", dir.path) {
                                    val outs = PdfTools.run(job, this)
                                    results = outs
                                    touched(dir.path)
                                }
                            } catch (e: IllegalArgumentException) {
                                error = e.message
                            }
                        },
                    ) { Text(if (running?.isActive == true) "Working…" else w.tool.title) }
                }
            }
        } },
    ) { padding ->
        val w = ws
        if (w == null) {
            LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PdfTool.entries.groupBy { it.category }.forEach { (cat, tools) ->
                    item(span = { GridItemSpan(2) }) { Text(cat, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 6.dp)) }
                    items(tools) { t -> ToolCard(t) { open(t) } }
                }
            }
        } else {
            w.Observe()
            Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                running?.let { ResultCard(it.status, it.progress, it.currentName, it.errors, results, context) }
                if (!w.tool.multiInput) SingleInputCard(w) { pick = Pick.PRIMARY }
                ToolPanel(w) { pick = if (w.tool == PdfTool.WATERMARK) Pick.STAMP else Pick.MORE }
                OutputCard(w, onBrowse = { pick = Pick.FOLDER }, folderMode = w.folderMode)
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    val w = ws
    when (pick) {
        Pick.PRIMARY, Pick.MORE -> if (w != null) FilePickerDialog(
            fs = graph.fs, start = w.primary?.parent ?: startDir,
            extensions = if (w.tool.imageInput) imageExt else setOf("pdf"),
            multiple = w.tool.multiInput,
            title = when { w.tool.imageInput -> "Choose images (tap in order)"; w.tool.multiInput -> "Choose PDFs (tap in order)"; else -> "Choose a PDF" },
            onDismiss = { pick = null; if (w.inputs.isEmpty()) ws = null },
        ) { paths ->
            val files = paths.map(::File)
            if (w.tool.multiInput) w.inputsChanged((w.inputs + files).distinct()) else w.inputsChanged(files.take(1))
            pick = null
        }
        Pick.STAMP -> if (w != null) FilePickerDialog(graph.fs, w.primary?.parent ?: startDir, imageExt, false, "Choose stamp image", onDismiss = { pick = null }) {
            StampPick.image = it.firstOrNull()?.let(::File); pick = null
        }
        Pick.FOLDER -> if (w != null) FolderPickerDialog(graph.fs, w.outDir, onDismiss = { pick = null }) { w.outDir = it; pick = null }
        null -> Unit
    }
}

@Composable
private fun ToolCard(t: PdfTool, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (t.category) {
        "Edit" -> cs.primaryContainer to cs.onPrimaryContainer
        "Optimize" -> cs.tertiaryContainer to cs.onTertiaryContainer
        "Secure" -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.surfaceContainerHighest to cs.onSurface
    }
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth().height(124.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) { Icon(t.icon(), null, tint = fg) }
            Column {
                Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ResultCard(status: TaskStatus, progress: Float?, current: String, errors: List<String>, results: List<File>, context: android.content.Context) {
    val cs = MaterialTheme.colorScheme
    val failed = status as? TaskStatus.Failed
    Surface(shape = RoundedCornerShape(20.dp), color = if (failed != null) cs.errorContainer else cs.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                status == TaskStatus.Done -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary); Spacer(Modifier.width(8.dp))
                        Text(if (results.size == 1) "Saved ${results[0].name}" else "Saved ${results.size} files", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                    }
                    results.firstOrNull()?.parent?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
                    errors.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.error) }
                    Row {
                        val single = results.singleOrNull()?.takeIf { it.isFile }
                        if (single != null) TextButton(onClick = { Intents.open(context, single.path) }) { Text("Open") }
                        val files = results.flatMap { if (it.isDirectory) it.listFiles()?.sorted().orEmpty() else listOf(it) }
                        if (files.isNotEmpty()) TextButton(onClick = { Intents.share(context, files.map { it.path }) }) { Text("Share") }
                    }
                }
                failed != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Error, null, tint = cs.error); Spacer(Modifier.width(8.dp))
                    Text(failed.message, color = cs.onErrorContainer)
                }
                status == TaskStatus.Cancelled -> Text("Cancelled")
                else -> {
                    Text(current.ifEmpty { "Working…" }, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    LinearWavyProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
