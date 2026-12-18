package com.filex.app.ui.browser

import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import com.filex.app.core.archive.ArchivePasswordException
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.NaturalOrder
import com.filex.app.core.fs.PathUtils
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

data class ViewOptions(val sort: SortOptions = SortOptions(), val showHidden: Boolean = false)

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
    val scrollMemory = HashMap<String, Pair<Int, Int>>()

    val path: String get() = _state.value.path

    fun setOptions(o: ViewOptions) {
        if (o == options) return
        options = o
        _state.update { rebuild(it) }
    }

    fun navigate(path: String) {
        if (path != this.path) {
            _state.update { it.copy(path = path, selection = emptySet(), filter = "", items = emptyList(), error = null, highlight = null) }
            raw = emptyList()
            onPathChanged(path)
        }
        load(keepSelection = false)
    }

    fun refresh() = load(keepSelection = true)

    /** Opens [folder] and highlights [item] in it for a few seconds. */
    fun locate(folder: String, item: String) {
        if (folder != path) {
            _state.update { it.copy(path = folder, selection = emptySet(), filter = "", items = emptyList(), error = null, highlight = item) }
            raw = emptyList()
            onPathChanged(folder)
        } else {
            _state.update { it.copy(selection = emptySet(), filter = "", highlight = item) }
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

    /** Goes to the parent folder; returns false when already at "/". */
    fun up(): Boolean {
        val parent = PathUtils.parent(path) ?: return false
        navigate(parent)
        return true
    }

    private fun load(keepSelection: Boolean) {
        loadJob?.cancel()
        val target = path
        _state.update { it.copy(loading = true) }
        loadJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    Result.success(Triple(fs.list(target), fs.freeSpace(target), fs.totalSpace(target)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FsException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(FsException(e.message ?: "Cannot open folder", e))
                }
            }
            if (target != path) return@launch
            result.fold(
                onSuccess = { (list, free, total) ->
                    // Folder item counts we already know (refresh) are kept, so rows don't flicker.
                    val known = raw.associate { it.path to it.childCount }
                    raw = list.map { if (it.isDirectory && it.childCount < 0) known[it.path]?.takeIf { c -> c >= 0 }?.let { c -> it.copy(childCount = c) } ?: it else it }
                    _state.update { s ->
                        val paths = list.mapTo(HashSet()) { it.path }
                        val sel = if (keepSelection) s.selection.filterTo(HashSet()) { it in paths } else emptySet()
                        rebuild(s.copy(loading = false, error = null, free = free, total = total, selection = sel, passwordFor = null))
                    }
                    countChildren(target)
                },
                onFailure = { e ->
                    raw = emptyList()
                    val pw = (e as? ArchivePasswordException)?.archive
                    _state.update { rebuild(it.copy(loading = false, error = e.message ?: "Cannot open folder", selection = emptySet(), passwordFor = pw)) }
                },
            )
        }
    }

    private var countJob: kotlinx.coroutines.Job? = null

    /** Fills in "N items" for folders after the list is already on screen, a batch at a time. */
    private fun countChildren(target: String) {
        countJob?.cancel()
        val dirs = raw.filter { it.isDirectory && it.childCount < 0 }.map { it.path }
        if (dirs.isEmpty()) return
        countJob = scope.launch {
            dirs.chunked(64).forEach { batch ->
                val counts = withContext(Dispatchers.IO) {
                    batch.map { p -> async { p to fs.childCount(p) } }.awaitAll().toMap()
                }
                if (target != path) return@launch
                val fill: (FileItem) -> FileItem = { f -> counts[f.path]?.let { c -> f.copy(childCount = c) } ?: f }
                raw = raw.map(fill)
                // Counts don't change the order, so the visible list is patched in place (no re-sort).
                _state.update { st -> st.copy(items = st.items.map(fill)) }
            }
        }
    }

    fun dismissPassword() = _state.update { it.copy(passwordFor = null) }

    fun setFilter(text: String) = _state.update { rebuild(it.copy(filter = text)) }

    fun toggleSelect(item: FileItem) = _state.update {
        it.copy(selection = if (item.path in it.selection) it.selection - item.path else it.selection + item.path)
    }

    fun selectAll() = _state.update { s -> s.copy(selection = s.items.mapTo(HashSet()) { it.path }) }
    fun invertSelection() = _state.update { s -> s.copy(selection = s.items.map { it.path }.filterNot { it in s.selection }.toSet()) }
    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    private fun rebuild(s: PaneState): PaneState {
        val q = s.filter.trim()
        val visible = raw.asSequence()
            .filter { options.showHidden || !it.isHidden }
            // filex's own recycle bin and vault folders are never shown as folders.
            .filter { it.name !in com.filex.app.core.trash.RecycleBin.HIDDEN_ROOT_DIRS }
            .filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }
            .sortedWith(comparator(options.sort))
            .toList()
        val folders = visible.count { it.isDirectory }
        return s.copy(items = visible, folderCount = folders, fileCount = visible.size - folders)
    }

    private fun comparator(o: SortOptions): Comparator<FileItem> {
        val byName = Comparator<FileItem> { a, b -> NaturalOrder.compare(a.name, b.name) }
        var c: Comparator<FileItem> = when (o.by) {
            SortBy.NAME -> byName
            SortBy.SIZE -> compareBy<FileItem> { it.size }.then(byName)
            SortBy.DATE -> compareBy<FileItem> { it.lastModified }.then(byName)
            SortBy.TYPE -> compareBy<FileItem> { FileTypes.kindOf(it).ordinal }.thenBy { it.extension }.then(byName)
        }
        if (!o.ascending) c = c.reversed()
        return if (o.foldersFirst) compareBy<FileItem> { !it.isDirectory }.then(c) else c
    }
}
