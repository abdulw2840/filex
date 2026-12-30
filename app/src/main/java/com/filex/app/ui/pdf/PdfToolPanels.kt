package com.filex.app.ui.pdf

import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material3.AssistChip
import androidx.compose.runtime.key
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import sh.calvin.reorderable.ReorderableColumn
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfTool
import com.filex.app.core.pdf.PdfTools
import com.filex.app.util.Format
import java.io.File

/** Options for each tool. Every panel registers a job factory on the workspace. */
@Composable
fun ToolPanel(ws: PdfWorkspace, onPickMore: () -> Unit) {
    when (ws.tool) {
        PdfTool.MERGE -> MergePanel(ws, onPickMore)
        PdfTool.SPLIT -> SplitPanel(ws)
        PdfTool.ORGANIZE -> OrganizePanel(ws)
        PdfTool.SIGN -> SignPanel(ws)
        PdfTool.WATERMARK -> WatermarkPanel(ws, onPickMore)
        PdfTool.PAGE_NUMBERS -> PageNumbersPanel(ws)
        PdfTool.COMPRESS -> RasterizePanel(ws, grayscale = false)
        PdfTool.GRAYSCALE -> RasterizePanel(ws, grayscale = true)
        PdfTool.PROTECT -> ProtectPanel(ws)
        PdfTool.UNLOCK -> SimplePanel(ws, "Enter the PDF's current password above; the saved copy opens without one.") { o, _, _ ->
            val src = req(ws) // throws "Still reading…" until the PDF's info is loaded
            if (ws.password.isEmpty() && ws.info?.encrypted != true) throw IllegalArgumentException("This PDF isn't password-protected")
            PdfJob.Unlock(src, o, ws.password.ifEmpty { null })
        }
        PdfTool.METADATA -> MetadataPanel(ws)
        PdfTool.PDF_TO_IMAGES -> ToImagesPanel(ws)
        PdfTool.IMAGES_TO_PDF -> ImagesPanel(ws, onPickMore)
        PdfTool.PDF_TO_TEXT -> SimplePanel(ws, "Extracts the text layer. Scanned PDFs (photos of pages) have no text to extract.") { o, _, _ ->
            PdfJob.ToText(req(ws), o, ws.password.ifEmpty { null })
        }
        PdfTool.EXTRACT_IMAGES -> SimplePanel(ws, "Saves every picture inside the PDF into a new folder, once each. Photos come out exactly as stored; see-through pictures and those in printing colours as PNG.") { _, dir, base ->
            PdfJob.ExtractImages(req(ws), dir, base, ws.password.ifEmpty { null })
        }
        PdfTool.PAGES_PER_SHEET -> PagesPerSheetPanel(ws)
        PdfTool.INSERT_PAGES -> InsertPagesPanel(ws, onPickMore)
        PdfTool.PAGE_SIZE -> PageSizePanel(ws)
        PdfTool.HEADER_FOOTER -> HeaderFooterPanel(ws)
        PdfTool.ANNOTATE -> AnnotatePanel(ws)
        PdfTool.FILL_FORM -> FillFormPanel(ws)
        PdfTool.BOOKMARKS -> BookmarksPanel(ws)
        PdfTool.REDACT -> RedactPanel(ws)
        PdfTool.COMPARE -> ComparePanel(ws, onPickMore)
        PdfTool.TEXT_TO_PDF -> TextToPdfPanel(ws)
    }
}

internal fun req(ws: PdfWorkspace): File {
    val f = ws.primary ?: throw IllegalArgumentException("Choose a PDF first")
    if (ws.info == null) throw IllegalArgumentException(ws.infoError ?: "Still reading the PDF…")
    return f
}

/** Page position picker shared by page numbers and watermark: a dot per spot, the chosen one named. */
@Composable
internal fun AnchorPicker(value: Anchor, onPick: (Anchor) -> Unit) = com.filex.app.ui.common.PositionPicker(
    mapOf(
        (0 to 0) to Anchor.TOP_LEFT, (1 to 0) to Anchor.TOP_CENTER, (2 to 0) to Anchor.TOP_RIGHT,
        (1 to 1) to Anchor.CENTER,
        (0 to 2) to Anchor.BOTTOM_LEFT, (1 to 2) to Anchor.BOTTOM_CENTER, (2 to 2) to Anchor.BOTTOM_RIGHT,
    ),
    value, { it.label }, onPick,
)

@Composable
internal fun Chips(content: @Composable () -> Unit) =
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }

@Composable
private fun SimplePanel(ws: PdfWorkspace, note: String, factory: (File, File, String) -> PdfJob) {
    SideEffect { ws.factory = factory }
    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
}

// ------------------------------------------------------------------ merge / images list

@Composable
private fun FileListCard(ws: PdfWorkspace, title: String, images: Boolean, onAdd: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    SectionCard("$title (${ws.inputs.size})") {
        if (ws.inputs.size > 1) com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction("Sort by name", { ws.inputs = ws.inputs.sortedWith(compareBy(com.filex.app.core.fs.NaturalOrder) { it.name }) }, icon = Icons.Rounded.SortByAlpha)
            com.filex.app.ui.common.GridAction("Reverse", { ws.inputs = ws.inputs.reversed() }, icon = Icons.Rounded.SwapVert)
        }
        ReorderableColumn(
            list = ws.inputs,
            onSettle = { from, to -> ws.inputs = ws.inputs.toMutableList().apply { add(to, removeAt(from)) } },
            onMove = { haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { i, f, dragging ->
            key(f.path) {
                ReorderableItem {
                    val elevation by animateDpAsState(if (dragging) 8.dp else 0.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "lift")
                    Surface(shape = RoundedCornerShape(14.dp), shadowElevation = elevation,
                        color = if (dragging) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.DragIndicator, "Drag to reorder", Modifier.draggableHandle().size(48.dp).padding(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            if (images) AsyncImage(f, null, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            else Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                // Size read off the main thread.
                                val bytes by androidx.compose.runtime.produceState(-1L, f) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.length() } }
                                Text(if (bytes >= 0) Format.size(bytes) else " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { ws.inputs = ws.inputs.toMutableList().apply { remove(f) } }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    }
                }
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            androidx.compose.material3.FilledTonalButton(onClick = onAdd, modifier = Modifier.height(48.dp)) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text(if (images) "Add images" else "Add PDFs")
            }
        }
    }
}

@Composable
private fun MergePanel(ws: PdfWorkspace, onAdd: () -> Unit) {
    FileListCard(ws, "PDFs, in order", images = false, onAdd = onAdd)
    SideEffect { ws.factory = { o, _, _ -> PdfJob.Merge(ws.inputs.toList(), o) } }
}

@Composable
private fun ImagesPanel(ws: PdfWorkspace, onAdd: () -> Unit) {
    var size by remember { mutableStateOf("Fit") }
    var margin by remember { mutableStateOf(0f) }
    FileListCard(ws, "Images, one per page", images = true, onAdd = onAdd)
    SectionCard("Page") {
        com.filex.app.ui.common.OptionGrid(listOf("Fit" to "Fit to image", "A4" to "A4", "Letter" to "Letter"), size) { size = it }
        Text("Margin: ${margin.toInt()} pt", style = MaterialTheme.typography.labelMedium)
        Slider(margin, { margin = it }, valueRange = 0f..72f, steps = 7)
    }
    SideEffect { ws.factory = { o, _, _ -> PdfJob.FromImages(ws.inputs.toList(), size, margin.toInt(), o) } }
}

// ------------------------------------------------------------------ split

@Composable
private fun SplitPanel(ws: PdfWorkspace) {
    var ranges by remember { mutableStateOf(true) }
    var spec by remember { mutableStateOf("") }
    var every by remember { mutableStateOf("1") }
    val count = ws.info?.pages
    SectionCard("Split") {
        com.filex.app.ui.common.OptionGrid(listOf(true to "Page ranges → one PDF", false to "Every N pages → many PDFs"), ranges) { ranges = it; ws.folderMode = !it }
        if (ranges) {
            val err = if (count != null && spec.isNotBlank()) runCatching { PdfTools.parsePages(spec, count); null }.getOrElse { it.message } else null
            OutlinedTextField(spec, { spec = it }, singleLine = true, label = { Text("Pages, e.g. 1-3, 5, 8-") }, isError = err != null,
                supportingText = { Text(err ?: count?.let { "Document has ${com.filex.app.util.Format.count(it, "page")}" } ?: "") }, modifier = Modifier.fillMaxWidth())
        } else {
            OutlinedTextField(every, { every = it.filter(Char::isDigit).take(4) }, singleLine = true, label = { Text("Pages per file") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { val n = every.toIntOrNull(); if (count != null && n != null && n > 0) Text("Makes ${(count + n - 1) / n} files") }, modifier = Modifier.fillMaxWidth())
        }
    }
    SideEffect {
        ws.factory = { o, dir, base ->
            val f = req(ws)
            if (ranges) {
                if (spec.isBlank()) throw IllegalArgumentException("Enter the pages to keep")
                PdfJob.Extract(f, spec, o, ws.password.ifEmpty { null })
            } else PdfJob.SplitEvery(f, every.toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("Enter pages per file"), dir, base, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ organize

@Composable
private fun OrganizePanel(ws: PdfWorkspace) {
    val order = remember(ws.preview) { mutableStateListOf<Int>() }
    val rot = remember(ws.preview) { mutableStateMapOf<Int, Int>() }
    LaunchedEffect(ws.info, ws.preview) { val n = ws.info?.pages ?: 0; if (order.isEmpty() && n > 0) order.addAll(0 until n) }
    val total = ws.info?.pages ?: 0
    val haptic = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    val reorder = rememberReorderableLazyGridState(gridState) { from, to ->
        order.add(to.index, order.removeAt(from.index))
        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    SectionCard("Pages (${order.size} of $total)") {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Icon(Icons.Rounded.DragIndicator, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            Text("Hold a page, then drag it to a new spot", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction("Reverse", { order.reverse() }, icon = Icons.Rounded.SwapVert)
            com.filex.app.ui.common.GridAction("Rotate all", { order.forEach { rot[it] = ((rot[it] ?: 0) + 90) % 360 } }, icon = Icons.AutoMirrored.Rounded.RotateRight)
            com.filex.app.ui.common.GridAction("Reset", { order.clear(); order.addAll(0 until total); rot.clear() }, icon = Icons.Rounded.RestartAlt)
        }
        LazyVerticalGrid(
            GridCells.Adaptive(104.dp), state = gridState,
            modifier = Modifier.fillMaxWidth().height(560.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(order, key = { _, p -> p }) { pos, orig ->
                ReorderableItem(reorder, key = orig) { dragging ->
                    val elevation by animateDpAsState(if (dragging) 10.dp else 0.dp, com.filex.app.ui.theme.motionFastSpatial(), label = "lift")
                    Surface(
                        shape = RoundedCornerShape(14.dp), shadowElevation = elevation,
                        color = if (dragging) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.longPressDraggableHandle(onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }),
                    ) {
                        Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box {
                                Thumb(ws.preview, orig, 92.dp, 124.dp, rot[orig] ?: 0)
                                Text("${pos + 1}", Modifier.align(Alignment.TopStart).padding(3.dp).clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.primary).padding(horizontal = 5.dp),
                                    color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                            Text("p. ${orig + 1}" + ((rot[orig] ?: 0).takeIf { it != 0 }?.let { " · $it°" } ?: ""), style = MaterialTheme.typography.labelSmall)
                            Row {
                                IconButton(onClick = { rot[orig] = ((rot[orig] ?: 0) + 90) % 360 }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.RotateRight, "Rotate", Modifier.size(20.dp)) }
                                IconButton(enabled = order.size > 1, onClick = { order.remove(orig) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, "Delete", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    SideEffect { ws.factory = { o, _, _ -> PdfJob.Organize(req(ws), order.toList(), rot.toMap(), o, ws.password.ifEmpty { null }) } }
}

// ------------------------------------------------------------------ page numbers

@Composable
private fun PageNumbersPanel(ws: PdfWorkspace) {
    var format by remember { mutableStateOf("{n} / {total}") }
    var anchor by remember { mutableStateOf(Anchor.BOTTOM_CENTER) }
    var size by remember { mutableStateOf(11f) }
    var skipFirst by remember { mutableStateOf(false) }
    SectionCard("Format") {
        com.filex.app.ui.common.OptionGrid(listOf("{n}", "{n} / {total}", "Page {n} of {total}", "- {n} -").map { it to it.replace("{n}", "3").replace("{total}", "12") }, format) { format = it }
        OutlinedTextField(format, { format = it }, singleLine = true, label = { Text("Custom ({n} = page, {total} = count)") }, modifier = Modifier.fillMaxWidth())
        Text("Position", style = MaterialTheme.typography.labelMedium)
        AnchorPicker(anchor) { anchor = it }
        Text("Size: ${size.toInt()} pt", style = MaterialTheme.typography.labelMedium)
        Slider(size, { size = it }, valueRange = 7f..com.filex.app.core.pdf.LiveLayers.LARGEST)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Skip the first page (cover)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(skipFirst, { skipFirst = it })
        }
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            if (!format.contains("{n}")) throw IllegalArgumentException("The format needs {n}")
            PdfJob.PageNumbers(req(ws), format, anchor, size, skipFirst, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ compress / grayscale

@Composable
private fun RasterizePanel(ws: PdfWorkspace, grayscale: Boolean) {
    var preset by remember { mutableStateOf(if (grayscale) CompressPreset.HIGH else CompressPreset.BALANCED) }
    // Compress: keep the text (only pictures shrink) or flatten every page into a picture (smallest).
    var keepText by remember { mutableStateOf(true) }
    val primary = ws.primary
    val originalSize by androidx.compose.runtime.produceState<Long?>(null, primary) {
        value = primary?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { it.length() } }
    }
    if (!grayscale) SectionCard("Method") {
        listOf(true to "Keep text (recommended)", false to "Flatten pages (smallest)").forEach { (v, label) ->
            Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).selectable(keepText == v, role = androidx.compose.ui.semantics.Role.RadioButton) { keepText = v }, verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(keepText == v, null, Modifier.padding(horizontal = 12.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    SectionCard(if (grayscale) "Quality" else "Compression") {
        CompressPreset.entries.forEach { p ->
            Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).selectable(preset == p, role = androidx.compose.ui.semantics.Role.RadioButton) { preset = p }, verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(preset == p, null, Modifier.padding(horizontal = 12.dp))
                Text(p.label, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(
            (if (!grayscale && keepText) "Text, links and fonts stay as they are; only the pictures inside are made smaller."
            else "Pages are re-rendered as images, so text is no longer selectable in the result.") +
                (originalSize?.let { "\nOriginal size: ${Format.size(it)}" } ?: ""),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            if (!grayscale && keepText) PdfJob.SmartCompress(req(ws), preset, o, ws.password.ifEmpty { null })
            else PdfJob.Rasterize(req(ws), preset, grayscale, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ pages per sheet

@Composable
private fun PagesPerSheetPanel(ws: PdfWorkspace) {
    var per by remember { mutableStateOf(2) }
    SectionCard("Layout") {
        com.filex.app.ui.common.OptionGrid(listOf(2 to "2 per sheet", 4 to "4 per sheet"), per) { per = it }
        val pages = ws.info?.pages
        Text(
            (if (per == 2) "Two pages side by side on a turned sheet." else "Four pages in a grid.") +
                (pages?.let { "\n${com.filex.app.util.Format.count(it, "page")} → ${com.filex.app.util.Format.count((it + per - 1) / per, "sheet")}" } ?: "") + "\nText stays selectable.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SideEffect { ws.factory = { o, _, _ -> PdfJob.PagesPerSheet(req(ws), per, o, ws.password.ifEmpty { null }) } }
}

// ------------------------------------------------------------------ protect

@Composable
private fun ProtectPanel(ws: PdfWorkspace) {
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var print by remember { mutableStateOf(true) }
    var copy by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    SectionCard("New password") {
        PasswordField(pw, "Password to open", next = true) { pw = it }
        PasswordField(confirm, "Repeat password", next = true) { confirm = it }
        if (confirm.isNotEmpty() && confirm != pw) Text("Passwords don't match", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        PasswordField(owner, "Owner password (optional, for permissions)") { owner = it }
        listOf(Triple("Allow printing", print) { v: Boolean -> print = v }, Triple("Allow copying text", copy) { v: Boolean -> copy = v }, Triple("Allow editing", edit) { v: Boolean -> edit = v })
            .forEach { (label, value, set) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Switch(value, set)
                }
            }
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            if (pw.isEmpty()) throw IllegalArgumentException("Enter a password")
            if (pw != confirm) throw IllegalArgumentException("Passwords don't match")
            PdfJob.Protect(req(ws), pw, owner, print, copy, edit, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ metadata

@Composable
private fun MetadataPanel(ws: PdfWorkspace) {
    var title by remember(ws.info) { mutableStateOf(ws.info?.title.orEmpty()) }
    var author by remember(ws.info) { mutableStateOf(ws.info?.author.orEmpty()) }
    var subject by remember(ws.info) { mutableStateOf(ws.info?.subject.orEmpty()) }
    var keywords by remember(ws.info) { mutableStateOf(ws.info?.keywords.orEmpty()) }
    SectionCard("Document properties") {
        OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(author, { author = it }, singleLine = true, label = { Text("Author") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(subject, { subject = it }, singleLine = true, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(keywords, { keywords = it }, singleLine = true, label = { Text("Keywords") }, modifier = Modifier.fillMaxWidth())
        Text("Saving also rewrites the file, which repairs many slightly broken PDFs.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SideEffect { ws.factory = { o, _, _ -> PdfJob.Metadata(req(ws), title, author, subject, keywords, o, ws.password.ifEmpty { null }) } }
}

// ------------------------------------------------------------------ PDF -> images

@Composable
private fun ToImagesPanel(ws: PdfWorkspace) {
    var dpi by remember { mutableStateOf(150) }
    var jpeg by remember { mutableStateOf(false) }
    var zip by remember { mutableStateOf(false) }
    var pages by remember { mutableStateOf("") }
    SectionCard("Images") {
        Text("Quality", style = MaterialTheme.typography.labelMedium)
        com.filex.app.ui.common.OptionGrid(listOf(96 to "Small", 150 to "Standard", 220 to "High", 300 to "Print"), dpi) { dpi = it }
        Text("Format", style = MaterialTheme.typography.labelMedium)
        com.filex.app.ui.common.OptionGrid(listOf(false to "PNG (sharpest)", true to "JPG (smaller)"), jpeg) { jpeg = it }
        Text("Save as", style = MaterialTheme.typography.labelMedium)
        com.filex.app.ui.common.OptionGrid(listOf(false to "Folder of images", true to "One ZIP file"), zip) { zip = it; ws.folderMode = !it; ws.ext = if (it) "zip" else "" }
        val count = ws.info?.pages
        val err = if (count != null && pages.isNotBlank()) runCatching { PdfTools.parsePages(pages, count); null }.getOrElse { it.message } else null
        OutlinedTextField(pages, { pages = it }, singleLine = true, label = { Text("Pages (empty = all)") }, isError = err != null,
            supportingText = { Text(err ?: count?.let { "Document has ${com.filex.app.util.Format.count(it, "page")}" } ?: "") }, modifier = Modifier.fillMaxWidth())
    }
    SideEffect { ws.factory = { _, dir, base -> PdfJob.ToImages(req(ws), dpi, jpeg, zip, pages, dir, base, ws.password.ifEmpty { null }) } }
}
