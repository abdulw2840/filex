package com.filex.app.ui.pdf

import androidx.compose.material.icons.rounded.Lock

import com.filex.app.core.pdf.PdfTools

import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import java.io.File

/** One PdfRenderer per open document; it isn't thread-safe, so every page render takes the lock. */
private class PdfDoc(file: File) : AutoCloseable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val lock = Mutex()
    private val cache = LruCache<Int, ImageBitmap>(8)
    val count = renderer.pageCount
    /**
     * width/height per page. Only the first page is read up front (big PDFs used to open every page
     * before showing anything); the rest assume the same shape until measured in the background.
     */
    val ratios = androidx.compose.runtime.mutableStateListOf<Float>().apply {
        val first = if (count > 0) renderer.openPage(0).use { it.width.toFloat() / it.height.coerceAtLeast(1) } else 0.7f
        repeat(count) { add(first) }
    }

    /** Measures the remaining pages a few at a time, letting page renders go first. */
    suspend fun measureAll() {
        for (i in 1 until count) {
            val r = lock.withLock { withContext(Dispatchers.IO) { runCatching { renderer.openPage(i).use { it.width.toFloat() / it.height.coerceAtLeast(1) } }.getOrNull() } }
            if (r != null && r != ratios[i]) ratios[i] = r
            kotlinx.coroutines.yield()
        }
    }

    suspend fun render(index: Int, widthPx: Int): ImageBitmap = cache.get(index) ?: lock.withLock {
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val w = widthPx.coerceIn(200, 2400)
                val h = (w / (page.width.toFloat() / page.height)).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(AColor.WHITE) }
                (page.width.toFloat() / page.height.coerceAtLeast(1)).let { r -> if (ratios[index] != r) ratios[index] = r }
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp.asImageBitmap().also { cache.put(index, it) }
            }
        }
    }

    override fun close() { runCatching { renderer.close() }; runCatching { fd.close() } }
}

@Composable
fun PdfViewerScreen(path: String, onClose: () -> Unit, onTools: () -> Unit) {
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
                runCatching { PdfTools.decryptedCopy(File(path), null).let { c -> c to PdfDoc(c) } }
            }
            quiet.onSuccess { (c, d) -> plainCopy = c; doc = d }.onFailure { locked = true }
        } catch (e: Throwable) {
            error = "Can't open PDF: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    DisposableEffect(Unit) { onDispose { doc?.close(); plainCopy?.delete() } }
    fun unlock(pw: String) {
        checking = true; pwError = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val copy = PdfTools.decryptedCopy(File(path), pw)
                    copy to PdfDoc(copy)
                }
            }
            checking = false
            r.onSuccess { (copy, d) -> plainCopy = copy; doc = d; locked = false }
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
    LaunchedEffect(query, doc) {
        hits = emptyList(); current = 0
        if (query.trim().length < 2 || doc == null) { searching = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(400)
        val src = plainCopy ?: File(path)
        searching = "Searching…"
        hits = runCatching {
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                com.filex.app.core.pdf.PdfSearch.search(src, query, { p, n -> searching = "Searching page ${p + 1} of $n…" }, { Thread.currentThread().isInterrupted })
            }
        }.getOrDefault(emptyList())
        searching = null
        hits.firstOrNull()?.let { list.animateScrollToItem(it.page) }
    }
    fun go(delta: Int) {
        if (hits.isEmpty()) return
        current = (current + delta + hits.size) % hits.size
        scope.launch { list.animateScrollToItem(hits[current].page) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleMedium)
                        doc?.let { Text("Page $page of ${it.count}", style = MaterialTheme.typography.labelSmall) }
                    }
                },
                actions = {
                    IconButton(onClick = { finding = !finding; if (!finding) query = "" }) { Icon(Icons.Rounded.Search, "Find in document") }
                    com.filex.app.ui.common.MoreMenu(path, listOf(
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
                            val bmp by produceState<ImageBitmap?>(null, d, i) { value = runCatching { d.render(i, widthPx) }.getOrNull() }
                            Box(Modifier.fillMaxWidth().aspectRatio(d.ratios[i]).background(Color.White)) {
                                bmp?.let { Image(it, "Page ${i + 1}", Modifier.fillMaxSize()) }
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
        }
        }
    }
}

@Composable
private fun PdfPasswordDialog(name: String, error: String?, checking: Boolean, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(androidx.compose.material.icons.Icons.Rounded.Lock, null) },
        title = { Text("Password required") },
        text = {
            Column {
                Text("\"$name\" is protected. Enter its password to open it.", style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(
                    pw, { pw = it }, singleLine = true, label = { Text("Password") }, isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    trailingIcon = { androidx.compose.material3.TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (pw.isNotEmpty()) onSubmit(pw) }),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(enabled = pw.isNotEmpty() && !checking, onClick = { onSubmit(pw) }) { Text(if (checking) "Checking…" else "Open") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
