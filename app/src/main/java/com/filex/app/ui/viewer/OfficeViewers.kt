package com.filex.app.ui.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.filex.app.core.docs.DocxHtml
import com.filex.app.core.docs.EpubBook
import com.filex.app.core.docs.PptxHtml
import com.filex.app.core.docs.XlsxReader
import com.filex.app.core.fs.PathUtils
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Which built-in viewer handles a document extension (null = none yet). */
object DocumentFormats {
    private val word = setOf("docx", "docm", "dotx", "dotm")
    private val slides = setOf("pptx", "pptm", "ppsx", "ppsm", "potx", "potm")
    private val sheets = setOf("xlsx", "xlsm", "xltx", "xltm")
    fun supports(ext: String) = ext in word || ext in slides || ext in sheets || ext == "epub"
    fun isWord(ext: String) = ext in word
    fun isSlides(ext: String) = ext in slides
    fun isSheet(ext: String) = ext in sheets
}

/** Entry point: picks the viewer for [path]. */
@Composable
fun DocumentScreen(path: String, onClose: () -> Unit) {
    val ext = PathUtils.name(path).substringAfterLast('.', "").lowercase()
    when {
        DocumentFormats.isWord(ext) -> HtmlDocumentScreen(path, onClose) { src, dir -> DocxHtml.convert(src, dir) }
        DocumentFormats.isSlides(ext) -> HtmlDocumentScreen(path, onClose) { src, dir -> PptxHtml.convert(src, dir) }
        DocumentFormats.isSheet(ext) -> SheetScreen(path, onClose)
        ext == "epub" -> EpubScreen(path, onClose)
        else -> Unsupported(path, onClose)
    }
}

// ---------------------------------------------------------------------- cache

/** Per-document render folder, reused while the file is unchanged; only the newest few are kept. */
private object DocCache {
    private const val KEEP = 8
    fun dirFor(context: Context, path: String, kind: String): File {
        val f = File(path)
        val key = MessageDigest.getInstance("SHA-1").digest("$kind|$path|${f.length()}|${f.lastModified()}".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(20)
        val root = File(context.cacheDir, "docs").apply { mkdirs() }
        val dir = File(root, key)
        if (dir.exists()) dir.setLastModified(System.currentTimeMillis())
        root.listFiles()?.filter { it != dir }?.sortedByDescending { it.lastModified() }?.drop(KEEP - 1)
            ?.forEach { runCatching { it.deleteRecursively() } }
        return dir
    }
}

// ---------------------------------------------------------------------- WebView

/** Script-free, offline WebView for rendered documents. Links: in-document anchors stay, web links open outside. */
@SuppressLint("SetJavaScriptEnabled")
private fun docWebView(context: Context, root: File, background: Int, onLocalLink: ((File, String?) -> Boolean)? = null) =
    WebView(context).apply {
        setBackgroundColor(background)
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            blockNetworkLoads = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.scheme == "file") {
                    val f = File(url.path ?: return true).canonicalFile
                    if (!f.path.startsWith(root.canonicalPath)) return true
                    return onLocalLink?.invoke(f, url.fragment) ?: false
                }
                if (url.scheme in setOf("http", "https", "mailto")) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                return true
            }
        }
    }

/** Top bar shared by the document viewers, with in-page find (works without JavaScript). */
@Composable
private fun DocTopBar(path: String, subtitle: String?, onClose: () -> Unit, web: WebView?, extra: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(web) {
        web?.setFindListener { active, count, done -> if (done) matches = (if (count == 0) 0 else active + 1) to count }
    }
    Column {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            title = {
                Column {
                    Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle ?: (PathUtils.parent(path) ?: ""), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall)
                }
            },
            actions = {
                if (web != null) IconButton(onClick = { finding = !finding; if (!finding) { web.clearMatches(); query = ""; matches = null } }) { Icon(Icons.Rounded.Search, "Find") }
                extra()
                IconButton(onClick = { Intents.open(context, path, forceChooser = true) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with") }
                IconButton(onClick = { Intents.share(context, listOf(path)) }) { Icon(Icons.Rounded.Share, "Share") }
            },
        )
        if (finding && web != null) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                query, { query = it; if (it.isEmpty()) { web.clearMatches(); matches = null } else web.findAllAsync(it) },
                singleLine = true, placeholder = { Text("Find in document") }, modifier = Modifier.weight(1f),
                supportingText = { matches?.let { (a, n) -> Text(if (n == 0) "No matches" else "$a of $n") } },
            )
            IconButton(onClick = { web.findNext(false) }, enabled = (matches?.second ?: 0) > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
            IconButton(onClick = { web.findNext(true) }, enabled = (matches?.second ?: 0) > 0) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
        }
    }
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) =
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

@Composable
private fun ErrorPane(modifier: Modifier, path: String, message: String) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Description, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
        FilledTonalButton(onClick = { Intents.open(context, path, forceChooser = true) }) { Text("Open with another app") }
    }
}

private fun failMessage(t: Throwable) = when (t) {
    is OutOfMemoryError -> "This document is too large to render on this phone."
    is java.util.zip.ZipException -> "This file is damaged or not a valid document."
    else -> t.message ?: "Couldn't open this document."
}

// ---------------------------------------------------------------------- Word / PowerPoint

@Composable
private fun HtmlDocumentScreen(path: String, onClose: () -> Unit, convert: (File, File) -> File) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val result by produceState<Result<File>?>(null, path) {
        value = withContext(Dispatchers.IO) {
            try {
                val dir = DocCache.dirFor(context, path, "html")
                val index = File(dir, "index.html")
                Result.success(if (index.isFile && index.length() > 0) index else convert(File(path), dir))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }
    var web by remember { mutableStateOf<WebView?>(null) }
    Scaffold(topBar = { DocTopBar(path, null, onClose, web) }) { pad ->
        val m = Modifier.padding(pad)
        val r = result
        when {
            r == null -> Centered(m) { Column(horizontalAlignment = Alignment.CenterHorizontally) { LoadingIndicator(); Text("Rendering…", style = MaterialTheme.typography.bodySmall) } }
            r.isFailure -> ErrorPane(m, path, failMessage(r.exceptionOrNull()!!))
            else -> {
                val index = r.getOrThrow()
                AndroidView(
                    modifier = m.fillMaxSize(),
                    factory = { ctx ->
                        docWebView(ctx, index.parentFile!!, android.graphics.Color.rgb(0xe8, 0xe8, 0xec)).also {
                            web = it
                            it.loadUrl(Uri.fromFile(index).toString())
                        }
                    },
                    onRelease = { it.destroy(); web = null },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------- Excel

@Composable
private fun SheetScreen(path: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val reader by produceState<Result<XlsxReader>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { XlsxReader(File(path)) } }
    }
    val opened = reader
    androidx.compose.runtime.DisposableEffect(opened) { onDispose { opened?.getOrNull()?.close() } }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val book = reader?.getOrNull()
    val sheet by produceState<Result<XlsxReader.Sheet>?>(null, book, tab) {
        value = null
        val b = book ?: return@produceState
        val ref = b.sheets.getOrNull(tab) ?: return@produceState
        value = withContext(Dispatchers.IO) { try { Result.success(b.read(ref)) } catch (t: Throwable) { Result.failure(t) } }
    }
    Scaffold(topBar = {
        DocTopBar(path, book?.let { "${it.sheets.size} sheet" + if (it.sheets.size == 1) "" else "s" }, onClose, null) {
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, "Filter") }
        }
    }) { pad ->
        val m = Modifier.padding(pad)
        val r = reader
        when {
            r == null -> Centered(m) { LoadingIndicator() }
            r.isFailure -> ErrorPane(m, path, failMessage(r.exceptionOrNull()!!))
            book != null && book.sheets.isEmpty() -> ErrorPane(m, path, "This workbook has no worksheets.")
            book != null -> Column(m.fillMaxSize()) {
                if (book.sheets.size > 1) PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                    book.sheets.forEachIndexed { i, s ->
                        Tab(selected = tab == i, onClick = { tab = i; query = "" }, text = { Text(s.name + if (s.hidden) " (hidden)" else "", maxLines = 1) })
                    }
                }
                val s = sheet
                when {
                    s == null -> Centered(Modifier) { LoadingIndicator() }
                    s.isFailure -> ErrorPane(Modifier, path, failMessage(s.exceptionOrNull()!!))
                    else -> {
                        val data = s.getOrThrow()
                        if (data.rows.isEmpty()) Centered(Modifier) { Text("This sheet is empty") }
                        else {
                            val rows = remember(data) { data.rows.map { it.asList() } }
                            val header = remember(data) { (0 until data.columns).map { XlsxReader.columnName(it) } }
                            TableGrid(
                                header = header, rows = rows, rowLabel = { data.rowNumbers[it].toString() }, columns = data.columns,
                                query = query, searching = searching, onQuery = { query = it },
                                summary = "${data.rows.size} rows · ${data.columns} columns", modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- EPUB

private enum class ReaderTheme(val label: String, val bg: Long, val fg: Long, val link: Long) {
    LIGHT("Light", 0xFFFFFFFF, 0xFF1B1B1F, 0xFF1A5FB4),
    SEPIA("Sepia", 0xFFF4ECD8, 0xFF433422, 0xFF8A4B08),
    DARK("Dark", 0xFF121316, 0xFFDDDDE3, 0xFF8AB4F8),
}

private fun hex(c: Long) = "#%06x".format(c and 0xFFFFFF)

@Composable
private fun EpubScreen(path: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("epub", Context.MODE_PRIVATE) }
    val bookKey = remember(path) { "pos:" + path.hashCode() }
    val result by produceState<Result<EpubBook>?>(null, path) {
        value = withContext(Dispatchers.IO) {
            try { Result.success(EpubBook.open(File(path), DocCache.dirFor(context, path, "epub"))) } catch (t: Throwable) { Result.failure(t) }
        }
    }
    var theme by remember { mutableStateOf(runCatching { ReaderTheme.valueOf(prefs.getString("theme", "LIGHT")!!) }.getOrDefault(ReaderTheme.LIGHT)) }
    var zoom by remember { mutableIntStateOf(prefs.getInt("zoom", 100)) }
    var chapter by remember { mutableIntStateOf(prefs.getInt(bookKey, 0)) }
    var fragment by remember { mutableStateOf<String?>(null) }
    var showToc by remember { mutableStateOf(false) }
    var showLook by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val book = result?.getOrNull()

    // Load the current chapter (a themed copy next to the original, so relative images/CSS still resolve).
    LaunchedEffect(web, book, chapter, theme, fragment) {
        val w = web ?: return@LaunchedEffect
        val b = book ?: return@LaunchedEffect
        val idx = chapter.coerceIn(0, b.chapters.lastIndex)
        prefs.edit().putInt(bookKey, idx).apply()
        val styled = withContext(Dispatchers.IO) { runCatching { themedCopy(b.chapters[idx], theme) }.getOrNull() } ?: b.chapters[idx]
        w.setBackgroundColor(theme.bg.toInt())
        w.loadUrl(Uri.fromFile(styled).toString() + (fragment?.let { "#$it" } ?: ""))
    }
    LaunchedEffect(web, zoom) { web?.settings?.textZoom = zoom }
    LaunchedEffect(book) { if (book != null) chapter = chapter.coerceIn(0, book.chapters.lastIndex) }

    Scaffold(
        topBar = {
            DocTopBar(path, book?.let { listOfNotNull(it.title, it.author).joinToString(" · ") }, onClose, web) {
                if (book != null) {
                    IconButton(onClick = { showToc = true }) { Icon(Icons.AutoMirrored.Rounded.List, "Contents") }
                    IconButton(onClick = { showLook = true }) { Icon(Icons.Rounded.TextFields, "Text size & theme") }
                }
            }
        },
        bottomBar = {
            if (book != null) BottomAppBar(Modifier.heightIn(max = 64.dp)) {
                IconButton(onClick = { fragment = null; chapter-- }, enabled = chapter > 0) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous chapter") }
                val title = book.toc.lastOrNull { it.chapter <= chapter }?.title
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${chapter + 1} / ${book.chapters.size}", style = MaterialTheme.typography.labelLarge)
                    if (title != null) Text(title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { fragment = null; chapter++ }, enabled = chapter < book.chapters.lastIndex) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next chapter") }
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        val r = result
        when {
            r == null -> Centered(m) { LoadingIndicator() }
            r.isFailure -> ErrorPane(m, path, failMessage(r.exceptionOrNull()!!))
            book != null -> AndroidView(
                modifier = m.fillMaxSize(),
                factory = { ctx ->
                    docWebView(ctx, book.root, theme.bg.toInt()) { file, frag ->
                        val real = File(file.parentFile, file.name.removePrefix(".filex_"))
                        val idx = book.chapterOf(real)
                        if (idx >= 0) { fragment = frag; chapter = idx; true } else false
                    }.also { web = it }
                },
                onRelease = { it.destroy(); web = null },
            )
        }
    }

    if (showToc && book != null) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = book.toc.indexOfLast { it.chapter <= chapter }.coerceAtLeast(0))
        AlertDialog(
            onDismissRequest = { showToc = false },
            title = { Text("Contents") },
            text = {
                LazyColumn(Modifier.heightIn(max = 460.dp), state = list) {
                    itemsIndexed(book.toc) { _, e ->
                        val current = e.chapter == chapter
                        Text(
                            e.title,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { fragment = e.fragment; chapter = e.chapter; showToc = false }
                                .padding(start = (12 + e.depth * 16).dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showToc = false }) { Text("Close") } },
        )
    }
    if (showLook) AlertDialog(
        onDismissRequest = { showLook = false },
        icon = { Icon(Icons.Rounded.TextFields, null) },
        title = { Text("Reading") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Text size · $zoom%", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = zoom.toFloat(), valueRange = 70f..200f, steps = 12,
                    onValueChange = { zoom = it.toInt() },
                    onValueChangeFinished = { prefs.edit().putInt("zoom", zoom).apply() },
                )
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { t ->
                        FilterChip(
                            selected = theme == t,
                            onClick = { theme = t; prefs.edit().putString("theme", t.name).apply() },
                            label = { Text(t.label) },
                            leadingIcon = { Box(Modifier.size(14.dp).clip(RoundedCornerShape(7.dp)).background(Color(t.bg)).background(Color(t.fg).copy(alpha = 0.15f))) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showLook = false }) { Text("Done") } },
    )
}

/** Writes ".filex_<name>" beside [chapter] with reader CSS injected into <head>. */
private fun themedCopy(chapter: File, theme: ReaderTheme): File {
    val src = chapter.readText()
    val css = "<style id=\"filex-reader\">html,body{background:${hex(theme.bg)} !important;color:${hex(theme.fg)} !important}" +
        "body{margin:0 auto !important;padding:18px 18px 40px !important;max-width:720px;line-height:1.6;overflow-wrap:break-word;-webkit-text-size-adjust:100%}" +
        "img,svg,video{max-width:100% !important;height:auto !important}a{color:${hex(theme.link)} !important}" +
        "pre{white-space:pre-wrap}table{max-width:100%;display:block;overflow-x:auto}" +
        (if (theme != ReaderTheme.LIGHT) "body *{color:inherit !important;background-color:transparent !important;border-color:${hex(theme.fg)}40 !important}" else "") +
        "</style><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"/>"
    val i = Regex("</head\\s*>", RegexOption.IGNORE_CASE).find(src)?.range?.first
    val out = if (i != null) src.substring(0, i) + css + src.substring(i)
    else Regex("<body[^>]*>", RegexOption.IGNORE_CASE).find(src)?.range?.last?.let { b -> src.substring(0, b + 1) + css + src.substring(b + 1) } ?: (css + src)
    return File(chapter.parentFile, ".filex_" + chapter.name).also { it.writeText(out) }
}

// ---------------------------------------------------------------------- other

@Composable
private fun Unsupported(path: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ext = PathUtils.name(path).substringAfterLast('.', "").lowercase()
    Scaffold(topBar = { DocTopBar(path, null, onClose, null) }) { pad ->
        ErrorPane(
            Modifier.padding(pad), path,
            when (ext) {
                "doc", "xls", "ppt" -> "Old binary Office files (.$ext) can't be shown by the built-in viewer yet."
                else -> ".$ext files can't be shown by the built-in viewer yet."
            },
        )
    }
}
