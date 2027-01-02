package com.filex.app.ui.viewer

import com.filex.app.ui.common.scrolls
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import com.filex.app.ui.common.TopAppBar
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
import com.filex.app.core.docs.EpubBook
import com.filex.app.core.fs.PathUtils
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Which built-in viewer handles a document extension (null = none yet). */
object DocumentFormats {
    fun supports(ext: String) = ext in WebDocumentFormats.extensions || ext == "epub"
}

/** Entry point: picks the viewer for [path]. */
@Composable
fun DocumentScreen(path: String, onClose: () -> Unit) {
    val ext = PathUtils.name(path).substringAfterLast('.', "").lowercase()
    when {
        // Word, PowerPoint, Excel (new and legacy), OpenDocument, RTF: Paperwren renderers.
        ext in WebDocumentFormats.extensions -> WebDocumentViewer(path, onClose)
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
        // A book from the vault is unpacked where the vault wipes it when it locks.
        val root = (if (com.filex.app.core.vault.Vault.isCopy(context, path)) File(context.cacheDir, com.filex.app.core.vault.Vault.VIEW + "/docs") else File(context.cacheDir, "docs")).apply { mkdirs() }
        val dir = File(root, key)
        if (dir.exists()) dir.setLastModified(System.currentTimeMillis())
        root.listFiles()?.filter { it != dir }?.sortedByDescending { it.lastModified() }?.drop(KEEP - 1)
            ?.forEach { runCatching { it.deleteRecursively() } }
        // Also by size: one unpacked book can be hundreds of MB.
        com.filex.app.util.TempFiles.trim(root, 500L * 1024 * 1024, keep = dir)
        return dir
    }
}

// ---------------------------------------------------------------------- WebView

/** True when [f] (already canonical) is [root] or lies inside it (the separator stops "/a/book" matching "/a/book2"). */
private fun inside(root: File, f: File): Boolean {
    val r = root.canonicalPath
    return f.path == r || f.path.startsWith(r + File.separator)
}

/** Script-free, offline WebView for rendered documents. Links: in-document anchors stay, web links open outside. */
@SuppressLint("SetJavaScriptEnabled")
private fun docWebView(
    context: Context, root: File, background: Int,
    /** Android ended the renderer (true = it crashed): the view is dead and must be replaced. */
    onGone: (Boolean) -> Unit,
    onLocalLink: ((File, String?) -> Boolean)? = null,
) =
    WebView(context).apply {
        // MATCH_PARENT, not AndroidView's default WRAP_CONTENT (which zeroes CSS vh units and grows the view to its content).
        layoutParams = android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(background)
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            blockNetworkLoads = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            textZoom = 100
            // Pinch to zoom in and out.
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webViewClient = object : WebViewClient() {
            // Files are only served from the unpacked book folder: a chapter can't pull in /data, other books, etc.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                val u = request.url
                if (u.scheme == "file") {
                    val allowed = runCatching { inside(root, File(u.path ?: "").canonicalFile) }.getOrDefault(false)
                    if (!allowed) return android.webkit.WebResourceResponse(
                        "text/plain", "UTF-8", 403, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)),
                    )
                } else if (u.scheme != "data" && u.scheme != "about" && u.scheme != "blob") {
                    return android.webkit.WebResourceResponse(
                        "text/plain", "UTF-8", 403, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)),
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.scheme == "file") {
                    // A damaged book can hold an address that isn't a valid path at all.
                    val f = runCatching { File(url.path ?: return true).canonicalFile }.getOrNull() ?: return true
                    if (!inside(root, f)) return true
                    return onLocalLink?.invoke(f, url.fragment) ?: false
                }
                if (url.scheme in setOf("http", "https", "mailto")) {
                    com.filex.app.util.Intents.start(context, Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                return true
            }

            // Not handled, a renderer crash (or Android taking its memory back) would close the whole app.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                onGone(detail.didCrash())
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
    fun closeFind() { finding = false; web?.clearMatches(); query = ""; matches = null }
    // Back closes the find bar first (registered after the screen's own BackHandler, so it wins).
    BackHandler(enabled = finding) { closeFind() }
    Column {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            title = {
                Column(horizontalAlignment = com.filex.app.ui.common.barSide()) {
                    Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.Ellipsis, style = com.filex.app.ui.common.barTitle())
                    Text(subtitle ?: com.filex.app.core.fs.StorageRoots.shown(PathUtils.parent(path) ?: ""), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall)
                }
            },
            actions = {
                if (web != null) IconButton(onClick = { finding = !finding; if (!finding) { web.clearMatches(); query = ""; matches = null } }) { Icon(Icons.Rounded.Search, "Find") }
                extra()
                com.filex.app.ui.common.MoreMenu(path, listOf(
                    com.filex.app.ui.common.MoreItem("Open with", Icons.AutoMirrored.Rounded.OpenInNew) { Intents.open(context, path, forceChooser = true) },
                    com.filex.app.ui.common.MoreItem("Share", Icons.Rounded.Share) { Intents.share(context, listOf(path)) },
                ))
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
            IconButton(onClick = { closeFind() }) { Icon(Icons.Rounded.Close, "Close find") }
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
    var chapter by remember { mutableIntStateOf(prefs.getInt(bookKey, 0).coerceAtLeast(0)) }
    var fragment by remember { mutableStateOf<String?>(null) }
    var showToc by remember { mutableStateOf(false) }
    var showLook by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var gone by remember { mutableStateOf<Boolean?>(null) }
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
            if (book != null) BottomAppBar {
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
            gone != null -> com.filex.app.ui.common.PageStopped(crashed = gone == true, what = "book", onReload = { gone = null }, modifier = m)
            book != null -> com.filex.app.ui.common.NeedsWebEngine(m) {
                AndroidView(
                    modifier = m.fillMaxSize(),
                    factory = { ctx ->
                        docWebView(ctx, book.root, theme.bg.toInt(), onGone = { gone = it }) { file, frag ->
                            val real = File(file.parentFile, file.name.removePrefix(".filex_"))
                            val idx = book.chapterOf(real)
                            if (idx >= 0) { fragment = frag; chapter = idx; true } else false
                        }.also { web = it }
                    },
                    onRelease = { it.destroy(); web = null },
                )
            }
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
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Text size · $zoom%", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = zoom.toFloat(), valueRange = 70f..200f, steps = 12,
                    onValueChange = { zoom = it.toInt() },
                    onValueChangeFinished = { prefs.edit().putInt("zoom", zoom).apply() },
                )
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { t ->
                        FilterChip(
                            selected = theme == t,
                            onClick = { theme = t; prefs.edit().putString("theme", t.name).apply() },
                            label = { Text(t.label) },
                            leadingIcon = { Box(Modifier.size(14.dp).clip(RoundedCornerShape(7.dp)).background(Color(t.bg)).background(Color(t.fg).copy(alpha = 0.15f)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(7.dp))) },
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
    val bytes = chapter.readBytes()
    // Honour a declared encoding (<?xml … encoding="…"?>); UTF-8 otherwise.
    val charset = Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']").find(String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1))
        ?.groupValues?.get(1)?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
    val src = String(bytes, charset)
    val css = "<style id=\"filex-reader\">html,body{background:${hex(theme.bg)} !important;color:${hex(theme.fg)} !important}" +
        "body{margin:0 auto !important;padding:18px 18px 40px !important;max-width:720px;line-height:1.6;overflow-wrap:break-word;-webkit-text-size-adjust:100%}" +
        "img,svg,video{max-width:100% !important;height:auto !important}a{color:${hex(theme.link)} !important}" +
        "pre{white-space:pre-wrap}table{max-width:100%;display:block;overflow-x:auto}" +
        // Reader layout: the book's own alignment, indents, floats and drop caps are replaced by plain, even text.
        "body *{text-align:left !important;text-indent:0 !important;float:none !important;margin-left:0 !important;margin-right:0 !important;padding-left:0 !important;padding-right:0 !important;letter-spacing:normal !important;word-spacing:normal !important}" +
        "p,li,div{line-height:1.7 !important}p{margin:0 0 1em !important}" +
        "p span,p b,p i,p em,p strong,p small,p big,p a,p sup:not([id]){font-size:inherit !important;vertical-align:baseline}" +
        "h1,h2,h3,h4,h5,h6{line-height:1.3 !important;margin:0.6em 0 0.6em !important}" +
        (if (theme != ReaderTheme.LIGHT) "body *{color:inherit !important;background-color:transparent !important;border-color:${hex(theme.fg)}40 !important}" else "") +
        "</style><meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes\"/>"
    val i = Regex("</head\\s*>", RegexOption.IGNORE_CASE).find(src)?.range?.first
    val out = if (i != null) src.substring(0, i) + css + src.substring(i)
    else Regex("<body[^>]*>", RegexOption.IGNORE_CASE).find(src)?.range?.last?.let { b -> src.substring(0, b + 1) + css + src.substring(b + 1) }
        // No <head> or <body>: go after the XML declaration / doctype, never in front of them.
        ?: Regex("\\A\\s*(<\\?xml[^>]*\\?>)?\\s*(<!DOCTYPE[^>]*>)?", RegexOption.IGNORE_CASE).find(src)!!.range.last.let { e -> src.substring(0, e + 1) + css + src.substring(e + 1) }
    return File(chapter.parentFile, ".filex_" + chapter.name).also { it.writeBytes(out.toByteArray(charset)) }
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
