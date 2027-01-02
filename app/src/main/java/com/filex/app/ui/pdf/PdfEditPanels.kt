package com.filex.app.ui.pdf

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.rounded.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import com.filex.app.ui.common.FilledField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.AnnotateJob
import com.filex.app.core.pdf.BookmarkEntry
import com.filex.app.core.pdf.BookmarksJob
import com.filex.app.core.pdf.CompareJob
import com.filex.app.core.pdf.FieldKind
import com.filex.app.core.pdf.FillFormJob
import com.filex.app.core.pdf.FormField
import com.filex.app.core.pdf.HeaderFooterJob
import com.filex.app.core.pdf.InkMark
import com.filex.app.core.pdf.InsertPagesJob
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.NoteMark
import com.filex.app.core.pdf.PageSizeJob
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfEdits
import com.filex.app.core.pdf.PdfMark
import com.filex.app.core.pdf.PdfRender
import com.filex.app.core.pdf.RedactJob
import com.filex.app.core.pdf.TextToPdfJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** The second PDF for "Insert pages" (picked by the tool screen). */
object ExtraPdf { var file by mutableStateOf<File?>(null) }

private fun need(msg: String): Nothing = throw IllegalArgumentException(msg)

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SwitchRow(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onChange)
    }
}

@Composable
private fun pageField(value: String, onChange: (String) -> Unit, label: String, count: Int, modifier: Modifier = Modifier) {
    val n = value.toIntOrNull()
    FilledField(
        value, { onChange(it.filter(Char::isDigit).take(5)) }, singleLine = true,
        isError = n == null || n < 1 || (count > 0 && n > count), label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier,
    )
}

// ------------------------------------------------------------------ insert pages

@Composable
fun InsertPagesPanel(ws: PdfWorkspace, onPickPdf: () -> Unit) {
    var where by remember { mutableIntStateOf(2) }
    var after by remember { mutableStateOf("1") }
    var blank by remember { mutableIntStateOf(1) }
    val count = ws.info?.pages ?: 0
    SectionCard("Where") {
        com.filex.app.ui.common.OptionGrid(listOf(0 to "At the start", 1 to "After a page", 2 to "At the end"), where) { where = it }
        if (where == 1) pageField(after, { after = it }, if (count > 0) "After page (1-$count)" else "After page", count, Modifier.fillMaxWidth())
    }
    SectionCard("What") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Blank pages", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { blank = (blank - 1).coerceAtLeast(0) }, enabled = blank > 0) { Icon(Icons.Rounded.Remove, "Fewer") }
            Text("$blank", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { blank = (blank + 1).coerceAtMost(50) }) { Icon(Icons.Rounded.Add, "More") }
        }
        val extra = ExtraPdf.file
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(extra?.name ?: "Pages from another PDF", style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                Hint(if (extra == null) "Optional: all its pages go in after the blank ones" else "All its pages go in after the blank ones")
            }
            if (extra != null) IconButton(onClick = { ExtraPdf.file = null }) { Icon(Icons.Rounded.Close, "Don't insert this PDF") }
            FilledTonalButton(onClick = onPickPdf) { Text(if (extra == null) "Choose" else "Change") }
        }
        Hint("Blank pages take the size of the page next to them.")
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            val before = when (where) {
                0 -> 0
                2 -> count
                else -> (after.toIntOrNull() ?: need("Enter the page to insert after")).also { if (it !in 1..count) need("Page must be between 1 and $count") }
            }
            if (blank == 0 && ExtraPdf.file == null) need("Add blank pages or choose a PDF to insert")
            InsertPagesJob(f, before, blank, ExtraPdf.file, null, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ page size & margins

@Composable
fun PageSizePanel(ws: PdfWorkspace) {
    var mode by remember { mutableIntStateOf(0) }
    var top by remember { mutableFloatStateOf(0.05f) }
    var bottom by remember { mutableFloatStateOf(0.05f) }
    var left by remember { mutableFloatStateOf(0.05f) }
    var right by remember { mutableFloatStateOf(0.05f) }
    var paper by remember { mutableStateOf("A4") }
    SectionCard("Change") {
        com.filex.app.ui.common.OptionGrid(listOf(0 to "Crop margins", 1 to "Fit to paper"), mode) { mode = it }
    }
    if (mode == 0) SectionCard("Margins to cut off") {
        val bmp = pagePicture(ws.preview, 0, 700)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BoxWithConstraints(
            Modifier.fillMaxWidth(0.6f)
                .aspectRatio(bmp?.let { it.width.toFloat() / it.height } ?: 0.707f).background(Color.White),
        ) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            Canvas(Modifier.fillMaxSize()) {
                val shade = Color.Black.copy(alpha = 0.45f)
                drawRect(shade, Offset.Zero, Size(size.width, size.height * top))
                drawRect(shade, Offset(0f, size.height * (1 - bottom)), Size(size.width, size.height * bottom))
                drawRect(shade, Offset(0f, size.height * top), Size(size.width * left, size.height * (1 - top - bottom)))
                drawRect(shade, Offset(size.width * (1 - right), size.height * top), Size(size.width * right, size.height * (1 - top - bottom)))
            }
        } }
        listOf<Triple<String, Float, (Float) -> Unit>>(
            Triple("Top", top, { v -> top = v }), Triple("Bottom", bottom, { v -> bottom = v }),
            Triple("Left", left, { v -> left = v }), Triple("Right", right, { v -> right = v }),
        ).forEach { (name, v, set) ->
            Text("$name ${(v * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
            Slider(v, set, valueRange = 0f..0.3f)
        }
        TextButton(onClick = { bottom = top; left = top; right = top }) { Text("Same as top on every side") }
        Hint("The darkened part is hidden on every page. Nothing is deleted: the pages are only cropped.")
    } else SectionCard("Paper") {
        com.filex.app.ui.common.OptionGrid(listOf("A4" to "A4", "Letter" to "Letter", "A5" to "A5", "A3" to "A3"), paper) { paper = it }
        Hint("Every page is scaled to fit the paper; landscape pages go on landscape paper. Text stays selectable.")
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            PageSizeJob(req(ws), if (mode == 0) Margins(top, bottom, left, right) else null, if (mode == 1) paper else null, o, ws.password.ifEmpty { null })
        }
    }
}

@Composable
private fun pagePicture(file: File?, page: Int, width: Int): Bitmap? {
    val b by produceState<Bitmap?>(null, file, page) { value = file?.let { withContext(Dispatchers.IO) { PdfRender.thumbnail(it, page, width) } } }
    return b
}

// ------------------------------------------------------------------ headers & footers

@Composable
fun HeaderFooterPanel(ws: PdfWorkspace) {
    var header by remember { mutableStateOf("") }
    var headerAlign by remember { mutableIntStateOf(1) }
    var footer by remember { mutableStateOf("Page {n} of {total}") }
    var footerAlign by remember { mutableIntStateOf(1) }
    var size by remember { mutableFloatStateOf(10f) }
    var skipFirst by remember { mutableStateOf(false) }
    val aligns = listOf(0 to "Left", 1 to "Centre", 2 to "Right")
    SectionCard("Header") {
        FilledField(header, { header = it }, singleLine = true, label = { Text("Header (empty = none)") }, modifier = Modifier.fillMaxWidth())
        com.filex.app.ui.common.OptionGrid(aligns, headerAlign) { headerAlign = it }
    }
    SectionCard("Footer") {
        FilledField(footer, { footer = it }, singleLine = true, label = { Text("Footer (empty = none)") }, modifier = Modifier.fillMaxWidth())
        com.filex.app.ui.common.OptionGrid(aligns, footerAlign) { footerAlign = it }
    }
    SectionCard("Style") {
        Text("Size ${size.roundToInt()} pt", style = MaterialTheme.typography.labelMedium)
        Slider(size, { size = it }, valueRange = 7f..com.filex.app.core.pdf.LiveLayers.LARGEST)
        SwitchRow("Skip the first page", skipFirst) { skipFirst = it }
        Hint("{n} page number · {total} number of pages · {date} today · {file} file name")
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            if (header.isBlank() && footer.isBlank()) need("Type a header or a footer")
            HeaderFooterJob(req(ws), header, headerAlign, footer, footerAlign, size, skipFirst, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ text → PDF

@Composable
fun TextToPdfPanel(ws: PdfWorkspace) {
    var paper by remember { mutableStateOf("A4") }
    var size by remember { mutableFloatStateOf(11f) }
    SectionCard("Page") {
        com.filex.app.ui.common.OptionGrid(listOf("A4" to "A4", "Letter" to "Letter", "A5" to "A5"), paper) { paper = it }
        Text("Text size", style = MaterialTheme.typography.labelMedium)
        com.filex.app.ui.common.OptionGrid(listOf(10f to "Small", 11f to "Normal", 13f to "Large", 16f to "Larger"), size) { size = it }
        Hint("Markdown (.md) headings, lists and quotes are laid out as such; other text is kept line by line and wrapped to the page.")
    }
    SideEffect {
        ws.factory = { o, _, _ -> TextToPdfJob(ws.primary ?: need("Choose a text file first"), paper, size, o) }
    }
}

// ------------------------------------------------------------------ compare

@Composable
fun ComparePanel(ws: PdfWorkspace, onPick: () -> Unit) {
    val a = ws.inputs.getOrNull(0)
    val b = ws.inputs.getOrNull(1)
    SectionCard("PDFs to compare") {
        listOf("A" to a, "B" to b).forEach { (tag, f) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) { Text(tag) }
                Spacer(Modifier.width(12.dp))
                Text(f?.name ?: "Not chosen yet", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (b == null) FilledTonalButton(onClick = onPick) { Text(if (a == null) "Choose PDFs" else "Choose PDF B") }
            else {
                FilledTonalButton(onClick = { val pa = ws.password; ws.inputs = listOf(b, a!!); ws.password = ws.passwordB; ws.passwordB = pa }) { Text("Swap") }
                TextButton(onClick = { ws.replaceB = true; onPick() }) { Text("Change B") }
            }
        }
        val lockedB by produceState(false, b) { value = b != null && withContext(Dispatchers.IO) { runCatching { com.filex.app.core.pdf.PdfOpen.open(b).close() }.exceptionOrNull() is SecurityException } }
        if (ws.needsPassword || ws.info?.encrypted == true) PasswordField(ws.password, "Password of A") { ws.password = it }
        if (lockedB) PasswordField(ws.passwordB, "Password of B") { ws.passwordB = it }
        Hint("The report (a text file) lists, page by page, the lines that are only in A (−) or only in B (+).")
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val first = req(ws)
            CompareJob(first, ws.inputs.getOrNull(1) ?: need("Choose a second PDF to compare with"), o, ws.password.ifEmpty { null }, ws.passwordB.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ bookmarks

@Composable
fun BookmarksPanel(ws: PdfWorkspace) {
    var unread by remember { mutableStateOf<String?>(null) }
    val items = remember { mutableStateListOf<BookmarkEntry>() }
    var loaded by remember { mutableStateOf(false) }
    val count = ws.info?.pages ?: 0
    LaunchedEffect(ws.preview) {
        loaded = false; unread = null; items.clear()
        val f = ws.preview ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { PdfEdits.readBookmarks(f, null) } }
            .onSuccess { items.addAll(it); loaded = true }
            // Shown as "no bookmarks", saving would have removed the ones that are there.
            .onFailure { unread = "This PDF's bookmarks couldn't be read, so they can't be changed here" }
    }
    SectionCard("Bookmarks (${items.size})") {
        when {
            unread != null -> Hint(unread!!)
            !loaded -> Hint("Reading the bookmarks…")
            items.isEmpty() -> Hint("No bookmarks yet. Add one, or one for every page.")
        }
        items.forEachIndexed { i, e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width((e.level.coerceAtMost(4) * 14).dp))
                FilledField(e.title, { items[i] = e.copy(title = it) }, singleLine = true, label = { Text("Title") }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                // Its own text, so the box can be emptied while a new number is typed.
                var pageText by remember(i, e.page) { mutableStateOf(if (e.page < 0) "" else "${e.page + 1}") }
                pageField(pageText, { v -> pageText = v; items[i] = e.copy(page = (v.toIntOrNull() ?: 0) - 1) }, "Page", count, Modifier.width(76.dp))
            }
            Row {
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { items[i] = e.copy(level = (e.level - 1).coerceAtLeast(0)) }, enabled = e.level > 0) {
                    Icon(Icons.AutoMirrored.Rounded.FormatIndentDecrease, "Move out")
                }
                // A bookmark can go one level deeper than the one above it.
                IconButton(onClick = { items[i] = e.copy(level = e.level + 1) }, enabled = i > 0 && e.level <= items[i - 1].level) {
                    Icon(Icons.AutoMirrored.Rounded.FormatIndentIncrease, "Move in under the one above")
                }
                IconButton(onClick = {
                    items.removeAt(i)
                    // The ones under it move up a level, instead of ending up under the bookmark before it.
                    var k = i
                    while (k < items.size && items[k].level > e.level) { items[k] = items[k].let { it.copy(level = it.level - 1) }; k++ }
                }) { Icon(Icons.Rounded.Delete, "Remove") }
            }
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                val page = ((items.lastOrNull()?.page ?: -1) + 1).coerceAtMost((count - 1).coerceAtLeast(0))
                items.add(BookmarkEntry("Page ${page + 1}", page, 0))
            }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add") }
            TextButton(onClick = { items.clear(); (0 until count).forEach { items += BookmarkEntry("Page ${it + 1}", it, 0) } }) { Text("One per page") }
            if (items.isNotEmpty()) TextButton(onClick = { items.clear() }) { Text("Remove all") }
        }
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            unread?.let { need(it) }
            if (!loaded) need("Still reading the bookmarks…")
            items.firstOrNull { it.page !in 0 until count }?.let { need("\"${it.title}\" needs a page between 1 and $count") }
            BookmarksJob(f, items.toList(), o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ fill form

@Composable
fun FillFormPanel(ws: PdfWorkspace) {
    var unread by remember { mutableStateOf<String?>(null) }
    val fields = remember { mutableStateListOf<FormField>() }
    val values = remember { mutableStateMapOf<String, String>() }
    var loaded by remember { mutableStateOf(false) }
    var flatten by remember { mutableStateOf(false) }
    LaunchedEffect(ws.preview) {
        loaded = false; unread = null; fields.clear(); values.clear()
        val f = ws.preview ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { PdfEdits.readForm(f, null) } }
            .onSuccess { list -> fields.addAll(list); list.forEach { values[it.name] = it.value }; loaded = true }
            .onFailure { unread = "This PDF's form couldn't be read" }
    }
    SectionCard("Fields (${fields.size})") {
        when {
            unread != null -> Hint(unread!!)
            !loaded -> Hint("Reading the form…")
            fields.isEmpty() -> Hint("This PDF has no fields to fill. To write on a printed form, use Annotate.")
        }
        fields.forEach { f ->
            when (f.kind) {
                FieldKind.TEXT -> FilledField(
                    values[f.name] ?: "", { values[f.name] = it }, label = { Text(f.label) }, singleLine = !f.multiline,
                    minLines = if (f.multiline) 3 else 1, modifier = Modifier.fillMaxWidth(),
                )
                FieldKind.CHECK -> Row(Modifier.fillMaxWidth().clickable { values[f.name] = (values[f.name] != "true").toString() }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(values[f.name] == "true", { values[f.name] = it.toString() })
                    Text(f.label, style = MaterialTheme.typography.bodyMedium)
                }
                FieldKind.RADIO, FieldKind.CHOICE -> if (f.options.isNotEmpty()) {
                    Text(f.label, style = MaterialTheme.typography.labelMedium)
                    com.filex.app.ui.common.OptionGrid(listOf("" to "None") + f.options.map { it to it }, values[f.name]?.takeIf { it != "Off" } ?: "") { values[f.name] = it }
                }
            }
        }
    }
    if (fields.isNotEmpty()) SectionCard("When saving") {
        SwitchRow("Lock the answers in", flatten) { flatten = it }
        Hint("Locked answers look the same in every app but can't be changed later.")
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            unread?.let { need(it) }
            if (!loaded) need("Still reading the form…")
            if (fields.isEmpty()) need("This PDF has no fields to fill")
            val changed = fields.mapNotNull { fl -> values[fl.name]?.takeIf { it != fl.value }?.let { fl.name to it } }.toMap()
            if (changed.isEmpty() && !flatten) need("Fill in a field first")
            FillFormJob(f, changed, flatten, o, ws.password.ifEmpty { null })
        }
    }
}

// ------------------------------------------------------------------ page canvas (redact, annotate)

/** One page of the PDF with page arrows, and [overlay] drawn and touched on top of it (coordinates = its size). */
@Composable
private fun PageCanvas(ws: PdfWorkspace, page: Int, onPage: (Int) -> Unit, overlay: @Composable BoxWithConstraintsScope.() -> Unit) {
    val count = ws.info?.pages ?: 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPage(page - 1) }, enabled = page > 0) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous page") }
        Text("Page ${page + 1} of $count", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(onClick = { onPage(page + 1) }, enabled = page < count - 1) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next page") }
    }
    val bmp = pagePicture(ws.preview, page, 1100)
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(bmp?.let { it.width.toFloat() / it.height } ?: 0.707f)
            .clip(RoundedCornerShape(6.dp)).background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
    ) {
        bmp?.let { Image(it.asImageBitmap(), "Page ${page + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        overlay()
    }
}

/**
 * Every touch is taken at once (no slop), so drawing never scrolls the screen; [onUp] gets the points (0..1). [on]: the PDF
 * and the page that's drawn on. Another one starts anew; the same one always goes by the newest [onMove] and [onUp].
 */
@Composable
private fun Modifier.drawGesture(on: Any?, onMove: (List<Offset>) -> Unit, onUp: (List<Offset>) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    val up by rememberUpdatedState(onUp)
    return pointerInput(on) { draw({ move(it) }, { up(it) }) }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.draw(onMove: (List<Offset>) -> Unit, onUp: (List<Offset>) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val w = size.width.toFloat().coerceAtLeast(1f); val h = size.height.toFloat().coerceAtLeast(1f)
        fun norm(o: Offset) = Offset((o.x / w).coerceIn(0f, 1f), (o.y / h).coerceIn(0f, 1f))
        val pts = arrayListOf(norm(down.position))
        onMove(pts.toList())
        while (true) {
            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            ch.consume()
            if (!ch.pressed) break
            pts += norm(ch.position)
            onMove(pts.toList())
        }
        onUp(pts.toList())
    }
}

// ------------------------------------------------------------------ redact

@Composable
fun RedactPanel(ws: PdfWorkspace) {
    var terms by remember { mutableStateOf("") }
    // Another PDF starts clean: areas marked on the last one would land in the wrong places.
    var page by remember(ws.primary) { mutableIntStateOf(0) }
    val boxes = remember(ws.primary) { mutableStateMapOf<Int, List<PdfBox>>() }
    var drag by remember(ws.primary, page) { mutableStateOf<PdfBox?>(null) }
    SectionCard("Words to black out") {
        FilledField(terms, { terms = it }, label = { Text("Words or phrases, separated by commas") }, modifier = Modifier.fillMaxWidth())
        Hint("Every place they appear is blacked out: in the text, comments, form answers and bookmarks. Capitals, accents, spaces and hyphens don't matter.")
    }
    SectionCard("Areas to black out") {
        Hint("Drag on the page to cover a picture, a signature or anything else.")
        PageCanvas(ws, page, { page = it }) {
            Canvas(Modifier.fillMaxSize().drawGesture(ws.primary to page,
                onMove = { pts -> drag = box(pts.first(), pts.last()) },
                onUp = { pts ->
                    val b = box(pts.first(), pts.last())
                    drag = null
                    if (b.right - b.left > 0.01f && b.bottom - b.top > 0.005f) boxes[page] = boxes[page].orEmpty() + b
                },
            )) {
                // Placed areas look exactly as they'll be saved: solid black. The one being dragged stays see-through
                // until the finger lifts, so you can see what it will cover.
                boxes[page].orEmpty().map { it to Color.Black }.plus(listOfNotNull(drag?.let { it to Color.Black.copy(alpha = 0.55f) })).forEach { (b, c) ->
                    drawRect(c, Offset(b.left * size.width, b.top * size.height),
                        Size((b.right - b.left) * size.width, (b.bottom - b.top) * size.height))
                }
            }
        }
        Row {
            TextButton(enabled = boxes[page].orEmpty().isNotEmpty(), onClick = { boxes[page] = boxes[page].orEmpty().dropLast(1) }) {
                Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Undo")
            }
            TextButton(enabled = boxes[page].orEmpty().isNotEmpty(), onClick = { boxes.remove(page) }) { Text("Clear page") }
            Spacer(Modifier.weight(1f))
            val total = boxes.values.sumOf { it.size }
            if (total > 0) Text("$total area${if (total == 1) "" else "s"}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium)
        }
    }
    Hint("Pages with something blacked out are saved as pictures, so the hidden text is gone for good. The other pages look the same; the file's info, attachments and form fields are removed. Look the result over before you share it.")
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            val words = terms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (words.any { it.length < 2 }) need("Each word to black out needs at least 2 letters")
            if (words.isEmpty() && boxes.values.all { it.isEmpty() }) need("Type words to black out or drag over an area")
            RedactJob(f, words, boxes.toMap(), o, ws.password.ifEmpty { null })
        }
    }
}

private fun box(a: Offset, b: Offset) = PdfBox(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

// ------------------------------------------------------------------ annotate

private enum class Pen(val label: String) { PEN("Pen"), MARKER("Highlighter"), TEXT("Text") }

@Composable
fun AnnotatePanel(ws: PdfWorkspace) {
    var tool by remember { mutableStateOf(Pen.PEN) }
    var color by remember { mutableIntStateOf(0xFF1565C0.toInt()) }
    var textSize by remember { mutableFloatStateOf(0.03f) }
    var page by remember(ws.primary) { mutableIntStateOf(0) }
    val marks = remember(ws.primary) { mutableStateMapOf<Int, List<PdfMark>>() }
    var stroke by remember(ws.primary, page) { mutableStateOf<List<Offset>>(emptyList()) }
    var noteAt by remember(ws.primary, page) { mutableStateOf<Offset?>(null) }
    val palette = if (tool == Pen.MARKER) listOf(0xFFFFEB3B, 0xFF76FF03, 0xFF40C4FF, 0xFFFF80AB, 0xFFFFAB40) else listOf(0xFF000000, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32, 0xFF6A1B9A)
    SectionCard("Tool") {
        com.filex.app.ui.common.OptionGrid(Pen.entries.map { it to it.label }, tool) {
            tool = it
            color = (if (it == Pen.MARKER) 0xFFFFEB3B else 0xFF1565C0).toInt()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            palette.forEach { c ->
                val ci = c.toInt()
                Box(Modifier.size(48.dp).clip(CircleShape).clickable { color = ci }, contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color(ci))
                            .border(if (ci == color) 3.dp else 1.dp, if (ci == color) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                }
            }
        }
        if (tool == Pen.TEXT) {
            Text("Text size", style = MaterialTheme.typography.labelMedium)
            Slider(textSize, { textSize = it }, valueRange = 0.015f..0.07f)
            Hint("Tap the page where the text should start.")
        } else Hint("Draw on the page with your finger.")
    }
    SectionCard("Page") {
        PageCanvas(ws, page, { page = it }) {
            val mod = if (tool == Pen.TEXT) Modifier.pointerInput(ws.primary to page) {
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume()
                    noteAt = Offset(down.position.x / size.width, down.position.y / size.height)
                }
            } else Modifier.drawGesture(ws.primary to page,
                onMove = { stroke = it },
                onUp = { pts ->
                    stroke = emptyList()
                    val width = if (tool == Pen.MARKER) 0.025f else 0.004f
                    marks[page] = marks[page].orEmpty() + InkMark(pts.map { it.x }, pts.map { it.y }, color, width, tool == Pen.MARKER)
                },
            )
            Canvas(Modifier.fillMaxSize().then(mod)) {
                val live = if (stroke.isNotEmpty()) listOf(InkMark(stroke.map { it.x }, stroke.map { it.y }, color, if (tool == Pen.MARKER) 0.025f else 0.004f, tool == Pen.MARKER)) else emptyList()
                (marks[page].orEmpty() + live).forEach { m ->
                    when (m) {
                        is InkMark -> {
                            val path = Path().apply {
                                moveTo(m.xs[0] * size.width, m.ys[0] * size.height)
                                for (k in 1 until m.xs.size) lineTo(m.xs[k] * size.width, m.ys[k] * size.height)
                                if (m.xs.size == 1) lineTo(m.xs[0] * size.width + 0.5f, m.ys[0] * size.height + 0.5f)
                            }
                            drawPath(path, Color(m.color).copy(alpha = if (m.highlighter) 0.35f else 1f),
                                style = Stroke(m.width * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        is NoteMark -> {
                            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = m.color; textSize = m.size * size.width }
                            m.text.split('\n').forEachIndexed { k, l ->
                                drawContext.canvas.nativeCanvas.drawText(l, m.x * size.width, m.y * size.height + paint.textSize * (1f + k * 1.25f), paint)
                            }
                        }
                    }
                }
            }
        }
        Row {
            TextButton(enabled = marks[page].orEmpty().isNotEmpty(), onClick = { marks[page] = marks[page].orEmpty().dropLast(1) }) {
                Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Undo")
            }
            TextButton(enabled = marks[page].orEmpty().isNotEmpty(), onClick = { marks.remove(page) }) { Text("Clear page") }
        }
    }
    Hint("Marks are drawn into the pages, so they show in every PDF app.")
    noteAt?.let { at ->
        var text by remember(at) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { noteAt = null },
            title = { Text("Add text") },
            text = { FilledField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth(), container = MaterialTheme.colorScheme.surfaceContainerHighest) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    marks[page] = marks[page].orEmpty() + NoteMark(text.trimEnd(), at.x, at.y, color, textSize)
                    noteAt = null
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { noteAt = null }) { Text("Cancel") } },
        )
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            if (marks.values.all { it.isEmpty() }) need("Draw or write something on a page first")
            AnnotateJob(f, marks.toMap(), o, ws.password.ifEmpty { null })
        }
    }
}
