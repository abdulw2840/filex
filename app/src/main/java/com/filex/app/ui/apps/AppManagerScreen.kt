package com.filex.app.ui.apps

import com.filex.app.util.Intents
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.PrivacyTip
import com.filex.app.ui.common.wallpaper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.filex.app.core.apps.AppEntry
import com.filex.app.core.apps.AppState
import com.filex.app.util.Format

private sealed interface Confirm {
    data class ClearData(val apps: List<AppEntry>) : Confirm
    data class Uninstall(val apps: List<AppEntry>) : Confirm
}

@Composable
fun AppManagerScreen(onClose: () -> Unit) {
    val vm: AppManagerViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    val busy by vm.busy.collectAsState()
    val access by vm.access.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var sortMenu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val selecting = ui.selection.isNotEmpty()
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // The list loads once when the screen opens (and on pull-to-refresh); coming back only re-checks
    // apps sent to Android's uninstall dialog.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }
    val goBack: () -> Unit = {
        when {
            selecting -> vm.clearSelection()
            ui.query.isNotEmpty() -> vm.setQuery("")
            else -> onClose()
        }
    }
    BackHandler(onBack = goBack)

    fun openInfo(pkg: String) {
        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun uninstallNoRoot(app: AppEntry) {
        vm.pendingUninstall += app.pkg
        runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    Scaffold(
        modifier = Modifier.wallpaper(),
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = com.filex.app.ui.common.wallpaperContainer(cs.surface),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (selecting) IconButton(onClick = vm::clearSelection) { Icon(Icons.Rounded.Close, "Clear selection") }
                    else IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                title = {
                    if (selecting) Text("${ui.selection.size} selected")
                    else Column {
                        Text("Apps", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${ui.apps.size} shown" + if (!ui.root) " · no root or Shizuku, limited" else " · via $access",
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (selecting) IconButton(onClick = vm::selectAll) { Icon(Icons.Rounded.SelectAll, "Select all") }
                    else IconButton(onClick = vm::reload) { Icon(Icons.Rounded.Refresh, "Refresh") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = if (selecting) cs.secondaryContainer else cs.surface),
            )
        },
        bottomBar = {
            if (selecting) {
                val apps = vm.selectedApps()
                var more by remember { mutableStateOf(false) }
                Surface(color = cs.surfaceContainer) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { vm.export(apps) }) { Icon(Icons.Rounded.Unarchive, "Export APKs") }
                        IconButton(onClick = { if (apps.all { it.frozen }) vm.unfreeze(apps) else vm.freeze(apps) }) { Icon(Icons.Rounded.AcUnit, "Freeze / unfreeze") }
                        IconButton(onClick = { vm.clearCache(apps) }) { Icon(Icons.Rounded.CleaningServices, "Clear cache") }
                        IconButton(onClick = { confirm = Confirm.Uninstall(apps) }) { Icon(Icons.Rounded.Delete, "Uninstall", tint = cs.error) }
                        Box {
                            IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(text = { Text("Hide") }, leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) }, onClick = { more = false; vm.hide(apps) })
                                DropdownMenuItem(text = { Text("Unhide / restore") }, leadingIcon = { Icon(Icons.Rounded.Restore, null) }, onClick = { more = false; vm.restore(apps) })
                                DropdownMenuItem(text = { Text("Force stop") }, leadingIcon = { Icon(Icons.Rounded.Block, null) }, onClick = { more = false; vm.forceStop(apps) })
                                DropdownMenuItem(text = { Text("Clear data") }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) }, onClick = { more = false; confirm = Confirm.ClearData(apps) })
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // Search pill with sort on the right.
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(48.dp)
                    .clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (ui.query.isEmpty()) Text("Search name or package", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    BasicTextField(
                        ui.query, vm::setQuery, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary), modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (ui.query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        AppSort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.label) },
                                trailingIcon = { if (s == ui.sort) Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary) },
                                onClick = { vm.setSort(s); sortMenu = false },
                            )
                        }
                    }
                }
            }
            if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            com.filex.app.ui.common.FxPullToRefresh(
                isRefreshing = ui.loading && ui.apps.isNotEmpty(), onRefresh = vm::reload,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // Filters and the Trackers card scroll away with the list, so the list gets the whole screen
                // (fixed above it they left only a small strip to scroll in).
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    item(key = "filters", contentType = "filters") {
                        com.filex.app.ui.common.BalancedGrid(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                            AppFilter.entries.forEach { f ->
                                com.filex.app.ui.common.OptionButton(ui.filter == f, f.label, { vm.setFilter(f) }, hint = "${ui.counts[f] ?: 0} apps", showCheck = false)
                            }
                        }
                    }
                    if (ui.filter == AppFilter.TRACKERS) item(key = "trackers", contentType = "trackers") {
                        TrackersHeader(ui, onBlockSafe = vm::blockSafeTrackersEverywhere, onRestore = vm::restoreAllTrackers)
                    }
                    if (ui.apps.isEmpty()) item(key = "empty", contentType = "empty") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            if (ui.loading) LoadingIndicator()
                            else Text(if (ui.filter == AppFilter.TRACKERS && !ui.trackersScanned) "Looking for trackers…" else "No apps here", color = cs.onSurfaceVariant)
                        }
                    }
                    itemsIndexed(ui.apps, key = { _, a -> a.pkg }) { i, app ->
                        AppRow(
                            app, ui.trackers[app.pkg], selected = app.pkg in ui.selection,
                            first = i == 0, last = i == ui.apps.lastIndex,
                            onClick = { if (selecting) vm.toggle(app.pkg) else details = app.pkg },
                            onLongClick = { vm.toggle(app.pkg) },
                        )
                    }
                }
            }
        }
    }

    details?.let { pkg ->
        val app = vm.find(pkg)
        if (app != null) AppDetailsDialog(
            app = app, root = ui.root, trackers = ui.trackers[app.pkg],
            onTrackersChanged = { msg -> vm.refreshTrackers(app.pkg); vm.message(msg) },
            onDismiss = { details = null },
            onLaunch = {
                context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            onInfo = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            onExport = { vm.export(listOf(app)); details = null },
            // Without root or Shizuku Android only lets the user do these in its own App info screen: open it.
            onForceStop = { if (ui.root) vm.forceStop(listOf(app)) else { Intents.toast(context, "Tap Force stop on this screen"); openInfo(app.pkg) } },
            onClearCache = { if (ui.root) vm.clearCache(listOf(app)) else { Intents.toast(context, "Open Storage, then Clear cache"); openInfo(app.pkg) } },
            onClearData = { if (ui.root) confirm = Confirm.ClearData(listOf(app)) else { Intents.toast(context, "Open Storage, then Clear data"); openInfo(app.pkg) } },
            onFreeze = { if (app.frozen) vm.unfreeze(listOf(app)) else vm.freeze(listOf(app)) },
            onHide = { if (app.state == AppState.HIDDEN) vm.unhide(listOf(app)) else vm.hide(listOf(app)) },
            onUninstall = { if (!ui.root && !app.system) uninstallNoRoot(app) else confirm = Confirm.Uninstall(listOf(app)) },
            onRestore = { vm.restore(listOf(app)) },
        )
    }

    when (val c = confirm) {
        null -> Unit
        is Confirm.ClearData -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Clear data of ${names(c.apps)}?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { Text("All app data (accounts, settings, databases) is deleted. This can't be undone.") },
            confirmButton = { TextButton(onClick = { vm.clearData(c.apps); confirm = null }) { Text("Clear data", color = cs.error) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
        is Confirm.Uninstall -> {
            var keep by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text("Uninstall ${names(c.apps)}?", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (c.apps.any { it.system }) Text("System apps are removed for your user only — restore them any time from \"Hidden & removed\".")
                        if (!ui.root) Text("Without root, Android asks to confirm each app.")
                        Row(Modifier.clickable { keep = !keep }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(keep, { keep = it }); Text("Keep app data")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        if (ui.root) vm.uninstall(c.apps, keep) else c.apps.filter { !it.system }.forEach(::uninstallNoRoot)
                        details = null
                    }) { Text("Uninstall", color = cs.error) }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            )
        }
    }
}

private fun names(apps: List<AppEntry>) = if (apps.size == 1) apps[0].label else "${apps.size} apps"

@Composable
private fun AppIcon(pkg: String, size: Int) {
    val icon = AppIcons.forPackage(pkg)
    if (icon != null) Image(icon, null, Modifier.size(size.dp))
    else Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(size.dp * 0.3f)).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Android, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun statusPills(app: AppEntry) {
    val cs = MaterialTheme.colorScheme
    when {
        app.state == AppState.REMOVED -> Pill("Removed", cs.error)
        app.state == AppState.HIDDEN -> Pill("Hidden", cs.tertiary)
        app.frozen -> Pill("Frozen", cs.primary)
    }
}

/** Grouped list: rows share one rounded container (big outer corners, small inner ones). */
@Composable
private fun AppRow(app: AppEntry, trackers: com.filex.app.core.apps.Trackers.Count?, selected: Boolean, first: Boolean, last: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val big = 20.dp; val small = 6.dp
    val shape = RoundedCornerShape(
        topStart = if (first) big else small, topEnd = if (first) big else small,
        bottomStart = if (last) big else small, bottomEnd = if (last) big else small,
    )
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) cs.secondaryContainer else cs.surfaceContainerLow)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AppIcon(app.pkg, 44)
            if (selected) Icon(
                Icons.Rounded.CheckCircle, null, tint = cs.primary,
                modifier = Modifier.align(Alignment.BottomEnd).size(18.dp).background(cs.surface, RoundedCornerShape(50)),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    app.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                statusPills(app)
            }
            Text(app.pkg, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (trackers != null && trackers.trackers > 0) Text(
                "${trackers.trackers} tracker${if (trackers.trackers == 1) "" else "s"}" +
                    if (trackers.blocked > 0) " · ${trackers.blocked} blocked" else "",
                style = MaterialTheme.typography.labelSmall, maxLines = 1,
                color = if (trackers.blocked >= trackers.trackers) cs.primary else cs.tertiary,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(Format.size(app.apkSize), style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
            Text(app.versionName.take(14), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

private data class Action(val icon: ImageVector, val label: String, val enabled: Boolean, val danger: Boolean = false, val onClick: () -> Unit)

@Composable
private fun AppDetailsDialog(
    app: AppEntry, root: Boolean, trackers: com.filex.app.core.apps.Trackers.Count?, onTrackersChanged: (String) -> Unit,
    onDismiss: () -> Unit, onLaunch: () -> Unit, onInfo: () -> Unit, onExport: () -> Unit,
    onForceStop: () -> Unit, onClearCache: () -> Unit, onClearData: () -> Unit,
    onFreeze: () -> Unit, onHide: () -> Unit, onUninstall: () -> Unit, onRestore: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var ssaid by remember { mutableStateOf(false) }
    if (ssaid) SsaidDialog(app.pkg, app.label) { ssaid = false }
    var trackerSheet by remember { mutableStateOf(false) }
    if (trackerSheet) TrackersDialog(app.pkg, app.label, onDismiss = { trackerSheet = false }, onChanged = onTrackersChanged)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 460.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app.pkg, 52)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(app.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.pkg, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill(if (app.system) "System" else "User", cs.secondary)
                            if (app.isSplit) Pill("Split", cs.secondary)
                            statusPills(app)
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close") }
                }
                // Info: two aligned columns.
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    InfoRow("Version", "${app.versionName} (${app.versionCode})", "Size", Format.size(app.apkSize))
                    InfoRow("Target SDK", "${app.targetSdk}", "APKs", "${app.apks.size}")
                    InfoRow("Installed", Format.date(app.installed), "Updated", Format.date(app.updated))
                    // Data and cache sizes: root first, then Shizuku; only without both is "Usage access" asked for.
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val loaded by androidx.compose.runtime.produceState<com.filex.app.core.apps.AppStorage.Result?>(null, app.pkg) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.core.apps.AppStorage.load(ctx, app.pkg) }
                    }
                    loaded?.sizes?.let { z -> InfoRow("Data", Format.size(z.data), "Cache", Format.size(z.cache)) }
                        ?: if (loaded?.needsUsageAccess == true) Text(
                            "Allow Usage access to see data and cache sizes",
                            style = MaterialTheme.typography.labelMedium, color = cs.primary,
                            modifier = Modifier.clickable {
                                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            },
                        ) else Unit
                }
                val installed = app.state == AppState.INSTALLED
                val actions = if (installed) listOf(
                    Action(Icons.AutoMirrored.Rounded.OpenInNew, "Launch", true, onClick = onLaunch),
                    Action(Icons.Rounded.Info, "App info", true, onClick = onInfo),
                    Action(Icons.Rounded.Unarchive, if (app.isSplit) "Export APKS" else "Export APK", true, onClick = onExport),
                    Action(Icons.Rounded.Block, "Force stop", true, onClick = onForceStop),
                    Action(Icons.Rounded.CleaningServices, "Clear cache", true, onClick = onClearCache),
                    Action(Icons.Rounded.DeleteSweep, "Clear data", true, danger = root, onClick = onClearData),
                    Action(Icons.Rounded.AcUnit, if (app.frozen) "Unfreeze" else "Freeze", root, onClick = onFreeze),
                    Action(Icons.Rounded.VisibilityOff, "Hide", root, onClick = onHide),
                    Action(Icons.Rounded.Fingerprint, "Android ID", root) { ssaid = true },
                    // Always opens: without root it still shows what's inside.
                    Action(androidx.compose.material.icons.Icons.Rounded.PrivacyTip, "Trackers", true) { trackerSheet = true },
                    Action(Icons.Rounded.Delete, "Uninstall", root || !app.system, danger = true, onClick = onUninstall),
                ) else listOf(
                    Action(if (app.state == AppState.HIDDEN) Icons.Rounded.Visibility else Icons.Rounded.Restore,
                        if (app.state == AppState.HIDDEN) "Unhide" else "Restore", root, onClick = onRestore),
                    Action(Icons.Rounded.Unarchive, "Export APK", true, onClick = onExport),
                )
                // Even rows of three; a short last row shares the full width.
                com.filex.app.ui.common.BalancedGrid(columns = 3) {
                    actions.forEach { a -> ActionTile(a, Modifier) }
                }
                if (!root) Text(
                    "Freeze, hide, clear and system-app removal need root or Shizuku.",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InfoRow(l1: String, v1: String, l2: String, v2: String) {
    Row(Modifier.fillMaxWidth()) {
        InfoCell(l1, v1, Modifier.weight(1f))
        InfoCell(l2, v2, Modifier.weight(1f))
    }
}

@Composable
private fun InfoCell(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ActionTile(a: Action, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val tint = if (a.danger) cs.error else cs.onSecondaryContainer
    Column(
        modifier.height(76.dp).clip(RoundedCornerShape(18.dp))
            .background(if (a.danger) cs.errorContainer.copy(alpha = 0.45f) else cs.secondaryContainer)
            .clickable(enabled = a.enabled, onClick = a.onClick)
            .alpha(if (a.enabled) 1f else 0.38f)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(a.icon, null, tint = tint)
        Spacer(Modifier.height(6.dp))
        Text(a.label, style = MaterialTheme.typography.labelMedium, color = tint, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Top of the Trackers view: one tap blocks the safe ones in every user app, or undoes everything. */
@Composable
private fun TrackersHeader(ui: AppListUi, onBlockSafe: () -> Unit, onRestore: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val apps = ui.apps.size
    val total = ui.apps.sumOf { ui.trackers[it.pkg]?.trackers ?: 0 }
    Column(
        Modifier.padding(horizontal = 4.dp, vertical = 4.dp).padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(cs.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (!ui.trackersScanned) "Looking for trackers…" else "$total trackers in $apps apps",
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        )
        Text(
            "\"Block safe ones\" covers your own apps (not system apps) and skips anything that could break notifications, logins or app start-up. Open an app to choose yourself.",
            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedButton(onClick = onRestore, modifier = Modifier.weight(1f)) { Text("Restore all", maxLines = 1) }
            androidx.compose.material3.Button(onClick = onBlockSafe, enabled = ui.trackersScanned && ui.root, modifier = Modifier.weight(1f)) { Text("Block safe ones", maxLines = 1) }
        }
    }
}
