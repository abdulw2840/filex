package com.filex.app.ui.pdf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.OpKind
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.PdfTools.Tool
import com.filex.app.ui.common.FilePickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val imageExt = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")

private fun iconOf(t: Tool): ImageVector = when (t) {
    Tool.MERGE -> Icons.Rounded.CallMerge
    Tool.EXTRACT -> Icons.Rounded.ContentCut
    Tool.SPLIT -> Icons.Rounded.CallSplit
    Tool.DELETE -> Icons.Rounded.DeleteOutline
    Tool.ROTATE -> Icons.Rounded.RotateRight
    Tool.PROTECT -> Icons.Rounded.Lock
    Tool.UNLOCK -> Icons.Rounded.LockOpen
    Tool.IMAGES -> Icons.Rounded.Image
}

/**
 * PDF toolbox. Files come from [preselected] (browser selection / viewer) or the in-app picker.
 * Every job runs as a normal background task; results land next to the first input.
 */
@Composable
fun PdfToolsScreen(preselected: List<String>, startDir: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    var tool by remember { mutableStateOf<Tool?>(null) }
    var inputs by remember { mutableStateOf<List<String>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }

    fun choose(t: Tool) {
        val matching = preselected.filter { p ->
            val e = p.substringAfterLast('.', "").lowercase()
            if (t.images) e in imageExt else e == "pdf"
        }
        tool = t
        val usable = if (t.multi) matching else matching.take(1)
        if (usable.isNotEmpty() && (!t.multi || usable.size >= (if (t == Tool.MERGE) 2 else 1))) inputs = usable
        else { inputs = emptyList(); picking = true }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text("PDF tools")
                        if (preselected.isNotEmpty()) Text("${preselected.size} file(s) selected", style = MaterialTheme.typography.labelSmall)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Tool.entries.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { t -> ToolCard(t, Modifier.weight(1f)) { choose(t) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    val t = tool
    if (t != null && picking) {
        FilePickerDialog(
            fs = graph.fs, start = startDir,
            extensions = if (t.images) imageExt else setOf("pdf"),
            multiple = t.multi, title = if (t.images) "Choose images (in order)" else if (t.multi) "Choose PDFs (in order)" else "Choose a PDF",
            onDismiss = { picking = false; tool = null },
        ) { inputs = it; picking = false }
    }
    if (t != null && !picking && inputs.isNotEmpty()) {
        ToolOptionsDialog(t, inputs, onDismiss = { tool = null; inputs = emptyList() }) { pages, number, password, degrees ->
            val files = inputs.map { File(it) }
            val dir = files.first().parentFile!!
            val base = files.first().nameWithoutExtension
            val out = when (t) {
                Tool.MERGE -> PdfTools.unique(dir, "${base}_merged.pdf")
                Tool.EXTRACT -> PdfTools.unique(dir, "${base}_pages.pdf")
                Tool.DELETE -> PdfTools.unique(dir, "${base}_edited.pdf")
                Tool.ROTATE -> PdfTools.unique(dir, "${base}_rotated.pdf")
                Tool.PROTECT -> PdfTools.unique(dir, "${base}_protected.pdf")
                Tool.UNLOCK -> PdfTools.unique(dir, "${base}_unlocked.pdf")
                Tool.IMAGES -> PdfTools.unique(dir, "${base}.pdf")
                Tool.SPLIT -> dir
            }
            graph.operations.custom(OpKind.PDF, "${t.title}: ${files.first().name}", out.path) {
                val f = files.first()
                val pw = password.ifEmpty { null }
                val count = if (t == Tool.MERGE || t == Tool.IMAGES || t == Tool.PROTECT) 0 else PdfTools.pageCount(f, pw)
                when (t) {
                    Tool.MERGE -> PdfTools.merge(files, out, this)
                    Tool.EXTRACT -> PdfTools.extract(f, PdfTools.parsePages(pages, count), out, this, pw)
                    Tool.DELETE -> PdfTools.delete(f, PdfTools.parsePages(pages, count), out, this, pw)
                    Tool.ROTATE -> PdfTools.rotate(f, PdfTools.parsePages(pages, count), degrees, out, this, pw)
                    Tool.SPLIT -> PdfTools.split(f, number, dir, this, pw)
                    Tool.PROTECT -> PdfTools.protect(f, password, out, this)
                    Tool.UNLOCK -> PdfTools.unlock(f, password, out, this)
                    Tool.IMAGES -> PdfTools.imagesToPdf(files, out, this)
                }
                touched(dir.path)
            }
            tool = null; inputs = emptyList()
            onClose()
        }
    }
}

@Composable
private fun ToolCard(t: Tool, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.height(112.dp).clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHigh).clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(iconOf(t), null, tint = cs.onPrimaryContainer)
        }
        Column {
            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(t.subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Collects the few options a tool needs; validates pages against the real page count. */
@Composable
private fun ToolOptionsDialog(
    t: Tool, inputs: List<String>, onDismiss: () -> Unit,
    onRun: (pages: String, number: Int, password: String, degrees: Int) -> Unit,
) {
    var pages by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("1") }
    var password by remember { mutableStateOf("") }
    var degrees by remember { mutableStateOf(90) }
    var count by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val needsPages = t == Tool.EXTRACT || t == Tool.DELETE || t == Tool.ROTATE
    LaunchedEffect(inputs, password) {
        if (t.multi || t == Tool.PROTECT) return@LaunchedEffect
        count = withContext(Dispatchers.IO) { runCatching { PdfTools.pageCount(File(inputs.first()), password.ifEmpty { null }) }.getOrNull() }
    }
    val pageError = if (needsPages && count != null) runCatching { PdfTools.parsePages(pages, count!!); null }.getOrElse { it.message } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    inputs.joinToString("\n") { PathUtils.name(it) } + (count?.let { "  ·  $it pages" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis,
                )
                if (needsPages) OutlinedTextField(
                    pages, { pages = it }, singleLine = true, label = { Text(if (t == Tool.ROTATE) "Pages (empty = all)" else "Pages, e.g. 1-3, 5, 8-") },
                    isError = pageError != null, supportingText = { pageError?.let { Text(it) } }, modifier = Modifier.fillMaxWidth(),
                )
                if (t == Tool.SPLIT) OutlinedTextField(
                    number, { number = it.filter(Char::isDigit) }, singleLine = true, label = { Text("Pages per file") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                if (t == Tool.ROTATE) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(90, 180, 270).forEachIndexed { i, d ->
                        SegmentedButton(degrees == d, { degrees = d }, SegmentedButtonDefaults.itemShape(i, 3)) { Text("$d°") }
                    }
                }
                val wantsPassword = t == Tool.PROTECT || t == Tool.UNLOCK || (count == null && !t.multi)
                if (wantsPassword) OutlinedTextField(
                    password, { password = it }, singleLine = true,
                    label = { Text(if (t == Tool.PROTECT) "New password" else "PDF password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    (t == Tool.PROTECT || t == Tool.UNLOCK) && password.isEmpty() -> error = "Enter a password"
                    t == Tool.MERGE && inputs.size < 2 -> error = "Choose at least 2 PDFs"
                    needsPages && (count == null || pageError != null) -> error = pageError ?: "Can't read the PDF (password?)"
                    else -> onRun(pages, number.toIntOrNull()?.coerceAtLeast(1) ?: 1, password, degrees)
                }
            }) { Text("Run") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
