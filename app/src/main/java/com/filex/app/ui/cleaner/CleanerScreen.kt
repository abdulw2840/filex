package com.filex.app.ui.cleaner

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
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
    /** Shown after cleaning finishes. */
    val done: CleanResult? = null,
)

data class CleanResult(val freed: Long, val count: Int, val usedBefore: Long, val usedAfter: Long, val total: Long)

class CleanerViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as FilexApp).graph
    private val _ui = MutableStateFlow(CleanerUi())
    val ui = _ui.asStateFlow()
    private var job: Job? = null

    init { refreshSpace() }

    private fun refreshSpace() = viewModelScope.launch { updateSpace() }

    private suspend fun updateSpace() {
        val f = File(StorageRoots.internal)
        val root = withContext(Dispatchers.IO) { RootShell.available() }
        _ui.value = _ui.value.copy(free = f.usableSpace, total = f.totalSpace, root = root)
    }

    fun dismissDone() { _ui.value = _ui.value.copy(done = null) }

    fun scan() {
        job?.cancel()
        _ui.value = _ui.value.copy(scanning = true, results = null, selected = emptySet(), progress = "Starting…")
        job = viewModelScope.launch {
            val cleaner = Cleaner(getApplication())
            val res = withContext(Dispatchers.IO) {
                cleaner.scan { p -> _ui.value = _ui.value.copy(progress = p) }
            }
            val sel = res.flatMap { (cat, items) -> if (cat.selectByDefault) items.filter { !it.keep } else emptyList() }.mapTo(HashSet()) { it.path }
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

    fun selectedItems(): List<CleanItem> = _ui.value.results.orEmpty().values.flatten().filter { it.path in _ui.value.selected }

    fun clean() {
        val items = selectedItems().ifEmpty { return }
        val f = File(StorageRoots.internal)
        val usedBefore = f.totalSpace - f.usableSpace
        val id = graph.operations.custom(OpKind.CLEAN, "${items.size} items", null) { Cleaner.clean(items, this, graph.recycleBin) }
        _ui.value = _ui.value.copy(results = null, selected = emptySet(), cleaning = true, done = null)
        viewModelScope.launch {
            graph.operations.tasks.first { list -> list.none { it.id == id && it.isActive } }
            val gone = withContext(Dispatchers.IO) { items.filter { !File(it.path).exists() } }
            updateSpace()
            val u = _ui.value
            _ui.value = u.copy(
                cleaning = false,
                done = CleanResult(gone.sumOf { it.size }, gone.size, usedBefore, (u.total - u.free).coerceAtMost(usedBefore), u.total),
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
    BackHandler { if (ui.scanning) vm.cancel() else onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("Storage analyzer") },
            )
        },
        bottomBar = {
            val res = ui.results
            if (res != null) {
                val items = vm.selectedItems()
                Surface(color = cs.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = vm::scan, modifier = Modifier.weight(1f)) { Text("Rescan") }
                        Button(onClick = { confirm = true }, enabled = items.isNotEmpty(), modifier = Modifier.weight(1f)) {
                            Text("Clean ${Format.size(items.sumOf { it.size })}")
                        }
                    }
                }
            }
        },
    ) { padding ->
        val res = ui.results
        when {
            ui.scanning -> Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                LoadingIndicator(Modifier.size(72.dp))
                Text("Scanning", style = MaterialTheme.typography.titleMedium)
                Text(ui.progress, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                TextButton(onClick = vm::cancel) { Text("Cancel") }
            }
            ui.cleaning -> Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                LoadingIndicator(Modifier.size(96.dp))
                Text("Cleaning…", style = MaterialTheme.typography.titleMedium)
            }
            ui.done != null -> CleanDone(ui.done!!, Modifier.padding(padding), onScan = { vm.dismissDone(); vm.scan() }, onClose = onClose)
            res == null -> IdleCleaner(ui, Modifier.padding(padding), vm::scan)
            else -> Column(Modifier.padding(padding).fillMaxSize()) {
                val dupes = res[CleanCategory.DUPLICATES].orEmpty()
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Overview") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("Clean up") })
                    Tab(tab == 2, { tab = 2 }, text = { Text("Duplicates" + if (dupes.isNotEmpty()) " · ${dupes.groupBy { it.group }.size}" else "") })
                }
                when (tab) {
                    0 -> ui.analysis?.let { AnalyzerOverview(it, ui, Modifier.weight(1f), onLocate, onShowFolder) }
                    2 -> DuplicatesList(dupes, ui.selected, Modifier.weight(1f), onLocate) { vm.toggle(it) }
                    else -> CleanUpList(res, ui, expanded, { expanded = it }, vm, Modifier.weight(1f))
                }
            }
        }
    }

    if (confirm) {
        val items = vm.selectedItems()
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${items.size} items?") },
            text = { Text("Frees about ${Format.size(items.sumOf { it.size })}. Deleted files can't be recovered.") },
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
                                    if (needsRoot) Text(if (off) "Needs root" else "Root", style = MaterialTheme.typography.labelSmall, color = if (off) cs.error else cs.primary)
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
    Surface(shape = RoundedCornerShape(20.dp), color = bg, modifier = modifier) {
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
    LaunchedEffect(r) {
        kotlinx.coroutines.delay(200)
        progress.animateTo(1f, androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    val p = progress.value
    val pop by androidx.compose.animation.core.animateFloatAsState(
        if (p > 0.85f) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 300f), label = "pop",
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
            if (r.count == 0) "Nothing could be deleted" else "Cleaned ${r.count} item${if (r.count == 1) "" else "s"}",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "${Format.size(r.total - r.usedAfter)} free of ${Format.size(r.total)}",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onScan) { Text("Scan again") }
            Button(onClick = onClose) { Text("Done") }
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
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val total = res.values.flatten().sumOf { it.size }
        item { Text("Found ${Format.size(total)} in ${res.values.sumOf { it.size }} items", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp)) }
        for (cat in CleanCategory.entries) {
            val list = res[cat].orEmpty()
            if (list.isEmpty()) continue
            item(key = cat.name) {
        val selCount = list.count { it.path in ui.selected }
        val state = when (selCount) { 0 -> ToggleableState.Off; list.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
        val open = cat in expanded
        Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow) {
            Column {
                Row(
            Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - cat else expanded + cat }.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
                ) {
            TriStateCheckbox(state, onClick = { vm.toggleCategory(cat, state != ToggleableState.On) })
            Column(Modifier.weight(1f)) {
                Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("${list.size} · ${cat.description}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2)
            }
            Text(Format.size(list.sumOf { it.size }), style = MaterialTheme.typography.labelLarge, color = cs.primary)
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
                if (open) {
            list.take(300).forEach { item -> CleanRow(item, item.path in ui.selected) { vm.toggle(item) } }
            if (list.size > 300) Text("…and ${list.size - 300} more", Modifier.padding(12.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
            }
        }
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
private fun kindColor(i: Int): androidx.compose.ui.graphics.Color {
    val cs = MaterialTheme.colorScheme
    return listOf(
        cs.primary, cs.tertiary, cs.secondary, androidx.compose.ui.graphics.Color(0xFFE6A23C), cs.error,
        androidx.compose.ui.graphics.Color(0xFF4CAF50), androidx.compose.ui.graphics.Color(0xFF8D6E63),
        androidx.compose.ui.graphics.Color(0xFF26A69A), cs.outline,
    )[i % 9]
}

/** Storage analyzer: what takes space, by type, by folder (tap to go deeper), and the biggest files. */
@Composable
private fun AnalyzerOverview(a: com.filex.app.core.cleaner.Analysis, ui: CleanerUi, modifier: Modifier, onLocate: (String) -> Unit, onShowFolder: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var at by remember { mutableStateOf(a.root) }
    val kinds = KIND_LABELS.keys.map { k -> k to (a.byKind[k] ?: 0L) + (if (k == com.filex.app.core.fs.FileKind.TEXT) a.byKind[com.filex.app.core.fs.FileKind.CODE] ?: 0L else 0L) }
        .filter { it.second > 0 }.sortedByDescending { it.second }
    val totalFiles = kinds.sumOf { it.second }.coerceAtLeast(1)
    val used = (ui.total - ui.free).coerceAtLeast(0)
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Format.size(used), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("  used of ${Format.size(ui.total)}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    // One bar, split by file type.
                    val colors = kinds.indices.map { kindColor(KIND_LABELS.keys.indexOf(kinds[it].first)) }
                    val track = cs.surfaceContainerHighest
                    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(9.dp))) {
                        drawRect(track)
                        var x = 0f
                        val scale = if (ui.total > 0) size.width / ui.total else 0f
                        kinds.forEachIndexed { i, (_, bytes) ->
                            val w = bytes * scale
                            drawRect(colors[i], androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(w, size.height))
                            x += w + 1.5f
                        }
                    }
                    kinds.forEachIndexed { i, (k, bytes) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(colors[i]))
                            Spacer(Modifier.width(10.dp))
                            Text(KIND_LABELS[k] ?: k.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            a.countByKind[k]?.let { Text("$it  ·  ", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
                            Text(Format.size(bytes), style = MaterialTheme.typography.labelLarge)
                            Text("  ${(bytes * 100 / totalFiles)}%", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.width(40.dp))
                        }
                    }
                }
            }
        }
        // ---------------------------------------------------------------- folders
        item {
            Row(Modifier.padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Folders", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = { onShowFolder(at) }) { Text("Open in browser") }
            }
            Text(
                at.removePrefix(a.root).ifEmpty { "Internal storage" } + "  ·  " + Format.size(a.dirSizes[at] ?: 0),
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp),
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
        }
        val subs = a.children[at].orEmpty().map { it to (a.dirSizes[it] ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }
        val parentSize = (a.dirSizes[at] ?: 1L).coerceAtLeast(1)
        if (at != a.root) item(key = "up:$at") {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { at = java.io.File(at).parent ?: a.root }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Icon(Icons.Rounded.ArrowUpward, null); Spacer(Modifier.width(12.dp)); Text("..") }
        }
        items(subs.take(60), key = { "d:" + it.first }) { (path, bytes) ->
            val frac = bytes.toFloat() / parentSize
            Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerLow, onClick = { if (a.children[path].orEmpty().isNotEmpty()) at = path else onShowFolder(path) }) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(java.io.File(path).name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Format.size(bytes), style = MaterialTheme.typography.labelLarge)
                    }
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp),
                        gapSize = 0.dp, drawStopIndicator = {}, trackColor = cs.surfaceContainerHighest,
                    )
                }
            }
        }
        // ---------------------------------------------------------------- biggest files
        item { Text("Largest files", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.padding(start = 4.dp, top = 12.dp)) }
        items(a.largest.take(30), key = { "f:" + it.first }) { (path, bytes) ->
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
                Text(Format.size(bytes), style = MaterialTheme.typography.labelLarge)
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
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow) {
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
