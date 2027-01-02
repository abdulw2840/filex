package com.filex.app.ui.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SendToMobile
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.filex.app.data.DockAction
import com.filex.app.data.Settings
import com.filex.app.ui.common.Dock
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.TrayItem
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.motionFastSpatial
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

internal val DockAction.icon: ImageVector
    get() = when (this) {
        DockAction.SHARE -> Icons.Rounded.Share
        DockAction.LOCALSEND -> Icons.Rounded.SendToMobile
        DockAction.TELEDRIVE -> Icons.Rounded.CloudUpload
        DockAction.VAULT -> Icons.Rounded.Lock
        DockAction.COMPRESS -> Icons.Rounded.Compress
        DockAction.EXTRACT -> Icons.Rounded.Unarchive
        DockAction.LOOK_INSIDE -> Icons.Rounded.FolderZip
        DockAction.OPEN_WITH -> Icons.AutoMirrored.Rounded.OpenInNew
        DockAction.TEXT_EDITOR -> Icons.Rounded.EditNote
        DockAction.PDF_TOOLS -> Icons.Rounded.PictureAsPdf
        DockAction.MEDIA_TOOLS -> Icons.Rounded.AutoFixHigh
        DockAction.PROPERTIES -> Icons.Rounded.Info
        DockAction.COPY_PATH -> Icons.Rounded.Link
        DockAction.CHECKSUM -> Icons.Rounded.Fingerprint
        DockAction.BOOKMARK -> Icons.Rounded.BookmarkAdd
        DockAction.TOOLS -> Icons.Rounded.Build
    }

/**
 * The dock: whether it's there, what it holds and in which order. On top as it will look; below, everything in it (hold to
 * move, tap to take out) and everything that could be (tap to put in). Each change counts at once.
 */
@Composable
internal fun DockSheet(s: Settings, vm: BrowserViewModel, onDismiss: () -> Unit) = TaskSheet("Quick actions dock", "Floats above the button bar while files are selected", onDismiss) {
    val cs = MaterialTheme.colorScheme
    val held = remember { s.dockActions.toMutableStateList() }
    fun save() = vm.setDockActions(held.toList())
    val haptic = LocalHapticFeedback.current
    val grid = rememberLazyGridState()
    val order = rememberReorderableLazyGridState(grid) { from, to ->
        val a = held.indexOfFirst { it.name == from.key }; val b = held.indexOfFirst { it.name == to.key }
        if (a >= 0 && b >= 0) { held.add(b, held.removeAt(a)); haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    }
    JoinedRow(Icons.Rounded.Widgets, "Show the dock", "It stays for as long as files are selected", first = true, last = !s.dock, on = s.dock, open = false, onClick = { vm.setDock(!s.dock) })
    if (s.dock) {
        androidx.compose.foundation.layout.Spacer(Modifier.size(2.dp))
        JoinedRow(Icons.Rounded.TextFields, "Names under the icons", "Off: hold an icon to see its name", first = false, last = true, on = s.dockNames, open = false, onClick = { vm.setDockNames(!s.dockNames) })
        LazyVerticalGrid(
            GridCells.Adaptive(76.dp), state = grid, modifier = Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val wide: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            item(key = "picture", span = wide) {
                Box(Modifier.fillMaxWidth().pane(RoundedCornerShape(20.dp), cs.surfaceContainerLowest).heightIn(min = 76.dp).padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                    if (held.isEmpty()) Text("Nothing picked, so no dock is shown", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    else Dock(held.map { TrayItem(it.icon, it.label) { } }, s.dockNames)
                }
            }
            item(key = "in", span = wide) { Head("In the dock", "Hold and drag to sort, tap to take out") }
            items(held, key = { it.name }) { a ->
                ReorderableItem(order, key = a.name) { dragging ->
                    val grow by animateFloatAsState(if (dragging) 1.08f else 1f, motionFastSpatial(), label = "grow")
                    Tile(
                        a, inside = true, onClick = { held.remove(a); save() },
                        Modifier.scale(grow).longPressDraggableHandle(onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }, onDragStopped = { save() }),
                    )
                }
            }
            val rest = DockAction.entries - held.toSet()
            if (rest.isNotEmpty()) {
                item(key = "out", span = wide) { Head("More actions", "Tap to put in") }
                items(rest, key = { "out-" + it.name }) { a -> Tile(a, inside = false, onClick = { held.add(a); save() }, Modifier.animateItem()) }
            }
            if (held.toList() != DockAction.STANDARD) item(key = "reset", span = wide) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { held.clear(); held.addAll(DockAction.STANDARD); save() }) { Text("Back to the standard dock") }
                }
            }
        }
    }
}

@Composable
private fun Head(title: String, hint: String) = Column(Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Tile(a: DockAction, inside: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = if (inside) "Take out ${a.label}" else "Put in ${a.label}" }.padding(vertical = 8.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(17.dp)).background(if (inside) cs.secondaryContainer else cs.surfaceContainerHighest), contentAlignment = Alignment.Center,
            ) { Icon(a.icon, null, Modifier.size(23.dp), tint = if (inside) cs.onSecondaryContainer else cs.onSurfaceVariant) }
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp).size(19.dp).clip(CircleShape).background(if (inside) cs.onSurfaceVariant else cs.primary), contentAlignment = Alignment.Center,
            ) { Icon(if (inside) Icons.Rounded.Remove else Icons.Rounded.Add, null, Modifier.size(15.dp), tint = if (inside) cs.surface else cs.onPrimary) }
        }
        Text(a.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
    }
}
