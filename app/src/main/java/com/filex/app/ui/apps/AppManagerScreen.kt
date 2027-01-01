@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.filex.app.ui.apps

import com.filex.app.ui.common.scrolls
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.filex.app.ui.common.showSaved
import com.filex.app.core.apps.AppEntry
import com.filex.app.core.apps.AppState
import com.filex.app.core.apps.Trackers
import com.filex.app.ui.common.wallpaper
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.filex.app.ui.theme.LocalMotion
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial
import com.filex.app.ui.theme.motionSpatial

private sealed interface Confirm {
    data class ClearData(val apps: List<AppEntry>) : Confirm
    data class Uninstall(val apps: List<AppEntry>) : Confirm
    /** Freezing or hiding a system app: other features can depend on it, so it's asked first. */
    data class Freeze(val apps: List<AppEntry>, val hide: Boolean) : Confirm
}

/** What an action row in the details sheet shows: working, or what happened. */
private sealed interface RowState {
    data object Working : RowState
    data class Done(val outcome: com.filex.app.core.apps.AppActions.Outcome) : RowState
}

/** Icon and one-word name for each filter tab. */
private val AppFilter.icon: ImageVector
    get() = when (this) {
        AppFilter.USER -> Icons.Rounded.Person
        AppFilter.SYSTEM -> Icons.Rounded.Android
        AppFilter.FROZEN -> Icons.Rounded.AcUnit
        AppFilter.HIDDEN -> Icons.Rounded.VisibilityOff
        AppFilter.TRACKERS -> Icons.Rounded.PrivacyTip
    }
private val AppFilter.short: String
    get() = when (this) {
        AppFilter.USER -> "User"
        AppFilter.SYSTEM -> "System"
        AppFilter.FROZEN -> "Frozen"
        AppFilter.HIDDEN -> "Hidden"
        AppFilter.TRACKERS -> "Trackers"
    }

/**
 * App manager: an overview card (app count, storage split, root / Shizuku status) that scrolls away,
 * a filter bar that stays pinned, rich app rows, a details sheet with labelled actions, and a
 * floating toolbar while apps are selected.
 */
@Composable
fun AppManagerScreen(onClose: () -> Unit) {
    val vm: AppManagerViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    val busy by vm.busy.collectAsState()
    val access by vm.access.collectAsState()
    val motion = LocalMotion.current
    val fades = motionFastEffects<Float>(); val sizes = motionFastSpatial<androidx.compose.ui.unit.IntSize>()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var details by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var searching by remember { mutableStateOf(false) }
    // Results shown on the sheet's own rows; a fresh set for every app opened.
    var rows by remember(details) { mutableStateOf<Map<String, RowState>>(emptyMap()) }
    fun runRow(key: String, app: AppEntry, work: () -> com.filex.app.core.apps.AppActions.Outcome) {
        if (rows[key] == RowState.Working) return
        rows = rows + (key to RowState.Working)
        vm.runOne(app, work) { o -> rows = rows + (key to RowState.Done(o)) }
    }
    val selecting = ui.selection.isNotEmpty()
    val cs = MaterialTheme.colorScheme
    val pageColor = com.filex.app.ui.common.wallpaperContainer(cs.surface)

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val locate = com.filex.app.ui.common.LocalLocate.current
    LaunchedEffect(Unit) { vm.saved.collect { (m, file) -> snackbar.currentSnackbarData?.dismiss(); snackbar.showSaved(m, file, locate) } }
    // The list loads once when the screen opens (and on pull-to-refresh); coming back only re-checks
    // apps sent to Android's uninstall dialog.
    // Also re-checks root / Shizuku, so the badge is right after starting Shizuku or granting root elsewhere.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume(); vm.refreshAccess(askShizuku = false) }
    val goBack: () -> Unit = {
        when {
            selecting -> vm.clearSelection()
            searching || ui.query.isNotEmpty() -> { vm.setQuery(""); searching = false }
            else -> onClose()
        }
    }
    BackHandler(onBack = goBack)

    fun openInfo(pkg: String) {
        com.filex.app.util.Intents.start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun uninstallNoRoot(app: AppEntry) {
        vm.pendingUninstall += app.pkg
        com.filex.app.util.Intents.start(context, Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    Scaffold(
        modifier = Modifier.wallpaper(),
        // Lifted above the floating selection toolbar so messages aren't hidden behind it.
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar, Modifier.padding(bottom = if (selecting) 88.dp else 0.dp)) },
        containerColor = pageColor,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (selecting) IconButton(onClick = vm::clearSelection) { Icon(Icons.Rounded.Close, "Clear selection") }
                    else IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                title = {
                    AnimatedContent(selecting, transitionSpec = { fadeIn(fades) togetherWith fadeOut(fades) using SizeTransform(clip = false) { _, _ -> sizes } }, label = "title") { sel ->
                        if (sel) Text("${ui.selection.size} selected", fontWeight = FontWeight.SemiBold)
                        else Text("Apps", fontWeight = FontWeight.SemiBold)
                    }
                },
                actions = {
                    if (selecting) IconButton(onClick = vm::selectAll) { Icon(Icons.Rounded.SelectAll, "Select all") }
                    else {
                        IconButton(onClick = { searching = !searching; if (!searching) vm.setQuery("") }) {
                            Icon(if (searching) Icons.Rounded.SearchOff else Icons.Rounded.Search, "Search")
                        }
                        IconButton(onClick = vm::reload) { Icon(Icons.Rounded.Refresh, "Refresh") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = if (selecting) cs.secondaryContainer else pageColor),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                AnimatedVisibility(searching || ui.query.isNotEmpty(), enter = fadeIn(motionEffects()) + expandVertically(motionSpatial()), exit = fadeOut(motionFastEffects()) + shrinkVertically(motionSpatial())) {
                    SearchField(ui.query, vm::setQuery) { vm.setQuery(""); searching = false }
                }
                if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                com.filex.app.ui.common.FxPullToRefresh(
                    isRefreshing = ui.loading && ui.apps.isNotEmpty(), onRefresh = vm::reload,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = if (selecting) 112.dp else 24.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // Overview: only on the plain list, so searching and selecting get straight to the apps.
                        if (ui.query.isEmpty() && !selecting) item(key = "overview", contentType = "overview") {
                            Overview(ui, access, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 10.dp))
                        }
                        // Stays pinned at the top while the apps scroll under it.
                        stickyHeader(key = "filters", contentType = "filters") {
                            FilterBar(
                                ui.filter, ui.counts, ui.trackersScanned, vm::setFilter,
                                Modifier.fillMaxWidth().background(pageColor).padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                        if (ui.filter == AppFilter.TRACKERS) item(key = "trackers", contentType = "trackers") {
                            TrackersHeader(ui, busy, onBlockSafe = vm::blockSafeTrackersEverywhere, onRestore = vm::restoreAllTrackers)
                        }
                        item(key = "listhead", contentType = "listhead") { ListHeader(ui, onSort = vm::setSort) }
                        if (ui.apps.isEmpty()) item(key = "empty", contentType = "empty") { EmptyState(ui) }
                        itemsIndexed(ui.apps, key = { _, a -> a.pkg }, contentType = { _, _ -> "app" }) { i, app ->
                            AppRow(
                                app, ui.trackers[app.pkg], selected = app.pkg in ui.selection, selecting = selecting,
                                first = i == 0, last = i == ui.apps.lastIndex,
                                onClick = { if (selecting) vm.toggle(app.pkg) else details = app.pkg },
                                onLongClick = { vm.toggle(app.pkg) },
                                modifier = if (motion) Modifier.animateItem() else Modifier,
                            )
                        }
                    }
                }
            }
            // Floating toolbar for the selected apps.
            AnimatedVisibility(
                selecting, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                enter = fadeIn(motionEffects()) + slideInVertically(motionSpatial()) { it }, exit = fadeOut(motionFastEffects()) + slideOutVertically(motionSpatial()) { it },
            ) {
                SelectionToolbar(
                    apps = vm.selectedApps(),
                    onExport = { vm.export(it) },
                    onFreeze = {
                        when {
                            it.all { a -> a.frozen } -> vm.unfreeze(it)
                            it.any { a -> a.system } -> confirm = Confirm.Freeze(it, hide = false)
                            else -> vm.freeze(it)
                        }
                    },
                    onClearCache = { vm.clearCache(it) },
                    onUninstall = { confirm = Confirm.Uninstall(it) },
                    onHide = { if (it.any { a -> a.system }) confirm = Confirm.Freeze(it, hide = true) else vm.hide(it) },
                    onRestore = { vm.restore(it) },
                    onForceStop = { vm.forceStop(it) }, onClearData = { confirm = Confirm.ClearData(it) },
                )
            }
        }
    }

    details?.let { pkg ->
        val app = vm.find(pkg)
        if (app != null) AppDetailsSheet(
            app = app, root = ui.root, realRoot = access == "root", trackers = ui.trackers[app.pkg], rows = rows,
            // The trackers window shows its own result; only the count here needs refreshing.
            onTrackersChanged = { vm.refreshTrackers(app.pkg) },
            onDismiss = { details = null },
            onLaunch = {
                context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { Intents.start(context, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "${app.label} couldn't be opened") }
                    ?: Intents.toast(context, "${app.label} has no screen to open")
            },
            onInfo = { openInfo(app.pkg) },
            onExport = { vm.export(listOf(app)); details = null },
            // Without root or Shizuku Android only lets the user do these in its own App info screen: open it.
            onForceStop = {
                if (ui.root) runRow("stop", app) { com.filex.app.core.apps.AppActions.forceStopChecked(app.pkg) }
                else { Intents.toast(context, "Tap Force stop on this screen"); openInfo(app.pkg) }
            },
            onClearCache = {
                if (ui.root) runRow("cache", app) { com.filex.app.core.apps.AppActions.clearCacheChecked(context, app.pkg) }
                else { Intents.toast(context, "Open Storage, then Clear cache"); openInfo(app.pkg) }
            },
            onClearData = { if (ui.root) confirm = Confirm.ClearData(listOf(app)) else { Intents.toast(context, "Open Storage, then Clear data"); openInfo(app.pkg) } },
            onFreeze = {
                val a = com.filex.app.core.apps.AppActions
                when {
                    app.frozen -> runRow("freeze", app) { a.outcome(a.unfreeze(app.pkg), "Unfrozen") }
                    app.system -> confirm = Confirm.Freeze(listOf(app), hide = false)
                    else -> runRow("freeze", app) { a.outcome(a.freeze(app.pkg), "Frozen") }
                }
            },
            onHide = {
                val a = com.filex.app.core.apps.AppActions
                when {
                    app.state == AppState.HIDDEN -> runRow("hide", app) { a.outcome(a.unhide(app.pkg), "Visible again") }
                    app.system -> confirm = Confirm.Freeze(listOf(app), hide = true)
                    else -> runRow("hide", app) { a.outcome(a.hide(app.pkg), "Hidden") }
                }
            },
            onUninstall = { if (!ui.root && !app.system) uninstallNoRoot(app) else confirm = Confirm.Uninstall(listOf(app)) },
            onRestore = {
                val a = com.filex.app.core.apps.AppActions
                runRow("restore", app) { if (app.state == AppState.HIDDEN) a.outcome(a.unhide(app.pkg), "Visible again") else a.outcome(a.restore(app.pkg), "Restored") }
            },
        )
    }

    when (val c = confirm) {
        null -> Unit
        is Confirm.Freeze -> AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(if (c.hide) Icons.Rounded.VisibilityOff else Icons.Rounded.AcUnit, null) },
            title = { Text("${if (c.hide) "Hide" else "Freeze"} ${names(c.apps)}?", maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) },
            text = {
                Text(
                    if (c.hide) "A hidden app can't run, and it disappears from your home screen and from Android's Settings. " +
                        "Other features can depend on a system app: if something stops working, bring it back from the Hidden tab here."
                    else "A frozen app can't run until you unfreeze it. " +
                        "Other features can depend on a system app: if something stops working, unfreeze it from the Frozen tab here.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val a = com.filex.app.core.apps.AppActions
                    // From an app's sheet: the result shows on its own row.
                    val one = c.apps.singleOrNull()
                    when {
                        one != null && details == one.pkg && c.hide -> runRow("hide", one) { a.outcome(a.hide(one.pkg), "Hidden") }
                        one != null && details == one.pkg -> runRow("freeze", one) { a.outcome(a.freeze(one.pkg), "Frozen") }
                        c.hide -> vm.hide(c.apps)
                        else -> vm.freeze(c.apps)
                    }
                }) { Text(if (c.hide) "Hide" else "Freeze") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
        is Confirm.ClearData -> AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Rounded.DeleteSweep, null, tint = cs.error) },
            title = { Text("Clear data of ${names(c.apps)}?", maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) },
            text = { Text("All app data (accounts, settings, databases) is deleted. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    // From an app's sheet: the result shows on its Clear data row.
                    val one = c.apps.singleOrNull()
                    if (one != null && details == one.pkg) runRow("data", one) { com.filex.app.core.apps.AppActions.clearDataChecked(context, one.pkg) }
                    else vm.clearData(c.apps)
                }) { Text("Clear data", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
        is Confirm.Uninstall -> {
            var keep by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { confirm = null },
                icon = { Icon(Icons.Rounded.Delete, null, tint = cs.error) },
                title = { Text("Uninstall ${names(c.apps)}?", maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) },
                text = {
                    Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (c.apps.any { it.system }) Text("System apps are removed for your user only — restore them any time from \"Hidden\".")
                        if (!ui.root) Text("Without root or Shizuku, Android asks to confirm each app.")
                        if (!ui.root && c.apps.any { it.system }) Text(
                            if (c.apps.all { it.system }) "System apps can't be removed without root or Shizuku." else "System apps are skipped: they need root or Shizuku.",
                            color = cs.error,
                        )
                        if (ui.root) Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable { keep = !keep }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(keep, { keep = it }); Text("Keep app data")
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = ui.root || c.apps.any { !it.system }, onClick = {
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

// ---------------------------------------------------------------------------------------- top parts

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainerHigh).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = cs.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Name or package", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                query, onQuery, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        IconButton(onClick = { if (query.isNotEmpty()) onQuery("") else onClose() }) { Icon(Icons.Rounded.Close, "Clear") }
    }
}

/** The big card at the top: how many apps, how the space splits, and what filex can do here. */
@Composable
private fun Overview(ui: AppListUi, access: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val user = ui.counts[AppFilter.USER] ?: 0
    val system = ui.counts[AppFilter.SYSTEM] ?: 0
    val total = (ui.userBytes + ui.systemBytes).coerceAtLeast(1)
    val userShare by animateFloatAsState((ui.userBytes.toFloat() / total).coerceIn(0.02f, 0.98f), motionSpatial(), label = "share")
    Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (ui.loading && user + system == 0) "…" else "${user + system}",
                        style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                    )
                    Text("apps on this phone", style = MaterialTheme.typography.titleSmall, color = cs.onPrimaryContainer.copy(alpha = 0.8f))
                }
                AccessBadge(access)
            }
            // Space taken by your apps vs. system apps.
            Row(Modifier.fillMaxWidth().height(14.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(userShare).fillMaxSize().clip(RoundedCornerShape(7.dp)).background(cs.primary))
                Box(Modifier.weight(1f - userShare).fillMaxSize().clip(RoundedCornerShape(7.dp)).background(cs.onPrimaryContainer.copy(alpha = 0.25f)))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Legend(cs.primary, "Your apps", "$user · ${Format.size(ui.userBytes)}", Modifier.weight(1f))
                Legend(cs.onPrimaryContainer.copy(alpha = 0.35f), "System", "$system · ${Format.size(ui.systemBytes)}", Modifier.weight(1f))
            }
            if (access.isEmpty()) Text(
                "No root or Shizuku: Android asks you to confirm each action, and freezing or hiding isn't possible.",
                style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun AccessBadge(access: String) {
    val cs = MaterialTheme.colorScheme
    val (label, on) = when (access) {
        "root" -> "Root" to true
        "Shizuku" -> "Shizuku" to true
        else -> "No root" to false
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (on) cs.primary else cs.onPrimaryContainer.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (on) Icons.Rounded.AdminPanelSettings else Icons.Rounded.Info, null, Modifier.size(16.dp), tint = if (on) cs.onPrimary else cs.onPrimaryContainer)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimary else cs.onPrimaryContainer, maxLines = 1)
    }
}

@Composable
private fun Legend(color: Color, title: String, value: String, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(value, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
        }
    }
}

/** One row of five tabs (icon, name, count). The picked one gets a filled, squarer pill. */
@Composable
private fun FilterBar(selected: AppFilter, counts: Map<AppFilter, Int>, trackersScanned: Boolean, onPick: (AppFilter) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainerHigh).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AppFilter.entries.forEach { f ->
                val sel = f == selected
                val bg by animateColorAsState(if (sel) cs.secondaryContainer else Color.Transparent, motionFastEffects(), label = "tab")
                val fg by animateColorAsState(if (sel) cs.onSecondaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "tabfg")
                val corner by animateDpAsState(if (sel) 18.dp else 24.dp, motionFastSpatial(), label = "corner")
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(corner)).background(bg).clickable { onPick(f) }.padding(vertical = 8.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(f.icon, null, Modifier.size(20.dp), tint = fg)
                    Spacer(Modifier.height(2.dp))
                    // Shrinks a little instead of cutting the word on narrow screens / big fonts.
                    BasicText(
                        f.short, maxLines = 1,
                        style = MaterialTheme.typography.labelMedium.copy(color = fg, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center),
                        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp),
                    )
                    Text(
                        if (f == AppFilter.TRACKERS && !trackersScanned) "…" else "${counts[f] ?: 0}",
                        style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.75f), maxLines = 1,
                    )
                }
            }
        }
    }
}

/** "82 apps" with the sort choice right beside the list it sorts. */
@Composable
private fun ListHeader(ui: AppListUi, onSort: (AppSort) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 4.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (ui.query.isNotEmpty()) "${ui.apps.size} found" else "${ui.apps.size} app${if (ui.apps.size == 1) "" else "s"}",
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
        )
        if (ui.filter != AppFilter.TRACKERS) Box {
            TextButton(onClick = { menu = true }) {
                Icon(Icons.AutoMirrored.Rounded.Sort, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(ui.sort.label, maxLines = 1)
            }
            DropdownMenu(menu, { menu = false }) {
                AppSort.entries.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(s.label) },
                        trailingIcon = { if (s == ui.sort) Icon(Icons.Rounded.Check, null, tint = cs.primary) },
                        onClick = { onSort(s); menu = false },
                    )
                }
            }
        } else Text("Most trackers first", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
    }
}

@Composable
private fun EmptyState(ui: AppListUi) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ui.loading || (ui.filter == AppFilter.TRACKERS && !ui.trackersScanned)) {
            LoadingIndicator()
            Text(if (ui.filter == AppFilter.TRACKERS) "Looking for trackers…" else "Loading apps…", color = cs.onSurfaceVariant)
        } else {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Icon(if (ui.query.isNotEmpty()) Icons.Rounded.SearchOff else ui.filter.icon, null, Modifier.size(32.dp), tint = cs.onSurfaceVariant)
            }
            Text(
                when {
                    ui.query.isNotEmpty() -> "No app matches \"${ui.query}\""
                    ui.filter == AppFilter.FROZEN -> "No frozen apps"
                    ui.filter == AppFilter.HIDDEN -> "Nothing hidden or removed"
                    ui.filter == AppFilter.TRACKERS -> "No trackers found"
                    else -> "No apps here"
                },
                color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------- rows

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
private fun Pill(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(12.dp), tint = color); Spacer(Modifier.width(4.dp)) }
        Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

@Composable
private fun StatusPills(app: AppEntry) {
    val cs = MaterialTheme.colorScheme
    when {
        app.state == AppState.REMOVED -> Pill("Removed", cs.error)
        app.state == AppState.HIDDEN -> Pill("Hidden", cs.tertiary, Icons.Rounded.VisibilityOff)
        app.frozen -> Pill("Frozen", cs.primary, Icons.Rounded.AcUnit)
    }
    if (app.concealed) Pill("Hidden by the system", cs.tertiary, Icons.Rounded.VisibilityOff)
}

/** Grouped list: rows share one rounded container (big outer corners, small inner ones). */
@Composable
private fun AppRow(
    app: AppEntry, trackers: Trackers.Count?, selected: Boolean, selecting: Boolean, first: Boolean, last: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val big = 22.dp; val small = 6.dp
    val shape = RoundedCornerShape(
        topStart = if (first) big else small, topEnd = if (first) big else small,
        bottomStart = if (last) big else small, bottomEnd = if (last) big else small,
    )
    val bg by animateColorAsState(if (selected) cs.secondaryContainer else cs.surfaceContainerLow, motionFastEffects(), label = "row")
    Row(
        modifier.fillMaxWidth().clip(shape).background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The icon turns into a tick when picked (and back).
        val turn = motionFastSpatial<Float>(); val fade = motionFastEffects<Float>()
        AnimatedContent(selected, transitionSpec = { (scaleIn(turn) + fadeIn(fade)) togetherWith (scaleOut(turn) + fadeOut(fade)) }, label = "pick") { sel ->
            if (sel) Box(Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(cs.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, tint = cs.onPrimary)
            } else Box(Modifier.alpha(if (app.frozen || app.state != AppState.INSTALLED) 0.5f else 1f)) { AppIcon(app.pkg, 46) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(app.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(app.versionName.takeIf { it.isNotBlank() }?.let { "v$it" }, Format.size(app.apkSize)).joinToString("  ·  "),
                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val t = trackers?.takeIf { it.trackers > 0 }
            if (t != null || app.frozen || app.concealed || app.state != AppState.INSTALLED) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPills(app)
                if (t != null) Pill(
                    when {
                        t.blocked >= t.trackers -> "${t.trackers} blocked"
                        t.blocked > 0 -> "${t.blocked}/${t.trackers} trackers blocked"
                        else -> "${t.trackers} tracker${if (t.trackers == 1) "" else "s"}"
                    },
                    if (t.blocked >= t.trackers) cs.primary else cs.tertiary, Icons.Rounded.PrivacyTip,
                )
            }
        }
        if (!selecting) Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant.copy(alpha = 0.6f))
    }
}

/** Floating pill for selected apps: each action with its name under the icon. */
@Composable
private fun SelectionToolbar(
    apps: List<AppEntry>,
    onExport: (List<AppEntry>) -> Unit, onFreeze: (List<AppEntry>) -> Unit, onClearCache: (List<AppEntry>) -> Unit,
    onUninstall: (List<AppEntry>) -> Unit, onHide: (List<AppEntry>) -> Unit, onRestore: (List<AppEntry>) -> Unit,
    onForceStop: (List<AppEntry>) -> Unit, onClearData: (List<AppEntry>) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var more by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(32.dp), color = cs.surfaceContainerHighest, shadowElevation = 8.dp, tonalElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToolbarAction(Icons.Rounded.Unarchive, "Export") { onExport(apps) }
            ToolbarAction(Icons.Rounded.AcUnit, if (apps.isNotEmpty() && apps.all { it.frozen }) "Unfreeze" else "Freeze") { onFreeze(apps) }
            ToolbarAction(Icons.Rounded.CleaningServices, "Cache") { onClearCache(apps) }
            ToolbarAction(Icons.Rounded.Delete, "Uninstall", danger = true) { onUninstall(apps) }
            Box {
                ToolbarAction(Icons.Rounded.MoreVert, "More") { more = true }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("Hide") }, leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) }, onClick = { more = false; onHide(apps) })
                    DropdownMenuItem(text = { Text("Unhide / restore") }, leadingIcon = { Icon(Icons.Rounded.Restore, null) }, onClick = { more = false; onRestore(apps) })
                    DropdownMenuItem(text = { Text("Force stop") }, leadingIcon = { Icon(Icons.Rounded.Block, null) }, onClick = { more = false; onForceStop(apps) })
                    DropdownMenuItem(text = { Text("Clear data") }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) }, onClick = { more = false; onClearData(apps) })
                }
            }
        }
    }
}

@Composable
private fun ToolbarAction(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tint = if (danger) cs.error else cs.onSurface
    Column(
        // 5 × 58 dp still fits a 360 dp phone with the toolbar's margins (64 dp overflowed).
        Modifier.width(58.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = tint)
        Spacer(Modifier.height(2.dp))
        BasicText(
            label, maxLines = 1,
            style = MaterialTheme.typography.labelSmall.copy(color = tint, textAlign = TextAlign.Center),
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 11.sp),
        )
    }
}

// ---------------------------------------------------------------------------------------- details

@Composable
private fun AppDetailsSheet(
    app: AppEntry, root: Boolean, realRoot: Boolean, trackers: Trackers.Count?, rows: Map<String, RowState>, onTrackersChanged: (String) -> Unit,
    onDismiss: () -> Unit, onLaunch: () -> Unit, onInfo: () -> Unit, onExport: () -> Unit,
    onForceStop: () -> Unit, onClearCache: () -> Unit, onClearData: () -> Unit,
    onFreeze: () -> Unit, onHide: () -> Unit, onUninstall: () -> Unit, onRestore: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var ssaid by remember { mutableStateOf(false) }
    if (ssaid) SsaidDialog(app.pkg, app.label) { ssaid = false }
    var trackerSheet by remember { mutableStateOf(false) }
    if (trackerSheet) TrackersDialog(app.pkg, app.label, onDismiss = { trackerSheet = false }, onChanged = onTrackersChanged)
    val installed = app.state == AppState.INSTALLED
    // Data and cache sizes: root first, then Shizuku; only without both is "Usage access" asked for.
    // Measured again after clearing cache or data, so the tiles show the new sizes.
    // Keyed on the row states themselves: a second clear goes Done → Working → Done and re-measures each time.
    val storage by produceState<com.filex.app.core.apps.AppStorage.Result?>(null, app.pkg, rows["cache"], rows["data"]) {
        value = withContext(Dispatchers.IO) { com.filex.app.core.apps.AppStorage.load(ctx, app.pkg) }
    }
    val needsPriv = "Needs root or Shizuku"

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.surfaceContainerLow) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Who it is.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    AppIcon(app.pkg, 56)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(app.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(app.pkg, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill(if (app.system) "System" else "User", cs.secondary)
                        if (app.isSplit) Pill("Split", cs.secondary)
                        StatusPills(app)
                    }
                }
            }
            // The everyday actions, big.
            if (installed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onLaunch, modifier = Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Open", maxLines = 1)
                }
                FilledTonalButton(onClick = onInfo, modifier = Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.Rounded.Info, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Info", maxLines = 1)
                }
                FilledTonalButton(onClick = onExport, modifier = Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.Rounded.Unarchive, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export", maxLines = 1)
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRestore, enabled = root && rows["restore"] != RowState.Working, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(if (app.state == AppState.HIDDEN) Icons.Rounded.Visibility else Icons.Rounded.Restore, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text(if (app.state == AppState.HIDDEN) "Unhide" else "Restore", maxLines = 1)
                }
                FilledTonalButton(onClick = onExport, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Rounded.Unarchive, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export APK", maxLines = 1)
                }
            }
            // Facts as small tiles, two per row.
            com.filex.app.ui.common.BalancedGrid(columns = 2, gap = 8.dp) {
                Fact("Version", app.versionName.ifBlank { "—" })
                Fact("Build", "${app.versionCode}")
                Fact("App size", Format.size(app.apkSize))
                Fact("Made for", "Android SDK ${app.targetSdk}")
                storage?.sizes?.let { z ->
                    Fact("Data", Format.size(z.data))
                    Fact("Cache", Format.size(z.cache))
                }
                Fact("Installed", Format.date(app.installed).ifBlank { "—" })
                Fact("Updated", Format.date(app.updated).ifBlank { "—" })
            }
            if (storage?.needsUsageAccess == true) Text(
                "Allow Usage access to see data and cache sizes",
                style = MaterialTheme.typography.labelLarge, color = cs.primary,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                    com.filex.app.util.Intents.start(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.padding(vertical = 4.dp),
            )
            // Restore / unhide result (no rows for those apps).
            if (!installed) ((rows["restore"] ?: rows["hide"]) as? RowState.Done)?.outcome?.let { o -> ResultLine(o) }
            if (installed) {
                Section("Privacy") {
                    val t = trackers
                    ActionRow(
                        Icons.Rounded.PrivacyTip, "Trackers",
                        when {
                            t == null -> "See what this app reports, and block it"
                            t.trackers == 0 -> "No known trackers found"
                            t.blocked > 0 -> "${t.trackers} found · ${t.blocked} blocked"
                            else -> "${t.trackers} found · tap to block"
                        },
                        tone = if ((t?.trackers ?: 0) > (t?.blocked ?: 0)) cs.tertiary else cs.primary,
                    ) { trackerSheet = true }
                    // Changing it edits a system file: real root only (Shizuku can't).
                    ActionRow(Icons.Rounded.Fingerprint, "Android ID", if (realRoot) "Change the ID this app sees" else "Needs root", enabled = realRoot) { ssaid = true }
                }
                Section("Control") {
                    ActionRow(Icons.Rounded.Block, "Force stop", "Close it completely, right now", state = rows["stop"], onClick = onForceStop)
                    ActionRow(Icons.Rounded.CleaningServices, "Clear cache", "Free temporary files; nothing important is lost", state = rows["cache"], onClick = onClearCache)
                    ActionRow(
                        Icons.Rounded.AcUnit, if (app.frozen) "Unfreeze" else "Freeze",
                        if (!root) needsPriv else if (app.frozen) "Let it run and show up again" else "Stop it from running without uninstalling",
                        enabled = root, state = rows["freeze"], onClick = onFreeze,
                    )
                    ActionRow(Icons.Rounded.VisibilityOff, "Hide", if (root) "Hidden from the launcher and other apps" else needsPriv, enabled = root, state = rows["hide"], onClick = onHide)
                }
                Section("Danger zone", danger = true) {
                    ActionRow(Icons.Rounded.DeleteSweep, "Clear data", "Deletes accounts, settings and files of this app", tone = cs.error, state = rows["data"], onClick = onClearData)
                    ActionRow(
                        Icons.Rounded.Delete, "Uninstall",
                        if (app.system) (if (root) "Removed for you only; can be restored" else needsPriv) else "Remove the app",
                        tone = cs.error, enabled = root || !app.system, onClick = onUninstall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Section(title: String, danger: Boolean = false, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = if (danger) cs.error else cs.primary, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Column(Modifier.clip(RoundedCornerShape(22.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    }
}

@Composable
private fun ResultLine(o: com.filex.app.core.apps.AppActions.Outcome) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (o.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, Modifier.size(16.dp), tint = if (o.ok) cs.primary else cs.error)
        Spacer(Modifier.width(6.dp))
        Text(o.text, style = MaterialTheme.typography.labelMedium, color = if (o.ok) cs.primary else cs.error)
    }
}

/**
 * A labelled action: coloured icon, name, one line saying what it does. While it runs a spinner replaces
 * the arrow; afterwards the line says what happened (green tick or red message).
 */
@Composable
private fun ActionRow(
    icon: ImageVector, title: String, hint: String, tone: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true,
    state: RowState? = null, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val working = state == RowState.Working
    Row(
        Modifier.fillMaxWidth().background(cs.surfaceContainerHigh).clickable(enabled = enabled && !working, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(tone.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tone)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).animateContentSize(motionSpatial())) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (tone == cs.error) cs.error else cs.onSurface)
            when (state) {
                is RowState.Done -> ResultLine(state.outcome)
                RowState.Working -> Text("Working…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                null -> Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (working) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
        else Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant.copy(alpha = 0.5f))
    }
}

// ---------------------------------------------------------------------------------------- trackers view

/** Top of the Trackers view: how much is blocked, one tap blocks the safe ones in every user app, or undoes everything. */
@Composable
private fun TrackersHeader(ui: AppListUi, busy: Boolean, onBlockSafe: () -> Unit, onRestore: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val apps = ui.apps.size
    val total = ui.apps.sumOf { ui.trackers[it.pkg]?.trackers ?: 0 }
    val blocked = ui.apps.sumOf { ui.trackers[it.pkg]?.blocked ?: 0 }
    val progress by animateFloatAsState(if (total == 0) 0f else blocked.toFloat() / total, motionSpatial(), label = "blocked")
    Surface(
        shape = RoundedCornerShape(28.dp), color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).padding(bottom = 4.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(cs.tertiary), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PrivacyTip, null, Modifier.size(28.dp), tint = cs.onTertiary)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (!ui.trackersScanned) "Looking…" else "$total trackers", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("in ${Format.count(apps, "app")} · $blocked blocked", style = MaterialTheme.typography.labelLarge, color = cs.onTertiaryContainer.copy(alpha = 0.8f))
                }
            }
            // How much is blocked so far.
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(cs.onTertiaryContainer.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxWidth(progress).height(10.dp).clip(RoundedCornerShape(5.dp)).background(cs.tertiary))
            }
            Text(
                "\"Block safe ones\" covers your own apps (not system apps) and skips anything that could break notifications, logins or app start-up. Open an app to choose yourself.",
                style = MaterialTheme.typography.labelSmall, color = cs.onTertiaryContainer.copy(alpha = 0.85f),
            )
            if (!ui.canBlock) Text(
                "Needs root (Shizuku started through adb can't change app components).",
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onTertiaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRestore, enabled = ui.canBlock && !busy, modifier = Modifier.weight(1f)) { Text("Restore all", maxLines = 1) }
                Button(
                    onClick = onBlockSafe, enabled = ui.trackersScanned && ui.canBlock && !busy, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = cs.tertiary, contentColor = cs.onTertiary),
                ) { Text("Block safe ones", maxLines = 1) }
            }
        }
    }
}
