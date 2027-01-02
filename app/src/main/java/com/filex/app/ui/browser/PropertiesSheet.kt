package com.filex.app.ui.browser

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.media.MediaInfo
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.ops.TreeMeasure
import com.filex.app.core.ops.TreeStats
import com.filex.app.ui.common.CopyButton
import com.filex.app.ui.common.Fact
import com.filex.app.ui.common.FactList
import com.filex.app.ui.common.FactPair
import com.filex.app.ui.common.InfoSection
import com.filex.app.ui.common.InfoSheet
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What there is to know about the files picked: how much, from when, where, who may use them, and what a picture or a song says about itself. */
@Composable
fun PropertiesSheet(fs: FileSystem, items: List<FileItem>, onDismiss: () -> Unit) {
    val one = items.singleOrNull()
    // A saved server: its address and settings, never a walk through everything stored on it.
    if (one != null && RemotePaths.isServerRoot(one.path)) { ServerSheet(one, onDismiss); return }
    val measured = remember(items) { items.filterNot { RemotePaths.isServerRoot(it.path) || RemotePaths.isServerList(it.path) } }
    var stats by remember(items) { mutableStateOf<TreeStats?>(null) }
    var done by remember(items) { mutableStateOf(false) }
    LaunchedEffect(items) {
        stats = null; done = false
        TreeMeasure.measure(fs, measured) { stats = it }
        done = true
    }
    // Pictures, videos and music: resolution, camera, duration, location…
    val media by produceState<List<MediaInfo.Section>>(emptyList(), items) {
        value = if (one == null || one.isDirectory || one.path.contains("!/") || RemotePaths.isInside(one.path)) emptyList()
        else withContext(Dispatchers.IO) { MediaInfo.details(one.path).drop(1) }
    }

    InfoSheet(onDismiss) {
        FilesHead(items, one?.let { (if (it.isDirectory) "Folder" else FileTypes.mimeOf(it)) + if (it.isSymlink) " · link" else "" })
        val s = stats
        val size = if (s == null) Fact("Size", "Calculating…") else Fact("Size", Format.size(s.bytes), "%,d bytes".format(s.bytes) + if (done) "" else " so far")
        val permissions = if (one != null) permissionsFact(one) else null
        SelectionContainer {
            FactPair(
                size,
                when {
                    one != null && !one.isDirectory -> Format.fullDate(one.lastModified).let { Fact("Modified", it.substringBefore(' '), it.substringAfter(' ', "").ifEmpty { null }) }
                    s == null -> Fact("Contains", "Calculating…")
                    else -> Fact("Contains", Format.count(s.files, "file"), Format.count((s.folders - items.count { it.isDirectory }).coerceAtLeast(0), "folder"))
                },
            )
        }
        SelectionContainer {
            FactList(buildList {
                // On a server: the address to use elsewhere (sftp://…).
                val address = one?.let { RemotePaths.url(it.path) }
                if (address != null) add(Fact("Address", address, end = { CopyButton("address", address) }))
                else {
                    add(Fact("Where", StorageRoots.shown(PathUtils.parent(items.firstOrNull()?.path ?: "") ?: "/")))
                    if (one != null) add(Fact("Path", one.path, end = { CopyButton("path", one.path) }))
                }
                if (one != null && one.isDirectory) add(Fact("Modified", Format.fullDate(one.lastModified)))
                if (permissions != null) add(permissions)
                if (s != null && s.unread > 0) add(Fact("Not counted", if (s.unread == 1) "1 folder that couldn't be read" else "${s.unread} folders that couldn't be read"))
            })
        }
        media.forEach { InfoSection(it) }
    }
}

/** A saved server's details (from the list of servers): no connection is made to show them. */
@Composable
private fun ServerSheet(item: FileItem, onDismiss: () -> Unit) {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val id = RemotePaths.split(item.path)?.first
    val servers by graph.remoteStore.servers.collectAsState()
    val s = servers.firstOrNull { it.id == id }
    val connected by produceState(false, id) { value = withContext(Dispatchers.IO) { id != null && id in graph.remoteFs.connected() } }
    InfoSheet(onDismiss) {
        FilesHead(listOf(item), if (s == null) "This server isn't saved any more" else if (connected) "Connected" else "Not connected")
        if (s != null) SelectionContainer {
            FactList(listOfNotNull(
                Fact("Address", s.baseUrl(), end = { CopyButton("address", s.baseUrl()) }),
                Fact("Type", s.protocol.label),
                Fact("User", if (s.protocol.isFtp && s.anonymous) "anonymous" else s.user.ifEmpty { "-" }),
                Fact("Start folder", s.startPath.ifBlank { "The server's home folder" }),
                s.trusted?.let { Fact(if (s.protocol == RemoteProtocol.SFTP) "Host key" else "Certificate", it, mono = true) },
            ))
        }
    }
}
