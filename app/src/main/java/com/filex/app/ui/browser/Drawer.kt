package com.filex.app.ui.browser

import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.foundation.layout.widthIn
import com.filex.app.ui.common.wallpaper
import android.os.StatFs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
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
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.SendToMobile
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
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.collectAsState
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
    onWifiDns: () -> Unit = {},
    onCleaner: () -> Unit,
    onMediaTools: () -> Unit = {},
    onRecycleBin: () -> Unit = {},
    onDownloader: () -> Unit = {},
    onTerminal: () -> Unit = {},
    onLocalSend: () -> Unit = {},
    onTeleDrive: () -> Unit = {},
    onRecorder: () -> Unit = {},
    onVault: () -> Unit = {},
    /** The list of saved servers (or adding the first one). */
    onServers: () -> Unit = {},
    /** FTP & SFTP: servers and sharing this phone. */
    onNet: () -> Unit = {},
    serverCount: Int = 0,
    /** Vault hidden from the list: opened by long-pressing the "filex" title instead. */
    vaultHidden: Boolean = false,
    dark: Boolean = false,
    onToggleTheme: (androidx.compose.ui.geometry.Offset) -> Unit = {},
    onRemoveFolder: (String) -> Unit = {},
) {
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    // "/" is the system partition on system-as-root devices: give it the same usage bar as the volumes.
    // Re-read now and then: the drawer stays composed for the whole session, so a one-time read goes stale.
    val rootFs by androidx.compose.runtime.produceState<Pair<Long, Long>?>(null) {
        while (true) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { StatFs("/").let { it.totalBytes to it.availableBytes } }.getOrNull()
                    ?.takeIf { it.first > 0 }
                    ?: runCatching { StatFs("/system").let { it.totalBytes to it.availableBytes } }.getOrNull()
            }
            kotlinx.coroutines.delay(30_000)
        }
    }

    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 320.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)).wallpaper(),
        drawerContainerColor = com.filex.app.ui.common.wallpaperContainer(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // The sheet stays composed while closed: only poll for ROOT/SHIZUKU while it's on screen.
                var drawerVisible by remember { mutableStateOf(false) }
                Column(
                    Modifier.padding(start = 16.dp).weight(1f).onGloballyPositioned { c ->
                        val on = c.positionInWindow().x + c.size.width > 0f
                        if (on != drawerVisible) drawerVisible = on
                    },
                ) {
                    Text(
                        "filex", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        // Padded so the long-press area is at least 48 dp tall.
                        modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onVault).padding(vertical = 8.dp),
                    )
                    // Which helper opens the folders Android hides: ROOT, SHIZUKU, or nothing shown.
                    val graph = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.filex.app.FilexApp).graph
                    val mode by androidx.compose.runtime.produceState<String?>(null, drawerVisible) {
                        // Checks once, then keeps checking every 3 s only while the drawer is open.
                        do {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                when {
                                    graph.rootEnabled && graph.root.isAvailable() -> "ROOT"
                                    graph.shizukuFs.isAvailable() -> "SHIZUKU"
                                    else -> null
                                }
                            }
                            if (drawerVisible) kotlinx.coroutines.delay(3000)
                        } while (drawerVisible)
                    }
                    // Plain text, no coloured box: which helper is opening the folders Android hides.
                    mode?.let { m ->
                        Text(
                            m, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.5.sp,
                        )
                    }
                }
                // The real current look (follows "System" too): moon lit up = dark mode on.
                val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                var center by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                // Sun in dark mode (tap for light), moon in light mode (tap for dark); it spins as it changes.
                androidx.compose.material3.FilledTonalIconButton(
                    onClick = { onToggleTheme(center) },
                    modifier = Modifier.onGloballyPositioned { c ->
                        val p = c.positionInWindow(); center = androidx.compose.ui.geometry.Offset(p.x + c.size.width / 2f, p.y + c.size.height / 2f)
                    },
                ) {
                    val fade = com.filex.app.ui.theme.motionEffects<Float>(); val grow = com.filex.app.ui.theme.motionSpatial<Float>()
                    androidx.compose.animation.AnimatedContent(
                        targetState = isDark,
                        transitionSpec = {
                            (androidx.compose.animation.fadeIn(fade) + androidx.compose.animation.scaleIn(grow, initialScale = 0.3f))
                                .togetherWith(androidx.compose.animation.fadeOut(fade) + androidx.compose.animation.scaleOut(grow, targetScale = 0.3f))
                        },
                        label = "themeIcon",
                    ) { dark ->
                        val spin by androidx.compose.animation.core.animateFloatAsState(if (dark) 360f else 0f, grow, label = "spin")
                        androidx.compose.material3.Icon(
                            if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            if (dark) "Switch to light mode" else "Switch to dark mode",
                            modifier = Modifier.graphicsLayer { rotationZ = spin },
                        )
                    }
                }
                androidx.compose.material3.IconButton(onClick = onSettings, modifier = Modifier.padding(end = 4.dp)) {
                    androidx.compose.material3.Icon(Icons.Rounded.Settings, "Settings")
                }
            }
            // A newer filex is out: one quiet row until it's installed.
            val update by com.filex.app.core.update.Updates.available.collectAsState()
            update?.let { u ->
                val cs = MaterialTheme.colorScheme
                androidx.compose.material3.Surface(
                    onClick = { com.filex.app.ui.common.UpdateUi.open.value = true },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), color = cs.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.SystemUpdate, null, tint = cs.onPrimaryContainer)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(androidx.compose.ui.res.stringResource(com.filex.app.R.string.update_drawer_title), style = MaterialTheme.typography.titleSmall, color = cs.onPrimaryContainer)
                            Text(
                                com.filex.app.ui.common.updateProgress() ?: androidx.compose.ui.res.stringResource(com.filex.app.R.string.update_drawer_text, u.version),
                                style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
            Section("Storage")
            roots.forEach { r ->
                VolumeItem(
                    icon = if (r.usb) Icons.Rounded.Usb else if (r.removable) Icons.Rounded.SdCard else Icons.Rounded.PhoneAndroid,
                    label = r.label, total = r.total, free = r.free,
                    selected = PathUtils.isSameOrInside(currentPath, r.path) && currentPath != "/",
                    onClick = { onNavigate(r.path) },
                )
            }
            VolumeItem(
                icon = Icons.Rounded.Storage, label = "Root  /",
                total = rootFs?.first ?: 0L, free = rootFs?.second ?: 0L,
                selected = roots.none { PathUtils.isSameOrInside(currentPath, it.path) } && !com.filex.app.core.fs.RemotePaths.isInside(currentPath),
                onClick = { onNavigate("/") },
                warnWhenFull = false,
            )

            VolumeItem(Icons.Rounded.CloudQueue, "TeleDrive", 0, 0, false, onTeleDrive, subtitle = "Your Telegram cloud")
            VolumeItem(
                Icons.Rounded.Dns, "Servers", 0, 0, com.filex.app.core.fs.RemotePaths.isInside(currentPath), onServers,
                subtitle = when (serverCount) { 0 -> "Add an FTP or SFTP server"; 1 -> "1 saved"; else -> "$serverCount saved" },
            )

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
                    icon = folderIcon(p), label = bookmarkName(p), selected = currentPath == p,
                    onClick = { onNavigate(p) }, onLongClick = { confirmRemove = p },
                )
            }

            Section("Tools")
            // Hold and drag a tool to reorder; the order is remembered.
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val prefs = remember { ctx.getSharedPreferences("drawer", android.content.Context.MODE_PRIVATE) }
            val all = listOfNotNull(
                if (!vaultHidden) Tool("vault", Icons.Rounded.Lock, "Vault", onVault) else null,
                Tool("downloader", Icons.Rounded.Download, "filex downloader", onDownloader),
                Tool("terminal", Icons.Rounded.Terminal, "Terminal", onTerminal),
                Tool("localsend", Icons.Rounded.SendToMobile, "LocalSend", onLocalSend),
                Tool("recorder", Icons.Rounded.Mic, "Voice recorder", onRecorder),
                Tool("apps", Icons.Rounded.Apps, "App manager", onAppManager),
                Tool("editor", Icons.Rounded.EditNote, "Text editor", onTextEditor),
                Tool("analyzer", Icons.Rounded.DonutLarge, "Storage analyzer", onCleaner),
                Tool("media", Icons.Rounded.PhotoLibrary, "Media tools", onMediaTools),
                Tool("bin", Icons.Rounded.DeleteOutline, "Recycle bin", onRecycleBin),
                Tool("pdf", Icons.Rounded.PictureAsPdf, "PDF tools", onPdfTools),
                Tool("qr", Icons.Rounded.QrCode2, "QR studio", onQr),
                Tool("wifidns", Icons.Rounded.Wifi, "Wi-Fi & DNS", onWifiDns),
                Tool("net", Icons.Rounded.Lan, "FTP & SFTP", onNet),
            )
            var order by remember { mutableStateOf(prefs.getString("tools", "").orEmpty().split(',').filter { it.isNotBlank() }) }
            // Not remembered: the entries carry the current click handlers, which must never go stale.
            val tools = all.sortedBy { t -> order.indexOf(t.id).let { if (it < 0) Int.MAX_VALUE else it } }
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            sh.calvin.reorderable.ReorderableColumn(
                list = tools,
                onSettle = { from, to ->
                    val m = tools.map { it.id }.toMutableList()
                    m.add(to, m.removeAt(from))
                    // A hidden vault entry isn't listed: keep its place in the saved order.
                    if (vaultHidden && "vault" in order) m.add(order.indexOf("vault").coerceAtMost(m.size), "vault")
                    order = m
                    prefs.edit().putString("tools", m.joinToString(",")).apply()
                },
                onMove = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentFrequentTick) },
            ) { _, t, dragging ->
                androidx.compose.runtime.key(t.id) {
                    ReorderableItem {
                        val cs = MaterialTheme.colorScheme
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                .background(if (dragging) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                .longPressDraggableHandle(onDragStarted = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) })
                                .combinedClickable(onClick = t.onClick)
                                .padding(start = 16.dp, end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(t.icon, null, tint = cs.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text(t.label, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    confirmRemove?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            icon = { Icon(folderIcon(p), null) },
            title = { Text("Remove “${bookmarkName(p)}”?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { Text("It is only removed from this list — the folder and its files stay untouched.\n\n${com.filex.app.core.fs.StorageRoots.shown(p)}") },
            confirmButton = { TextButton(onClick = { onRemoveFolder(p); confirmRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

/** A server's top folder goes by the server's name, not by the id filex gave it. */
private fun bookmarkName(path: String) = com.filex.app.core.fs.RemotePaths.title(path) ?: com.filex.app.core.fs.StorageRoots.friendlyName(path)

private fun folderIcon(path: String): ImageVector = if (com.filex.app.core.fs.RemotePaths.isInside(path)) Icons.Rounded.Dns else when (PathUtils.name(path).lowercase()) {
    "download", "downloads" -> Icons.Rounded.Download
    "dcim", "camera" -> Icons.Rounded.PhotoCamera
    "pictures", "screenshots" -> Icons.Rounded.Image
    "movies", "videos" -> Icons.Rounded.Movie
    "music", "podcasts", "audiobooks" -> Icons.Rounded.MusicNote
    "documents" -> Icons.Rounded.Description
    else -> Icons.Rounded.Folder
}

@Composable
private fun VolumeItem(
    icon: ImageVector, label: String, total: Long, free: Long, selected: Boolean, onClick: () -> Unit,
    subtitle: String? = null,
    /** Red bar when almost full. Off for the system partition: it's read-only and always full by design. */
    warnWhenFull: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(if (selected) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .background(if (selected) cs.primary else cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (selected) cs.onPrimary else cs.onSurfaceVariant, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (total > 0) Text("${Format.size(free)} free", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            if (total > 0) {
                val used = ((total - free).toFloat() / total).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { used },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp),
                    color = if (warnWhenFull && used > 0.9f) cs.error else cs.primary,
                    trackColor = cs.surfaceContainerHighest,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
                Text(
                    "${Format.size(total - free)} of ${Format.size(total)} used",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp),
                )
            } else if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

/** Same look as [NavigationDrawerItem], but supports long-press (to remove the pinned folder). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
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
    NavigationDrawerItem(
        icon = { Icon(icon, null) }, label = { Text(label) }, selected = selected, onClick = onClick,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    )
}

private class Tool(val id: String, val icon: ImageVector, val label: String, val onClick: () -> Unit)
