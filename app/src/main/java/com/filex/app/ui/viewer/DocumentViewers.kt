package com.filex.app.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.text.Csv
import com.filex.app.core.text.MarkdownChunks
import com.filex.app.core.text.TextFiles
import com.filex.app.util.Intents
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun loadText(path: String): Result<String>? {
    val fs = (LocalContext.current.applicationContext as FilexApp).graph.fs
    val r by produceState<Result<String>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { TextFiles.read(fs, path).text } }
    }
    return r
}

@Composable
private fun ViewerFrame(path: String, onClose: () -> Unit, onEdit: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable (Modifier) -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(PathUtils.parent(path) ?: "", maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    actions()
                    IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, "Edit") }
                    IconButton(onClick = { Intents.share(context, listOf(path)) }) { Icon(Icons.Rounded.Share, "Share") }
                },
            )
        },
    ) { padding -> content(Modifier.padding(padding).fillMaxSize()) }
}

@Composable
private fun Status(modifier: Modifier, res: Result<String>?, ok: @Composable (String) -> Unit) {
    when {
        res == null -> Box(modifier, contentAlignment = Alignment.Center) { LoadingIndicator() }
        res.isFailure -> Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(res.exceptionOrNull()?.message ?: "Can't open this file", color = MaterialTheme.colorScheme.error)
        }
        else -> ok(res.getOrThrow())
    }
}

/**
 * Markdown rendered natively. The file is split into blocks rendered lazily, so even
 * multi-MB documents open instantly; the source view is a lazy list of lines too.
 */
@Composable
fun MarkdownViewerScreen(path: String, onClose: () -> Unit, onEdit: () -> Unit) {
    var source by remember { mutableStateOf(false) }
    val res = loadText(path)
    ViewerFrame(path, onClose, onEdit, actions = {
        IconButton(onClick = { source = !source }) { Icon(if (source) Icons.Rounded.Visibility else Icons.Rounded.Code, if (source) "Rendered" else "Source") }
    }) { m ->
        Status(m, res) { text ->
            if (source) {
                val lines = remember(text) { text.lines() }
                SelectionContainer(m) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                        items(lines.size) { i -> Text(lines[i], fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                    }
                }
            } else {
                val chunks by produceState<List<String>?>(null, text) { value = withContext(Dispatchers.Default) { MarkdownChunks.split(text) } }
                val list = chunks
                if (list == null) Box(m, contentAlignment = Alignment.Center) { LoadingIndicator() }
                else SelectionContainer(m) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                        items(list.size) { i -> Markdown(list[i], modifier = Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

/** CSV / TSV as a scrollable grid: sticky header, row numbers, column widths from the content, filter. */
@Composable
fun TableViewerScreen(path: String, onClose: () -> Unit, onEdit: () -> Unit) {
    val res = loadText(path)
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    ViewerFrame(path, onClose, onEdit, actions = {
        IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, "Filter") }
    }) { m ->
        Status(m, res) { text ->
            val table by produceState<List<List<String>>?>(null, text) {
                value = withContext(Dispatchers.Default) { Csv.parse(text, Csv.detectDelimiter(text, PathUtils.name(path).substringAfterLast('.', "").lowercase())) }
            }
            val rows = table
            if (rows == null) { Box(m, contentAlignment = Alignment.Center) { LoadingIndicator() }; return@Status }
            if (rows.isEmpty()) { Box(m, contentAlignment = Alignment.Center) { Text("Empty file") }; return@Status }
            val cols = rows.maxOf { it.size }
            val density = LocalDensity.current
            val widths = remember(rows) {
                (0 until cols).map { c ->
                    val chars = rows.asSequence().take(300).map { it.getOrNull(c)?.length ?: 0 }.maxOrNull() ?: 0
                    (chars * 8 + 24).coerceIn(56, 320).dp
                }
            }
            val header = rows.first()
            val body = rows.drop(1)
            val shown = remember(body, query) {
                if (query.isBlank()) body.withIndex().toList()
                else body.withIndex().filter { (_, r) -> r.any { it.contains(query, ignoreCase = true) } }
            }
            val h = rememberScrollState()
            val numW = with(density) { 12.sp.toDp() } * (shown.size.toString().length + 2)
            Column(m) {
                if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Filter rows") }, modifier = Modifier.fillMaxWidth().padding(8.dp))
                Text("${body.size} rows · $cols columns" + if (query.isNotBlank()) " · ${shown.size} match" else "",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                Row(Modifier.background(MaterialTheme.colorScheme.secondaryContainer)) {
                    Cell("#", numW, bold = true)
                    Row(Modifier.horizontalScroll(h)) { (0 until cols).forEach { c -> Cell(header.getOrElse(c) { "" }, widths[c], bold = true) } }
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(shown, key = { _, r -> r.index }) { i, (idx, r) ->
                        Row(Modifier.background(if (i % 2 == 1) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface)) {
                            Cell("${idx + 1}", numW, dim = true)
                            Row(Modifier.horizontalScroll(h)) { (0 until cols).forEach { c -> Cell(r.getOrElse(c) { "" }, widths[c]) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Cell(text: String, width: androidx.compose.ui.unit.Dp, bold: Boolean = false, dim: Boolean = false) {
    Text(
        text, Modifier.width(width).padding(horizontal = 8.dp, vertical = 6.dp),
        maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}
