package com.filex.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.fs.StorageRoots
import com.filex.app.ui.browser.FileIcon
import com.filex.app.ui.browser.PaneController
import com.filex.app.ui.browser.PaneState
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.util.Format

/**
 * What the file and the folder chooser share: the storages, where you are (a tap goes up), what's [shown] there and, below
 * it, [bottom]. As high from the start as it ever gets, so it doesn't jump from folder to folder, and it can't be swiped
 * away with everything that's chosen in it. [place]: which one of those chosen it is, null for the others; it's only given
 * when several can be chosen.
 */
@Composable
internal fun PickerSheet(
    title: String, pane: PaneController, state: PaneState, shown: List<FileItem>, empty: String, onDismiss: () -> Unit, onItem: (FileItem) -> Unit,
    tools: (@Composable () -> Unit)? = null, place: ((FileItem) -> Int?)? = null, bottom: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val servers = RemotePaths.isServerList(state.path)
    // The list of servers is a top level of its own: "up" from it isn't the phone's root.
    val canUp = PathUtils.parent(state.path) != null && !servers
    // Every folder keeps its own place in the list: back up again, it's where it was.
    val places = remember(pane) { HashMap<String, LazyListState>() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), swipes = false) {
        Column(Modifier.sheetSides().fillMaxHeight(0.94f)) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                tools?.invoke()
                IconButton(onClick = { pane.navigate(StorageRoots.internal) }) { Icon(Icons.Rounded.Home, "Internal storage") }
            }
            PickerPlaces(state.path, top = servers, onUp = { pane.up() }) { pane.navigate(it) }
            Surface(
                onClick = { pane.up() }, enabled = canUp, shape = RoundedCornerShape(18.dp), color = fieldColor(), contentColor = cs.onSurface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ArrowUpward, "One folder up", Modifier.size(22.dp), tint = if (canUp) cs.primary else cs.onSurface.copy(alpha = 0.38f))
                    Spacer(Modifier.width(12.dp))
                    Text(StorageRoots.shown(state.path), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(state.path) {
                    LazyColumn(Modifier.fillMaxSize(), places.getOrPut(state.path) { LazyListState() }, PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        items(shown, key = { it.path }) { f -> PickerLine(f, place != null && !f.isDirectory, place?.invoke(f)) { onItem(f) } }
                    }
                }
                // Never a blank list: it's loading, can't be read, or there's nothing in it.
                val word = state.error ?: if (shown.isNotEmpty()) null else if (state.loading) "Loading…" else if (servers) "No servers saved yet." else empty
                if (word != null) Text(
                    word, Modifier.align(Alignment.Center).padding(horizontal = 32.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    color = if (state.error != null) cs.error else cs.onSurfaceVariant,
                )
            }
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp), content = bottom)
        }
    }
}

/** A folder or a file there. When several can be chosen ([many]), a file shows which one it is: the first, the second… */
@Composable
private fun PickerLine(f: FileItem, many: Boolean, place: Int?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val on = place != null
    val bg by animateColorAsState(if (on) cs.secondaryContainer else Color.Transparent, motionFastEffects(), label = "bg")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg)
            .then(if (many) Modifier.toggleable(on, role = Role.Checkbox) { onClick() } else Modifier.clickable(onClick = onClick))
            .heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileIcon(f, 40.dp, thumbnails = true)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                f.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                color = if (on) cs.onSecondaryContainer else cs.onSurface,
            )
            val hint = when {
                f.isDirectory -> if (f.childCount >= 0) Format.count(f.childCount, "item") else null
                else -> listOf(Format.size(f.size), Format.day(f.lastModified)).filter { it.isNotEmpty() }.joinToString(" · ")
            }
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(12.dp))
        if (many) Box(
            Modifier.size(26.dp).clip(CircleShape).then(if (on) Modifier.background(cs.primary) else Modifier.border(2.dp, cs.outline, CircleShape)),
            contentAlignment = Alignment.Center,
        ) { if (place != null) Text("${place + 1}", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary, maxLines = 1, softWrap = false) }
        else if (f.isDirectory) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(22.dp), tint = cs.onSurfaceVariant)
    }
}
