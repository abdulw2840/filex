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
import androidx.compose.material.icons.rounded.CleaningServices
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
    val selected: Set<String> = emptySet(),
    val root: Boolean = false,
    val free: Long = 0,
    val total: Long = 0,
)

class CleanerViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as FilexApp).graph
    private val _ui = MutableStateFlow(CleanerUi())
    val ui = _ui.asStateFlow()
    private var job: Job? = null

    init { refreshSpace() }

    private fun refreshSpace() = viewModelScope.launch {
        val f = File(StorageRoots.internal)
        val root = withContext(Dispatchers.IO) { RootShell.available() }
        _ui.value = _ui.value.copy(free = f.usableSpace, total = f.totalSpace, root = root)
    }

    fun scan() {
        job?.cancel()
        _ui.value = _ui.value.copy(scanning = true, results = null, selected = emptySet(), progress = "Starting…")
        job = viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                Cleaner(getApplication()).scan { p -> _ui.value = _ui.value.copy(progress = p) }
            }
            val sel = res.flatMap { (cat, items) -> if (cat.selectByDefault) items.filter { !it.keep } else emptyList() }.mapTo(HashSet()) { it.path }
            _ui.value = _ui.value.copy(scanning = false, results = res, selected = sel)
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
        graph.operations.custom(OpKind.CLEAN, "${items.size} items", null) { Cleaner.clean(items, this) }
        _ui.value = _ui.value.copy(results = null, selected = emptySet())
        viewModelScope.launch { kotlinx.coroutines.delay(1500); refreshSpace() }
    }
}

@Composable
fun CleanerScreen(onClose: () -> Unit) {
    val vm: CleanerViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(setOf<CleanCategory>()) }
    val cs = MaterialTheme.colorScheme
    BackHandler { if (ui.scanning) vm.cancel() else onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("Storage cleaner") },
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
            res == null -> Column(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                Box(Modifier.size(96.dp).clip(RoundedCornerShape(32.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.CleaningServices, null, Modifier.size(48.dp), tint = cs.onPrimaryContainer)
                }
                if (ui.total > 0) {
                    Text("${Format.size(ui.total - ui.free)} used of ${Format.size(ui.total)}", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { ((ui.total - ui.free).toFloat() / ui.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(0.7f))
                }
                Text(
                    if (ui.root) "Root available: app caches and leftovers of uninstalled apps are included."
                    else "No root: app caches and Android/data leftovers can't be scanned.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
                Button(onClick = vm::scan) { Text("Scan") }
            }
            else -> LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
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
