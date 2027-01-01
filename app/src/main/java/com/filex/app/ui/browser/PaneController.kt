package com.filex.app.ui.browser

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import com.filex.app.core.archive.ArchivePasswordException
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.NaturalOrder
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
import com.filex.app.data.SortBy
import com.filex.app.data.SortOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [fuzzy]: search forgives skipped letters and small typos and lists the best matches first. */
data class ViewOptions(val sort: SortOptions = SortOptions(), val showHidden: Boolean = false, val fuzzy: Boolean = false)

data class PaneState(
    val path: String,
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val selection: Set<String> = emptySet(),
    val filter: String = "",
    val folderCount: Int = 0,
    val fileCount: Int = 0,
    val free: Long = 0,
    val total: Long = 0,
    /** Set when the archive being opened needs a password. */
    val passwordFor: String? = null,
    /** A refresh the user asked for (pull / refresh button): shows the refresh indicator. */
    val refreshing: Boolean = false,
    /** Item to scroll to and flash after "Show in folder". */
    val highlight: String? = null,
    /** Search includes all subfolders (results from anywhere below this folder). */
    val deep: Boolean = false,
    /** A subfolder search is still running. */
    val deepRunning: Boolean = false,
    /** Search is fuzzy (for highlighting the letters that matched). */
    val fuzzy: Boolean = false,
) {
    val selectionMode: Boolean get() = selection.isNotEmpty()
    val selectedItems: List<FileItem> get() = items.filter { it.path in selection }
}

/**
 * State of one file pane. Owns loading, sorting, filtering and selection.
 * Knows nothing about Compose so it can be unit tested and reused (e.g. pickers).
 */
class PaneController(
    private val fs: FileSystem,
    private val scope: CoroutineScope,
    initialPath: String,
    private val onPathChanged: (String) -> Unit,
) {
    private val _state = MutableStateFlow(PaneState(initialPath))
    val state: StateFlow<PaneState> = _state.asStateFlow()

    private var raw: List<FileItem> = emptyList()
    private var options = ViewOptions()
    private var loadJob: Job? = null

    /** Scroll position per folder, so going back up lands where you were. */
    val scrollMemory = object : LinkedHashMap<String, Pair<Int, Int>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Int, Int>>?) = size > 500
    }

    val path: String get() = _state.value.path

    fun setOptions(o: ViewOptions) {
        if (o == options) return
        options = o
        _state.update { it.copy(fuzzy = o.fuzzy) }
        // Subfolder results are re-collected with the new sort / hidden / search setting (rebuild leaves them alone).
        if (_state.value.deep) runDeepSearch(clear = false) else _state.update { rebuild(it) }
    }

    /** The folder on this phone the pane showed before it went to a server. */
    private var beforeServer: String? = null

    private fun leaving(next: String) {
        val now = path
        if (RemotePaths.isInside(next) && !RemotePaths.isInside(now) && !ArchivePaths.isInside(now)) beforeServer = now
    }

    /** Server [id] was disconnected: a pane showing it goes back to the folder it had before (or [fallback]). */
    fun leaveServer(id: String, fallback: String) {
        val back = beforeServer ?: fallback
        // An archive opened from that server: going up from it would log in again.
        exits.entries.forEach { e -> if (RemotePaths.split(e.value)?.first == id) e.setValue(back) }
        if (RemotePaths.split(path)?.first == id) navigate(back)
    }

    fun navigate(path: String) {
        if (path != this.path) {
            leaving(path)
            deepJob?.cancel(); countJob?.cancel()
            // Items a "Locate" wanted selected belong to the folder it opened, not this one.
            pendingSelect = emptySet()
            _state.update { it.copy(path = path, selection = emptySet(), filter = "", items = emptyList(), error = null, highlight = null, deep = false, deepRunning = false) }
            raw = emptyList(); sortedCache = null
            onPathChanged(path)
        }
        load(keepSelection = false)
    }

    fun refresh() = load(keepSelection = true)

    /** Items to select once the folder shown by [locate] has loaded (several shared files found in one folder). */
    private var pendingSelect: Set<String> = emptySet()

    /** Opens [folder], highlights [item] for a few seconds, and (if given) selects [alsoSelect] so several files stay marked. */
    fun locate(folder: String, item: String, alsoSelect: Set<String> = emptySet()) {
        pendingSelect = alsoSelect
        // A subfolder search still running would otherwise overwrite this folder's list with stale results.
        deepJob?.cancel(); countJob?.cancel()
        if (folder != path) {
            leaving(folder)
            _state.update { it.copy(path = folder, selection = emptySet(), filter = "", items = emptyList(), error = null, highlight = item, deep = false, deepRunning = false) }
            raw = emptyList(); sortedCache = null
            onPathChanged(folder)
        } else {
            _state.update { it.copy(selection = emptySet(), filter = "", highlight = item, deep = false, deepRunning = false) }
        }
        load(keepSelection = false)
        highlightJob?.cancel()
        highlightJob = scope.launch {
            kotlinx.coroutines.delay(5000)
            _state.update { if (it.highlight == item) it.copy(highlight = null) else it }
        }
    }

    private var highlightJob: Job? = null

    /** Refresh with visible feedback: the indicator stays up at least ~0.5 s so it's noticeable. */
    fun userRefresh() {
        _state.update { it.copy(refreshing = true) }
        load(keepSelection = true)
        scope.launch {
            kotlinx.coroutines.delay(500)
            loadJob?.join()
            _state.update { it.copy(refreshing = false) }
        }
    }

    /** Archives opened from a downloaded copy (an archive on a server): going up from their top returns to [exits] there. */
    private val exits = HashMap<String, String>()

    /** Going up from [archiveRoot] leads to [folder] (where the archive was opened from), not into filex's cache. */
    fun exitTo(archiveRoot: String, folder: String) { exits[archiveRoot.trimEnd('/')] = folder }

    /** Goes to the parent folder; returns false when already at "/". */
    fun up(): Boolean {
        val parent = exits[path.trimEnd('/')] ?: PathUtils.parent(path) ?: return false
        navigate(parent)
        return true
    }

    private fun load(keepSelection: Boolean) {
        loadJob?.cancel()
        val target = path
        val before = raw
        val wanted = options
        _state.update { it.copy(loading = true) }
        loadJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    // The same path twice (an odd root listing) would crash the list, which needs one row per path.
                    val found = fs.list(target).distinctBy { it.path }
                    // Folder item counts we already know (refresh) are kept, so rows don't flicker.
                    val known = if (before.isEmpty()) emptyMap() else before.filter { it.isDirectory && it.childCount >= 0 }.associateBy { it.path }
                    // Counted (again) are only new folders and those where something came or went: that changes a folder's date.
                    val uncounted = found.filter { it.isDirectory && it.childCount < 0 && known[it.path]?.lastModified != it.lastModified }.map { it.path }
                    val items = if (known.isEmpty()) found
                        else found.map { if (it.isDirectory && it.childCount < 0) known[it.path]?.let { old -> it.copy(childCount = old.childCount) } ?: it else it }
                    // Sorted here: thousands of names would hold up the screen.
                    Result.success(Loaded(items, visible(items, wanted), fs.freeSpace(target), fs.totalSpace(target), uncounted))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FsException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(FsException(e.message ?: "Cannot open folder", e))
                } catch (e: OutOfMemoryError) {
                    Result.failure(FsException("This folder has too many items to show in the memory available", e))
                }
            }
            if (target != path) return@launch
            result.fold(
                onSuccess = { (list, sorted, free, total, uncounted) ->
                    raw = list
                    sortedCache = (list to wanted.copy(fuzzy = false)) to sorted
                    // Taken once, outside update {} (which may run its block again).
                    val toSelect = pendingSelect
                    pendingSelect = emptySet()
                    _state.update { s ->
                        val paths by lazy(LazyThreadSafetyMode.NONE) { list.mapTo(HashSet()) { it.path } }
                        val sel = if (toSelect.isNotEmpty()) toSelect.filterTo(HashSet()) { it in paths }
                            // Subfolder results: selections below this folder are kept (the search re-run prunes the gone ones).
                            else if (s.deep) (if (keepSelection) s.selection else emptySet())
                            else if (keepSelection && s.selection.isNotEmpty()) s.selection.filterTo(HashSet()) { it in paths } else emptySet()
                        rebuild(s.copy(loading = false, error = null, free = free, total = total, selection = sel, passwordFor = null))
                    }
                    countChildren(target, uncounted)
                    // Results from subfolders may have changed (deleted, moved): search again instead of showing stale rows.
                    if (_state.value.deep) runDeepSearch(clear = false)
                },
                onFailure = { e ->
                    raw = emptyList()
                    pendingSelect = emptySet()
                    val pw = (e as? ArchivePasswordException)?.archive
                    _state.update { rebuild(it.copy(loading = false, error = e.message ?: "Cannot open folder", selection = emptySet(), passwordFor = pw)) }
                },
            )
        }
    }

    private var countJob: kotlinx.coroutines.Job? = null
    /** Folders whose items haven't been counted yet. */
    private val owed = HashSet<String>()

    /** Fills in "N items" for folders after the list is already on screen, a batch at a time. */
    private fun countChildren(target: String, changed: List<String>) {
        countJob?.cancel()
        // A count that was interrupted (by another refresh, say) is still owed: nothing would ask for it again.
        val dirs = if (owed.isEmpty()) changed else (changed + raw.map { it.path }.filter { it in owed }).distinct()
        owed.clear(); owed += dirs
        if (dirs.isEmpty()) return
        countJob = scope.launch {
            // The first screens at once; after that more at a time, as every batch goes through the whole list.
            (listOf(dirs.take(64)) + dirs.drop(64).chunked(256)).forEach { batch ->
                val counts = withContext(Dispatchers.IO) {
                    // At most 8 folders counted at once (64 parallel listings swamped slow storage and the root shell).
                    batch.chunked(8).flatMap { part -> part.map { p -> async { p to fs.childCount(p) } }.awaitAll() }.toMap()
                }
                if (target != path) return@launch
                owed -= batch.toSet()
                val fill: (FileItem) -> FileItem = { f -> counts[f.path]?.takeIf { it != f.childCount }?.let { c -> f.copy(childCount = c) } ?: f }
                val old = raw
                if (old.none { f -> counts[f.path]?.let { it != f.childCount } == true }) return@forEach
                raw = old.map(fill)
                // The order stays, so typing in the search after this doesn't sort everything again.
                sortedCache?.takeIf { it.first.first === old }?.let { (key, sorted) -> sortedCache = (raw to key.second) to sorted.map(fill) }
                // Counts don't change the order, so the visible list is patched in place (no re-sort).
                _state.update { st -> st.copy(items = st.items.map(fill)) }
            }
        }
    }

    fun dismissPassword() = _state.update { it.copy(passwordFor = null) }

    fun setFilter(text: String) {
        _state.update { it.copy(filter = text) }
        if (_state.value.deep) runDeepSearch() else _state.update { rebuild(it) }
    }

    /** Turns "search in subfolders" on or off for the current text. */
    fun setDeep(on: Boolean) {
        deepJob?.cancel()
        _state.update { it.copy(deep = on, deepRunning = false, selection = emptySet()) }
        if (on) runDeepSearch() else _state.update { rebuild(it) }
    }

    private var deepJob: Job? = null

    /**
     * Walks every folder below the current one and lists matching names (* and ? work as wildcards; fuzzy
     * search ranks the best matches first). Results stream in while it runs; capped so a search for "a" on the
     * whole storage stays usable.
     */
    private fun runDeepSearch(clear: Boolean = true) {
        deepJob?.cancel()
        val q = _state.value.filter.trim()
        val root = path
        if (q.isEmpty()) { _state.update { it.copy(items = emptyList(), deepRunning = false, folderCount = 0, fileCount = 0, selection = emptySet()) }; return }
        val match = com.filex.app.core.search.NameMatcher.compile(q, options.fuzzy)
        val showHidden = options.showHidden
        _state.update { if (clear) it.copy(deepRunning = true, items = emptyList()) else it.copy(deepRunning = true) }
        deepJob = scope.launch {
            kotlinx.coroutines.delay(250) // wait for typing to pause
            val found = ArrayList<FileItem>()
            // Path -> score, for ranking fuzzy results.
            val scores = HashMap<String, Int>()
            var lastPush = 0L
            suspend fun push(done: Boolean) {
                // Nothing is added meanwhile: the walk waits for this. Sorted off the main thread.
                val list = withContext(Dispatchers.Default) {
                    val inOrder = sortFiles(found, options.sort)
                    if (match.ranked) inOrder.sortedByDescending { scores[it.path] ?: 0 } else inOrder
                }
                val folders = list.count { it.isDirectory }
                // When finished, selections of results that are gone (or no longer match) are dropped: actions only touch what's shown.
                _state.update { s ->
                    val sel = if (done) list.mapTo(HashSet()) { it.path }.let { shown -> s.selection.filterTo(HashSet()) { it in shown } } else s.selection
                    s.copy(items = list, folderCount = folders, fileCount = list.size - folders, deepRunning = !done, selection = sel)
                }
            }
            withContext(Dispatchers.IO) {
                val queue = ArrayDeque<String>().apply { add(root) }
                // Bind mounts and links can make the same folder show up under several paths: each real folder is walked once.
                val visited = HashSet<String>()
                val together = if (RemotePaths.isInside(root)) 1 else 4
                while (queue.isNotEmpty() && found.size < 5000) {
                    currentCoroutineContext().ensureActive()
                    // Several folders are read side by side; what's in them is looked at one after the other.
                    val some = List(minOf(together, queue.size)) { queue.removeFirst() }
                    val children = some.map { dir ->
                        async {
                            // Same device + inode = same folder (catches bind mounts); else the resolved path.
                            val key = runCatching {
                                java.nio.file.Files.readAttributes(java.io.File(dir).toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()?.toString()
                            }.getOrNull() ?: runCatching { java.io.File(dir).canonicalPath }.getOrDefault(dir)
                            if (!synchronized(visited) { visited.add(key) }) emptyList() else runCatching { fs.list(dir) }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten()
                    for (c in children) {
                        if (found.size >= 5000) break
                        if (!showHidden && c.isHidden) continue
                        if (c.name in com.filex.app.core.trash.RecycleBin.HIDDEN_ROOT_DIRS) continue
                        if (c.path !in scores) {
                            val s = match.score(c.name)
                            if (s >= 0) synchronized(found) { scores[c.path] = s; found += c }
                        }
                        // Kernel / device pseudo folders are endless or huge: never walked. From the list of servers the
                        // search stays in it (going into every saved server would connect to each, asking for passwords).
                        if (c.isDirectory && !c.isSymlink && c.path !in pseudoDirs && !com.filex.app.core.fs.RemotePaths.isServerRoot(c.path)) queue.add(c.path)
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastPush > 400) { lastPush = now; withContext(Dispatchers.Main) { push(false) } }
                }
            }
            push(true)
        }
    }

    private val pseudoDirs = setOf("/proc", "/sys", "/dev", "/acct", "/d", "/config")

    fun toggleSelect(item: FileItem) = _state.update {
        it.copy(selection = if (item.path in it.selection) it.selection - item.path else it.selection + item.path)
    }

    fun selectAll() = _state.update { s -> s.copy(selection = s.items.mapTo(HashSet()) { it.path }) }
    fun invertSelection() = _state.update { s -> s.copy(selection = s.items.map { it.path }.filterNot { it in s.selection }.toSet()) }
    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    /** The folder's entries sorted once; typing in the filter only narrows this list (no re-sort per key). */
    private var sortedCache: Pair<Pair<List<FileItem>, ViewOptions>, List<FileItem>>? = null

    /** A folder's entries, the same in the order they're shown, and the room on its storage. */
    private data class Loaded(val items: List<FileItem>, val sorted: List<FileItem>, val free: Long, val total: Long, val uncounted: List<String>)

    private fun visible(items: List<FileItem>, o: ViewOptions): List<FileItem> = sortFiles(
        // filex's own recycle bin and vault folders are never shown as folders.
        items.filter { (o.showHidden || !it.isHidden) && it.name !in com.filex.app.core.trash.RecycleBin.HIDDEN_ROOT_DIRS }, o.sort,
    )

    private fun rebuild(s: PaneState): PaneState {
        if (s.deep) return s
        val q = s.filter.trim()
        // Switching fuzzy search on or off doesn't need a re-sort.
        val key = raw to options.copy(fuzzy = false)
        val sorted = sortedCache?.takeIf { it.first.first === raw && it.first.second == key.second }?.second
            ?: visible(raw, options).also { sortedCache = key to it }
        val visible = if (q.isEmpty()) sorted else filtered(sorted, com.filex.app.core.search.NameMatcher.compile(q, options.fuzzy))
        val folders = visible.count { it.isDirectory }
        // Selection follows what's shown: items hidden by the filter or the hidden-files setting are never acted on.
        val sel = if (s.selection.isEmpty()) s.selection else visible.mapTo(HashSet()) { it.path }.let { shown -> s.selection.filterTo(HashSet()) { it in shown } }
        return s.copy(items = visible, folderCount = folders, fileCount = visible.size - folders, selection = sel)
    }

    /** Exact and wildcard search keep the folder's order; fuzzy lists the best matches first (ties keep the order). */
    private fun filtered(sorted: List<FileItem>, m: com.filex.app.core.search.NameMatcher): List<FileItem> {
        if (!m.ranked) return sorted.filter { m.score(it.name) >= 0 }
        val hits = ArrayList<Pair<FileItem, Int>>()
        for (f in sorted) {
            val sc = m.score(f.name)
            if (sc >= 0) hits += f to sc
        }
        hits.sortByDescending { it.second }  // stable
        return hits.map { it.first }
    }

}

/** [items] in the order [o] asks for. */
internal fun sortFiles(items: List<FileItem>, o: SortOptions): List<FileItem> {
    // What kind a file is takes a moment to find out: once for each, not at every comparison.
    class Row(val item: FileItem, val kind: Int, val ext: String)
    val typed = o.by == SortBy.TYPE
    val rows = items.map { if (typed) Row(it, FileTypes.kindOf(it).ordinal, it.extension) else Row(it, 0, "") }
    val c = Comparator<Row> { a, b ->
        val x = a.item; val y = b.item
        if (o.foldersFirst && x.isDirectory != y.isDirectory) return@Comparator if (x.isDirectory) -1 else 1
        var r = when (o.by) {
            SortBy.NAME -> 0
            SortBy.SIZE -> x.size.compareTo(y.size)
            SortBy.DATE -> x.lastModified.compareTo(y.lastModified)
            SortBy.TYPE -> a.kind.compareTo(b.kind).let { k -> if (k != 0) k else a.ext.compareTo(b.ext) }
        }
        if (r == 0) r = NaturalOrder.compare(x.name, y.name)
        if (o.ascending) r else -r
    }
    return rows.sortedWith(c).map { it.item }
}
