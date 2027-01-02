package com.filex.app.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.filex.app.ui.common.TopAppBar
import com.filex.app.ui.common.softWallpaper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.filex.app.util.Format
import com.filex.app.util.Intents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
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
        modifier = Modifier.softWallpaper(), containerColor = com.filex.app.ui.common.softWallpaperContainer(),
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(com.filex.app.core.fs.StorageRoots.shown(PathUtils.parent(path) ?: ""), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    actions()
                    com.filex.app.ui.common.MoreMenu(path, listOf(
                        com.filex.app.ui.common.MoreItem("Edit", Icons.Rounded.Edit, onEdit),
                        com.filex.app.ui.common.MoreItem("Share", Icons.Rounded.Share) { Intents.share(context, listOf(path)) },
                    ))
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

/** Headings in the sizes of the rest of the app; the library's own begin at 57 sp. */
@Composable
private fun headings() = MaterialTheme.typography.run {
    markdownTypography(
        h1 = headlineMedium.copy(fontWeight = FontWeight.Bold), h2 = headlineSmall.copy(fontWeight = FontWeight.Bold), h3 = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        h4 = titleMedium.copy(fontWeight = FontWeight.Bold), h5 = titleSmall.copy(fontWeight = FontWeight.Bold), h6 = titleSmall,
    )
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
                val linesOrNull by produceState<List<String>?>(null, text) { value = withContext(Dispatchers.Default) { text.lines() } }
                val lines = linesOrNull
                if (lines == null) Box(m, contentAlignment = Alignment.Center) { LoadingIndicator() }
                // Selection per line: one SelectionContainer around a LazyColumn loses it as rows scroll away.
                else LazyColumn(m.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                    items(lines.size) { i -> SelectionContainer { Text(lines[i], fontFamily = FontFamily.Monospace, fontSize = 13.sp) } }
                }
            } else {
                val chunks by produceState<List<String>?>(null, text) { value = withContext(Dispatchers.Default) { MarkdownChunks.split(text) } }
                val list = chunks
                if (list == null) Box(m, contentAlignment = Alignment.Center) { LoadingIndicator() }
                // Selection per block: one SelectionContainer around a LazyColumn loses it as blocks scroll away.
                else {
                    val letters = headings()
                    LazyColumn(m.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                        items(list.size) { i -> SelectionContainer { Markdown(list[i], typography = letters, modifier = Modifier.fillMaxWidth()) } }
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
            // null = still reading; empty Result failure = too big to hold as a grid (the text itself did fit).
            val table by produceState<Result<List<List<String>>>?>(null, text) {
                value = withContext(Dispatchers.Default) {
                    try { Result.success(Csv.parse(text, Csv.detectDelimiter(text, PathUtils.name(path).substringAfterLast('.', "").lowercase()))) }
                    catch (e: OutOfMemoryError) { Result.failure(e) }
                }
            }
            val parsed = table
            if (parsed == null) { Box(m, contentAlignment = Alignment.Center) { LoadingIndicator() }; return@Status }
            val rows = parsed.getOrNull()
            if (rows == null) {
                Box(m.padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("This table is too big to show as a grid on this phone. Edit, in the ⋮ menu, opens it as text.", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                return@Status
            }
            if (rows.isEmpty()) { Box(m, contentAlignment = Alignment.Center) { Text("Empty file") }; return@Status }
            val cols = rows.maxOf { it.size }
            val body = remember(rows) { rows.drop(1) }
            TableGrid(
                header = rows.first(), rows = body, rowLabel = { "${it + 1}" }, columns = cols,
                query = query, searching = searching, onQuery = { query = it }, onClose = { searching = false },
                summary = "${Format.count(body.size, "row")} · ${Format.count(cols, "column")}", modifier = m,
            )
        }
    }
}

