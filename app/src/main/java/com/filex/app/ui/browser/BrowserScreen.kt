package com.filex.app.ui.browser

import com.filex.app.ui.common.scrolls
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.repeatOnLifecycle
import com.filex.app.ui.common.showSaved
import com.filex.app.ui.common.wallpaper
import androidx.compose.foundation.background
import androidx.compose.ui.draw.paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Badge
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.TaskStatus
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(vm: BrowserViewModel, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val activeIndex by vm.active.collectAsState()
    val left by vm.panes[0].state.collectAsState()
    val right by vm.panes[1].state.collectAsState()
    val clip by vm.clip.collectAsState()
    val roots by vm.roots.collectAsState()
    // Only how many: the progress of a copy changes many times a second.
    val taskList = vm.operations.tasks.collectAsState()
    val activeTasks by remember { androidx.compose.runtime.derivedStateOf { taskList.value.count { it.isActive } } }
    val totalTasks by remember { androidx.compose.runtime.derivedStateOf { taskList.value.size } }
    val states = listOf(left, right)
    val active = states[activeIndex]
    val dual = settings.dualPane

    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var dialog by remember { mutableStateOf<BrowserDialog?>(null) }
    var quick by remember { mutableStateOf(false) }
    LaunchedEffect(active.selectionMode) { if (!active.selectionMode) quick = false }
    // Tips: at most one per start, never on the first one; each retires once the user does what it explains.
    var tipKey by remember { mutableStateOf(com.filex.app.ui.common.Hints.forThisStart(context, dual)) }
    var lastTip by remember { mutableStateOf(tipKey) }
    var tipReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(1200); tipReady = true }
    LaunchedEffect(tipKey) { if (tipKey != null) lastTip = tipKey }
    LaunchedEffect(quick) {
        if (quick) {
            com.filex.app.ui.common.Hints.markSeen(context, com.filex.app.ui.common.Hints.QUICK_ACTIONS)
            if (tipKey == com.filex.app.ui.common.Hints.QUICK_ACTIONS) tipKey = null
        }
    }
    LaunchedEffect(dialog) {
        if (dialog is BrowserDialog.Transfer) {
            com.filex.app.ui.common.Hints.markSeen(context, com.filex.app.ui.common.Hints.OTHER_PANE)
            if (tipKey == com.filex.app.ui.common.Hints.OTHER_PANE) tipKey = null
        }
    }
    val shareSel: () -> Unit = {
                val chosen = active.selectedItems.filter { !it.isDirectory }
                // Files on a server are downloaded first (with progress), then shared.
                if (chosen.any { com.filex.app.core.fs.RemotePaths.isInside(it.path) }) {
                    vm.activePane.clearSelection()
                    vm.fromServer(chosen.map { it.path }) { Intents.share(context, it) }
                } else scope.launch {
                    // Checking files can block on slow storage: off the main thread.
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        chosen.filter { !it.path.contains("!/") && java.io.File(it.path).canRead() }.map { it.path }
                    }
                    when {
                        ok.isEmpty() -> android.widget.Toast.makeText(context, if (chosen.isEmpty()) "Folders can't be shared. Select files." else "These files can't be shared directly (inside an archive or only readable with root). Copy them to normal storage first.", android.widget.Toast.LENGTH_LONG).show()
                        else -> {
                            if (ok.size < chosen.size) android.widget.Toast.makeText(context, "Sharing ${ok.size} of ${chosen.size} files; the others can't be shared directly.", android.widget.Toast.LENGTH_LONG).show()
                            Intents.share(context, ok)
                        }
                    }
                }
            }
    var showTasks by remember { mutableStateOf(false) }
    // Search bar open, per pane: in dual-pane mode each pane keeps (and clears) its own filter.
    var searchingPanes by remember { mutableStateOf(emptySet<Int>()) }
    val searching = activeIndex in searchingPanes
    fun closeSearch() { searchingPanes = searchingPanes - activeIndex; vm.activePane.setFilter(""); vm.activePane.setDeep(false) }
    // The first tap on search asks once whether search should be fuzzy; the search bar opens after the answer.
    var askFuzzy by remember { mutableStateOf(false) }
    if (askFuzzy) FuzzySearchPrompt { on ->
        askFuzzy = false
        vm.setFuzzySearch(on)
        searchingPanes = searchingPanes + activeIndex
    }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { vm.watchServers() } }
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { vm.watchDrives() } }
    LaunchedEffect(Unit) {
        vm.driveIn.collect { d ->
            val r = snackbar.showSnackbar("${d.label} connected", actionLabel = "Open", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) vm.navigateActive(d.path)
        }
    }
    LaunchedEffect(Unit) { vm.savedFile.collect { p -> snackbar.showSaved("Saved ${PathUtils.name(p)}", p) { vm.locate(it) } } }
    LaunchedEffect(Unit) {
        vm.renamed.collect { done ->
            val r = snackbar.showSnackbar("Renamed ${done.size} item${if (done.size == 1) "" else "s"}", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) vm.undoRename(done)
        }
    }

    // The files were put in front of a page with something unsaved: that's said once, with the way back to it.
    LaunchedEffect(Unit) {
        snapshotFlow { vm.stack.behind }.collect { page ->
            if (page == null) return@collect
            vm.stack.behind = null
            val r = snackbar.showSnackbar("${page.title} isn't saved yet", actionLabel = "Open", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed && vm.stack.lastOrNull() === com.filex.app.ui.Screen.Files) vm.stack.back()
        }
    }

    // ---- Back: selection → search → parent folder (until a storage root) → exit
    // The top of a drive, of "/" or the list of servers leads to the phone's own storage; only from there Back leaves filex.
    val atTop = active.path == "/" || roots.any { it.path == active.path } || com.filex.app.core.fs.RemotePaths.isServerList(active.path)
    BackHandler(enabled = active.selectionMode || searching || active.path != StorageRoots.internal) {
        when {
            active.selectionMode -> vm.activePane.clearSelection()
            searching -> closeSearch()
            atTop -> vm.navigateActive(StorageRoots.internal)
            else -> vm.activePane.up()
        }
    }

    fun openItem(pane: Int, item: com.filex.app.core.fs.FileItem) = vm.open(pane, item)

    val themeSwitch = com.filex.app.ui.theme.LocalThemeSwitch.current
    val termuxLauncher = com.filex.app.ui.terminal.rememberTermuxLauncher()
    val termuxHere: (String) -> Unit = { p -> termuxLauncher(p.takeUnless { it.contains("!/") || com.filex.app.core.fs.RemotePaths.isInside(it) } ?: com.filex.app.core.fs.StorageRoots.internal, null, false) }
    // Paths as the user can use them elsewhere: a file on a server is its sftp:// or ftp:// address.
    val copyPaths: (List<com.filex.app.core.fs.FileItem>) -> Unit = { items ->
        Intents.copyText(context, "path", items.joinToString("\n") { com.filex.app.core.fs.RemotePaths.url(it.path) ?: it.path })
    }
    val servers by (context.applicationContext as FilexApp).graph.remoteStore.servers.collectAsState()
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            BrowserDrawer(roots, settings.bookmarks, active.path, onNavigate = {
                vm.navigateActive(it); scope.launch { drawer.close() }
            }, onSettings = { scope.launch { drawer.close() }; onOpenSettings() },
                onTextEditor = { scope.launch { drawer.close() }; vm.openEditor(null) },
                onAppManager = { scope.launch { drawer.close() }; vm.openAppManager() },
                onPdfTools = { scope.launch { drawer.close() }; vm.openPdfTools() },
                onQr = { scope.launch { drawer.close() }; vm.openQr() },
                onWifiDns = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.WifiDns) },
                onCleaner = { scope.launch { drawer.close() }; vm.openCleaner() },
                onMediaTools = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.MediaTools()) },
                onRecycleBin = { scope.launch { drawer.close() }; vm.openRecycleBin() },
                onDownloader = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.Downloader()) },
                onTerminal = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.Terminal()) },
                onLocalSend = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.LocalSend()) },
                onTeleDrive = { scope.launch { drawer.close() }; vm.openTeleDrive() },
                onRecorder = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.Recorder) },
                onVault = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.Vault()) },
                onServers = { scope.launch { drawer.close() }; vm.openServers() },
                onNet = { scope.launch { drawer.close() }; vm.openScreen(com.filex.app.ui.Screen.Net()) },
                serverCount = servers.size,
                dark = when (settings.themeMode) {
                    com.filex.app.data.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                    com.filex.app.data.ThemeMode.DARK -> true
                    com.filex.app.data.ThemeMode.LIGHT -> false
                },
                onToggleTheme = themeSwitch,
                vaultHidden = remember(drawer.isOpen) { (context.applicationContext as FilexApp).graph.vault.hiddenFromMenu },
                onRemoveFolder = { vm.toggleBookmark(it) })
        },
    ) {
        Scaffold(
            modifier = Modifier.wallpaper(),
            containerColor = com.filex.app.ui.common.wallpaperContainer(),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                if (active.selectionMode) {
                    SelectionTopBar(
                        count = active.selection.size,
                        allSelected = active.items.isNotEmpty() && active.selection.size >= active.items.size,
                        onClose = { vm.activePane.clearSelection() },
                        onSelectAll = { if (active.items.isNotEmpty() && active.selection.size >= active.items.size) vm.activePane.clearSelection() else vm.activePane.selectAll() },
                        onInvert = { vm.activePane.invertSelection() },
                    )
                } else {
                    MainTopBar(
                        state = active,
                        dual = dual,
                        searching = searching,
                        activeTasks = activeTasks,
                        totalTasks = totalTasks,
                        showHidden = settings.showHidden,
                        bookmarked = active.path in settings.bookmarks,
                        onMenu = { scope.launch { drawer.open() } },
                        onJump = { vm.jumpTo(it) },
                        onSearch = {
                            when {
                                searching -> closeSearch()
                                !settings.fuzzyAsked -> askFuzzy = true
                                else -> searchingPanes = searchingPanes + activeIndex
                            }
                        },
                        onToggleDual = { vm.setDualPane(!dual) },
                        onTasks = { showTasks = true },
                        onSort = { dialog = BrowserDialog.Sort },
                        onToggleHidden = { vm.setShowHidden(!settings.showHidden) },
                        onBookmark = { vm.toggleBookmark(active.path) },
                        onSettings = onOpenSettings,
                        onTerminalHere = { vm.openScreen(com.filex.app.ui.Screen.Terminal(active.path.takeUnless { it.contains("!/") || com.filex.app.core.fs.RemotePaths.isInside(it) })) },
                        onTermuxHere = { termuxHere(active.path) },
                    )
                }
            },
            floatingActionButtonPosition = androidx.compose.material3.FabPosition.Center,
            floatingActionButton = {
              Box(contentAlignment = Alignment.BottomCenter) {
                androidx.compose.animation.AnimatedVisibility(
                    // The other-pane tip only makes sense with two panes on screen.
                    visible = tipReady && tipKey != null && (tipKey != com.filex.app.ui.common.Hints.OTHER_PANE || dual) &&
                        !active.selectionMode && dialog == null && !searching && clip == null,
                    enter = androidx.compose.animation.slideInVertically(com.filex.app.ui.theme.motionSpatial()) { it } +
                        androidx.compose.animation.fadeIn(com.filex.app.ui.theme.motionEffects()),
                    exit = androidx.compose.animation.slideOutVertically(com.filex.app.ui.theme.motionSpatial()) { it / 2 } +
                        androidx.compose.animation.fadeOut(com.filex.app.ui.theme.motionFastEffects()),
                ) {
                    val k = lastTip
                    val other = k == com.filex.app.ui.common.Hints.OTHER_PANE
                    com.filex.app.ui.common.FloatingTip(
                        title = androidx.compose.ui.res.stringResource(if (other) com.filex.app.R.string.tip_other_pane_title else com.filex.app.R.string.tip_hold_title),
                        text = androidx.compose.ui.res.stringResource(if (other) com.filex.app.R.string.tip_other_pane_text else com.filex.app.R.string.tip_hold_text),
                        demo = if (other) com.filex.app.ui.common.HintDemo.OTHER_PANE else com.filex.app.ui.common.HintDemo.HOLD,
                        onDismiss = { k?.let { com.filex.app.ui.common.Hints.markSeen(context, it) }; tipKey = null },
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = quick && active.selectionMode,
                    enter = androidx.compose.animation.slideInVertically(com.filex.app.ui.theme.motionFastSpatial()) { it / 2 } + androidx.compose.animation.fadeIn(com.filex.app.ui.theme.motionFastEffects()),
                    // Leaves quickly and in place: the bar underneath changes at the same moment, so a long slide would jump.
                    exit = androidx.compose.animation.fadeOut(com.filex.app.ui.theme.motionFastEffects()),
                ) {
                    Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 3.dp, shadowElevation = 10.dp,
                    ) {
                        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            val sel = active.selectedItems
                            @Composable fun q(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: () -> Unit) =
                                IconButton(onClick = { quick = false; on() }, modifier = Modifier.size(44.dp)) { Icon(icon, label) }
                            q(Icons.Rounded.Share, "Share", shareSel)
                            q(Icons.Rounded.Send, "Send with LocalSend") { vm.openLocalSend(sel.map { it.path }) }
                            q(Icons.Rounded.Compress, "Compress") { dialog = BrowserDialog.Compress(sel) }
                            q(Icons.Rounded.Info, "Properties") { dialog = BrowserDialog.Properties(sel) }
                            q(Icons.Rounded.Link, "Copy path") { copyPaths(sel) }
                            q(Icons.Rounded.Lock, "Move to vault") { vm.openVault(sel.map { it.path }) }
                            q(Icons.Rounded.Build, "Tools") { dialog = BrowserDialog.Tools(sel) }
                        }
                    }
                }
              }
            },
            bottomBar = {
                Column {
                    clip?.let { c ->
                        PasteBar(c, onCancel = vm::clearClip, onPaste = vm::paste)
                    }
                    if (active.selectionMode) {
                        SelectionBottomBar(
                            count = active.selection.size,
                            dual = dual,
                            isSingleDir = active.selectedItems.singleOrNull()?.isDirectory == true,
                            onCopy = { if (dual) dialog = BrowserDialog.Transfer(false, active.selectedItems.size, vm.otherPane.path) else vm.clipSelection(false) },
                            onMove = { if (dual) dialog = BrowserDialog.Transfer(true, active.selectedItems.size, vm.otherPane.path) else vm.clipSelection(true) },
                            onDelete = {
                                val items = active.selectedItems
                                if (settings.confirmDelete) dialog = BrowserDialog.Delete(items) else vm.delete(items.map { it.path })
                            },
                            onRename = {
                                val sel = active.selectedItems
                                if (sel.isNotEmpty()) dialog = if (sel.size == 1) BrowserDialog.Rename(sel[0]) else BrowserDialog.BatchRename(sel)
                            },
                            onMediaTools = { vm.openMediaTools(active.selectedItems.map { it.path }) },
                            mediaCapable = active.selectedItems.isNotEmpty() && active.selectedItems.all {
                                val k = com.filex.app.core.fs.FileTypes.kindOf(it)
                                k == com.filex.app.core.fs.FileKind.IMAGE || k == com.filex.app.core.fs.FileKind.VIDEO || k == com.filex.app.core.fs.FileKind.AUDIO
                            },
                            onShare = shareSel,
                            onProperties = { dialog = BrowserDialog.Properties(active.selectedItems) },
                            onCopyPath = { copyPaths(active.selectedItems) },
                            onOpenWith = { active.selectedItems.singleOrNull()?.let { vm.openExternal(it.path, chooser = true) } },
                            onOpenInEditor = { active.selectedItems.singleOrNull()?.let { vm.activePane.clearSelection(); vm.openEditor(it.path) } },
                            archiveItem = active.selectedItems.singleOrNull()
                                ?.takeIf { !it.isDirectory && ArchivePaths.isArchive(it.name) && !ArchivePaths.isInside(it.path) && (it.extension != "bin" || it.name.equals("payload.bin", true)) },
                            onArchive = { action ->
                                val item = active.selectedItems.firstOrNull()
                                if (item != null) when (action) {
                                    ArchiveAction.OPEN -> { vm.activePane.clearSelection(); vm.openAsArchive(item) }
                                    ArchiveAction.EXTRACT_HERE -> vm.extract(item, toOtherPane = false, intoFolder = false)
                                    ArchiveAction.EXTRACT_FOLDER -> vm.extract(item, toOtherPane = false, intoFolder = true)
                                    ArchiveAction.EXTRACT_OTHER -> vm.extract(item, toOtherPane = true, intoFolder = true)
                                    ArchiveAction.EXTRACT_PICK -> { dialog = BrowserDialog.ExtractTo(item) }
                                }
                            },
                            onCompress = { dialog = BrowserDialog.Compress(active.selectedItems) },
                            pdfCapable = active.selectedItems.isNotEmpty() && active.selectedItems.all {
                                val k = com.filex.app.core.fs.FileTypes.kindOf(it)
                                k == com.filex.app.core.fs.FileKind.PDF || k == com.filex.app.core.fs.FileKind.IMAGE
                            },
                            onPdfTools = { val paths = active.selectedItems.map { it.path }; vm.activePane.clearSelection(); vm.openPdfTools(paths) },
                            onTeleDrive = { vm.openTeleDrive(active.selectedItems.map { it.path }) },
                            onLocalSend = { vm.openLocalSend(active.selectedItems.map { it.path }) },
                            onChecksum = { active.selectedItems.singleOrNull()?.let { dialog = BrowserDialog.Checksum(it) } },
                            onTools = { dialog = BrowserDialog.Tools(active.selectedItems) },
                            onVault = { vm.openVault(active.selectedItems.map { it.path }) },
                            onClipCopy = { vm.clipSelection(false) },
                            onClipCut = { vm.clipSelection(true) },
                            onBookmark = { active.selectedItems.singleOrNull()?.let { vm.toggleBookmark(it.path); vm.activePane.clearSelection() } },
                        )
                    } else {
                        MainBottomBar(
                            dual = dual,
                            onUp = { vm.activePane.up() },
                            onHome = { vm.navigateActive(StorageRoots.internal) },
                            // In the list of servers, "New" adds a server.
                            onNew = { if (com.filex.app.core.fs.RemotePaths.isServerList(active.path)) vm.openScreen(com.filex.app.ui.Screen.Net()) else dialog = BrowserDialog.New },
                            onRefresh = { vm.userRefreshAll() },
                            onSyncOrSwap = { if (dual) vm.syncOtherToActive() else vm.swapActive() },
                        )
                    }
                }
            },
        ) { padding ->
            // The keyboard (while searching) pushes the list up instead of covering the results.
            Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
                if (searching) {
                    OutlinedTextField(
                        value = active.filter,
                        onValueChange = { vm.activePane.setFilter(it) },
                        placeholder = { Text(if (active.deep) "Search here and in subfolders" else "Filter this folder", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        // A subfolder search still running shows here, where the eyes are.
                        leadingIcon = {
                            if (active.deep && active.deepRunning) com.filex.app.ui.common.BusyIndicator(Modifier.size(24.dp))
                            else Icon(Icons.Rounded.Search, null)
                        },
                        // The count sits in the field, so both chips below fit on one line.
                        suffix = if (active.filter.isNotBlank()) ({
                            Text(
                                "${active.items.size}${if (active.items.size >= 5000) "+" else ""} found",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }) else null,
                        trailingIcon = if (active.filter.isNotEmpty()) ({
                            IconButton(onClick = { vm.activePane.setFilter("") }) { Icon(Icons.Rounded.Close, "Clear") }
                        }) else null,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    // Two halves, as wide together as the search field above them.
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        SearchChip("Subfolders", active.deep, Modifier.weight(1f)) { vm.activePane.setDeep(!active.deep) }
                        SearchChip(
                            androidx.compose.ui.res.stringResource(com.filex.app.R.string.search_fuzzy_chip), settings.fuzzySearch, Modifier.weight(1f),
                        ) { vm.setFuzzySearch(!settings.fuzzySearch) }
                    }
                }
                if (dual) {
                    Row(Modifier.fillMaxSize()) {
                        for (i in 0..1) {
                            if (i == 1) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            PaneView(
                                controller = vm.panes[i],
                                state = states[i],
                                isActive = activeIndex == i,
                                dual = true,
                                thumbnails = settings.thumbnails,
                                onActivate = { vm.setActive(i) },
                                onOpen = { openItem(i, it) },
                                onLongPress = { quick = true },
                                onReconnect = { vm.reconnect(i, it) },
                                onLeaveServer = { vm.leaveServer(it) },
                                onAddServer = { vm.openScreen(com.filex.app.ui.Screen.Net()) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                } else {
                    PaneView(
                        controller = vm.panes[activeIndex],
                        state = active,
                        isActive = true,
                        dual = false,
                        thumbnails = settings.thumbnails,
                        onActivate = {},
                        onOpen = { openItem(activeIndex, it) },
                        onLongPress = { quick = true },
                        onReconnect = { vm.reconnect(activeIndex, it) },
                        onLeaveServer = { vm.leaveServer(it) },
                        onAddServer = { vm.openScreen(com.filex.app.ui.Screen.Net()) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    // Logging in to a server: shown until it's open or fails (its password / trust questions come on top).
    val connecting by vm.connecting.collectAsState()
    // While the server asks something (password, trust), its question is the only dialog: this one steps aside so
    // it can never sit on top of the question and spin forever.
    val asking by (context.applicationContext as FilexApp).graph.remotePrompt.current.collectAsState()
    if (asking == null) connecting?.let { name ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Rounded.Dns, null) },
            title = { Text("Connecting to $name") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.LoadingIndicator(Modifier.size(40.dp))
                    androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                    Text("Logging in…", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { vm.cancelConnect() }) { Text("Cancel") } },
        )
    }

    // ---- Dialogs
    when (val d = dialog) {
        null -> Unit
        is BrowserDialog.Checksum -> ChecksumDialog(d.item.path) { dialog = null }
        is BrowserDialog.Tools -> ToolsDialog(d.items, vm) { dialog = null }
        is BrowserDialog.BatchRename -> BatchRenameDialog(d.items.map { it.path }, { dialog = null }) { dialog = null; vm.batchRename(it) }
        BrowserDialog.New -> NewItemDialog({ dialog = null }, onFolder = { vm.createFolder(it); dialog = null }, onFile = { vm.createFile(it); dialog = null })
        is BrowserDialog.ExtractTo -> ExtractDialog(
            d.item, here = vm.activePane.path, other = if (dual) vm.otherPane.path.takeUnless { it.contains("!/") } else null, onDismiss = { dialog = null },
        ) { dest, intoFolder, deleteAfter -> dialog = null; vm.extractTo(d.item, dest, intoFolder, deleteAfter) }
        BrowserDialog.NewFolder -> NameDialog("New folder", "", "Create", { dialog = null }) { vm.createFolder(it); dialog = null }
        BrowserDialog.NewFile -> NameDialog("New file", "", "Create", { dialog = null }) { vm.createFile(it); dialog = null }
        is BrowserDialog.Rename -> NameDialog("Rename", d.item.name, "Rename", { dialog = null }) {
            vm.rename(d.item, it); vm.activePane.clearSelection(); dialog = null
        }
        is BrowserDialog.Delete -> DeleteDialog(d.items, toBin = vm.recycleBinEnabled == true, canBin = vm::canBin, { dialog = null }) { permanent ->
            vm.delete(d.items.map { it.path }, permanent); dialog = null
        }
        is BrowserDialog.Transfer -> TransferDialog(
            d, onDismiss = { dialog = null },
            onConfirm = { vm.transferTo(d.move, d.dest); dialog = null },
            onClipboard = { vm.clipSelection(d.move); dialog = null },
        )
        is BrowserDialog.Properties -> PropertiesDialog((context.applicationContext as FilexApp).graph.fs, d.items) { dialog = null }
        is BrowserDialog.Compress -> CompressSheet(d.items, if (dual) vm.otherPane.path.takeUnless { it.contains("!/") } else null, vm.recycleBinEnabled == true, { dialog = null }) { opts ->
            vm.compressWith(d.items.map { it.path }, opts); dialog = null
        }
        BrowserDialog.Sort -> SortDialog(settings.sort, { dialog = null }) { vm.setSort(it); dialog = null }
    }

    // ---- Encrypted archives: panes report it, the ViewModel owns the single prompt.
    for (i in 0..1) {
        val archive = states[i].passwordFor
        LaunchedEffect(archive) { if (archive != null) vm.onPanePasswordNeeded(vm.panes[i], archive) }
    }
    val prompt by vm.passwordPrompt.collectAsState()
    prompt?.let { p ->
        PasswordDialog(
            archive = p.archive, error = p.error, checking = p.checking,
            onDismiss = vm::cancelPassword, onConfirm = vm::submitPassword,
        )
    }

    // ---- First start: recycle bin on or off?
    var askBin by remember { mutableStateOf(vm.recycleBinEnabled == null) }
    if (askBin) AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Rounded.Delete, null) },
        title = { Text("Use a recycle bin?") },
        text = {
            Text(
                "Deleted files go to the recycle bin first, so you can restore them. They're removed for good after 30 days, " +
                    "or when you empty the bin. You can change this any time in Settings.",
            )
        },
        confirmButton = { TextButton(onClick = { vm.setRecycleBin(true); askBin = false }) { Text("Use recycle bin") } },
        dismissButton = { TextButton(onClick = { vm.setRecycleBin(false); askBin = false }) { Text("Delete right away") } },
    )

    TaskDialogs(vm, quiet = dialog != null, showTasks) { showTasks = false }
}

/** One of the switches under the search field; its name stays in the middle, with or without the tick. */
@Composable
private fun SearchChip(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) = androidx.compose.material3.FilterChip(
    on, onClick, modifier = modifier,
    label = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (on) Icon(Icons.Rounded.Check, null, Modifier.padding(end = 6.dp).size(18.dp))
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    },
)

/** Conflicts always surface; the progress dialog stays until it's sent to the background. On its own: progress changes many times a second. */
@Composable
private fun TaskDialogs(vm: BrowserViewModel, quiet: Boolean, showTasks: Boolean, onHide: () -> Unit) {
    val tasks by vm.operations.tasks.collectAsState()
    val conflict = tasks.firstOrNull { it.status is TaskStatus.Conflict }
    val shownId by vm.shownTask.collectAsState()
    val foreground = tasks.firstOrNull { it.id == shownId && it.isActive }
    when {
        conflict != null -> ConflictDialog(
            (conflict.status as TaskStatus.Conflict).request,
            onAnswer = { choice, all -> vm.answerConflict(conflict.id, choice, all) },
            onCancelTask = { vm.cancelTask(conflict.id) },
        )
        foreground != null && !quiet -> TaskDialog(
            foreground,
            onBackground = vm::backgroundTask,
            onCancel = { vm.cancelTask(foreground.id) },
        )
    }
    if (showTasks) {
        TasksSheet(
            tasks = tasks,
            onDismiss = { onHide() },
            onOpen = { id -> onHide(); vm.showTask(id) },
            onCancel = vm::cancelTask,
            onRemove = { vm.operations.dismiss(it) },
            onClearFinished = { vm.operations.clearFinished() },
        )
    }
}

/** A script was opened: edit or run it, like a desktop's "Run / Edit" question. Over whatever page it was opened from. */
@Composable
fun ScriptPrompt(vm: BrowserViewModel) {
    val settings by vm.settings.collectAsState()
    val script by vm.scriptPrompt.collectAsState()
    val termux = com.filex.app.ui.terminal.rememberTermuxLauncher()
    script?.let { path ->
        var asRoot by remember(path) { mutableStateOf(false) }
        // Checking for root can block (su prompt): never on the main thread.
        val rootOk by androidx.compose.runtime.produceState(false, settings.rootEnabled) {
            // Only when root is turned on in settings: otherwise asking would pop up the root manager.
            value = settings.rootEnabled && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.core.apps.RootShell.available() }
        }
        AlertDialog(
            onDismissRequest = vm::dismissScript,
            icon = { Icon(Icons.Rounded.Terminal, null) },
            title = { Text(com.filex.app.core.fs.PathUtils.name(path), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Run this script in the terminal, or open it in the editor.")
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(enabled = rootOk) { asRoot = !asRoot },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(asRoot, { asRoot = it }, enabled = rootOk)
                        Column {
                            Text("Run as root")
                            if (!rootOk) Text("Root isn't available", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { vm.dismissScript(); termux(com.filex.app.core.fs.PathUtils.parent(path) ?: "/", path, asRoot) }) { Text("In Termux") }
                    TextButton(onClick = { vm.runScript(path, asRoot) }) { Text("Run") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.dismissScript(); vm.openEditor(path) }) { Text("Edit") } },
        )
    }
}

@Composable
private fun MainTopBar(
    state: PaneState,
    dual: Boolean,
    searching: Boolean,
    activeTasks: Int,
    totalTasks: Int,
    showHidden: Boolean,
    bookmarked: Boolean,
    onMenu: () -> Unit,
    onJump: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleDual: () -> Unit,
    onTasks: () -> Unit,
    onSort: () -> Unit,
    onToggleHidden: () -> Unit,
    onBookmark: () -> Unit,
    onSettings: () -> Unit,
    onTerminalHere: () -> Unit,
    onTermuxHere: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        navigationIcon = { IconButton(onClick = onMenu) { Icon(Icons.Rounded.Menu, "Menu") } },
        title = {
            var jump by remember { mutableStateOf(false) }
            // Tap the title area: "Jump to path".
            Column(Modifier.clip(MaterialTheme.shapes.small).clickable { jump = true }) {
                Text(
                    com.filex.app.core.fs.RemotePaths.title(state.path) ?: StorageRoots.friendlyName(state.path),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // No "0 folders, 0 files" while loading or after an error.
                val counts = when {
                    state.loading -> "Loading…"
                    state.error != null -> null
                    else -> "${state.folderCount} folders, ${state.fileCount} files"
                }
                counts?.let {
                    Text(
                        it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // Three lines don't fit the bar's height with large fonts: the free-space line goes first (the side menu shows it too).
                if (state.total > 0 && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) Text(
                    "${Format.size(state.free)} free of ${Format.size(state.total)}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (jump) JumpToPathDialog(state.path, { jump = false }) { jump = false; onJump(it) }
        },
        actions = {
            IconButton(onClick = onSearch) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, "Filter") }
            IconButton(onClick = onToggleDual) {
                Icon(
                    Icons.Rounded.VerticalSplit, if (dual) "Single pane" else "Dual pane",
                    tint = if (dual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (totalTasks > 0) {
                IconButton(onClick = onTasks) {
                    BadgedBox(badge = { if (activeTasks > 0) Badge { Text("$activeTasks") } }) {
                        Icon(Icons.Rounded.TaskAlt, "Tasks")
                    }
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Sort…") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Sort, null) }, onClick = { menu = false; onSort() })
                    DropdownMenuItem(text = { Text(if (showHidden) "Hide hidden files" else "Show hidden files") }, onClick = { menu = false; onToggleHidden() })
                    DropdownMenuItem(text = { Text(if (bookmarked) "Remove bookmark" else "Bookmark this folder") }, onClick = { menu = false; onBookmark() })
                    DropdownMenuItem(text = { Text("Tasks") }, onClick = { menu = false; onTasks() })
                    DropdownMenuItem(text = { Text("Open terminal here") }, onClick = { menu = false; onTerminalHere() })
                    DropdownMenuItem(text = { Text("Open in Termux here") }, onClick = { menu = false; onTermuxHere() })
                    DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; onSettings() })
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    )
}

@Composable
private fun SelectionTopBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit, onInvert: () -> Unit) {
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Clear selection") } },
        title = { Text("$count selected") },
        actions = {
            IconButton(onClick = onSelectAll) { Icon(if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll, if (allSelected) "Deselect all" else "Select all") }
            TextButton(onClick = onInvert) { Text("Invert") }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    )
}

@Composable
private fun BarButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, contentDescription = label) }
}

@Composable
private fun MainBottomBar(
    dual: Boolean,
    onUp: () -> Unit,
    onHome: () -> Unit,
    onNew: () -> Unit,
    onRefresh: () -> Unit,
    onSyncOrSwap: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(52.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            BarButton(Icons.Rounded.ArrowUpward, "Up", onClick = onUp)
            BarButton(Icons.Rounded.Home, "Home", onClick = onHome)
            BarButton(Icons.Rounded.CreateNewFolder, "New folder or file", onClick = onNew)
            BarButton(Icons.Rounded.Refresh, "Refresh", onClick = onRefresh)
            if (dual) BarButton(Icons.Rounded.SyncAlt, "Open same folder in other pane", onClick = onSyncOrSwap)
            else BarButton(Icons.Rounded.SwapHoriz, "Switch to other pane", onClick = onSyncOrSwap)
        }
    }
}

@Composable
private fun SelectionBottomBar(
    count: Int,
    dual: Boolean,
    isSingleDir: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onProperties: () -> Unit,
    onCopyPath: () -> Unit,
    onOpenWith: () -> Unit,
    onClipCopy: () -> Unit,
    onClipCut: () -> Unit,
    onBookmark: () -> Unit,
    archiveItem: com.filex.app.core.fs.FileItem?,
    onArchive: (ArchiveAction) -> Unit,
    onCompress: () -> Unit,
    onOpenInEditor: () -> Unit,
    pdfCapable: Boolean,
    onPdfTools: () -> Unit,
    onTeleDrive: () -> Unit,
    onVault: () -> Unit,
    onChecksum: () -> Unit,
    onTools: () -> Unit,
    onLocalSend: () -> Unit,
    onMediaTools: () -> Unit,
    mediaCapable: Boolean,
) {
    var more by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(52.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            BarButton(Icons.Rounded.ContentCopy, "Copy", onClick = onCopy)
            BarButton(Icons.Rounded.ContentCut, "Move", onClick = onMove)
            BarButton(Icons.Rounded.Delete, "Delete", onClick = onDelete)
            BarButton(Icons.Rounded.DriveFileRenameOutline, if (count == 1) "Rename" else "Batch rename", onClick = onRename)
            Box {
                BarButton(Icons.Rounded.MoreVert, "More") { more = true }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("Share") }, onClick = { more = false; onShare() })
                    DropdownMenuItem(text = { Text("Send with LocalSend") }, onClick = { more = false; onLocalSend() })
                    DropdownMenuItem(text = { Text("Properties") }, onClick = { more = false; onProperties() })
                    DropdownMenuItem(text = { Text("Copy path") }, onClick = { more = false; onCopyPath() })
                    if (count == 1 && !isSingleDir) {
                        DropdownMenuItem(text = { Text("Open with…") }, onClick = { more = false; onOpenWith() })
                        DropdownMenuItem(text = { Text("Open in text editor") }, onClick = { more = false; onOpenInEditor() })
                        DropdownMenuItem(text = { Text("Checksum") }, onClick = { more = false; onChecksum() })
                    }
                    if (count == 1 && isSingleDir) DropdownMenuItem(text = { Text("Bookmark") }, onClick = { more = false; onBookmark() })
                    if (archiveItem != null) {
                        DropdownMenuItem(text = { Text("Open as archive") }, onClick = { more = false; onArchive(ArchiveAction.OPEN) })
                        DropdownMenuItem(text = { Text("Extract…") }, onClick = { more = false; onArchive(ArchiveAction.EXTRACT_PICK) })
                    }
                    DropdownMenuItem(text = { Text("Compress") }, onClick = { more = false; onCompress() })
                    DropdownMenuItem(text = { Text("Tools…") }, onClick = { more = false; onTools() })
                    DropdownMenuItem(text = { Text("Upload to TeleDrive") }, onClick = { more = false; onTeleDrive() })
                    DropdownMenuItem(text = { Text("Move to vault") }, onClick = { more = false; onVault() })
                    if (pdfCapable) DropdownMenuItem(text = { Text("PDF tools…") }, onClick = { more = false; onPdfTools() })
                    if (mediaCapable) DropdownMenuItem(text = { Text("Media tools…") }, onClick = { more = false; onMediaTools() })
                    if (count > 1) DropdownMenuItem(text = { Text("Batch rename") }, onClick = { more = false; onRename() })
                    if (dual) {
                        DropdownMenuItem(text = { Text("Copy to clipboard") }, onClick = { more = false; onClipCopy() })
                        DropdownMenuItem(text = { Text("Cut to clipboard") }, onClick = { more = false; onClipCut() })
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteBar(clip: Clip, onCancel: () -> Unit, onPaste: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${com.filex.app.util.Format.count(clip.paths.size, "item")} to ${if (clip.cut) "move" else "copy"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = onPaste) { Text("Paste here") }
        }
    }
}


enum class ArchiveAction { OPEN, EXTRACT_HERE, EXTRACT_FOLDER, EXTRACT_OTHER, EXTRACT_PICK }

/** Type or paste a path (to a folder or a file) and go there. */
@Composable
private fun JumpToPathDialog(current: String, onDismiss: () -> Unit, onGo: (String) -> Unit) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(current, androidx.compose.ui.text.TextRange(0, current.length))) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
    val go = { text.text.trim().takeIf { it.isNotEmpty() }?.let(onGo) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to path") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                text, { text = it }, label = { Text("Folder or file path") }, maxLines = 4,
                trailingIcon = {
                    IconButton(onClick = { clip.getText()?.text?.trim()?.let { text = androidx.compose.ui.text.input.TextFieldValue(it, androidx.compose.ui.text.TextRange(it.length)) } }) {
                        Icon(Icons.Rounded.ContentPaste, "Paste")
                    }
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Go),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { go() }) { Text("Go") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
