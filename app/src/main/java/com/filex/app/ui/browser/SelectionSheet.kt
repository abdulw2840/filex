package com.filex.app.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.ModalBottomSheet
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.sheetSides
import com.filex.app.util.Format

internal class SheetAction(val icon: ImageVector, val label: String, val run: () -> Unit)
internal class SheetGroup(val title: String, val actions: List<SheetAction>)

/**
 * Everything that can be done with what's selected and has no button of its own in the bar: where it can go as four big
 * buttons, the rest in small groups by what it's for. Groups with nothing in them aren't there. [last] stands alone at the end.
 */
@Composable
internal fun SelectionSheet(items: List<FileItem>, send: List<SheetAction>, groups: List<SheetGroup>, last: SheetAction, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), behindBar = true) {
        Column(
            Modifier.sheetSides().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FilesHead(items)
            BalancedGrid(columns = send.size.coerceAtLeast(1)) { send.forEach { a -> Big(a) { onDismiss(); a.run() } } }
            groups.filter { it.actions.isNotEmpty() }.forEach { g ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(g.title, style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 4.dp))
                    BalancedGrid { g.actions.forEach { a -> Small(a) { onDismiss(); a.run() } } }
                }
            }
            TextButton(onClick = { onDismiss(); last.run() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Icon(last.icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(last.label)
            }
        }
    }
}

/** What's selected: icon, name and [line], which is the size when nothing else is said. */
@Composable
internal fun FilesHead(items: List<FileItem>, line: String? = null) {
    val cs = MaterialTheme.colorScheme
    val one = items.singleOrNull()
    val size = items.filter { !it.isDirectory }.sumOf { it.size.coerceAtLeast(0) }
    val folders = items.count { it.isDirectory }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (one != null && (!one.isDirectory || com.filex.app.core.fs.RemotePaths.isServerRoot(one.path))) FileIcon(one, 44.dp, true)
        else Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(if (one != null) Icons.Rounded.Folder else Icons.Rounded.Layers, null, tint = cs.onSecondaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                one?.name ?: Format.count(items.size, "item"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                when {
                    line != null -> line
                    one != null && one.isDirectory -> "Folder"
                    one != null -> Format.size(one.size)
                    else -> listOfNotNull(
                        Format.count(folders, "folder").takeIf { folders > 0 },
                        Format.count(items.size - folders, "file").takeIf { items.size > folders },
                        Format.size(size).takeIf { size > 0 },
                    ).joinToString(" · ")
                },
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Big(a: SheetAction, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHighest) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(a.icon, null, Modifier.size(22.dp), tint = cs.onPrimaryContainer)
            }
            Text(a.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Small(a: SheetAction, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.heightIn(min = 52.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(a.icon, null, Modifier.size(20.dp), tint = cs.primary)
            Spacer(Modifier.width(12.dp))
            Text(a.label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
