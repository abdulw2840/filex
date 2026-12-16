package com.filex.app.ui.browser

import android.os.StatFs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoot
import com.filex.app.util.Format

@Composable
fun BrowserDrawer(
    roots: List<StorageRoot>,
    bookmarks: List<String>,
    currentPath: String,
    onNavigate: (String) -> Unit,
    onSettings: () -> Unit,
    onTextEditor: () -> Unit,
    onAppManager: () -> Unit,
    onPdfTools: () -> Unit,
    onQr: () -> Unit,
    onCleaner: () -> Unit,
    onTeleDrive: () -> Unit = {},
    onRecorder: () -> Unit = {},
    onVault: () -> Unit = {},
    /** Vault hidden from the list: opened by long-pressing the "filex" title instead. */
    vaultHidden: Boolean = false,
    dark: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onRemoveFolder: (String) -> Unit = {},
) {
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    // "/" is the system partition on system-as-root devices: give it the same usage bar as the volumes.
    val rootFs = remember {
        runCatching { StatFs("/").let { it.totalBytes to it.availableBytes } }.getOrNull()
            ?.takeIf { it.first > 0 }
            ?: runCatching { StatFs("/system").let { it.totalBytes to it.availableBytes } }.getOrNull()
    }

    ModalDrawerSheet {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text(
                "filex", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 12.dp)
                    .combinedClickable(onClick = {}, onLongClick = onVault),
            )
            Section("Storage")
            roots.forEach { r ->
                VolumeItem(
                    icon = if (r.removable) Icons.Rounded.SdCard else Icons.Rounded.PhoneAndroid,
                    label = r.label, total = r.total, free = r.free,
                    selected = PathUtils.isSameOrInside(currentPath, r.path) && currentPath != "/",
                    onClick = { onNavigate(r.path) },
                )
            }
            VolumeItem(
                icon = Icons.Rounded.Storage, label = "Root  /",
                total = rootFs?.first ?: 0L, free = rootFs?.second ?: 0L,
                selected = roots.none { PathUtils.isSameOrInside(currentPath, it.path) },
                onClick = { onNavigate("/") },
            )

            Item(Icons.Rounded.CloudQueue, "TeleDrive", false, onTeleDrive)

            Section("Folders")
            if (bookmarks.isEmpty()) {
                Text(
                    "Select a folder, then More → Bookmark to pin it here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            bookmarks.forEach { p ->
                FolderItem(
                    icon = folderIcon(p), label = PathUtils.name(p), selected = currentPath == p,
                    onClick = { onNavigate(p) }, onLongClick = { confirmRemove = p },
                )
            }

            Section("Tools")
            if (!vaultHidden) Item(Icons.Rounded.Lock, "Vault", false, onVault)
            Item(Icons.Rounded.Mic, "Voice recorder", false, onRecorder)
            Item(Icons.Rounded.Apps, "App manager", false, onAppManager)
            Item(Icons.Rounded.EditNote, "Text editor", false, onTextEditor)
            Item(Icons.Rounded.CleaningServices, "Storage cleaner", false, onCleaner)
            Item(Icons.Rounded.PictureAsPdf, "PDF tools", false, onPdfTools)
            Item(Icons.Rounded.QrCode2, "QR generator", false, onQr)

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Item(Icons.Rounded.Settings, "Settings", false, onSettings) }
                androidx.compose.material3.FilledTonalIconButton(onClick = onToggleTheme, modifier = Modifier.padding(end = 8.dp)) {
                    androidx.compose.material3.Icon(
                        if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        if (dark) "Switch to light mode" else "Switch to dark mode",
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    confirmRemove?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            icon = { Icon(folderIcon(p), null) },
            title = { Text("Remove “${PathUtils.name(p)}”?") },
            text = { Text("It is only removed from this list — the folder and its files stay untouched.\n\n$p") },
            confirmButton = { TextButton(onClick = { onRemoveFolder(p); confirmRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

private fun folderIcon(path: String): ImageVector = when (PathUtils.name(path).lowercase()) {
    "download", "downloads" -> Icons.Rounded.Download
    "dcim", "camera" -> Icons.Rounded.PhotoCamera
    "pictures", "screenshots" -> Icons.Rounded.Image
    "movies", "videos" -> Icons.Rounded.Movie
    "music", "podcasts", "audiobooks" -> Icons.Rounded.MusicNote
    "documents" -> Icons.Rounded.Description
    else -> Icons.Rounded.Folder
}

@Composable
private fun VolumeItem(icon: ImageVector, label: String, total: Long, free: Long, selected: Boolean, onClick: () -> Unit) {
    NavigationDrawerItem(
        icon = { Icon(icon, null) },
        label = {
            Column {
                Text(label)
                if (total > 0) {
                    Text(
                        "${Format.size(total - free)} used of ${Format.size(total)}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    LinearProgressIndicator(
                        progress = { ((total - free).toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, end = 8.dp),
                    )
                }
            }
        },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(72.dp),
    )
}

/** Same look as [NavigationDrawerItem], but supports long-press (to remove the pinned folder). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (selected) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 16.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            Icon(icon, null, Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun Item(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    NavigationDrawerItem(icon = { Icon(icon, null) }, label = { Text(label) }, selected = selected, onClick = onClick)
}
