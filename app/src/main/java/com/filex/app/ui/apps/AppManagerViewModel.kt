package com.filex.app.ui.apps

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.filex.app.FilexApp
import com.filex.app.core.apps.ApkExport
import com.filex.app.core.apps.AppActions
import com.filex.app.core.apps.AppEntry
import com.filex.app.core.apps.AppRepository
import com.filex.app.core.apps.AppState
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.NaturalOrder
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.OpKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppFilter(val label: String) { USER("User"), SYSTEM("System"), FROZEN("Frozen"), HIDDEN("Hidden & removed"), TRACKERS("Trackers") }
enum class AppSort(val label: String) { NAME("Name"), SIZE("Size"), INSTALLED("Install date"), UPDATED("Update date") }

data class AppListUi(
    val loading: Boolean = true,
    val apps: List<AppEntry> = emptyList(),
    val filter: AppFilter = AppFilter.USER,
    val sort: AppSort = AppSort.NAME,
    val query: String = "",
    val selection: Set<String> = emptySet(),
    val root: Boolean = false,
    /** Real root (or Shizuku started with root): needed to block trackers. */
    val canBlock: Boolean = false,
    val counts: Map<AppFilter, Int> = emptyMap(),
    /** Trackers per app (filled in the background after the list loads). */
    val trackers: Map<String, com.filex.app.core.apps.Trackers.Count> = emptyMap(),
    val trackersScanned: Boolean = false,
    /** APK sizes of installed user / system apps, for the overview card. */
    val userBytes: Long = 0,
    val systemBytes: Long = 0,
)

class AppManagerViewModel(app: Application) : AndroidViewModel(app) {
    /** A failure nobody caught (a full disk, a file that vanished) becomes a message instead of closing filex. */
    private val failed = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("filex", "Unhandled error", e)
        _messages.tryEmit("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
    }
    private val graph = (app as FilexApp).graph
    private val all = MutableStateFlow<List<AppEntry>>(emptyList())
    private val opts = MutableStateFlow(AppListUi())
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    private val _saved = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    /** Something was saved: what to say, and the file its Show button leads to. */
    val saved = _saved.asSharedFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    val exportDir: String get() = com.filex.app.util.Outputs.dir(com.filex.app.util.Outputs.APKS).path

    /** "root", "Shizuku" or "" (none): shown in the header. */
    private val _access = MutableStateFlow("")
    val access: StateFlow<String> get() = _access

    /** Apps sent to Android's own uninstall dialog: re-checked when we come back. */
    val pendingUninstall = mutableSetOf<String>()

    private val trackerCounts = MutableStateFlow<Map<String, com.filex.app.core.apps.Trackers.Count>?>(null)

    val ui: StateFlow<AppListUi> = combine(all, opts, trackerCounts) { list, o, tc ->
        val q = o.query.trim()
        val counts = tc.orEmpty()
        fun matches(a: AppEntry, f: AppFilter) = when (f) {
            AppFilter.USER -> a.state == AppState.INSTALLED && !a.system
            AppFilter.SYSTEM -> a.state == AppState.INSTALLED && a.system
            AppFilter.FROZEN -> a.state == AppState.INSTALLED && a.frozen
            AppFilter.HIDDEN -> a.state != AppState.INSTALLED
            AppFilter.TRACKERS -> a.state == AppState.INSTALLED && (counts[a.pkg]?.trackers ?: 0) > 0
        }
        val shown = list.asSequence()
            .filter { matches(it, o.filter) }
            .filter { q.isEmpty() || it.label.contains(q, true) || it.pkg.contains(q, true) }
            .sortedWith(
                // Trackers view: most trackers first.
                if (o.filter == AppFilter.TRACKERS) compareByDescending<AppEntry> { counts[it.pkg]?.trackers ?: 0 }.thenBy { it.label.lowercase() }
                else when (o.sort) {
                    AppSort.NAME -> Comparator { a, b -> NaturalOrder.compare(a.label, b.label) }
                    AppSort.SIZE -> compareByDescending<AppEntry> { it.apkSize }
                    AppSort.INSTALLED -> compareByDescending<AppEntry> { it.installed }
                    AppSort.UPDATED -> compareByDescending<AppEntry> { it.updated }
                },
            ).toList()
        o.copy(apps = shown, counts = AppFilter.entries.associateWith { f -> list.count { matches(it, f) } }, trackers = counts, trackersScanned = tc != null,
            userBytes = list.sumOf { if (it.state == AppState.INSTALLED && !it.system) it.apkSize.coerceAtLeast(0) else 0L },
            systemBytes = list.sumOf { if (it.state == AppState.INSTALLED && it.system) it.apkSize.coerceAtLeast(0) else 0L })
    }.flowOn(Dispatchers.Default) // filtering and sorting hundreds of apps on every keystroke stays off the UI thread
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppListUi())

    init {
        reload()
        refreshAccess(askShizuku = true)
    }

    private val shizukuListener: rikka.shizuku.Shizuku.OnRequestPermissionResultListener by lazy {
        rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> refreshAccess(askShizuku = false) }
    }

    init { runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) } }

    override fun onCleared() {
        runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }
    }

    /** Root first; without it, Shizuku (asking for its permission once if it's running). */
    fun refreshAccess(askShizuku: Boolean) {
        viewModelScope.launch(failed) {
            val (mode, canBlock) = withContext(Dispatchers.IO) {
                if (askShizuku && !RootShell.available() && RootShell.shizukuNeedsPermission()) RootShell.requestShizuku()
                RootShell.mode() to com.filex.app.core.apps.Trackers.canBlock()
            }
            _access.value = when (mode) { RootShell.Mode.ROOT -> "root"; RootShell.Mode.SHIZUKU -> "Shizuku"; RootShell.Mode.NONE -> "" }
            opts.value = opts.value.copy(root = mode != RootShell.Mode.NONE, canBlock = canBlock)
        }
    }

    fun reload() {
        viewModelScope.launch(failed) {
            opts.value = opts.value.copy(loading = true)
            val started = System.currentTimeMillis()
            all.value = withContext(Dispatchers.IO) { runCatching { AppRepository.load(getApplication()) }.getOrDefault(all.value) }
            // Keep the refresh indicator up long enough to be seen.
            (450 - (System.currentTimeMillis() - started)).takeIf { it > 0 }?.let { kotlinx.coroutines.delay(it) }
            opts.value = opts.value.copy(loading = false, selection = opts.value.selection.filterTo(HashSet()) { p -> all.value.any { it.pkg == p } })
            scanTrackers()
        }
    }

    /** Counts trackers in every installed app, several at once, off the main thread. */
    private fun scanTrackers() {
        viewModelScope.launch(failed) {
            val ctx: android.content.Context = getApplication()
            trackerCounts.value = withContext(Dispatchers.IO) {
                val rec = com.filex.app.core.apps.Trackers.records(ctx)
                all.value.filter { it.state == AppState.INSTALLED }.parallelStream()
                    .map { a -> a.pkg to runCatching { com.filex.app.core.apps.Trackers.count(ctx, a.pkg, rec[a.pkg]) }.getOrNull() }
                    .collect(java.util.stream.Collectors.toList())
                    .mapNotNull { (p, c) -> c?.let { p to it } }.toMap()
            }
        }
    }

    /** One app's tracker count after its trackers were changed. */
    fun refreshTrackers(pkg: String) {
        viewModelScope.launch(failed) {
            val ctx: android.content.Context = getApplication()
            val c = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.apps.Trackers.count(ctx, pkg, com.filex.app.core.apps.Trackers.records(ctx)[pkg]) }.getOrNull() }
            if (c != null) trackerCounts.value = trackerCounts.value.orEmpty() + (pkg to c)
        }
    }

    /** Blocks trackers in all user apps: the safe ones (nothing with a warning), or [every] one. */
    fun blockTrackersEverywhere(every: Boolean) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch(failed) {
            try {
                // Checked off the main thread: it may open the root shell.
                if (!withContext(Dispatchers.IO) { com.filex.app.core.apps.Trackers.canBlock() }) { _messages.tryEmit("Blocking trackers needs root"); return@launch }
                val ctx: android.content.Context = getApplication()
                val pkgs = all.value.filter { it.state == AppState.INSTALLED && !it.system && (trackerCounts.value?.get(it.pkg)?.trackers ?: 0) > 0 }.map { it.pkg }
                val r = withContext(Dispatchers.IO) { com.filex.app.core.apps.Trackers.blockEverywhere(ctx, pkgs, every) }
                val failed = if (r.failed == 0) "" else " ${com.filex.app.util.Format.count(r.failed, "app")} couldn't be changed."
                _messages.tryEmit(
                    when {
                        r.apps > 0 -> "Blocked ${com.filex.app.util.Format.count(r.trackers, "tracker")} in ${com.filex.app.util.Format.count(r.apps, "app")}.$failed Fully applies after each app restarts."
                        r.failed > 0 -> "Nothing was blocked.$failed"
                        every -> "Nothing left to block"
                        else -> "Nothing safe left to block"
                    },
                )
                scanTrackers()
            } finally {
                _busy.value = false
            }
        }
    }

    /** Undoes all tracker blocking filex did. */
    fun restoreAllTrackers() {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch(failed) {
            try {
                if (!withContext(Dispatchers.IO) { com.filex.app.core.apps.Trackers.canBlock() }) { _messages.tryEmit("Needs root"); return@launch }
                val ctx: android.content.Context = getApplication()
                val n = withContext(Dispatchers.IO) { com.filex.app.core.apps.Trackers.restoreEverywhere(ctx) }
                _messages.tryEmit(if (n == 0) "Nothing was blocked" else "Trackers unblocked in ${com.filex.app.util.Format.count(n, "app")}")
                scanTrackers()
            } finally {
                _busy.value = false
            }
        }
    }

    fun message(m: String) { _messages.tryEmit(m) }

    fun setFilter(f: AppFilter) { opts.value = opts.value.copy(filter = f, selection = emptySet()) }
    fun setSort(s: AppSort) { opts.value = opts.value.copy(sort = s) }
    fun setQuery(q: String) { opts.value = opts.value.copy(query = q) }
    fun toggle(pkg: String) {
        val s = opts.value.selection
        opts.value = opts.value.copy(selection = if (pkg in s) s - pkg else s + pkg)
    }
    fun selectAll() { opts.value = opts.value.copy(selection = ui.value.apps.mapTo(HashSet()) { it.pkg }) }
    fun clearSelection() { opts.value = opts.value.copy(selection = emptySet()) }

    fun selectedApps(): List<AppEntry> = all.value.filter { it.pkg in opts.value.selection }
    fun find(pkg: String): AppEntry? = all.value.firstOrNull { it.pkg == pkg }

    /** Runs a root action on each app, then reloads. */
    fun act(apps: List<AppEntry>, name: String, action: (AppEntry) -> String) {
        if (!opts.value.root) { _messages.tryEmit("\"$name\" needs root or Shizuku"); return }
        viewModelScope.launch(failed) {
            _busy.value = true
            val results = withContext(Dispatchers.IO) { apps.map { a -> a.label to runCatching { action(a) }.getOrElse { e -> e.message ?: "Failed" } } }
            _busy.value = false
            _messages.tryEmit(
                if (results.size == 1) "${results[0].first}: ${results[0].second}"
                else "$name: ${results.size} apps — ${results.groupingBy { it.second }.eachCount().entries.joinToString { "${it.value}× ${it.key}" }}",
            )
            clearSelection()
            refreshOnly(apps.map { it.pkg })
        }
    }

    /**
     * Updates just the apps that changed (uninstalled ones drop out) instead of reloading the whole
     * list with sizes, which is what made actions feel slow. Full reload: on open or pull-to-refresh.
     */
    fun onResume() {
        if (pendingUninstall.isEmpty()) return
        val p = pendingUninstall.toList(); pendingUninstall.clear()
        refreshOnly(p)
    }

    private fun refreshOnly(pkgs: List<String>) {
        viewModelScope.launch(failed) {
            val fresh = withContext(Dispatchers.IO) { pkgs.associateWith { runCatching { AppRepository.get(getApplication(), it) }.getOrNull() } }
            all.value = all.value.mapNotNull { e -> if (e.pkg in fresh) fresh[e.pkg]?.let { n -> n.copy(apkSize = if (n.apkSize > 0) n.apkSize else e.apkSize, concealed = n.concealed || e.concealed) } else e }
        }
    }

    fun freeze(apps: List<AppEntry>) = act(apps, "Freeze") { AppActions.freeze(it.pkg) }
    fun unfreeze(apps: List<AppEntry>) = act(apps, "Unfreeze") { AppActions.unfreeze(it.pkg) }
    fun hide(apps: List<AppEntry>) = act(apps, "Hide") { AppActions.hide(it.pkg) }
    fun unhide(apps: List<AppEntry>) = act(apps, "Unhide") { AppActions.unhide(it.pkg) }
    /** Several apps: one message with the total freed. */
    fun clearCache(apps: List<AppEntry>) {
        if (!opts.value.root) { _messages.tryEmit("\"Clear cache\" needs root or Shizuku"); return }
        viewModelScope.launch(failed) {
            _busy.value = true
            val ctx: android.content.Context = getApplication()
            val results = withContext(Dispatchers.IO) { apps.map { a -> runCatching { AppActions.clearCacheChecked(ctx, a.pkg) }.getOrElse { AppActions.Outcome(false, it.message ?: "Failed") } } }
            _busy.value = false
            val freed = results.filter { it.ok && it.bytes > 0 }.sumOf { it.bytes }
            val failed = results.count { !it.ok }
            _messages.tryEmit(
                if (apps.size == 1) "${apps[0].label}: ${results[0].text}"
                else buildString {
                    append(if (freed > 0) "Freed ${com.filex.app.util.Format.size(freed)} from ${apps.size - failed} apps" else "Cache cleared in ${apps.size - failed} apps")
                    if (failed > 0) append(" · $failed couldn't: ${results.first { !it.ok }.text}")
                },
            )
            clearSelection()
        }
    }

    /**
     * One action on one app from its details sheet: the result goes back to the row that started it
     * (a message at the bottom of the screen would be hidden behind the sheet).
     */
    fun runOne(app: AppEntry, work: () -> AppActions.Outcome, onResult: (AppActions.Outcome) -> Unit) {
        viewModelScope.launch(failed) {
            val o = withContext(Dispatchers.IO) { runCatching(work).getOrElse { AppActions.Outcome(false, it.message ?: "Failed") } }
            onResult(o)
            refreshOnly(listOf(app.pkg))
        }
    }
    fun clearData(apps: List<AppEntry>) = act(apps, "Clear data") { AppActions.clearData(it.pkg) }
    fun forceStop(apps: List<AppEntry>) = act(apps, "Force stop") { AppActions.forceStop(it.pkg) }
    fun uninstall(apps: List<AppEntry>, keepData: Boolean) = act(apps, "Uninstall") { AppActions.uninstall(it, keepData) }
    fun restore(apps: List<AppEntry>) = act(apps, "Restore") {
        if (it.state == AppState.HIDDEN) AppActions.unhide(it.pkg) else AppActions.restore(it.pkg)
    }

    /** Copies APKs (or .apks bundles for split apps) to [exportDir] as a background task. */
    fun export(apps: List<AppEntry>) {
        if (apps.isEmpty()) return
        val dest = exportDir
        clearSelection()
        val made = java.util.Collections.synchronizedList(ArrayList<String>())
        val id = graph.operations.custom(OpKind.EXPORT, if (apps.size == 1) apps[0].label else "${apps.size} apps", dest) {
            made += ApkExport.export(graph.fs, apps, dest, this)
        }
        graph.operations.show(id)
        viewModelScope.launch {
            val t = graph.operations.awaitEnd(id)
            val files = synchronized(made) { made.toList() }
            when {
                t?.status is com.filex.app.core.ops.TaskStatus.Cancelled -> _messages.tryEmit("Export cancelled")
                t?.status is com.filex.app.core.ops.TaskStatus.Failed -> _messages.tryEmit("Export failed: ${(t.status as com.filex.app.core.ops.TaskStatus.Failed).message}")
                files.isEmpty() -> _messages.tryEmit("Nothing was exported: ${t?.errors?.firstOrNull() ?: "unknown problem"}")
                else -> _saved.tryEmit(
                    (if (files.size == 1) "Saved ${java.io.File(files[0]).name}" else "Saved ${files.size} apps") +
                        (if (files.size < apps.size) ", ${apps.size - files.size} failed (${t?.errors?.firstOrNull()})" else "") to files[0],
                )
            }
        }
    }
}
