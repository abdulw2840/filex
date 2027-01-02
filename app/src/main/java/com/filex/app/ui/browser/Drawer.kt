package com.filex.app.ui.browser

import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.foundation.layout.widthIn
import com.filex.app.ui.common.softTop
import com.filex.app.ui.common.wallpaper
import android.os.StatFs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Usb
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
import androidx.compose.runtime.collectAsState
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import com.filex.app.ui.common.Surface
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
import com.filex.app.ui.common.pane
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoot
import com.filex.app.util.Format
import kotlinx.coroutines.launch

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
    /** Settings → Theme button: light/dark beside Settings. */
    themeButton: Boolean = false,
    toolsLayout: com.filex.app.data.ToolsLayout = com.filex.app.data.ToolsLayout.TILES,
    onToolsLayout: (com.filex.app.data.ToolsLayout) -> Unit = {},
    onRemoveFolder: (String) -> Unit = {},
    drawer: androidx.compose.material3.DrawerState,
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

    // The sheet stays composed while closed: only look at what changes (ROOT/SHIZUKU, running tools) while it's on screen.
    var drawerVisible by remember { mutableStateOf(false) }
    // Back closes it, instead of going up a folder behind it; a back swipe pulls it along a little first.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.activity.compose.PredictiveBackHandler(enabled = drawer.targetValue == androidx.compose.material3.DrawerValue.Open) { events ->
        try {
            events.collect { pull.snapTo(it.progress) }
            // Apart from this handler: it's switched off as soon as the menu starts to close, and would stop that halfway.
            scope.launch { drawer.close(); pull.snapTo(0f) }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            scope.launch { pull.animateTo(0f) }
            throw e
        }
    }
    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 320.dp).graphicsLayer { translationX = -pull.value * 28.dp.toPx() }.clip(androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)).wallpaper(),
        drawerContainerColor = com.filex.app.ui.common.wallpaperContainer(MaterialTheme.colorScheme.surfaceContainerLow),
        // It scrolls on behind the navigation bar.
        windowInsets = androidx.compose.material3.DrawerDefaults.windowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
    ) {
        val scroll = rememberScrollState()
        Column(Modifier.softTop(scroll, MaterialTheme.colorScheme.surfaceContainerLow).verticalScroll(scroll).padding(horizontal = 12.dp)) {
            // The buttons stand on the line of the last letters beside them: ROOT, or "filex" when there's nothing below it.
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, bottom = 10.dp)) {
                Column(
                    Modifier.weight(1f).alignBy(androidx.compose.ui.layout.LastBaseline).onGloballyPositioned { c ->
                        val on = c.positionInWindow().x + c.size.width > 0f
                        if (on != drawerVisible) drawerVisible = on
                    },
                ) {
                    Text(
                        "filex", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, lineHeight = 26.sp,
                        // No padding, so ROOT stands right below; a finger near the word still counts.
                        modifier = Modifier.combinedClickable(interactionSource = null, indication = null, onClick = {}, onLongClick = onVault),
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.5.sp, lineHeight = 14.sp,
                        )
                    }
                }
                Shortcuts(
                    Modifier.alignBy { it.measuredHeight }, onRecycleBin, onVault.takeIf { !vaultHidden }, onToggleTheme.takeIf { themeButton }, onSettings,
                )
            }
            // A newer filex is out: one quiet row until it's installed.
            val update by com.filex.app.core.update.Updates.available.collectAsState()
            update?.let { u ->
                val cs = MaterialTheme.colorScheme
                com.filex.app.ui.common.Surface(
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
            val onServer = com.filex.app.core.fs.RemotePaths.isInside(currentPath)
            VolumeItem(
                icon = Icons.Rounded.Storage, label = "Root  /",
                total = rootFs?.first ?: 0L, free = rootFs?.second ?: 0L,
                selected = roots.none { PathUtils.isSameOrInside(currentPath, it.path) } && !onServer,
                onClick = { onNavigate("/") },
                warnWhenFull = false,
            )
            roots.forEach { r ->
                VolumeItem(
                    icon = if (r.usb) Icons.Rounded.Usb else if (r.removable) Icons.Rounded.SdCard else Icons.Rounded.PhoneAndroid,
                    label = r.label, total = r.total, free = r.free,
                    selected = PathUtils.isSameOrInside(currentPath, r.path) && currentPath != "/",
                    onClick = { onNavigate(r.path) },
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HalfPlace(Icons.Rounded.CloudQueue, "TeleDrive", "Telegram", false, Modifier.weight(1f), onTeleDrive)
                HalfPlace(
                    Icons.Rounded.Dns, "Servers", if (serverCount == 0) "Add one" else "$serverCount saved", onServer, Modifier.weight(1f), onServers,
                )
            }

            Section("Folders")
            if (bookmarks.isEmpty()) {
                Text(
                    "Select a folder, then ⋮ and Bookmark to pin it here.",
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

            val groups = listOf(
                ToolGroup("make", Icons.Rounded.Brush, "Create and edit", listOf(
                    Tool("pdf", Icons.Rounded.PictureAsPdf, "PDF tools", "PDF", "Merge, edit, sign", onPdfTools),
                    Tool("media", Icons.Rounded.PhotoLibrary, "Media tools", "Media", "Photos, video, audio", onMediaTools),
                    Tool("editor", Icons.Rounded.EditNote, "Text editor", "Editor", "Notes and code", onTextEditor),
                    Tool("qr", Icons.Rounded.QrCode2, "QR studio", "QR", "Scan or make one", onQr),
                    Tool("recorder", Icons.Rounded.Mic, "Voice recorder", "Recorder", "Record the microphone", onRecorder),
                )),
                ToolGroup("send", Icons.Rounded.Hub, "Send and connect", listOf(
                    Tool("localsend", Icons.Rounded.SendToMobile, "LocalSend", "LocalSend", "To devices nearby", onLocalSend),
                    Tool("downloader", Icons.Rounded.Download, "filex downloader", "Downloads", "Files from the web", onDownloader),
                    Tool("net", Icons.Rounded.Lan, "FTP & SFTP", "FTP", "Servers and sharing", onNet),
                    Tool("wifidns", Icons.Rounded.Wifi, "Wi-Fi & DNS", "Wi-Fi", "Passwords and DNS", onWifiDns),
                )),
                ToolGroup("phone", Icons.Rounded.PhoneAndroid, "Phone", listOf(
                    Tool("apps", Icons.Rounded.Apps, "App manager", "Apps", "Freeze, hide, clean", onAppManager),
                    Tool("analyzer", Icons.Rounded.DonutLarge, "Storage analyzer", "Storage", "What fills the phone", onCleaner),
                    Tool("terminal", Icons.Rounded.Terminal, "Terminal", "Terminal", "Command line", onTerminal),
                )),
            )
            val arranging = remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(drawerVisible) { if (!drawerVisible) arranging.value = false }
            if (arranging.value) androidx.activity.compose.BackHandler { arranging.value = false }
            if (toolsLayout == com.filex.app.data.ToolsLayout.GROUPS) {
                ToolsHeader(arranging, onReset = null)
                ArrangePanel(arranging.value, toolsLayout, "Hold and drag a tool or a whole group to move it.", onToolsLayout)
                ToolGroups(groups)
            } else ToolBoard(groups.flatMap { it.tools }, toolsLayout, roots, drawerVisible, arranging, onToolsLayout)

            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }

    confirmRemove?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            icon = { Icon(folderIcon(p), null) },
            title = { Text("Remove “${bookmarkName(p)}”?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { Text("It is only removed from this list. The folder and its files stay untouched.\n\n${com.filex.app.core.fs.StorageRoots.shown(p)}") },
            confirmButton = { TextButton(onClick = { onRemoveFolder(p); confirmRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

/** Bin, Vault and Settings beside the name: one slim bar of joined buttons. The one that's pressed rounds off and makes room for itself. */
@Composable
private fun Shortcuts(
    modifier: Modifier, onBin: () -> Unit, onVault: (() -> Unit)?, onTheme: ((androidx.compose.ui.geometry.Offset) -> Unit)?, onSettings: () -> Unit,
) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
    Shortcut("Recycle bin", onBin, first = true) { Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(18.dp)) }
    if (onVault != null) Shortcut("Vault", onVault) { Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp)) }
    if (onTheme != null) {
        // The real current look (follows "System" too). Sun in dark mode, moon in light mode; it spins as it changes.
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        var center by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        Shortcut(
            if (isDark) "Switch to light mode" else "Switch to dark mode", { onTheme(center) },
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
                Icon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, null, Modifier.size(18.dp).graphicsLayer { rotationZ = spin })
            }
        }
    }
    Shortcut("Settings", onSettings, last = true) { Icon(Icons.Rounded.Settings, null, Modifier.size(18.dp)) }
}

@Composable
private fun Shortcut(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, first: Boolean = false, last: Boolean = false, icon: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val spring = com.filex.app.ui.theme.motionFastSpatial<androidx.compose.ui.unit.Dp>()
    val inner by androidx.compose.animation.core.animateDpAsState(if (pressed) 14.dp else 5.dp, spring, label = "inner")
    val wide by androidx.compose.animation.core.animateDpAsState(if (pressed) 44.dp else 40.dp, spring, label = "wide")
    val start = if (first) 14.dp else inner.coerceAtLeast(0.dp)
    val end = if (last) 14.dp else inner.coerceAtLeast(0.dp)
    // 28 dp tall; a finger just above or below it still counts.
    Box(
        modifier.size(wide.coerceAtLeast(0.dp), 28.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end))
            .background(cs.secondaryContainer)
            .clickable(touch, androidx.compose.material3.ripple(), role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides cs.onSecondaryContainer, content = icon) }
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
    /** Red bar when almost full. Off for the system partition: it's read-only and always full by design. */
    warnWhenFull: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .hereMark(selected)
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceIcon(icon, selected, 40.dp)
        Spacer(Modifier.width(12.dp))
        val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label, style = MaterialTheme.typography.titleSmall, fontWeight = if (selected) FontWeight.Bold else null,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                // With large letters the name needs the whole line, and what's free stands below.
                if (total > 0 && !large) Text("${Format.size(free)} free", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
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
                    if (large) "${Format.size(free)} free of ${Format.size(total)}" else "${Format.size(total - free)} of ${Format.size(total)} used",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp),
                )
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
        color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (selected) cs.onSurface else cs.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).hereMark(selected)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 16.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            Icon(icon, null, Modifier.size(24.dp), tint = if (selected) cs.primary else cs.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else null,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "You are here": a slim line at the row's edge that springs open, with a faint glow beside it. The row itself stays as it is. */
@Composable
private fun Modifier.hereMark(on: Boolean): Modifier {
    val cs = MaterialTheme.colorScheme
    val top = cs.primary; val bottom = cs.tertiary
    val grown by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, com.filex.app.ui.theme.motionSpatial(), label = "here")
    return drawBehind {
        val k = grown.coerceAtLeast(0f)
        if (k < 0.01f) return@drawBehind
        val reach = size.width * 0.3f
        drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(top.copy(alpha = 0.12f * k.coerceAtMost(1f)), top.copy(alpha = 0f)), endX = reach),
            size = androidx.compose.ui.geometry.Size(reach, size.height),
        )
        val w = 4.dp.toPx(); val h = (size.height * 0.5f).coerceAtMost(32.dp.toPx()) * k
        val y = (size.height - h) / 2
        drawRoundRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(listOf(top, bottom), startY = y, endY = y + h),
            topLeft = androidx.compose.ui.geometry.Offset(0f, y), size = androidx.compose.ui.geometry.Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2),
        )
    }
}

/** The icon of a place; where you are, it's in the accent colour and a little rounder. */
@Composable
private fun PlaceIcon(icon: ImageVector, selected: Boolean, size: androidx.compose.ui.unit.Dp) {
    val cs = MaterialTheme.colorScheme
    val corner by androidx.compose.animation.core.animateDpAsState(if (selected) size / 2 else 12.dp, com.filex.app.ui.theme.motionSpatial(), label = "corner")
    val bg by androidx.compose.animation.animateColorAsState(if (selected) cs.primaryContainer else cs.surfaceContainerHighest, com.filex.app.ui.theme.motionFastEffects(), label = "bg")
    Box(
        Modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(bg),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(22.dp)) }
}

/** A place that isn't on the phone; two of them share a row. */
@Composable
private fun HalfPlace(icon: ImageVector, label: String, hint: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.pane(androidx.compose.foundation.shape.RoundedCornerShape(18.dp), cs.surfaceContainer).hereMark(selected)
            .combinedClickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceIcon(icon, selected, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            com.filex.app.ui.common.WholeText(label, MaterialTheme.typography.labelLarge.let { if (selected) it.copy(fontWeight = FontWeight.Bold) else it })
            Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

// The same tool is the same one each time the menu is drawn anew: otherwise that would end a drag halfway.
internal class Tool(
    val id: String, val icon: ImageVector, val label: String,
    /** A name that fits a small tile, and a few words for a bigger one. */
    val short: String, val hint: String, val onClick: () -> Unit,
) {
    override fun equals(other: Any?) = other is Tool && other.id == id
    override fun hashCode() = id.hashCode()
}
private class ToolGroup(val id: String, val icon: ImageVector, val label: String, val tools: List<Tool>) {
    override fun equals(other: Any?) = other is ToolGroup && other.id == id
    override fun hashCode() = id.hashCode()
}

/** [all] with the ones in [now] in their new order; everything else (a hidden vault, say) keeps its place. */
internal fun reordered(all: List<String>, now: List<String>): List<String> {
    val moved = now.toSet(); val next = now.iterator()
    return all.map { if (it in moved) next.next() else it }
}

/** [ids] in the order saved earlier; what wasn't there yet comes after it. */
internal fun inOrder(ids: List<String>, saved: List<String>): List<String> = saved.filter { it in ids }.distinct().let { it + (ids - it.toSet()) }

/**
 * The tools by what they're for. A group opens and closes with a tap and stays the way it was left. Hold and drag moves
 * a tool within its group, or a whole group; both are remembered.
 */
@Composable
private fun ToolGroups(groups: List<ToolGroup>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("drawer", android.content.Context.MODE_PRIVATE) }
    fun saved(key: String) = prefs.getString(key, "").orEmpty().split(',').filter { it.isNotBlank() }
    var tools by remember { mutableStateOf(saved("tools").filter { it != "bin" }) }
    var order by remember { mutableStateOf(saved("toolGroups")) }
    var open by remember { mutableStateOf(saved("toolsOpen").toSet()) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    val byId = groups.associateBy { it.id }
    val shown = inOrder(groups.map { it.id }, order).mapNotNull(byId::get)
    sh.calvin.reorderable.ReorderableColumn(
        list = shown, verticalArrangement = Arrangement.spacedBy(6.dp),
        onSettle = { from, to ->
            order = shown.map { it.id }.toMutableList().apply { add(to, removeAt(from)) }
            prefs.edit().putString("toolGroups", order.joinToString(",")).apply()
        },
        onMove = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentFrequentTick) },
    ) { _, g, dragging ->
        androidx.compose.runtime.key(g.id) {
            ReorderableItem {
                val isOpen = g.id in open
                val sorted = inOrder(g.tools.map { it.id }, tools).mapNotNull { id -> g.tools.firstOrNull { it.id == id } }
                val turn by androidx.compose.animation.core.animateFloatAsState(if (isOpen) 180f else 0f, com.filex.app.ui.theme.motionSpatial(), label = "turn")
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                    color = if (dragging) cs.secondaryContainer else cs.surfaceContainer, modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .longPressDraggableHandle(onDragStarted = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) })
                                .combinedClickable(onClick = {
                                    open = if (isOpen) open - g.id else open + g.id
                                    prefs.edit().putString("toolsOpen", open.joinToString(",")).apply()
                                }, onClickLabel = if (isOpen) "Close" else "Open")
                                .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlaceIcon(g.icon, false, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // Closed, it says what's inside.
                                if (!isOpen) Text(
                                    sorted.joinToString(", ") { it.label }, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn }, tint = cs.onSurfaceVariant)
                        }
                        com.filex.app.ui.theme.Unfold(isOpen) {
                            ToolList(sorted) { now ->
                                val all = inOrder(groups.flatMap { x -> x.tools.map { it.id } } + "vault", tools).distinct()
                                tools = reordered(all, now)
                                prefs.edit().putString("tools", tools.joinToString(",")).apply()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The tools of one group, each held and dragged to where it should be. Not remembered: they carry the current click handlers. */
@Composable
private fun ToolList(tools: List<Tool>, onOrder: (List<String>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    sh.calvin.reorderable.ReorderableColumn(
        list = tools, modifier = Modifier.padding(bottom = 6.dp),
        onSettle = { from, to -> onOrder(tools.map { it.id }.toMutableList().apply { add(to, removeAt(from)) }) },
        onMove = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentFrequentTick) },
    ) { _, t, dragging ->
        androidx.compose.runtime.key(t.id) {
            ReorderableItem {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .background(if (dragging) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .longPressDraggableHandle(onDragStarted = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) })
                        .combinedClickable(onClick = t.onClick)
                        .padding(start = 11.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(t.icon, null, Modifier.size(22.dp), tint = cs.onSurfaceVariant)
                    Spacer(Modifier.width(19.dp))
                    Text(t.label, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
