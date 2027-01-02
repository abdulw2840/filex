package com.filex.app.ui.pdf

import androidx.compose.material.icons.rounded.Lock

import com.filex.app.core.pdf.PdfTools

import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import java.io.File
import com.filex.app.core.pdf.PdfLinkTarget
import com.filex.app.core.pdf.PdfPageLayer
import com.filex.app.core.pdf.PdfTextLayers
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** One PdfRenderer per open document; it isn't thread-safe, so every page render takes the lock. */
private class PdfDoc(file: File) : AutoCloseable {
    private val open = com.filex.app.core.pdf.PdfOpen.open(file)
    private val renderer = open.pdf
    /** Held while a page is open: closing waits for it, instead of pulling the file away from under it (that crashes Android's renderer). */
    private val lock = Any()
    private var closed = false
    /** By page and width: the same page is drawn anew when the phone is turned. */
    private val cache = LruCache<Pair<Int, Int>, ImageBitmap>(8)
    private inline fun <R> whileOpen(block: () -> R): R = synchronized(lock) {
        if (closed) throw kotlinx.coroutines.CancellationException("closed")
        block()
    }
    val count = renderer.pageCount
    /** Some files say a page has no size at all. */
    private fun shape(w: Int, h: Int) = (w.coerceAtLeast(1).toFloat() / h.coerceAtLeast(1)).coerceIn(0.01f, 100f)
    /**
     * width/height per page. Only the first page is read up front (big PDFs used to open every page
     * before showing anything); the rest assume the same shape until measured in the background.
     */
    val ratios = androidx.compose.runtime.mutableStateListOf<Float>().apply {
        // A first page that can't be drawn doesn't keep the others from being shown.
        val first = if (count > 0) runCatching { renderer.openPage(0).use { shape(it.width, it.height) } }.getOrDefault(0.7f) else 0.7f
        repeat(count) { add(first) }
    }

    /** Measures the remaining pages a few at a time, letting page renders go first. */
    suspend fun measureAll() {
        for (i in 1 until count) {
            val r = withContext(Dispatchers.IO) { whileOpen { runCatching { renderer.openPage(i).use { shape(it.width, it.height) } }.getOrNull() } }
            if (r != null && r != ratios[i]) ratios[i] = r
            kotlinx.coroutines.yield()
        }
    }

    suspend fun render(index: Int, widthPx: Int): ImageBitmap {
        cache.get(index to widthPx)?.let { return it }
        val (bmp, ratio) = withContext(Dispatchers.IO) {
            whileOpen {
                renderer.openPage(index).use { page ->
                    val (w, h) = com.filex.app.core.pdf.PdfRender.fit(page.width, page.height, widthPx.coerceIn(200, 2400))
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(AColor.WHITE) }
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp.asImageBitmap() to shape(page.width, page.height)
                }
            }
        }
        cache.put(index to widthPx, bmp)
        if (ratios[index] != ratio) ratios[index] = ratio
        return bmp
    }

    /** Can wait for a page being drawn, so it's done in the background. */
    override fun close() {
        Thread({
            synchronized(lock) {
                if (closed) return@synchronized
                closed = true
                runCatching { open.close() }
            }
        }, "pdf-close").start()
    }
}

/** The document, and the decrypted copy it was opened from when filex had to make one (null: the PDF itself, never to be deleted). */
private fun openCopy(pdf: File, password: String?): Pair<File?, PdfDoc> {
    val c = PdfTools.decryptedCopy(pdf, password)
    val copy = c.takeIf { it != pdf }
    try {
        return copy to PdfDoc(c)
    } catch (e: Throwable) {
        // A readable copy of a protected PDF isn't left lying around.
        copy?.delete()
        throw e
    }
}

/** Another PDF starts anew: nothing of the last one stays. */
@Composable
fun PdfViewerScreen(path: String, onClose: () -> Unit, onLive: (page: Int) -> Unit = {}, onTools: () -> Unit) =
    androidx.compose.runtime.key(path) { Viewer(path, onClose, onLive, onTools) }

@Composable
private fun Viewer(path: String, onClose: () -> Unit, onLive: (page: Int) -> Unit, onTools: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    var doc by remember { mutableStateOf<PdfDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf(false) }
    var pwError by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    /** Decrypted temp copy for password-protected files (PdfRenderer can't take a password). */
    var plainCopy by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(path) {
        try {
            doc = withContext(Dispatchers.IO) { PdfDoc(File(path)) }
        } catch (e: SecurityException) {
            // Encrypted. Many PDFs only restrict printing/copying and open with an empty password: try that silently.
            val quiet = withContext(Dispatchers.IO) {
                runCatching { openCopy(File(path), null) }
            }
            quiet.onSuccess { (c, d) -> plainCopy = c; doc = d }.onFailure { locked = true }
        } catch (e: Throwable) {
            error = "Can't open PDF: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    // Highlights, comments and form answers: Android's renderer leaves them out, so the pages come from a copy that has
    // them on it, as soon as it's made.
    var fullCopy by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect
        if (fullCopy != null) return@LaunchedEffect
        val from = plainCopy ?: File(path)
        val copy = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { com.filex.app.core.pdf.PdfShow.copy(from) } ?: return@LaunchedEffect
        val full = if (coroutineContext[kotlinx.coroutines.Job]?.isActive == false) null else runCatching { PdfDoc(copy) }.getOrNull()
        if (full == null || full.count != d.count) { full?.close(); copy.delete(); return@LaunchedEffect }
        fullCopy = copy; doc = full
        d.close()
    }
    DisposableEffect(Unit) { onDispose { doc?.close(); plainCopy?.delete(); fullCopy?.delete() } }
    // Text and links of the pages, for selecting, copying and tapping links.
    val layers = remember(doc) { doc?.let { PdfTextLayers(fullCopy ?: plainCopy ?: File(path)) } }
    DisposableEffect(layers) { onDispose { layers?.close() } }
    var selection by remember { mutableStateOf<TextSelection?>(null) }
    BackHandler(enabled = selection != null) { selection = null }
    // The copy with comments on it counts its letters in its own way.
    LaunchedEffect(layers) { selection = null }
    fun unlock(pw: String) {
        checking = true; pwError = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { openCopy(File(path), pw) }
            }
            checking = false
            r.onSuccess { (copy, d) ->
                plainCopy?.takeIf { it != copy }?.delete()
                plainCopy = copy; doc?.close(); doc = d; locked = false
            }
                .onFailure { pwError = if (it is PdfTools.WrongPassword) "Wrong password" else (it.message ?: "Can't open") }
        }
    }
    if (locked) PdfPasswordDialog(PathUtils.name(path), pwError, checking, onDismiss = onClose, onSubmit = ::unlock)
    val list = rememberLazyListState()
    val page by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
    // ---- Find in document
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<com.filex.app.core.pdf.PdfHit>>(emptyList()) }
    var current by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = finding && selection == null) { finding = false; query = "" }
    /** To the page, and down to where on it the words are. */
    suspend fun showHit(h: com.filex.app.core.pdf.PdfHit) {
        val view = list.layoutInfo.viewportSize
        val tall = view.width / (doc?.ratios?.getOrNull(h.page) ?: 0.7f)
        list.animateScrollToItem(h.page, if (tall <= view.height) 0 else (tall * h.top - view.height * 0.35f).roundToInt().coerceAtLeast(0))
    }
    LaunchedEffect(query, doc) {
        hits = emptyList(); current = 0
        if (query.trim().length < 2 || doc == null) { searching = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(400)
        val src = fullCopy ?: plainCopy ?: File(path)
        searching = "Searching…"
        hits = runCatching {
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                com.filex.app.core.pdf.PdfSearch.search(src, query, { p, n -> searching = "Searching page ${p + 1} of $n…" }, { Thread.currentThread().isInterrupted })
            }
        }.getOrDefault(emptyList())
        searching = null
        hits.firstOrNull()?.let { showHit(it) }
    }
    /** A tapped link: web links open in the browser, links inside the document jump to their page. */
    fun openLink(t: PdfLinkTarget) {
        when (t) {
            is PdfLinkTarget.Page -> scope.launch { list.animateScrollToItem(t.index.coerceIn(0, ((doc?.count ?: 1) - 1).coerceAtLeast(0))) }
            is PdfLinkTarget.Web -> {
                val raw = t.uri
                val uri = com.filex.app.core.pdf.webLink(raw)?.let { android.net.Uri.parse(it) }
                if (uri != null) {
                    Intents.start(
                        context,
                        android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        "No app on this phone can open $raw",
                    )
                } else Intents.toast(context, "This kind of link can't be opened from a PDF: $raw")
            }
        }
    }
    fun withSelectedText(then: (String) -> Unit) {
        val sel = selection ?: return
        scope.launch {
            val t = layers?.get(sel.page)?.textOf(sel.range).orEmpty()
            if (t.isEmpty()) Intents.toast(context, "Nothing selected") else then(t)
        }
    }

    fun go(delta: Int) {
        if (hits.isEmpty()) return
        current = (current + delta + hits.size) % hits.size
        val h = hits[current]
        scope.launch { showHit(h) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column(horizontalAlignment = com.filex.app.ui.common.barSide()) {
                        Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = com.filex.app.ui.common.barTitle())
                        doc?.takeIf { it.count > 0 }?.let { Text("Page $page of ${it.count}", style = MaterialTheme.typography.labelSmall) }
                    }
                },
                actions = {
                    IconButton(onClick = { finding = !finding; if (!finding) query = "" }) { Icon(Icons.Rounded.Search, "Find in document") }
                    com.filex.app.ui.common.MoreMenu(path, listOf(
                        com.filex.app.ui.common.MoreItem("Live editing", Icons.Rounded.AutoAwesomeMotion) { onLive(list.firstVisibleItemIndex) },
                        com.filex.app.ui.common.MoreItem("PDF tools", Icons.Rounded.Build, onTools),
                        com.filex.app.ui.common.MoreItem("Share", Icons.Rounded.Share) { Intents.share(context, listOf(path)) },
                        com.filex.app.ui.common.MoreItem("Open with", Icons.AutoMirrored.Rounded.OpenInNew) { Intents.open(context, path, forceChooser = true) },
                    ))
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
        if (finding) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                query, { query = it }, singleLine = true, placeholder = { Text("Find in document") },
                shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.weight(1f),
                trailingIcon = if (query.isEmpty()) null else ({ IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { go(1) }),
                supportingText = {
                    Text(searching ?: if (query.trim().length < 2) "Type at least 2 letters" else if (hits.isEmpty()) "No matches" else "${current + 1} of ${hits.size} · page ${hits[current].page + 1}")
                },
            )
            IconButton(onClick = { go(-1) }, enabled = hits.isNotEmpty()) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
            IconButton(onClick = { go(1) }, enabled = hits.isNotEmpty()) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            val d = doc
            when {
                error != null -> Text(error!!, Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.error)
                d == null -> LoadingIndicator(Modifier.align(Alignment.Center))
                d.count == 0 -> Text("This PDF has no pages", Modifier.align(Alignment.Center).padding(24.dp))
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    LaunchedEffect(d) { d.measureAll() }
                    val widthPx = with(LocalDensity.current) { maxWidth.toPx() * 1.5f }.toInt()
                    // Pinch-zoom the whole document; scrolling passes through when not zoomed.
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().zoomable(rememberZoomableState()),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(d.count) { i ->
                            var broken by remember(d, i) { mutableStateOf(false) }
                            val bmp by produceState<ImageBitmap?>(null, d, i, widthPx) {
                                try { value = d.render(i, widthPx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { broken = true }
                            }
                            Box(Modifier.fillMaxWidth().aspectRatio(d.ratios[i]).background(Color.White)) {
                                bmp?.let { Image(it, "Page ${i + 1}", Modifier.fillMaxSize()) }
                                if (broken) Text("This page can't be shown", Modifier.align(Alignment.Center), color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
                                PageText(
                                    index = i, layers = layers, selection = selection,
                                    onSelect = { selection = it }, onLink = ::openLink,
                                    onNoText = { Intents.toast(context, it) },
                                )
                                val onPage = hits.withIndex().filter { it.value.page == i }
                                if (onPage.isNotEmpty()) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                    onPage.forEach { (idx, h) ->
                                        drawRect(
                                            if (idx == current) Color(0x99FF9800) else Color(0x66FFEB3B),
                                            androidx.compose.ui.geometry.Offset(h.left * size.width, h.top * size.height),
                                            androidx.compose.ui.geometry.Size((h.right - h.left) * size.width, (h.bottom - h.top) * size.height),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Copy / select page / share, floating over the pages while text is selected.
            if (selection != null) Surface(
                shape = RoundedCornerShape(28.dp), color = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh, shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            ) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { withSelectedText { Intents.copyText(context, "PDF text", it, secret = com.filex.app.core.vault.Vault.isCopy(context, path)); selection = null } }) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp)); Text("Copy")
                    }
                    TextButton(onClick = {
                        val sel = selection ?: return@TextButton
                        scope.launch { layers?.get(sel.page)?.let { l -> if (l.hasText) selection = TextSelection(sel.page, 0, l.lastIndex) } }
                    }) { Icon(Icons.Rounded.SelectAll, null, Modifier.size(18.dp)); androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp)); Text("Select page") }
                    IconButton(onClick = {
                        withSelectedText { t ->
                            Intents.start(context, android.content.Intent.createChooser(
                                android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, t), null,
                            ))
                        }
                    }) { Icon(Icons.Rounded.Share, "Share text") }
                    IconButton(onClick = { selection = null }) { Icon(Icons.Rounded.Close, "Clear selection") }
                }
            }
        }
        }
    }
}

/** Text selected on one page, from [anchor] to [focus] (either way round). */
private data class TextSelection(val page: Int, val anchor: Int, val focus: Int) {
    val range get() = minOf(anchor, focus)..maxOf(anchor, focus)
}

/**
 * The page's text and links over its picture: hold a word to select it (keep holding and drag to select more, or
 * drag the handles afterwards), tap a link to follow it. Taps elsewhere and pinch-zoom pass through to the page.
 */
@Composable
private fun PageText(
    index: Int,
    layers: PdfTextLayers?,
    selection: TextSelection?,
    onSelect: (TextSelection?) -> Unit,
    onLink: (PdfLinkTarget) -> Unit,
    onNoText: (String) -> Unit,
) {
    val layer by produceState<PdfPageLayer?>(null, layers, index) { value = layers?.get(index) }
    val sel = selection?.takeIf { it.page == index }
    val now by rememberUpdatedState(layer)
    val selNow by rememberUpdatedState(selection)
    val haptic = LocalHapticFeedback.current
    val tint = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val l = layer
        if (sel != null && l != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            l.highlight(sel.range).forEach { b ->
                drawRect(tint.copy(alpha = 0.3f), Offset(b.left * size.width, b.top * size.height),
                    androidx.compose.ui.geometry.Size((b.right - b.left) * size.width, (b.bottom - b.top) * size.height))
            }
        }
        Box(Modifier.fillMaxSize().pointerInput(index) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                var moved = false
                var up: PointerInputChange? = null
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.size > 1) { moved = true; break }
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) { up = c; break }
                        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) { moved = true; break }
                    }
                    true
                } ?: false
                val page = now
                val tap = up
                when {
                    // Scrolling or zooming: not ours.
                    moved -> Unit
                    ended && tap != null -> {
                        if (selNow != null) { tap.consume(); onSelect(null) }
                        else page?.linkAt(tap.position.x / w, tap.position.y / h)?.let { link -> tap.consume(); onLink(link.target) }
                    }
                    ended -> Unit
                    page == null -> onNoText("Still reading this page's text, try again in a moment")
                    !page.hasText -> onNoText("This page has no text to select: it's a picture (a scan or a photo)")
                    else -> {
                        val at = page.charAt(down.position.x / w, down.position.y / h, maxDistance = 0.05f) ?: return@awaitEachGesture
                        val word = page.wordAt(at)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(TextSelection(index, word.first, word.last))
                        down.consume()
                        // Still holding: the selection follows the finger.
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            c.consume()
                            if (!c.pressed) break
                            page.charAt(c.position.x / w, c.position.y / h)?.let { j ->
                                onSelect(TextSelection(index, if (j < word.first) word.last else word.first, j))
                            }
                        }
                    }
                }
            }
        })
        // Handles to change the selection after letting go.
        if (sel != null && l != null) {
            val lines = l.highlight(sel.range)
            val first = lines.firstOrNull()
            val last = lines.lastOrNull()
            val wPx = constraints.maxWidth.toFloat()
            val hPx = constraints.maxHeight.toFloat()
            if (first != null && last != null) {
                // The end that isn't held stays where it is, also when the finger goes past it.
                var fixed by remember { mutableIntStateOf(0) }
                fun to(p: Offset) { l.charAt(p.x / wPx, p.y / hPx)?.let { j -> onSelect(TextSelection(index, fixed, j)) } }
                SelectionHandle(Offset(first.left * wPx, first.bottom * hPx), tint, onStart = { fixed = sel.range.last }, onDrag = ::to)
                SelectionHandle(Offset(last.right * wPx, last.bottom * hPx), tint, onStart = { fixed = sel.range.first }, onDrag = ::to)
            }
        }
    }
}

/** A round drag handle hanging below [at] (a corner of the selection); [onDrag] gets the line the finger points at. */
@Composable
internal fun SelectionHandle(at: Offset, color: Color, onStart: () -> Unit, onDrag: (Offset) -> Unit) {
    val density = LocalDensity.current
    val half = with(density) { 24.dp.toPx() }
    val above = with(density) { 25.dp.toPx() }
    val origin by rememberUpdatedState(Offset(at.x - half, at.y))
    val drag by rememberUpdatedState(onDrag)
    val start by rememberUpdatedState(onStart)
    Box(
        Modifier.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }.size(48.dp)
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { start() }) { change, _ ->
                    change.consume()
                    // The finger is below the text it's moving: aim a little above it.
                    val p = origin + change.position
                    drag(Offset(p.x, p.y - above))
                }
            },
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            drawLine(color, Offset(size.width / 2, 0f), Offset(size.width / 2, 12.6.dp.toPx()), strokeWidth = 2.dp.toPx())
            drawCircle(color, radius = 9.4.dp.toPx(), center = Offset(size.width / 2, 19.8.dp.toPx()))
        }
    }
}

@Composable
internal fun PdfPasswordDialog(name: String, error: String?, checking: Boolean, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    // What was wrong with the last one says nothing about what's typed now.
    var typed by remember(error, checking) { mutableStateOf(false) }
    val wrong = error.takeIf { !typed }
    com.filex.app.ui.common.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(androidx.compose.material.icons.Icons.Rounded.Lock, null) },
        title = { Text("Password required") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("\"$name\" is protected. Enter its password to open it.", style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(
                    pw, { pw = it; typed = true }, singleLine = true, label = { Text("Password") }, isError = wrong != null,
                    supportingText = wrong?.let { { Text(it) } },
                    visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    trailingIcon = { androidx.compose.material3.TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (pw.isNotEmpty() && !checking) onSubmit(pw) }),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(enabled = pw.isNotEmpty() && !checking, onClick = { onSubmit(pw) }) { Text(if (checking) "Checking…" else "Open") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
