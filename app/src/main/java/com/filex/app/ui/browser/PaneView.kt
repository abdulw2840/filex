package com.filex.app.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.filex.app.ui.common.pane
import com.filex.app.ui.common.softTop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.common.fadesAtEnds
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.fs.StorageRoots

@Composable
fun PaneView(
    controller: PaneController,
    state: PaneState,
    isActive: Boolean,
    dual: Boolean,
    thumbnails: Boolean,
    onActivate: () -> Unit,
    onOpen: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    /** A server folder that failed to open: log in again (a failed login is otherwise remembered for a few seconds). */
    onReconnect: (String) -> Unit = {},
    /** ...or give up on it: back to this phone. */
    onLeaveServer: (String) -> Unit = {},
    /** The list of servers is empty: add one. */
    onAddServer: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val highlight = dual && isActive
    val activate by rememberUpdatedState(onActivate)
    Column(
        modifier
            .background(
                when {
                    // The pane that's in use is a pane of glass; the other one lies open.
                    com.filex.app.ui.theme.LocalLook.current.glass -> if (highlight) cs.surfaceContainerLowest else Color.Transparent
                    // The inactive pane keeps a light scrim too, so its text stays readable over the picture.
                    com.filex.app.ui.common.WallpaperState.on -> cs.surface.copy(alpha = if (highlight) 0.3f else 0.12f)
                    highlight || !dual -> cs.surface
                    else -> cs.surfaceContainerLow
                },
            )
            // Observe (not consume) the first touch anywhere in the pane to make it active.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    activate()
                }
            },
    ) {
        PathBar(state.path, isActive && dual) { controller.navigate(it) }

        val waiting = state.loading && state.items.isEmpty() && state.error == null
        // Opening a folder glides its list in from the right, going back up from the left (once it has loaded).
        // With two panes there is no room at the side: a list would come out of the divider, over the other pane. There it
        // grows into place instead (opening) or settles back (going up). Either way it's never drawn outside its pane.
        val motion = com.filex.app.ui.theme.LocalMotion.current
        var shownPath by remember { mutableStateOf(state.path) }
        var direction by remember { mutableStateOf(1f) }
        // Expressive springs from the theme: the list moves on a spatial spring (it settles with a hint of overshoot)
        // and fades in on an effects spring.
        val scheme = MaterialTheme.motionScheme
        val shift = remember { androidx.compose.animation.core.Animatable(0f) }  // 1 = one step to the side, 0 = in place
        val shown = remember { androidx.compose.animation.core.Animatable(1f) }
        val pending = motion && !waiting && state.path != shownPath
        LaunchedEffect(state.path, waiting) {
            if (waiting || state.path == shownPath) return@LaunchedEffect
            direction = if (state.path.startsWith(shownPath.trimEnd('/') + "/")) 1f else -1f
            shownPath = state.path
            if (motion) {
                shift.snapTo(1f); shown.snapTo(0f)
                kotlinx.coroutines.coroutineScope {
                    launch { shift.animateTo(0f, scheme.defaultSpatialSpec()) }
                    launch { shown.animateTo(1f, scheme.defaultEffectsSpec()) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().graphicsLayer {
            alpha = 0.25f + 0.75f * (if (pending) 0f else shown.value)
            val away = if (pending) 1f else shift.value
            if (dual) { val s = 1f - 0.05f * away * direction; scaleX = s; scaleY = s }
            else translationX = away * direction * 56.dp.toPx()
        }) {
            // Most folders list in a few ms: only show a spinner if loading is actually slow.
            var showSpinner by remember { mutableStateOf(false) }
            LaunchedEffect(waiting) {
                showSpinner = false
                if (waiting) { delay(350); showSpinner = true }
            }
            when {
                waiting -> if (showSpinner) LoadingIndicator(Modifier.align(Alignment.Center))
                // Pull down to refresh; the indicator also shows for the Refresh button.
                else -> com.filex.app.ui.common.FxPullToRefresh(
                    isRefreshing = state.refreshing,
                    onRefresh = { controller.userRefresh() },
                    modifier = Modifier.fillMaxSize(),
                ) { FileList(controller, state, dual, thumbnails, onOpen, onReconnect, onLeaveServer, onAddServer) }
            }
        }
    }
}

@Composable
private fun FileList(
    controller: PaneController,
    state: PaneState,
    dual: Boolean,
    thumbnails: Boolean,
    onOpen: (FileItem) -> Unit,
    onReconnect: (String) -> Unit,
    onLeaveServer: (String) -> Unit,
    onAddServer: () -> Unit,
) {
    val path = state.path
    val listState = remember(path) {
        val m = controller.scrollMemory[path]
        LazyListState(m?.first ?: 0, m?.second ?: 0)
    }
    DisposableEffect(path) {
        onDispose {
            controller.scrollMemory[path] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }
    // The list of servers is a top level of its own (its parent "/" is the phone's root, not where it came from).
    val parent = if (RemotePaths.isServerList(path)) null else PathUtils.parent(path)
    // "Show in folder": bring the highlighted item to about a third of the way down.
    val target = state.highlight
    var scrolledTo by remember(path) { mutableStateOf<String?>(null) }
    LaunchedEffect(target, state.items) {
        if (target == null) { scrolledTo = null; return@LaunchedEffect }
        if (scrolledTo == target) return@LaunchedEffect  // already scrolled once for this target
        val i = state.items.indexOfFirst { it.path == target }
        if (i >= 0) {
            scrolledTo = target
            val row = i + (if (parent != null) 1 else 0)
            listState.scrollToItem((row - 3).coerceAtLeast(0))
        }
    }
    // The letters that matched the search are highlighted on each row (worked out only for rows on screen).
    val motion = com.filex.app.ui.theme.LocalMotion.current
    val scheme = MaterialTheme.motionScheme
    val matcher = remember(state.filter, state.fuzzy) {
        state.filter.trim().takeIf { it.isNotEmpty() }?.let { com.filex.app.core.search.NameMatcher.compile(it, state.fuzzy) }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val time = timeFits(maxWidth, dual)
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().softTop(listState), contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp + com.filex.app.ui.common.LocalTrayRoom.current)) {
        if (parent != null) {
            item(key = "..") { UpRow(dual) { controller.up() } }  // stays put in selection mode (no list jump)
        }
        if (state.error != null || state.items.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    error = state.error,
                    filtered = state.filter.isNotBlank(),
                    servers = RemotePaths.isServerList(path),
                    onReconnect = if (state.error != null && RemotePaths.split(path) != null) ({ onReconnect(path) }) else null,
                    onLeave = { onLeaveServer(path) },
                    onAddServer = onAddServer,
                )
            }
        }
        items(state.items, key = { it.path }, contentType = { if (it.isDirectory) 0 else 1 }) { item ->
            val selected = item.path in state.selection
            // Deleted, moved or re-sorted rows slide out of the way instead of jumping.
            Box(if (motion) Modifier.animateItem(fadeInSpec = null, placementSpec = scheme.defaultSpatialSpec(), fadeOutSpec = scheme.fastEffectsSpec()) else Modifier) {
            FileRow(
                item = item,
                selected = selected,
                compact = dual,
                thumbnails = thumbnails,
                // Asked when it's tapped: rows don't have to be drawn again whenever anything about the pane changes.
                onClick = { if (controller.state.value.selectionMode) controller.toggleSelect(item) else onOpen(item) },
                onLongClick = { controller.toggleSelect(item) },
                highlighted = item.path == state.highlight,
                location = if (state.deep) (PathUtils.parent(item.path) ?: "").removePrefix(state.path).trimStart('/').ifEmpty { "this folder" } else null,
                matched = matcher?.let { m -> remember(item.name, m) { m.positions(item.name) } },
                time = time,
            )
            }
        }
    }
    }
}

@Composable
private fun UpRow(dual: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (dual) Modifier else Modifier.padding(horizontal = 4.dp, vertical = 1.dp).clip(MaterialTheme.shapes.medium))
            .clickable(onClick = onClick)
            .padding(horizontal = if (dual) 6.dp else 10.dp, vertical = if (dual) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(if (dual) 34.dp else 42.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.ArrowUpward, "Up", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.width(if (dual) 8.dp else 12.dp))
        Text("..", style = if (dual) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EmptyState(error: String?, filtered: Boolean, servers: Boolean = false, onReconnect: (() -> Unit)? = null, onLeave: () -> Unit = {}, onAddServer: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (onReconnect != null) Icons.Rounded.LinkOff else if (error != null) Icons.Rounded.Lock else Icons.Rounded.FolderOff, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp),
        )
        Text(
            error ?: if (filtered) "No matches" else if (servers) "No servers yet. Add a computer, NAS or web host to browse it like a folder." else "Empty folder",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onReconnect != null) androidx.compose.material3.FilledTonalButton(onClick = onReconnect) { Text("Connect again") }
        if (onReconnect != null) androidx.compose.material3.TextButton(onClick = onLeave) { Text("Back to this phone") }
        if (servers && error == null && !filtered) androidx.compose.material3.FilledTonalButton(onClick = onAddServer) { Text("Add a server") }
    }
}

private data class Crumb(val label: String, val path: String)

/** Where copies of files from servers sit in filex's cache: …/cache/server/<download>/<n>/. */
private val serverCopy = Regex("^/data/(?:user/\\d+|data)/[^/]+/cache/" + com.filex.app.ui.browser.SERVER_CACHE + "/\\d+/\\d+/")

private fun crumbs(path: String): List<Crumb> {
    val internal = StorageRoots.internal
    val out = ArrayList<Crumb>()
    // Servers › NAS › home › me
    if (RemotePaths.isInside(path)) {
        out += Crumb("Servers", RemotePaths.ROOT)
        val (id, remote) = RemotePaths.split(path) ?: return out
        var acc = RemotePaths.ROOT + "/" + id
        out += Crumb(RemotePaths.label(id), acc)
        remote.split('/').filter { it.isNotEmpty() }.forEach { acc = "$acc/$it"; out += Crumb(it, acc) }
        return out
    }
    // An archive from a server, opened from its downloaded copy: the trail starts at the archive, not in filex's cache.
    serverCopy.find(path)?.let { m ->
        var acc = m.value.trimEnd('/')
        path.removePrefix(m.value).split('/').filter { it.isNotEmpty() }.forEachIndexed { i, seg ->
            acc = "$acc/$seg"
            out += Crumb(if (i == 0) seg.removeSuffix("!") else seg, acc)
        }
        if (out.isNotEmpty()) return out
    }
    val rest: String
    if (PathUtils.isSameOrInside(path, internal)) {
        out += Crumb("Internal", internal)
        rest = path.removePrefix(internal)
        var acc = internal
        rest.split('/').filter { it.isNotEmpty() }.forEach { acc = "$acc/$it"; out += Crumb(it, acc) }
    } else if (StorageRoots.driveOf(path) != null) {
        // A USB drive or SD card: from its name on, not from where Android keeps it (/mnt/media_rw/…).
        val (root, name) = StorageRoots.driveOf(path)!!
        out += Crumb(name, root)
        var acc = root
        path.removePrefix(root).split('/').filter { it.isNotEmpty() }.forEach { acc = "$acc/$it"; out += Crumb(it, acc) }
    } else {
        out += Crumb("/", "/")
        var acc = ""
        path.split('/').filter { it.isNotEmpty() }.forEach { acc = "$acc/$it"; out += Crumb(it, acc) }
    }
    return out
}

@Composable
private fun PathBar(path: String, isActive: Boolean, onNavigate: (String) -> Unit) {
    val list = remember(path) { crumbs(path) }
    val state = rememberLazyListState()
    LaunchedEffect(path) { state.scrollToItem((list.size - 1).coerceAtLeast(0)) }
    val cs = MaterialTheme.colorScheme
    // Under a top bar that floats, a strip from edge to edge would spoil it: the path is a pill of its own there, in both panes.
    val floats = com.filex.app.ui.theme.LocalLook.current.top == com.filex.app.data.TopStyle.FLOATING
    val color = if (isActive) cs.secondaryContainer else cs.surfaceContainer
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = if (floats) 8.dp else 4.dp),
        modifier = Modifier.fillMaxWidth()
            .then(if (floats) Modifier.padding(horizontal = 6.dp, vertical = 2.dp).pane(RoundedCornerShape(18.dp), color) else Modifier.background(color))
            .heightIn(min = if (floats) 36.dp else 40.dp)
            .fadesAtEnds(state),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(list, key = { _, c -> c.path }) { i, c ->
            val last = i == list.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    c.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) (if (isActive) cs.onSecondaryContainer else cs.onSurface) else cs.onSurfaceVariant,
                    fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onNavigate(c.path) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                if (!last) Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
