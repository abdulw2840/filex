package com.filex.app.ui.apps

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var searching by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val selecting = ui.selection.isNotEmpty()

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // Coming back from the system uninstall / app-info screens: refresh.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    BackHandler {
        when {
            selecting -> vm.clearSelection()
            searching -> { searching = false; vm.setQuery("") }
            else -> onClose()
        }
    }

    fun uninstallNoRoot(app: AppEntry) {
        runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = vm::clearSelection) { Icon(Icons.Rounded.Close, "Clear") } },
                    title = { Text("${ui.selection.size} selected") },
                    actions = { IconButton(onClick = vm::selectAll) { Icon(Icons.Rounded.SelectAll, "Select all") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    title = {
                        Column {
                            Text("App manager")
                            Text(
                                "${ui.apps.size} apps" + if (!ui.root) " · no root (limited)" else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { searching = !searching; if (!searching) vm.setQuery("") }) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, "Search") }
                        Box {
                            IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
                            DropdownMenu(sortMenu, { sortMenu = false }) {
                                AppSort.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(s.label, fontWeight = if (s == ui.sort) FontWeight.Bold else null) },
                                        onClick = { vm.setSort(s); sortMenu = false },
                                    )
                                }
                            }
                        }
                        IconButton(onClick = vm::reload) { Icon(Icons.Rounded.Refresh, "Refresh") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            }
        },
        bottomBar = {
            if (selecting) {
                val apps = vm.selectedApps()
                var more by remember { mutableStateOf(false) }
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().height(52.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.export(apps) }) { Icon(Icons.Rounded.Unarchive, "Export APKs") }
                        IconButton(onClick = { if (apps.all { it.frozen }) vm.unfreeze(apps) else vm.freeze(apps) }) { Icon(Icons.Rounded.AcUnit, "Freeze / unfreeze") }
                        IconButton(onClick = { vm.clearCache(apps) }) { Icon(Icons.Rounded.CleaningServices, "Clear cache") }
                        IconButton(onClick = { confirm = Confirm.Uninstall(apps) }) { Icon(Icons.Rounded.Delete, "Uninstall") }
                        Box {
                            IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(text = { Text("Hide") }, onClick = { more = false; vm.hide(apps) })
                                DropdownMenuItem(text = { Text("Unhide / restore") }, onClick = { more = false; vm.restore(apps) })
                                DropdownMenuItem(text = { Text("Force stop") }, onClick = { more = false; vm.forceStop(apps) })
                                DropdownMenuItem(text = { Text("Clear data") }, onClick = { more = false; confirm = Confirm.ClearData(apps) })
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (searching) {
                OutlinedTextField(
                    ui.query, vm::setQuery, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    singleLine = true, placeholder = { Text("Name or package") }, shape = MaterialTheme.shapes.extraLarge,
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppFilter.entries.forEach { f ->
                    FilterChip(selected = ui.filter == f, onClick = { vm.setFilter(f) }, label = { Text("${f.label} ${ui.counts[f] ?: 0}") })
                }
            }
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (ui.loading && ui.apps.isEmpty()) LoadingIndicator(Modifier.align(Alignment.Center))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(ui.apps, key = { it.pkg }) { app ->
                        AppRow(
                            app, selected = app.pkg in ui.selection,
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
        if (app != null) AppDetailsSheet(
            app = app, root = ui.root,
            onDismiss = { details = null },
            onLaunch = {
                context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    ?: run { details = null }
            },
            onInfo = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            onExport = { vm.export(listOf(app)); details = null },
            onForceStop = { vm.forceStop(listOf(app)) },
            onClearCache = { vm.clearCache(listOf(app)) },
            onClearData = { confirm = Confirm.ClearData(listOf(app)) },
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
            title = { Text("Clear data of ${names(c.apps)}?") },
            text = { Text("All app data (accounts, settings, databases) is deleted. This can't be undone.") },
            confirmButton = { TextButton(onClick = { vm.clearData(c.apps); confirm = null }) { Text("Clear data", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
        is Confirm.Uninstall -> {
            var keep by remember { mutableStateOf(false) }
            val sys = c.apps.any { it.system }
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text("Uninstall ${names(c.apps)}?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (sys) Text("System apps are removed for your user only — restore them any time from \"Hidden & removed\".")
                        if (!ui.root) Text("Without root, Android will ask to confirm each app.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(keep, { keep = it }); Text("Keep app data")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        if (ui.root) vm.uninstall(c.apps, keep) else c.apps.filter { !it.system }.forEach(::uninstallNoRoot)
                        details = null
                    }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) }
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
    else Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Android, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun AppRow(app: AppEntry, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) cs.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AppIcon(app.pkg, 42)
            if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary, modifier = Modifier.align(Alignment.BottomEnd).size(16.dp).background(cs.surface, RoundedCornerShape(50)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                badge(app)?.let { (t, c) ->
                    Spacer(Modifier.width(6.dp))
                    Text(t, style = MaterialTheme.typography.labelSmall, color = c, modifier = Modifier.background(c.copy(alpha = 0.12f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                }
            }
            Text(app.pkg, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${app.versionName} · ${Format.size(app.apkSize)}" + if (app.isSplit) " · split" else "", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun badge(app: AppEntry): Pair<String, Color>? = when {
    app.state == AppState.REMOVED -> "Removed" to MaterialTheme.colorScheme.error
    app.state == AppState.HIDDEN -> "Hidden" to MaterialTheme.colorScheme.tertiary
    app.frozen -> "Frozen" to MaterialTheme.colorScheme.primary
    else -> null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppDetailsSheet(
    app: AppEntry, root: Boolean,
    onDismiss: () -> Unit, onLaunch: () -> Unit, onInfo: () -> Unit, onExport: () -> Unit,
    onForceStop: () -> Unit, onClearCache: () -> Unit, onClearData: () -> Unit,
    onFreeze: () -> Unit, onHide: () -> Unit, onUninstall: () -> Unit, onRestore: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.pkg, 56)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(app.label, style = MaterialTheme.typography.titleLarge)
                    Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Version ${app.versionName} (${app.versionCode}) · target SDK ${app.targetSdk}\n" +
                    "${Format.size(app.apkSize)} in ${app.apks.size} APK${if (app.isSplit) "s" else ""} · ${if (app.system) "System" else "User"} app\n" +
                    "Installed ${Format.fullDate(app.installed)} · Updated ${Format.fullDate(app.updated)}",
                style = MaterialTheme.typography.bodySmall,
            )
            val installed = app.state == AppState.INSTALLED
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed) {
                    FilledTonalButton(onClick = onLaunch) { Text("Launch") }
                    FilledTonalButton(onClick = onInfo) { Text("App info") }
                }
                FilledTonalButton(onClick = onExport) { Text(if (app.isSplit) "Export .apks" else "Export APK") }
                if (installed) {
                    FilledTonalButton(onClick = onForceStop, enabled = root) { Text("Force stop") }
                    FilledTonalButton(onClick = onClearCache, enabled = root) { Text("Clear cache") }
                    FilledTonalButton(onClick = onClearData, enabled = root) { Text("Clear data") }
                    FilledTonalButton(onClick = onFreeze, enabled = root) { Text(if (app.frozen) "Unfreeze" else "Freeze") }
                    FilledTonalButton(onClick = onHide, enabled = root) { Text("Hide") }
                    FilledTonalButton(onClick = onUninstall, enabled = root || !app.system) { Text("Uninstall") }
                } else {
                    FilledTonalButton(onClick = onRestore, enabled = root) { Text(if (app.state == AppState.HIDDEN) "Unhide" else "Restore") }
                }
            }
            if (!root) Text("Freeze, hide, clear data/cache and system-app removal need root.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
