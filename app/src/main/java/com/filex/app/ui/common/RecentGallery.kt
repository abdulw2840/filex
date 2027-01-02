package com.filex.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

private fun kind(p: String, isDir: Boolean) = FileTypes.kindOf(FileItem(p, File(p).name, isDir, 0, 0))

/** Gallery of files made with a tool (Media tools, PDF tools). Tapping opens a swipeable viewer over the whole list. */
@Composable
fun RecentGallery(category: String, onOpen: (List<String>, Int) -> Unit, onLocate: (String) -> Unit, onShowFolder: (String) -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<String>?>(null) }
    var dirs by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** Existing, readable files: the only ones that can be shared. */
    var shareable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var reload by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val bin = (context.applicationContext as com.filex.app.FilexApp).graph.recycleBin
    val scope = rememberCoroutineScope()
    deleting?.let { p ->
        val toBin = bin.canBin(p)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${File(p).name}\"?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { Text(if (toBin) "It goes to the recycle bin; you can restore it from there." else "It's deleted for good from its folder. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            val done = if (toBin) bin.moveOne(p) else com.filex.app.util.FileTrees.delete(File(p))
                            // Drop it from the list only when it is really gone.
                            if (done || !File(p).exists()) com.filex.app.core.media.RecentEdits.remove(context, p, category)
                            done || !File(p).exists()
                        }
                        if (!ok) android.widget.Toast.makeText(context, "Couldn't delete \"${File(p).name}\"", android.widget.Toast.LENGTH_LONG).show()
                        reload++
                    }
                }) { Text(if (toBin) "Move to bin" else "Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    LaunchedEffect(reload) {
        val (l, d, s) = withContext(Dispatchers.IO) {
            val l = com.filex.app.core.media.RecentEdits.list(context, category)
            Triple(l, l.filter { File(it).isDirectory }.toSet(), l.filter { File(it).let { f -> f.isFile && f.canRead() } }.toSet())
        }
        dirs = d; shareable = s; items = l
    }
    val list = items ?: return
    if (list.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text("Nothing edited yet", style = MaterialTheme.typography.titleMedium)
            Text(if (category == "pdf") "Files you make with PDF tools show up here." else "Images and videos you make here show up in this gallery.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + LocalTrayRoom.current),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(list.size, key = { list[it] }) { i ->
            val p = list[i]
            val isDir = p in dirs
            val isVideo = kind(p, isDir) == FileKind.VIDEO
                        var menu by remember { mutableStateOf(false) }
            Box(
                Modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .combinedClickable(onClick = { if (isDir) onShowFolder(p) else onOpen(list, i) }, onLongClick = { menu = true }),
                contentAlignment = Alignment.Center,
            ) {
                val k = kind(p, isDir)
                if (k != FileKind.IMAGE && k != FileKind.VIDEO) com.filex.app.ui.browser.FileIcon(FileItem(p, File(p).name, isDir, 0, 0), 48.dp, false)
                else AsyncImage(model = File(p), contentDescription = File(p).name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (isVideo) Icon(Icons.Rounded.PlayCircle, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(30.dp))
                Text(
                    File(p).name, style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 3.dp),
                )
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; if (isDir) onShowFolder(p) else onOpen(list, i) })
                    val tool = LocalOpenInTool.current
                    if (tool != null && !isDir) DropdownMenuItem(text = { Text("Use in a tool again") }, onClick = { menu = false; tool(p) })
                    DropdownMenuItem(text = { Text("Show in folder") }, onClick = { menu = false; onLocate(p) })
                    DropdownMenuItem(text = { Text(when { p in shareable -> "Share"; isDir -> "Share (folders can't be shared)"; else -> "Share (file can't be read)" }) }, enabled = p in shareable, onClick = { menu = false; com.filex.app.util.Intents.share(context, listOf(p)) })
                    DropdownMenuItem(text = { Text("Remove from this list") }, onClick = { menu = false; scope.launch { withContext(Dispatchers.IO) { com.filex.app.core.media.RecentEdits.remove(context, p, category) }; reload++ } })
                    DropdownMenuItem(text = { Text("Delete file", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; deleting = p })
                }
            }
        }
    }
}
