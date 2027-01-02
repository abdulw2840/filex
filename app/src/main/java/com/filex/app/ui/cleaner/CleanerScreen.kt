package com.filex.app.ui.cleaner

import android.content.Intent
import androidx.compose.material3.FilledTonalButton
import com.filex.app.ui.common.PageList
import com.filex.app.ui.common.wallpaper
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.filex.app.ui.common.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableIntStateOf
import com.filex.app.ui.common.FloatingActions
import com.filex.app.ui.common.FloatingButton
import com.filex.app.ui.common.LocalTrayRoom
import com.filex.app.ui.common.MorphTab
import com.filex.app.ui.common.MorphTabs
import com.filex.app.ui.common.UnderTray
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.CheckCircle
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.filex.app.FilexApp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.cleaner.CleanCategory
import com.filex.app.core.cleaner.CleanItem
import com.filex.app.core.cleaner.Cleaner
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.OpKind
import com.filex.app.ui.browser.FileIcon
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class CleanerUi(
    val scanning: Boolean = false,
    val progress: String = "",
    val results: Map<CleanCategory, List<CleanItem>>? = null,
    val analysis: com.filex.app.core.cleaner.Analysis? = null,
    val selected: Set<String> = emptySet(),
    val root: Boolean = false,
    val free: Long = 0,
    val total: Long = 0,
    /** Cleaning task running. */
    val cleaning: Boolean = false,
    /** The running clean's task (its progress, and stopping it); -1 = none. */
    val task: Long = -1,
    /** Shown after cleaning finishes. */
    val done: CleanResult? = null,
    /** The last scan or clean stopped with this error. */
    val error: String? = null,
)

/** [count]/[freed]: really deleted. [binned]: only moved to the recycle bin (nothing freed yet). */
data class CleanResult(
    val freed: Long, val count: Int, val usedBefore: Long, val usedAfter: Long, val total: Long, val binned: Int = 0,
    /** Duplicates left in place: the last copy of a file, or a copy that changed since the scan (file names). */
    val kept: List<String> = emptyList(),
)

class CleanerViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as FilexApp).graph
    private val _ui = MutableStateFlow(CleanerUi())
    val ui = _ui.asStateFlow()
    val tasks = graph.operations.tasks
    private var job: Job? = null
    /** A failure nobody caught ends the scan or clean with a message, instead of a spinner forever (or a crash). */
    private val failed = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("filex", "Cleaner failed", e)
        _ui.update { it.copy(scanning = false, cleaning = false, progress = "", error = "Stopped: ${e.message ?: e.javaClass.simpleName}") }
    }

    init { refreshSpace() }

    private fun refreshSpace() = viewModelScope.launch(failed) { updateSpace() }

    private suspend fun updateSpace() {
        val f = File(StorageRoots.internal)
        val root = withContext(Dispatchers.IO) { RootShell.privileged() }
        _ui.value = _ui.value.copy(free = f.usableSpace, total = f.totalSpace, root = root)
    }

    /** What is already gone stays gone; the rest is left alone. */
    fun stopCleaning() { val id = _ui.value.task; if (id >= 0) graph.operations.cancel(id) }

    fun dismissDone() { _ui.value = _ui.value.copy(done = null) }

    fun scan() {
        job?.cancel()
        _ui.value = _ui.value.copy(scanning = true, results = null, selected = emptySet(), analysis = null, progress = "Starting…", error = null)
        job = viewModelScope.launch(failed) {
            val cleaner = Cleaner(getApplication(), graph.downloads.items.value.mapTo(HashSet()) { it.part.path })
            val res = withContext(Dispatchers.IO) {
                cleaner.scan { p -> _ui.update { it.copy(progress = p) } }
            }
            val sel = res.flatMap { (cat, items) -> if (cat.selectByDefault) items.filter { !it.keep && !it.review } else emptyList() }.mapTo(HashSet()) { it.path }
            _ui.value = _ui.value.copy(scanning = false, results = res, selected = sel, analysis = cleaner.analysis)
        }
    }

    fun cancel() { job?.cancel(); _ui.value = _ui.value.copy(scanning = false) }

    fun toggle(item: CleanItem) {
        val s = _ui.value.selected
        _ui.value = _ui.value.copy(selected = if (item.path in s) s - item.path else s + item.path)
    }

    fun toggleCategory(cat: CleanCategory, on: Boolean) {
        val items = _ui.value.results?.get(cat).orEmpty().filter { !it.keep || !on }.map { it.path }
        val s = _ui.value.selected
        _ui.value = _ui.value.copy(selected = if (on) s + items else s - _ui.value.results?.get(cat).orEmpty().map { it.path }.toSet())
    }

    /** Which items go to the recycle bin instead of being deleted (same rule as [Cleaner.clean]). */
    fun willGoToBin(): (CleanItem) -> Boolean {
        val bin = graph.recycleBin
        return { it.category != CleanCategory.APP_CACHE && !it.root && bin.enabled == true &&
            (it.category == CleanCategory.DUPLICATES || it.category == CleanCategory.LARGE || (it.category == CleanCategory.JUNK && (!it.isDir || it.review))) && bin.canBin(it.path) }
    }

    fun selectedItems(): List<CleanItem> = _ui.value.results.orEmpty().values.flatten().filter { it.path in _ui.value.selected }

    fun clean() {
        val items = selectedItems().ifEmpty { return }
        // Every duplicate the scan found (ticked or not): needed to know whether a set still keeps a copy.
        val allDupes = _ui.value.results?.get(CleanCategory.DUPLICATES).orEmpty()
        val keptBack = java.util.Collections.synchronizedList(ArrayList<String>())
        val f = File(StorageRoots.internal)
        val usedBefore = f.totalSpace - f.usableSpace
        // Counted as they really go: checking afterwards whether a path still exists got app caches (the folder
        // stays, only its contents go) and root-only folders (filex can't see them) wrong.
        val gone = java.util.Collections.synchronizedList(ArrayList<CleanItem>())
        val binned = java.util.concurrent.atomic.AtomicInteger(0)
        val id = graph.operations.custom(OpKind.CLEAN, Format.count(items.size, "item"), null, origin = "analyzer") {
            // Checked again right before deleting: the scan may be minutes old.
            val (toClean, kept) = Cleaner.keepLastCopies(items, allDupes) { c ->
                val file = File(c.path)
                when {
                    !file.exists() -> com.filex.app.core.cleaner.CopyCheck.GONE
                    !file.isFile || file.length() != c.size || (c.modified > 0 && file.lastModified() != c.modified) -> com.filex.app.core.cleaner.CopyCheck.CHANGED
                    else -> com.filex.app.core.cleaner.CopyCheck.SAME
                }
            }
            keptBack += kept.map { File(it.path).name }
            val pm = getApplication<android.app.Application>().packageManager
            val listed by lazy { com.filex.app.core.apps.SystemPackages.listed().keys }
            @Suppress("DEPRECATION")
            val installed = { p: String -> p in listed || runCatching { pm.getPackageInfo(p, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES) }.isSuccess }
            Cleaner.clean(toClean, this, graph.recycleBin, installed) { item, toBin -> if (toBin) binned.incrementAndGet() else gone += item }
        }
        _ui.value = _ui.value.copy(results = null, selected = emptySet(), cleaning = true, task = id, done = null)
        viewModelScope.launch(failed) {
            graph.operations.tasks.first { list -> list.none { it.id == id && it.isActive } }
            updateSpace()
            val u = _ui.value
            _ui.value = u.copy(
                cleaning = false, task = -1,
                done = CleanResult(
                    synchronized(gone) { gone.sumOf { it.size } }, gone.size, usedBefore, (u.total - u.free).coerceAtMost(usedBefore), u.total, binned.get(),
                    synchronized(keptBack) { keptBack.toList() },
                ),
            )
        }
    }
}

@Composable
fun CleanerScreen(onClose: () -> Unit, onLocate: (String) -> Unit = {}, onShowFolder: (String) -> Unit = {}) {
    val vm: CleanerViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(setOf<CleanCategory>()) }
    var tab by remember { mutableIntStateOf(0) }
    val cs = MaterialTheme.colorScheme
    // The analyzer opens straight on its overview: scanning starts by itself.
    LaunchedEffect(Unit) { if (ui.results == null && !ui.scanning && !ui.cleaning && ui.done == null) vm.scan() }
    val backToOverview = { vm.dismissDone(); tab = 0; vm.scan() }
    val goBack: () -> Unit = {
        when {
            ui.done != null -> backToOverview()
            ui.cleaning -> Unit
            tab != 0 -> tab = 0
            else -> { vm.cancel(); onClose() }
        }
    }
    BackHandler(onBack = goBack)

    Scaffold(

        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("Storage analyzer") },
            )
        },
        bottomBar = {
            val res = ui.results
            if (res != null && tab != 0 && ui.done == null && !ui.cleaning) {
                val items = vm.selectedItems()
                FloatingActions {
                    FloatingButton("Rescan", Modifier.weight(1f), Icons.Rounded.Refresh, onClick = vm::scan)
                    FloatingButton(
                        if (items.isEmpty()) "Nothing ticked" else "Clean ${Format.size(items.sumOf { it.size })}", Modifier.weight(1.6f),
                        Icons.Rounded.CleaningServices, main = true, enabled = items.isNotEmpty(),
                    ) { confirm = true }
                }
            }
        },
    ) { padding ->
        val res = ui.results
        when {
            ui.cleaning -> Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                val tasks by vm.tasks.collectAsState()
                val t = tasks.firstOrNull { it.id == ui.task }
                LoadingIndicator(Modifier.size(96.dp))
                Text("Cleaning…", style = MaterialTheme.typography.titleMedium)
                if (t != null && t.totalItems > 0) {
                    LinearProgressIndicator(progress = { (t.doneItems.toFloat() / t.totalItems).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text("${t.doneItems} of ${t.totalItems}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                }
                FilledTonalButton(onClick = vm::stopCleaning) { Text("Stop") }
            }
            ui.done != null -> CleanDone(ui.done!!, Modifier.padding(padding), onScan = backToOverview, onClose = backToOverview)
            else -> UnderTray(padding) { rest -> Column(Modifier.padding(rest).fillMaxSize()) {
                val found = remember(res) { res?.values?.sumOf { l -> l.sumOf { it.size } } }
                MorphTabs(
                    listOf(
                        MorphTab(0, Icons.Rounded.Storage, "Overview", if (ui.total > 0) "${(ui.total - ui.free) * 100 / ui.total}% used" else "…", "Overview"),
                        MorphTab(1, Icons.Rounded.CleaningServices, "Clean up", if (found != null) Format.size(found) else if (ui.scanning) "Scanning…" else "Not scanned", "Clean up"),
                    ),
                    tab, { tab = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), fill = true,
                )
                when {
                    tab == 0 -> AnalyzerOverview(
                        ui, Modifier.weight(1f), onLocate, onShowFolder,
                        onCleanUp = { tab = 1 }, onDuplicates = { expanded = expanded + CleanCategory.DUPLICATES; tab = 1 }, onRescan = vm::scan,
                    )
                    res == null -> Column(
                        Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        val err = ui.error
                        if (err != null && !ui.scanning) {
                            Text(err, style = MaterialTheme.typography.bodyMedium, color = cs.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            androidx.compose.material3.Button(onClick = vm::scan) { Text("Scan again", maxLines = 1) }
                        } else {
                            LoadingIndicator(Modifier.size(64.dp))
                            Text("Scanning… ${ui.progress}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                    }
                    else -> CleanUpList(res, ui, expanded, { expanded = it }, vm, Modifier.weight(1f))
                }
            } }
        }
    }

    if (confirm) {
        val items = vm.selectedItems()
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${Format.count(items.size, "item")}?") },
            text = {
                val bin = vm.willGoToBin()
                val toBin = items.filter { bin(it) }
                val rest = items.filterNot { bin(it) }
                Text(
                    buildString {
                        if (rest.isNotEmpty()) append("Frees about ${Format.size(rest.sumOf { it.size })}. Deleted files can't be recovered.")
                        if (toBin.isNotEmpty()) {
                            if (isNotEmpty()) append("\n\n")
                            append("${toBin.size} item${if (toBin.size == 1) "" else "s"} (${Format.size(toBin.sumOf { it.size })}) will be moved to the recycle bin: empty it to free the space.")
                        }
                    },
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; vm.clean() }) { Text("Clean", color = cs.error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CleanRow(item: CleanItem, checked: Boolean, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = { onToggle() })
        if (item.isDir) Icon(Icons.Rounded.Folder, null, Modifier.size(36.dp), tint = cs.primary)
        // The cleaner always shows media thumbnails so you can see what you're deleting.
        else FileIcon(FileItem(item.path, File(item.path).name, false, item.size, item.modified), 36.dp, thumbnails = true)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.label, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            if (item.category == CleanCategory.DUPLICATES) Text(
                "Group ${item.group}" + if (item.keep) " · kept copy" else "",
                style = MaterialTheme.typography.labelSmall, color = if (item.keep) cs.primary else cs.onSurfaceVariant,
            )
        }
        Text(Format.size(item.size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

private fun CleanCategory.icon() = when (this) {
    CleanCategory.APP_CACHE -> Icons.Rounded.Apps
    CleanCategory.JUNK -> Icons.Rounded.DeleteSweep
    CleanCategory.EMPTY_DIRS -> Icons.Rounded.FolderOff
    CleanCategory.LEFTOVERS -> Icons.Rounded.Inventory2
    CleanCategory.DUPLICATES -> Icons.Rounded.FileCopy
    CleanCategory.LARGE -> Icons.Rounded.Storage
}

/** Before the first scan: big storage ring, what will be scanned, and a large Scan button. */
@Composable
private fun IdleCleaner(ui: CleanerUi, modifier: Modifier, onScan: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val used = (ui.total - ui.free).coerceAtLeast(0)
    val frac = if (ui.total > 0) used.toFloat() / ui.total else 0f
    Column(modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { frac }, modifier = Modifier.fillMaxSize(), strokeWidth = 18.dp,
                    trackColor = cs.surfaceContainerHighest, color = if (frac > 0.9f) cs.error else cs.primary,
                    strokeCap = androidx.compose.ui.graphics.StrokeCap.Round, gapSize = 6.dp,
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(frac * 100).toInt()}%", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                    Text("used", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Used", Format.size(used), cs.primaryContainer, cs.onPrimaryContainer, Modifier.weight(1f))
                StatTile("Free", Format.size(ui.free), cs.tertiaryContainer, cs.onTertiaryContainer, Modifier.weight(1f))
                StatTile("Total", Format.size(ui.total), cs.secondaryContainer, cs.onSecondaryContainer, Modifier.weight(1f))
            }
            if (!ui.root) {
                val context = androidx.compose.ui.platform.LocalContext.current
                Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("App caches", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Without root or Shizuku, filex can't delete other apps' caches. Android can do it itself: it opens its own screen, and filex can't see how much it frees.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                        FilledTonalButton(onClick = {
                            val clear = Intent("android.os.storage.action.CLEAR_APP_CACHE")
                            val ok = runCatching { context.startActivity(clear.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                            if (!ok) com.filex.app.util.Intents.start(context, Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Couldn't open Android's storage settings")
                        }) { Text("Clear app caches with Android") }
                    }
                }
            }
            Text("What gets scanned", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
            CleanCategory.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { c ->
                        val needsRoot = c == CleanCategory.APP_CACHE || c == CleanCategory.LEFTOVERS
                        val off = needsRoot && !ui.root
                        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.weight(1f).height(132.dp).alpha(if (off) 0.5f else 1f)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                                        Icon(c.icon(), null, tint = cs.onSecondaryContainer)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (needsRoot) Text(if (off) "Needs root or Shizuku" else "Root / Shizuku", style = MaterialTheme.typography.labelSmall, color = if (off) cs.error else cs.primary)
                                }
                                Column {
                                    Text(c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(c.description, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Surface(color = cs.surfaceContainer) {
            Button(onClick = onScan, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(60.dp)) {
                Icon(Icons.Rounded.CleaningServices, null); Spacer(Modifier.width(10.dp))
                Text("Scan storage", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(24.dp), color = bg, modifier = modifier) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = fg)
        }
    }
}

/** The "you freed X" moment: the storage ring shrinks from before to after while the number counts up. */
@Composable
private fun CleanDone(r: CleanResult, modifier: Modifier, onScan: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val progress = remember(r) { androidx.compose.animation.core.Animatable(0f) }
    val motion = com.filex.app.ui.theme.LocalMotion.current
    LaunchedEffect(r) {
        if (!motion) { progress.snapTo(1f); return@LaunchedEffect }
        kotlinx.coroutines.delay(200)
        progress.animateTo(1f, androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    val p = progress.value
    val pop by androidx.compose.animation.core.animateFloatAsState(
        if (p > 0.85f) 1f else 0f,
        if (motion) androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 300f) else androidx.compose.animation.core.snap(), label = "pop",
    )
    val total = r.total.coerceAtLeast(1).toFloat()
    val before = r.usedBefore / total
    val after = r.usedAfter / total
    val used = before + (after - before) * p
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
    ) {
        Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            val track = cs.surfaceContainerHighest
            val usedColor = cs.primary
            val freedColor = cs.tertiary
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val stroke = 22.dp.toPx()
                val inset = stroke / 2
                val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                val cap = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawArc(track, -90f, 360f, false, topLeft, arcSize, style = cap)
                // What was freed: a fading tertiary slice just past the used part.
                if (before > used) drawArc(freedColor.copy(alpha = 1f - p * 0.6f), -90f + used * 360f, (before - used) * 360f, false, topLeft, arcSize, style = cap)
                drawArc(usedColor, -90f, used * 360f, false, topLeft, arcSize, style = cap)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Rounded.CheckCircle, null, tint = cs.tertiary,
                    modifier = Modifier.size(36.dp).graphicsLayer { scaleX = pop; scaleY = pop; alpha = pop.coerceIn(0f, 1f) },
                )
                Text(Format.size((r.freed * p).toLong()), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("freed", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
            }
        }
        Text(
            when {
                r.count == 0 && r.binned == 0 && r.kept.isEmpty() -> "Nothing could be deleted"
                r.count == 0 -> "Nothing deleted"
                else -> "Cleaned ${r.count} item${if (r.count == 1) "" else "s"}"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (r.binned > 0) Text(
            "${Format.count(r.binned, "item")} moved to the recycle bin. Empty it to free the space.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (r.kept.isNotEmpty()) Text(
            "Kept ${r.kept.size} duplicate${if (r.kept.size == 1) "" else "s"} (${r.kept.take(3).joinToString()}${if (r.kept.size > 3) "…" else ""}): " +
                "${if (r.kept.size == 1) "it was" else "each was"} the last copy left, or changed since the scan.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Text(
            "${Format.size(r.total - r.usedAfter)} free of ${Format.size(r.total)}",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onClose) { Text("Back to overview") }
        }
    }
}

@Composable
private fun CleanUpList(
    res: Map<CleanCategory, List<CleanItem>>, ui: CleanerUi, expanded: Set<CleanCategory>, setExpanded: (Set<CleanCategory>) -> Unit,
    vm: CleanerViewModel, modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(expanded) { mutableStateOf(expanded) }
    androidx.compose.runtime.SideEffect { setExpanded(expanded) }
    // Every row is its own list item, so a category with thousands of files opens at once and all of them can be seen.
    // Duplicates: each set of identical files together, under a line saying how many (a String row).
    val rows = remember(res) {
        res.mapValues { (cat, list) ->
            if (cat != CleanCategory.DUPLICATES) list
            else list.groupBy { it.group }.values.sortedByDescending { g -> g.first().size * (g.size - 1) }
                .flatMap { g -> buildList<Any> { add("${g.size} identical · ${Format.size(g.first().size)} each"); addAll(g) } }
        }
    }
    val total = remember(res) { res.values.sumOf { l -> l.sumOf { it.size } } }
    val found = remember(res) { res.values.sumOf { it.size } }
    if (found == 0) {
        Column(
            modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(64.dp), tint = cs.primary)
            Text("Nothing to clean up", style = MaterialTheme.typography.titleMedium)
        }
        return
    }
    PageList(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp + LocalTrayRoom.current)) {
        item(key = "found") {
            Text("Found ${Format.size(total)} in ${Format.count(found, "item")}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
        }
        for (cat in CleanCategory.entries) {
            val list = res[cat].orEmpty()
            if (list.isEmpty()) continue
            val open = cat in expanded
            item(key = cat.name, contentType = "category") {
                // Kept copies stay unticked, so "all ticked" means every copy that can be ticked.
                val selectable = list.filter { !it.keep }
                val selCount = selectable.count { it.path in ui.selected }
                val state = when {
                    selCount == 0 && list.none { it.path in ui.selected } -> ToggleableState.Off
                    selectable.isNotEmpty() && selCount == selectable.size -> ToggleableState.On
                    else -> ToggleableState.Indeterminate
                }
                Surface(
                    shape = if (open) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(24.dp),
                    color = cs.surfaceContainerLow, modifier = Modifier.padding(top = 10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - cat else expanded + cat }.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TriStateCheckbox(state, onClick = { vm.toggleCategory(cat, state != ToggleableState.On) })
                        Column(Modifier.weight(1f)) {
                            Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(cat.description, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Format.size(list.sumOf { it.size }), style = MaterialTheme.typography.labelLarge, color = cs.primary, maxLines = 1, softWrap = false)
                            Text(Format.count(list.size, "item"), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Close" else "Show the files")
                    }
                }
            }
            if (!open) continue
            val shown = rows[cat].orEmpty()
            items(shown.size, key = { "${cat.name}:$it" }, contentType = { if (shown[it] is String) "set" else "file" }) { i ->
                Box(Modifier.fillMaxWidth().background(cs.surfaceContainerLow)) {
                    when (val r = shown[i]) {
                        is CleanItem -> CleanRow(r, r.path in ui.selected) { vm.toggle(r) }
                        else -> Text(
                            r.toString(), style = MaterialTheme.typography.labelMedium, color = cs.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                        )
                    }
                }
            }
            item(key = "${cat.name}:end", contentType = "end") {
                Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)).background(cs.surfaceContainerLow))
            }
        }
    }
}

/** How the cylinder and the names beside it share the card. [arrow]: each name has an arrow. [stacked]: the size stands under the name. */
private class Fit(
    val cylinder: androidx.compose.ui.unit.Dp, val pad: androidx.compose.ui.unit.Dp, val gap: androidx.compose.ui.unit.Dp, val slide: androidx.compose.ui.unit.Dp,
    val arrow: Boolean = true, val stacked: Boolean = false,
)

private val FITS = listOf(
    Fit(112.dp, 8.dp, 22.dp, 14.dp), Fit(92.dp, 6.dp, 14.dp, 10.dp), Fit(84.dp, 6.dp, 8.dp, 8.dp, arrow = false), Fit(84.dp, 6.dp, 8.dp, 8.dp, arrow = false, stacked = true),
)

/** The roomiest [Fit] for a card [width] wide in which no word is broken in two. */
@Composable
private fun fitOf(width: androidx.compose.ui.unit.Dp, names: List<String>, sizes: List<String>): Fit {
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val name = MaterialTheme.typography.labelLarge; val size = MaterialTheme.typography.labelMedium
    return remember(width, names, sizes, density) {
        fun widest(all: List<String>, style: androidx.compose.ui.text.TextStyle) = with(density) { all.maxOf { measure.measure(it, style, maxLines = 1).size.width }.toDp() }
        val word = widest(names.flatMap { it.split(' ') }, name)
        val number = widest(sizes, size) + 4.dp
        FITS.firstOrNull { f ->
            // Beside the name: the row's own edges, its dot, the arrow.
            val room = width - f.cylinder - f.pad * 2 - f.gap - 34.dp - (if (f.arrow) 18.dp else 0.dp)
            room >= if (f.stacked) word else word + number
        } ?: FITS.last()
    }
}

private val KIND_LABELS = linkedMapOf(
    com.filex.app.core.fs.FileKind.IMAGE to "Photos",
    com.filex.app.core.fs.FileKind.VIDEO to "Videos",
    com.filex.app.core.fs.FileKind.AUDIO to "Audio",
    com.filex.app.core.fs.FileKind.DOCUMENT to "Documents",
    com.filex.app.core.fs.FileKind.PDF to "PDFs",
    com.filex.app.core.fs.FileKind.APK to "Apps (APK)",
    com.filex.app.core.fs.FileKind.ARCHIVE to "Archives",
    com.filex.app.core.fs.FileKind.TEXT to "Text & code",
    com.filex.app.core.fs.FileKind.OTHER to "Other & app media",
)

@Composable
private fun kindColor(i: Int): androidx.compose.ui.graphics.Color =
    androidx.compose.ui.graphics.Color(
        longArrayOf(0xFF42A5F5, 0xFFAB47BC, 0xFFEF5350, 0xFFFFA726, 0xFFF06292, 0xFF66BB6A, 0xFF8D6E63, 0xFF26A69A, 0xFF78909C)[i % 9]
    )

/**
 * Storage analyzer overview: an interactive ring. Each slice is a file type (tap it, or its chip,
 * to see its biggest files); the rest of the used space is system & apps, the grey part is free.
 */
@Composable
private fun AnalyzerOverview(
    ui: CleanerUi, modifier: Modifier, onLocate: (String) -> Unit, onShowFolder: (String) -> Unit,
    onCleanUp: () -> Unit, onDuplicates: () -> Unit, onRescan: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val a = ui.analysis
    var selected by remember { mutableStateOf<com.filex.app.core.fs.FileKind?>(null) }
    var pointed by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var at by remember(a?.root) { mutableStateOf(a?.root.orEmpty()) }
    val total = ui.total.coerceAtLeast(1)
    val used = (ui.total - ui.free).coerceAtLeast(0)
    val kinds = remember(a) { a?.let { an ->
        KIND_LABELS.keys.map { k -> k to (an.byKind[k] ?: 0L) + (if (k == com.filex.app.core.fs.FileKind.TEXT) an.byKind[com.filex.app.core.fs.FileKind.CODE] ?: 0L else 0L) }
            .filter { it.second > 0 }.sortedByDescending { it.second }
    }.orEmpty() }
    val system = (used - kinds.sumOf { it.second }).coerceAtLeast(0)
    // Slices: (key, label, bytes, color). Key null = system/apps.
    data class Slice(val kind: com.filex.app.core.fs.FileKind?, val label: String, val bytes: Long, val color: androidx.compose.ui.graphics.Color)
    val slices = buildList {
        kinds.forEach { (k, b) -> add(Slice(k, KIND_LABELS[k] ?: k.name, b, kindColor(KIND_LABELS.keys.indexOf(k)))) }
        if (a == null) add(Slice(null, "Used", used, cs.primary))
        else if (system > 0) add(Slice(null, "System & apps", system, androidx.compose.ui.graphics.Color(0xFFBDBDBD)))
    }
    val sweepAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    val motion = com.filex.app.ui.theme.LocalMotion.current
    LaunchedEffect(a) { if (!motion) { sweepAnim.snapTo(1f); return@LaunchedEffect }; sweepAnim.snapTo(0f); sweepAnim.animateTo(1f, androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    // Kept duplicate copies are never deleted, so they don't count towards what can be freed.
    val cleanable = remember(ui.results) { ui.results?.let { r -> r.filterKeys { it.selectByDefault }.values.flatten().filter { !it.keep && !it.review }.sumOf { it.size } } }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    PageList(
        modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp + LocalTrayRoom.current),
    ) {
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "${Format.size(used)}/${Format.size(ui.total)} occupied  |  ${Format.size(ui.free)} available",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2,
                    )
                    // Cylinder stacks from the bottom: system first, then the biggest types; the empty top is free space.
                    // While a finger rests or slides on it, the stack opens a gap around the layer under the finger,
                    // that layer slides out, and a thin line points to its legend row. Lifting the finger closes it again.
                    val stack = slices.sortedWith(compareBy<Slice> { it.kind != null }.thenByDescending { it.bytes })
                    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                    val pops = stack.map { sl ->
                        androidx.compose.runtime.key(sl.label) {
                            androidx.compose.animation.core.animateFloatAsState(
                                if (pointed == sl.label) 1f else 0f,
                                if (motion) androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 380f) else androidx.compose.animation.core.snap(), label = "pop",
                            )
                        }
                    }
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val minSeg = with(density) { 5.dp.toPx() }
                    val gapPx = with(density) { 7.dp.toPx() }
                    // (top, bottom) of each layer at rest, inside a cylinder of height [h] and width [w].
                    fun layers(h: Float, w: Float): List<Pair<Float, Float>> {
                        val eh = w * 0.3f
                        val y1 = h - eh / 2; val bodyH = y1 - eh / 2
                        var yb = y1
                        return stack.map { sl ->
                            val raw = sl.bytes.toFloat() / total * bodyH * sweepAnim.value
                            val hgt = if (sl.bytes > 0) raw.coerceAtLeast(minSeg * sweepAnim.value) else 0f
                            val r = (yb - hgt) to yb; yb -= hgt; r
                        }
                    }
                    // How far each layer is lifted: the popped one by one gap, everything above it by two.
                    fun lifts(): List<Float> {
                        val p = pops.map { it.value.coerceIn(-0.15f, 1.2f) }
                        var below = 0f
                        return p.map { v -> val l = below + gapPx * v; below += 2 * gapPx * v; l }
                    }
                    fun point(y: Float, h: Float, w: Float) {
                        val ls = layers(h, w)
                        var i = ls.indexOfFirst { (t, b) -> y in t..b }
                        if (i < 0 && ls.isNotEmpty()) i = if (y > ls.first().second) 0 else ls.lastIndex
                        val sl = stack.getOrNull(i) ?: return
                        if (sl.label != pointed) {
                            pointed = sl.label; picked = sl.label; selected = sl.kind
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        }
                    }
                    var boxPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                    var cylRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                    val rowDots = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Offset>() }
                    val legend = stack.reversed() + Slice(null, "Free", ui.free, com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHighest)
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val fit = fitOf(maxWidth, legend.map { it.label }, legend.map { Format.size(it.bytes) })
                    val cylW = fit.cylinder; val cylPad = fit.pad; val cylRight = fit.gap
                    val slidePx = with(density) { fit.slide.toPx() }
                    Box(
                        Modifier.fillMaxWidth().padding(top = 14.dp)
                            .onGloballyPositioned { boxPos = it.positionInRoot() }
                            .drawWithContent {
                                drawContent()
                                // Connector while a finger is on the cylinder: from the slid-out layer to its legend dot.
                                pops.forEachIndexed { i, anim ->
                                    val pop = anim.value.coerceIn(0f, 1f)
                                    val dot = rowDots[stack[i].label]
                                    if (pop < 0.02f || dot == null || cylRect == androidx.compose.ui.geometry.Rect.Zero) return@forEachIndexed
                                    val cw = cylW.toPx()
                                    val (t, b) = layers(cylRect.height, cw)[i]
                                    val lift = lifts()[i]
                                    val start = androidx.compose.ui.geometry.Offset(
                                        cylRect.left - boxPos.x + cylPad.toPx() + cw + slidePx * pop + 3.dp.toPx(),
                                        cylRect.top - boxPos.y + (t + b) / 2 - lift,
                                    )
                                    val end = dot - boxPos - androidx.compose.ui.geometry.Offset(3.dp.toPx(), 0f)
                                    val c = stack[i].color.copy(alpha = pop)
                                    val mid = start.x + (end.x - start.x) * 0.5f
                                    val path = androidx.compose.ui.graphics.Path().apply {
                                        moveTo(start.x, start.y); lineTo(mid, start.y); lineTo(mid, end.y); lineTo(end.x, end.y)
                                    }
                                    drawPath(path, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
                                    drawCircle(c, 2.5.dp.toPx(), start)
                                }
                            },
                    ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        // Drawn in pieces that overlap, so it mustn't be see-through.
                        val track = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHighest
                        val rim = cs.outlineVariant
                        androidx.compose.foundation.Canvas(
                            Modifier.padding(end = cylRight).width(cylW + cylPad * 2).height(250.dp)
                                .onGloballyPositioned { cylRect = it.boundsInRoot() }
                                .pointerInput(stack) {
                                    val cw = cylW.toPx()
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        down.consume()
                                        point(down.position.y, size.height.toFloat(), cw)
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!c.pressed) break
                                            c.consume()
                                            point(c.position.y, size.height.toFloat(), cw)
                                        }
                                        pointed = null
                                    }
                                },
                        ) {
                            val pad = cylPad.toPx()
                            val w = cylW.toPx(); val eh = w * 0.3f
                            val y0 = eh / 2; val y1 = size.height - eh / 2; val bodyH = y1 - y0
                            fun oval(c: androidx.compose.ui.graphics.Color, y: Float, x: Float = pad) =
                                drawOval(c, androidx.compose.ui.geometry.Offset(x, y - eh / 2), androidx.compose.ui.geometry.Size(w, eh))
                            fun shade(x: Float) = androidx.compose.ui.graphics.Brush.horizontalGradient(
                                0f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.22f),
                                0.35f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f),
                                0.6f to androidx.compose.ui.graphics.Color.Transparent,
                                1f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.30f),
                                startX = x, endX = x + w,
                            )
                            // Empty glass.
                            oval(track, y1)
                            drawRect(track, androidx.compose.ui.geometry.Offset(pad, y0), androidx.compose.ui.geometry.Size(w, bodyH))
                            drawRect(shade(pad), androidx.compose.ui.geometry.Offset(pad, y0), androidx.compose.ui.geometry.Size(w, bodyH))
                            val ls = layers(size.height, w)
                            val lift = lifts()
                            val p = pops.map { it.value.coerceIn(-0.15f, 1.2f) }
                            // Bottom to top, like real stacked disks: each one rests on the one below, never through it.
                            ls.indices.forEach { i ->
                                val (t0, b0) = ls[i]
                                if (b0 - t0 <= 0f) return@forEach
                                val t = t0 - lift[i]; val b = b0 - lift[i]
                                val x = pad + slidePx * p[i].coerceAtLeast(0f)
                                val c = stack[i].color
                                oval(c, b, x)
                                drawOval(shade(x), androidx.compose.ui.geometry.Offset(x, b - eh / 2), androidx.compose.ui.geometry.Size(w, eh))
                                drawRect(c, androidx.compose.ui.geometry.Offset(x, t), androidx.compose.ui.geometry.Size(w, b - t))
                                drawRect(shade(x), androidx.compose.ui.geometry.Offset(x, t), androidx.compose.ui.geometry.Size(w, b - t))
                                // A top face shows where nothing sits right on it: the top layer, or when a gap opens above.
                                val gapAbove = (i == ls.lastIndex) || (lift.getOrNull(i + 1)?.let { it - lift[i] } ?: 0f) > 0.5f || p[i] > 0.02f
                                if (gapAbove) oval(androidx.compose.ui.graphics.lerp(c, androidx.compose.ui.graphics.Color.White, 0.22f), t, x)
                            }
                            // Open top of the glass.
                            oval(androidx.compose.ui.graphics.lerp(track, androidx.compose.ui.graphics.Color.Black, 0.08f).copy(alpha = 0.9f), y0)
                            drawOval(rim, androidx.compose.ui.geometry.Offset(pad, y0 - eh / 2), androidx.compose.ui.geometry.Size(w, eh),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        }
                        // Legend, top to bottom in the same order as the cylinder. Tapping a row only selects it.
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            legend.forEach { sl ->
                                val on = sl.label == (pointed ?: picked)
                                val inCylinder = sl.label != "Free"
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .background(if (on) cs.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                        .clickable(enabled = inCylinder) {
                                            if (on) { picked = null; selected = null } else { picked = sl.label; selected = sl.kind }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(sl.color)
                                            .onGloballyPositioned { c -> val r = c.boundsInRoot(); rowDots[sl.label] = androidx.compose.ui.geometry.Offset(r.left, r.center.y) },
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    // Two lines rather than "Other & app…": every label is read in full.
                                    Column(Modifier.weight(1f)) {
                                        Text(sl.label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (fit.stacked) Text(Format.size(sl.bytes), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1)
                                    }
                                    if (!fit.stacked) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(Format.size(sl.bytes), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                                    }
                                    if (!fit.arrow) Unit
                                    else if (sl.kind != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                                    else Spacer(Modifier.width(18.dp))
                                }
                            }
                        }
                    }
                    }
                    }
                    ui.error?.takeIf { !ui.scanning }?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(top = 8.dp)) }
                    if (ui.scanning) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp).height(4.dp), gapSize = 0.dp, trackColor = cs.surfaceContainerHighest)
                        Text("Analyzing… ${ui.progress}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                    androidx.compose.material3.Button(onClick = onCleanUp, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Icon(Icons.Rounded.CleaningServices, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(cleanable?.let { "Free up ${Format.size(it)}" } ?: "Free up space", maxLines = 1)
                    }
                }
            }
        }
        if (a == null) return@PageList
        // Selected type → its biggest files; otherwise the biggest files overall.
        val files = selected?.let { k -> a.largestByKind[k].orEmpty() + if (k == com.filex.app.core.fs.FileKind.TEXT) a.largestByKind[com.filex.app.core.fs.FileKind.CODE].orEmpty() else emptyList() }
            ?.sortedByDescending { it.second } ?: a.largest
        item {
            Text(selected?.let { "Biggest ${(KIND_LABELS[it] ?: it.name).lowercase()}" } ?: "Biggest files",
                style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
        }
        items(files.take(15), key = { "f:" + it.first }) { (path, bytes) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onLocate(path) }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FileIcon(FileItem(path, java.io.File(path).name, false, bytes, 0), 38.dp, true)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(java.io.File(path).name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(path.removePrefix(a.root + "/").substringBeforeLast('/', ""), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                Spacer(Modifier.width(10.dp))
                Text(Format.size(bytes), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
        }
        // Folders, with drill-down.
        item {
            Row(Modifier.padding(start = 4.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Folders", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = { onShowFolder(at) }) { Text("Open in browser") }
            }
            Text(at.removePrefix(a.root).ifEmpty { "Internal storage" } + "  ·  " + Format.size(a.dirSizes[at] ?: 0),
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp),
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        val subs = a.children[at].orEmpty().map { it to (a.dirSizes[it] ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }
        val parentSize = (a.dirSizes[at] ?: 1L).coerceAtLeast(1)
        if (at != a.root) item(key = "up:$at") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { at = java.io.File(at).parent ?: a.root }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.ArrowUpward, null); Spacer(Modifier.width(12.dp)); Text("..") }
        }
        items(subs.take(40), key = { "d:" + it.first }) { (path, bytes) ->
            Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, onClick = { if (a.children[path].orEmpty().isNotEmpty()) at = path else onShowFolder(path) }) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(java.io.File(path).name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Format.size(bytes), style = MaterialTheme.typography.labelLarge)
                    }
                    LinearProgressIndicator(progress = { (bytes.toFloat() / parentSize).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp), gapSize = 0.dp, drawStopIndicator = {}, trackColor = cs.surfaceContainerHighest)
                }
            }
        }
        // Re-reads storage from scratch (after deleting or moving files) and jumps back up to show the progress.
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                FilledTonalButton(onClick = { scope.launch { listState.animateScrollToItem(0) }; onRescan() }, enabled = !ui.scanning) {
                    Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Rescan storage")
                }
                Text("Updates these numbers after you delete or move files", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun ActionTile(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, onClick = onClick, modifier = modifier) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = cs.onSecondaryContainer)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = cs.onSecondaryContainer)
                Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer.copy(alpha = 0.8f))
            }
        }
    }
}

/** Duplicate groups: each card is one set of identical files; the kept copy starts unticked. */
@Composable
private fun DuplicatesList(items: List<CleanItem>, selected: Set<String>, modifier: Modifier, onLocate: (String) -> Unit, onToggle: (CleanItem) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val groups = remember(items) { items.groupBy { it.group }.values.sortedByDescending { g -> g.first().size * (g.size - 1) } }
    if (groups.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No duplicate files found", color = cs.onSurfaceVariant) }
        return
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(
                "${groups.size} sets · ${Format.size(groups.sumOf { g -> g.first().size * (g.size - 1) })} can be freed. Ticked copies are removed.",
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(4.dp),
            )
        }
        items(groups, key = { it.first().group }) { g ->
            Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        FileIcon(FileItem(g.first().path, java.io.File(g.first().path).name, false, g.first().size, 0), 34.dp, true)
                        Spacer(Modifier.width(10.dp))
                        Text(java.io.File(g.first().path).name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                        Text("${g.size} × ${Format.size(g.first().size)}", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    g.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onToggle(item) }.padding(start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(item.path in selected, onCheckedChange = { onToggle(item) })
                            Column(Modifier.weight(1f)) {
                                Text(item.label.substringBeforeLast('/', "Internal storage"), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text(Format.date(item.modified), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                            IconButton(onClick = { onLocate(item.path) }) { Icon(Icons.Rounded.FolderOpen, "Show in folder", Modifier.size(20.dp)) }
                        }
                    }
                }
            }
        }
    }
}
