package com.filex.app.ui.browser

import android.os.Environment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoot
import com.filex.app.core.fs.StorageRoots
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
) {
    ModalDrawerSheet {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text(
                "filex", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 12.dp),
            )
            Section("Storage")
            roots.forEach { r ->
                NavigationDrawerItem(
                    icon = { Icon(if (r.removable) Icons.Rounded.SdCard else Icons.Rounded.PhoneAndroid, null) },
                    label = {
                        Column {
                            Text(r.label)
                            if (r.total > 0) {
                                Text(
                                    "${Format.size(r.total - r.free)} used of ${Format.size(r.total)}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                LinearProgressIndicator(
                                    progress = { ((r.total - r.free).toFloat() / r.total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, end = 8.dp),
                                )
                            }
                        }
                    },
                    selected = PathUtils.isSameOrInside(currentPath, r.path),
                    onClick = { onNavigate(r.path) },
                    modifier = Modifier.height(72.dp),
                )
            }
            Item(Icons.Rounded.Storage, "Root  /", currentPath == "/") { onNavigate("/") }

            Section("Folders")
            val base = StorageRoots.internal
            listOf(
                Triple(Icons.Rounded.Download, "Download", Environment.DIRECTORY_DOWNLOADS),
                Triple(Icons.Rounded.PhotoCamera, "DCIM", Environment.DIRECTORY_DCIM),
                Triple(Icons.Rounded.Image, "Pictures", Environment.DIRECTORY_PICTURES),
                Triple(Icons.Rounded.Movie, "Movies", Environment.DIRECTORY_MOVIES),
                Triple(Icons.Rounded.MusicNote, "Music", Environment.DIRECTORY_MUSIC),
                Triple(Icons.Rounded.Description, "Documents", Environment.DIRECTORY_DOCUMENTS),
            ).forEach { (icon, label, dir) ->
                val p = "$base/$dir"
                Item(icon, label, currentPath == p) { onNavigate(p) }
            }

            if (bookmarks.isNotEmpty()) {
                Section("Bookmarks")
                bookmarks.forEach { p -> Item(Icons.Rounded.Bookmark, PathUtils.name(p), currentPath == p) { onNavigate(p) } }
            }

            Section("Tools")
            Item(Icons.Rounded.Apps, "App manager", false, onAppManager)
            Item(Icons.Rounded.EditNote, "Text editor", false, onTextEditor)
            Item(Icons.Rounded.CleaningServices, "Storage cleaner", false, onCleaner)
            Item(Icons.Rounded.PictureAsPdf, "PDF tools", false, onPdfTools)
            Item(Icons.Rounded.QrCode2, "QR generator", false, onQr)

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Item(Icons.Rounded.Settings, "Settings", false, onSettings)
            Spacer(Modifier.height(16.dp))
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
