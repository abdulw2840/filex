package com.filex.app.ui.pdf.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveBookmark
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfLinkTarget
import com.filex.app.core.pdf.PdfPageLayer
import com.filex.app.core.pdf.PdfSearch
import com.filex.app.core.pdf.SheetMap
import com.filex.app.core.pdf.boxAround
import com.filex.app.core.pdf.inWidths
import com.filex.app.core.pdf.webLink
import com.filex.app.ui.common.sheetSides
import com.filex.app.ui.theme.LocalMotion
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import me.saket.telephoto.zoomable.EnabledZoomGestures
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import kotlin.math.abs
import kotlin.math.roundToInt

/** Text that's selected, on one page, from [anchor] to [focus] (either way round). */
internal data class Chosen(val page: Long, val from: PageFrom, val anchor: Int, val focus: Int) { val range get() = minOf(anchor, focus)..maxOf(anchor, focus) }

/** A place where the searched words are, in page widths. */
internal data class Found(val page: Long, val box: PdfBox)

/** What reading remembers while another view is shown. */
@Stable
internal class LiveReading {
    var finding by mutableStateOf(false)
    var query by mutableStateOf("")
    var found by mutableStateOf<List<Found>>(emptyList())
    var at by mutableIntStateOf(0)
    var searching by mutableStateOf<String?>(null)
    /** What [found] belongs to: the words, the pages with what was written on them, and how these look. */
    var looked: Triple<String, List<Any>, Int>? = null
    var night by mutableStateOf(false)
    /** Only the pages: the bars are out of the way. */
    var alone by mutableStateOf(false)
    var chosen by mutableStateOf<Chosen?>(null)
}

/**
 * The PDF to read: pages one below the other, exactly as they'd be saved. Hold a word to select text, tap links,
 * search, jump by bookmark or slider, read at night; a tap on the page clears everything else away.
 */
@Composable
internal fun LiveRead(s: LiveSession, r: LiveReading, list: LazyListState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val zoom = rememberZoomableState(ZoomSpec(maxZoomFactor = 6f))
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    /** Goes up every time everything has come to rest: pages that are zoomed in are then drawn sharply. */
    var quiet by remember { mutableIntStateOf(0) }
    var contents by remember { mutableStateOf(false) }
    BackHandler(enabled = r.chosen != null) { r.chosen = null }
    BackHandler(enabled = r.finding && r.chosen == null) { r.finding = false; r.query = "" }
    BackHandler(enabled = r.alone && r.chosen == null) { r.alone = false }

    // The page nearest to the middle of the screen; null until something is laid out. At either end of the PDF it's the
    // first or the last one: a wide page never gets to the middle there.
    val top by remember {
        derivedStateOf {
            val i = list.layoutInfo
            val mid = (i.viewportStartOffset + i.viewportEndOffset) / 2
            val at = when {
                list.canScrollBackward && !list.canScrollForward -> i.visibleItemsInfo.lastOrNull()
                list.canScrollForward && !list.canScrollBackward -> i.visibleItemsInfo.firstOrNull()
                else -> i.visibleItemsInfo.minByOrNull { x -> maxOf(x.offset - mid, mid - x.offset - x.size, 0) }
            }
            at?.key as? Long
        }
    }
    // Not on the way to a page that was asked for: what passes by then isn't meant.
    LaunchedEffect(Unit) { snapshotFlow { if (s.go == null) top else null }.collect { id -> if (id != null && id != s.current && s.doc.indexOf(id) >= 0) { s.selected = null; s.current = id } } }
    val motion = LocalMotion.current
    LaunchedEffect(s.go) {
        val g = s.go ?: return@LaunchedEffect
        val i = s.doc.indexOf(g.page)
        // A finger can stop it halfway.
        try {
            if (i >= 0) {
                val far = abs(i - (top?.let { s.doc.indexOf(it) } ?: i)) >= 6
                val down = g.at?.let { downTo(it, s.map(s.doc.pages[i]), list) } ?: 0
                // Zoomed in, it could be beside what's in view.
                if (g.at != null && zoom.contentTransformation.scale.scaleX > 1.01f) zoom.resetZoom()
                if (g.soft && motion && !far) list.animateScrollToItem(i, down) else list.scrollToItem(i, down)
            }
        } finally { if (s.go === g) s.go = null }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(zoom.contentTransformation.scale.scaleX, zoom.contentTransformation.offset, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }.collectLatest { delay(160); quiet++ }
    }

    // ---- search
    val written = remember(s.doc) { s.doc.pages.map { p -> p.from to p.marks.filterIsInstance<LiveText>() } }
    LaunchedEffect(r.query, written, s.renderer.look) {
        val q = r.query.trim()
        val all = Triple(q, written, s.renderer.look)
        // Back from another view: it's all still there.
        if (r.looked == all) return@LaunchedEffect
        // The same words on other pages than before: the match that's shown stays the one, as long as it's there.
        val old = if (r.looked?.first == q) r.found.getOrNull(r.at) else null
        r.looked = null
        if (q.length < 2) { r.at = 0; r.found = emptyList(); r.searching = null; return@LaunchedEffect }
        delay(350)
        r.searching = "Searching…"
        val out = ArrayList<Pair<Int, Found>>()
        for (src in s.sources.toList()) {
            val hits = runInterruptible(Dispatchers.IO) {
                runCatching { PdfSearch.search(src.still(src.view), q, { p, n -> r.searching = "Searching page ${p + 1} of $n…" }, { Thread.currentThread().isInterrupted }) }.getOrDefault(emptyList())
            }
            val at = s.doc.pages.withIndex().filter { (it.value.from as? PageFrom.Pdf)?.source == src.id }.groupBy { (it.value.from as PageFrom.Pdf).index }
            for (h in hits) for ((i, p) in at[h.page].orEmpty()) out += i to Found(p.id, PdfBox(h.left, h.top, h.right, h.bottom).inWidths(s.renderer.measure(p.from).ratio))
        }
        // Texts that were written here aren't in any file yet.
        val words = PdfSearch.squash(q)
        if (words.isNotEmpty()) s.doc.pages.forEachIndexed { i, p -> for (m in p.marks) if (m is LiveText && words in PdfSearch.squash(m.text)) out += i to Found(p.id, boxAround(m, textSize)) }
        val found = out.sortedBy { it.first }.map { it.second }
        r.at = found.indexOf(old).coerceAtLeast(0)
        r.found = found
        r.searching = null
        r.looked = all
        if (old == null) found.firstOrNull()?.let { s.showMatch(it) }
    }
    fun next(by: Int) { if (r.found.isNotEmpty()) { r.at = (r.at + by + r.found.size) % r.found.size; s.showMatch(r.found[r.at]) } }

    fun follow(t: PdfLinkTarget, from: PageFrom) {
        when (t) {
            is PdfLinkTarget.Page -> {
                val to = s.doc.pages.firstOrNull { it.from == PageFrom.Pdf((from as PageFrom.Pdf).source, t.index) }
                if (to != null) s.show(to.id) else s.say("The page this link goes to isn't in the document any more")
            }
            is PdfLinkTarget.Web -> {
                val uri = webLink(t.uri)?.let { android.net.Uri.parse(it) }
                if (uri == null) s.say("This kind of link can't be opened from a PDF: ${t.uri}")
                else Intents.start(context, android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addCategory(android.content.Intent.CATEGORY_BROWSABLE).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), "No app on this phone can open ${t.uri}")
            }
        }
    }
    fun withText(then: (String) -> Unit) {
        val c = r.chosen ?: return
        scope.launch { val t = s.text(c.from)?.textOf(c.range).orEmpty(); if (t.isEmpty()) s.say("Nothing selected") else then(t) }
    }

    Column(modifier.fillMaxSize()) {
        AnimatedVisibility(r.finding && !r.alone, enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                OutlinedTextField(
                    r.query, { r.query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Find in document") },
                    trailingIcon = if (r.query.isEmpty()) null else ({ IconButton(onClick = { r.query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }), shape = MaterialTheme.shapes.extraLarge,
                    supportingText = { Text(r.searching ?: if (r.query.trim().length < 2) "Type at least 2 letters" else if (r.found.isEmpty()) "No matches" else "${r.at + 1} of ${r.found.size} · page ${s.doc.indexOf(r.found[r.at].page) + 1}") },
                )
                // Beside the field, not beside the line under it.
                IconButton(onClick = { next(-1) }, enabled = r.found.isNotEmpty(), modifier = Modifier.padding(top = 4.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
                IconButton(onClick = { next(1) }, enabled = r.found.isNotEmpty(), modifier = Modifier.padding(top = 4.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = list, modifier = Modifier.fillMaxSize().onGloballyPositioned { root = it }.zoomable(zoom, EnabledZoomGestures.ZoomAndPan, onClick = { r.alone = !r.alone }),
                contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(s.doc.pages, key = { _, p -> p.id }) { i, p ->
                    ReadPage(s, r, p, i, { root }, quiet, onLink = { follow(it, p.from) })
                }
            }
            LiveNotices(s, Modifier.align(Alignment.BottomCenter).padding(bottom = if (r.chosen != null) 64.dp else 0.dp).then(if (r.alone) Modifier.navigationBarsPadding() else Modifier))
            // Everything one can do with the selected text, floating over the pages.
            if (r.chosen != null) Surface(
                shape = RoundedCornerShape(28.dp), color = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { withText { Intents.copyText(context, "PDF text", it, secret = s.fromVault); r.chosen = null } }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy") }
                    TextButton(onClick = {
                        val c = r.chosen ?: return@TextButton
                        scope.launch {
                            val l = s.text(c.from) ?: return@launch
                            val ratio = s.renderer.size(c.from).ratio
                            val boxes = l.highlight(c.range).map { it.inWidths(ratio) }
                            if (boxes.isNotEmpty()) { s.edit { it.put(c.page, LiveBand(s.id(), boxes, if (s.markStyle == BandStyle.MARK) s.markColor else 0xFFFFEB3B.toInt(), BandStyle.MARK)) }; s.say("Highlighted", "Undo") { s.undo() } }
                            r.chosen = null
                        }
                    }) { Icon(Icons.Rounded.BorderColor, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Mark") }
                    IconButton(onClick = { val c = r.chosen ?: return@IconButton; scope.launch { s.text(c.from)?.let { l -> if (l.hasText) r.chosen = c.copy(anchor = 0, focus = l.lastIndex) } } }) { Icon(Icons.Rounded.SelectAll, "Select the whole page") }
                    IconButton(onClick = { withText { t -> Intents.start(context, android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, t), null)) } }) { Icon(Icons.Rounded.Share, "Share the text") }
                    IconButton(onClick = { r.chosen = null }) { Icon(Icons.Rounded.Close, "Clear selection") }
                }
            }
        }
        AnimatedVisibility(!r.alone, enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects())) {
            Surface(color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { contents = true }) { Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, "Bookmarks") }
                    val n = s.doc.pages.size
                    var drag by remember { mutableStateOf<Float?>(null) }
                    if (n > 1) Slider(
                        drag ?: s.index.toFloat(), { drag = it; s.doc.pages.getOrNull(it.roundToInt())?.let { p -> scope.launch { list.scrollToItem(s.doc.indexOf(p.id).coerceAtLeast(0)) } } },
                        Modifier.weight(1f).semantics { contentDescription = "Page" }, valueRange = 0f..(n - 1).toFloat(), onValueChangeFinished = { drag = null },
                    ) else Spacer(Modifier.weight(1f))
                    Text("${(drag?.roundToInt() ?: s.index) + 1} / $n", Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { r.night = !r.night }) { Icon(if (r.night) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, if (r.night) "White pages" else "Dark pages") }
                }
            }
        }
    }
    if (contents) ContentsSheet(s, onDismiss = { contents = false })
}

/** Goes to the page with [f], and down to where on it the words are. */
private fun LiveSession.showMatch(f: Found) {
    val p = doc.page(f.page) ?: return
    val b = map(p).shownBox(f.box)
    show(p.id, at = b?.let { (it.top + it.bottom) / 2 } ?: 0f)
}

/** How far a page has to be pushed up so that what's [at] this part of it is in view, with something above it; 0 when all of it fits. */
private fun downTo(at: Float, map: SheetMap, list: LazyListState): Int {
    val view = list.layoutInfo.viewportSize
    val tall = view.width * map.height / map.width
    return if (tall <= view.height) 0 else (tall * at - view.height * 0.35f).roundToInt().coerceAtLeast(0)
}

/** One page to read, with its text to select and its links to tap. */
@Composable
private fun ReadPage(s: LiveSession, r: LiveReading, p: LivePage, index: Int, root: () -> LayoutCoordinates?, quiet: Int, onLink: (PdfLinkTarget) -> Unit) {
    val layer by produceState<PdfPageLayer?>(null, p.from, s.renderer.look) { value = s.text(p.from) }
    val map = s.map(p)
    val haptic = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var width by remember { mutableIntStateOf(0) }
    val picture by pagePicture(s, p, width)
    val now by rememberUpdatedState(layer)
    val link by rememberUpdatedState(onLink)
    val page by rememberUpdatedState(p)
    fun placed(w: Float) = s.map(page).let { Placed(it, w / it.width, 0f, 0f) }
    val sharp = sharpPart(s, p, quiet) {
        val c = coords?.takeIf { it.isAttached } ?: return@sharpPart null
        val area = root()?.takeIf { it.isAttached } ?: return@sharpPart null
        val a = area.localPositionOf(c, Offset.Zero); val b = area.localPositionOf(c, Offset(c.size.width.toFloat(), c.size.height.toFloat()))
        val grown = (b.x - a.x) / c.size.width.coerceAtLeast(1)
        if (grown < 1.15f) return@sharpPart null
        // The part of it that's on the screen, as a place on the page.
        val x0 = ((0f - a.x) / (b.x - a.x)).coerceIn(0f, 1f); val x1 = ((area.size.width - a.x) / (b.x - a.x)).coerceIn(0f, 1f)
        val y0 = ((0f - a.y) / (b.y - a.y)).coerceIn(0f, 1f); val y1 = ((area.size.height - a.y) / (b.y - a.y)).coerceIn(0f, 1f)
        if (x1 <= x0 || y1 <= y0) return@sharpPart null
        val at = placed(c.size.width.toFloat())
        val m = at.toPage(Offset(x0 * at.width, y0 * at.height)); val n = at.toPage(Offset(x1 * at.width, y1 * at.height))
        val ratio = at.map.ratio
        val box = PdfBox(minOf(m.x, n.x).coerceIn(0f, 1f), (minOf(m.y, n.y) / ratio).coerceIn(0f, 1f), maxOf(m.x, n.x).coerceIn(0f, 1f), (maxOf(m.y, n.y) / ratio).coerceIn(0f, 1f))
        Triple(box, ((box.right - box.left) * at.unit * grown).roundToInt().coerceIn(1, 4096), ((box.bottom - box.top) * ratio * at.unit * grown).roundToInt().coerceIn(1, 4096))
    }
    Box(Modifier.fillMaxWidth().aspectRatio(map.width / map.height).onGloballyPositioned { coords = it; width = it.size.width }.semantics { contentDescription = "Page ${index + 1}" }) {
        Canvas(Modifier.fillMaxSize()) {
            val at = placed(size.width)
            drawSheet(s, p, index, at, picture, sharp, night = r.night)
            if (s.renderer.isBroken(p.from)) note("This page can't be shown", at)
            r.found.forEachIndexed { i, f -> if (f.page == p.id) mark(at.toScreen(f.box), if (i == r.at) Color(0x99FF9800) else Color(0x66FFEB3B)) }
            val l = layer
            r.chosen?.takeIf { it.page == p.id }?.let { c -> l?.highlight(c.range)?.forEach { mark(at.toScreen(it.inWidths(at.map.ratio)), cs.primary.copy(alpha = 0.3f)) } }
        }
        Box(Modifier.fillMaxSize().pointerInput(p.id) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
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
                if (moved) return@awaitEachGesture
                val at = placed(size.width.toFloat())
                val l = now
                val lifted = up
                if (ended) {
                    if (lifted == null) return@awaitEachGesture
                    val q = at.toPage(lifted.position)
                    val to = if (r.chosen == null) l?.linkAt(q.x, q.y / at.map.ratio) else null
                    // An ordinary tap is left to the page around it: once shows or hides the bars, twice zooms.
                    if (to != null) { lifted.consume(); link(to.target) } else if (r.chosen != null) { lifted.consume(); r.chosen = null }
                    return@awaitEachGesture
                }
                val q = at.toPage(down.position)
                val i = l?.charAt(q.x, q.y / at.map.ratio, 0.05f)
                if (l == null || i == null) {
                    s.say(if (page.from !is PageFrom.Pdf || l?.hasText == false) "There's no text to select on this page: it's a picture" else if (l == null) "Still reading this page's text, try again in a moment" else return@awaitEachGesture)
                    return@awaitEachGesture
                }
                val word = l.wordAt(i)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                r.chosen = Chosen(page.id, page.from, word.first, word.last)
                down.consume()
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    c.consume()
                    if (!c.pressed) break
                    val x = at.toPage(c.position)
                    l.charAt(x.x, x.y / at.map.ratio)?.let { j -> r.chosen = Chosen(page.id, page.from, if (j < word.first) word.last else word.first, j) }
                }
            }
        })
        val l = layer
        val c = r.chosen?.takeIf { it.page == p.id }
        if (l != null && c != null && width > 0) {
            val at = placed(width.toFloat())
            val lines = l.highlight(c.range).map { it.inWidths(at.map.ratio) }
            val first = lines.firstOrNull(); val last = lines.lastOrNull()
            if (first != null && last != null) {
                // The end that isn't held stays where it is, also when the finger goes past it.
                var fixed by remember { mutableIntStateOf(0) }
                fun to(q: Offset) { at.toPage(q).let { l.charAt(it.x, it.y / at.map.ratio) }?.let { r.chosen = c.copy(anchor = fixed, focus = it) } }
                com.filex.app.ui.pdf.SelectionHandle(at.toScreen(first.left, first.bottom), cs.primary, onStart = { fixed = c.range.last }, onDrag = ::to)
                com.filex.app.ui.pdf.SelectionHandle(at.toScreen(last.right, last.bottom), cs.primary, onStart = { fixed = c.range.first }, onDrag = ::to)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.mark(b: PdfBox, c: Color) = drawRect(c, Offset(b.left, b.top), Size(b.right - b.left, b.bottom - b.top))

/** Bookmarks: jump to one, add the page that's open or remove them. */
@Composable
private fun ContentsSheet(s: LiveSession, onDismiss: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val all = s.bookmarks
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.sheetSides().padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Bookmarks", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                val has = all.any { it.page == s.current }
                TextButton(onClick = { adding = true }) { Icon(if (has) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add page ${s.index + 1}") }
            }
            if (all.isEmpty()) Hint("No bookmarks yet. Add the page you're on to find it again quickly; they're saved with the PDF.")
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(all) { b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { s.show(b.page, soft = false); onDismiss() }.padding(start = (12 + b.level.coerceAtMost(5) * 16).dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(b.title.ifBlank { "Page ${s.doc.indexOf(b.page) + 1}" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = if (b.level == 0) FontWeight.Medium else FontWeight.Normal)
                        Text("${s.doc.indexOf(b.page) + 1}", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { s.edit { it.copy(bookmarks = all - b) } }) { Icon(Icons.Rounded.Close, "Remove ${b.title}", Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
    if (adding) {
        var title by remember { mutableStateOf("Page ${s.index + 1}") }
        com.filex.app.ui.common.AlertDialog(
            onDismissRequest = { adding = false }, title = { Text("Bookmark page ${s.index + 1}") },
            text = { OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    // Kept in the order of the pages.
                    val at = all.indexOfFirst { s.doc.indexOf(it.page) > s.index }.let { if (it < 0) all.size else it }
                    val new = all.toMutableList().apply { add(at, LiveBookmark(title.trim(), s.current)) }
                    s.edit { it.copy(bookmarks = new) }
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}
