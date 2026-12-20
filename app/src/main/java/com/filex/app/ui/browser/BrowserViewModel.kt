package com.filex.app.ui.browser

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.filex.app.FilexApp
import com.filex.app.core.apps.ApkBundle
import com.filex.app.core.apps.Installer
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileSniffer
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.text.TextFiles
import com.filex.app.ui.Screen
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoot
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.TaskStatus
import com.filex.app.data.Settings
import com.filex.app.data.SortOptions
import com.filex.app.data.ThemeMode
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Clip(val paths: List<String>, val cut: Boolean)

const val EXTRA_SHORTCUT = "filex.shortcut"

class BrowserViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as FilexApp).graph
    private val fs = graph.fs
    val operations = graph.operations

    val settings: StateFlow<Settings> =
        graph.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val panes: List<PaneController> = List(2) { index ->
        PaneController(fs, viewModelScope, StorageRoots.internal) { path ->
            viewModelScope.launch { graph.settings.setPanePath(index, path) }
        }
    }

    private val _active = MutableStateFlow(0)
    val active: StateFlow<Int> = _active.asStateFlow()

    private val _clip = MutableStateFlow<Clip?>(null)
    val clip: StateFlow<Clip?> = _clip.asStateFlow()

    private val _roots = MutableStateFlow<List<StorageRoot>>(emptyList())
    val roots: StateFlow<List<StorageRoot>> = _roots.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    val activePane: PaneController get() = panes[_active.value]
    val otherPane: PaneController get() = panes[1 - _active.value]

    private var started = false
    /** Completes once the panes are back on their saved folders: incoming files wait for it,
     *  otherwise the restore could land after "Locate" / "open zip" and undo it. */
    private val restored = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Called once storage permission is granted. */
    fun start() {
        if (started) { refreshAll(); return }
        started = true
        viewModelScope.launch {
            val s = graph.settings.settings.first()
            graph.rootEnabled = s.rootEnabled
            val initial = (if (s.rememberFolders) listOf(s.leftPath, s.rightPath) else listOf(null, null)).map { p ->
                p?.takeIf { !ArchivePaths.isInside(it) && withContext(Dispatchers.IO) { File(it).isDirectory } } ?: StorageRoots.internal
            }
            panes.forEachIndexed { i, pane -> pane.navigate(initial[i]) }
            restored.complete(Unit)
            withContext(Dispatchers.IO) { File(getApplication<Application>().cacheDir, "open").deleteRecursively() }
            refreshRoots()
        }
        viewModelScope.launch { Installer.results.collect { _messages.tryEmit(it) } }
        viewModelScope.launch {
            settings.collect { s -> panes.forEach { it.setOptions(ViewOptions(s.sort, s.showHidden)) } }
        }
        viewModelScope.launch {
            operations.finished.collect { task ->
                // Cheap enough to always refresh both panes; covers deleted/moved current folders too.
                panes.forEach { it.refresh() }
                refreshRoots()
                when (val st = task.status) {
                    is TaskStatus.Failed -> _messages.tryEmit("${task.kind.verb} failed: ${st.message}")
                    is TaskStatus.Cancelled -> _messages.tryEmit("${task.kind.verb} cancelled")
                    is TaskStatus.Done -> if (task.errors.isNotEmpty()) {
                        _messages.tryEmit("${task.kind.verb} finished with ${task.errors.size} problem(s) — see Tasks")
                    } else {
                        operations.dismiss(task.id)
                    }
                    else -> Unit
                }
            }
        }
    }

    fun refreshAll() {
        panes.forEach { it.refresh() }
        refreshRoots()
    }

    /** The Refresh button: same as [refreshAll] but with the visible refresh indicator. */
    fun userRefreshAll() {
        panes.forEach { it.userRefresh() }
        refreshRoots()
    }

    fun refreshRoots() {
        viewModelScope.launch {
            _roots.value = withContext(Dispatchers.IO) { StorageRoots.list(getApplication()) }
        }
    }

    fun setActive(i: Int) { _active.value = i }

    /** Single-pane mode: flip which pane is visible. */
    fun swapActive() { _active.value = 1 - _active.value }

    // A channel, not a SharedFlow: a destination asked for before the UI collects (Open with filex at launch) is kept.
    private val _nav = kotlinx.coroutines.channels.Channel<Screen>(kotlinx.coroutines.channels.Channel.BUFFERED)
    /** Full-screen destinations (editor, viewers) for the activity to show. */
    val nav = _nav.receiveAsFlow()

    /** Folder or archive → browse it. Anything else → built-in viewer/editor, or another app. */
    fun open(paneIndex: Int, item: FileItem) {
        _active.value = paneIndex
        when {
            item.isDirectory -> panes[paneIndex].navigate(item.path)
            item.extension == "apk" || ApkBundle.isBundleName(item.name) -> openInstaller(item.path)
            // payload.bin of a ROM / OTA update opens like a zip of its partition images; any other .bin opens as before.
            // Also from inside a zip: it's read in place, nothing is unpacked first.
            item.extension == "bin" -> viewModelScope.launch {
                val isPayload = withContext(Dispatchers.IO) {
                    runCatching { fs.openRead(item.path).use { s -> val b = ByteArray(4); s.read(b) == 4 && String(b, Charsets.ISO_8859_1) == "CrAU" } }.getOrDefault(false)
                }
                if (isPayload) panes[paneIndex].navigate(ArchivePaths.root(item.path))
                else openFile(item, panes[paneIndex].state.value.items)
            }
            ArchivePaths.isArchive(item.name) && !ArchivePaths.isInside(item.path) ->
                panes[paneIndex].navigate(ArchivePaths.root(item.path))
            else -> openFile(item, panes[paneIndex].state.value.items)
        }
    }

    fun openInstaller(path: String) {
        viewModelScope.launch {
            val local = if (withContext(Dispatchers.IO) { isDirectlyReadable(path) }) path else cacheCopy(path) ?: return@launch
            _nav.send(Screen.Installer(local))
        }
    }

    fun openAppManager() { _nav.trySend(Screen.AppManager) }
    fun openQr() { _nav.trySend(Screen.Qr) }
    fun openCleaner() { _nav.trySend(Screen.Cleaner) }
    fun openRecycleBin() { _nav.trySend(Screen.RecycleBin) }
    fun openScreen(s: Screen) { _nav.trySend(s) }
    fun openTeleDrive(uploadPaths: List<String> = emptyList()) {
        activePane.clearSelection()
        _nav.trySend(Screen.TeleDrive(
            if (uploadPaths.isEmpty()) com.filex.app.ui.teledrive.DriveRequest.Browse
            else com.filex.app.ui.teledrive.DriveRequest.UploadPaths(uploadPaths),
        ))
    }

    /** Opens a local file by path in filex's own viewers (e.g. a file downloaded from TeleDrive). */
    fun openPath(path: String) {
        val f = File(path)
        openFile(FileItem(path, f.name, false, f.length(), f.lastModified()))
    }

    /**
     * Several files shared to "Locate": the folder of the first opens with every one of them in it selected
     * (a highlight alone fades after 5 s and can be off screen among many pictures). Files that live in other
     * folders, or that couldn't be found at all, are counted in a message.
     */
    private fun locateMany(paths: List<String>, total: Int) {
        val ctx = getApplication<Application>()
        val folder = PathUtils.parent(paths.first())
        if (folder == null) { locate(paths.first()); return }
        val here = paths.filter { PathUtils.parent(it) == folder }
        if (paths.size == 1 && total == 1) { locate(paths.first()); return }
        activePane.locate(folder, here.first(), alsoSelect = here.toSet())
        val notHere = paths.size - here.size
        val missing = total - paths.size
        Intents.toast(ctx, buildString {
            append("${here.size} of $total selected in this folder")
            if (notHere > 0) append("; $notHere more are in other folders")
            if (missing > 0) append("; $missing couldn't be found (the sending app didn't say where they are)")
        })
    }

    /** "Show in folder": the active pane goes to the file's folder and highlights it for a few seconds. */
    fun locate(path: String) {
        val parent = PathUtils.parent(path) ?: return
        activePane.locate(parent, path)
    }

    private fun realDir(path: String?) =
        path?.let { PathUtils.parent(it) }?.takeUnless { ArchivePaths.isInside(it) }
            ?: activePane.path.takeUnless { ArchivePaths.isInside(it) } ?: StorageRoots.internal

    /** PDF tools, optionally pre-filled with the selected PDFs / images (copied out of archives if needed). */
    fun openPdfTools(paths: List<String> = emptyList()) {
        viewModelScope.launch {
            val local = paths.mapNotNull { p -> if (withContext(Dispatchers.IO) { isDirectlyReadable(p) }) p else cacheCopy(p) }
            _nav.send(Screen.PdfTools(local, realDir(paths.firstOrNull())))
        }
    }

    fun openAsArchive(item: FileItem) = activePane.navigate(ArchivePaths.root(item.path))

    fun openEditor(path: String?) {
        _nav.trySend(Screen.Editor(path, path?.let { PathUtils.parent(it) } ?: activePane.path.takeUnless { ArchivePaths.isInside(it) } ?: StorageRoots.internal))
    }

    /** A file shared/opened from another app ("Open with filex"): copied in, then shown in the right viewer. */
    /** The file behind a content:// link, when the sending app exposes it and filex can read it. */
    private fun realPath(ctx: Application, uri: android.net.Uri): String? = runCatching {
        val candidates = ArrayList<String>()
        if (android.provider.DocumentsContract.isDocumentUri(ctx, uri)) {
            val id = android.provider.DocumentsContract.getDocumentId(uri)
            when (uri.authority) {
                "com.android.externalstorage.documents" -> {
                    val (vol, rel) = id.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    candidates += if (vol.equals("primary", true)) "${StorageRoots.internal}/$rel" else "/storage/$vol/$rel"
                }
                "com.android.providers.downloads.documents" -> if (id.startsWith("raw:")) candidates += id.removePrefix("raw:")
            }
        }
        // MediaStore (browser downloads, gallery): folder + name relative to the storage root.
        runCatching {
            ctx.contentResolver.query(
                uri, arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.provider.MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val rel = c.getString(0); val name = c.getString(1)
                    if (rel != null && name != null) candidates += "${StorageRoots.internal}/${rel.trimEnd('/')}/$name"
                }
            }
        }
        // Many providers (MediaStore, Downloads, file managers) still report the path in _data.
        runCatching {
            ctx.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { candidates += it }
            }
        }
        // FileProvider links often end with the path below storage ("/root/storage/emulated/0/x.zip", "/external/x.zip").
        uri.path?.let { p ->
            Regex("/storage/.+").find(p)?.value?.let { candidates += it }
            listOf("/external/", "/external_files/", "/primary/").forEach { k ->
                if (p.contains(k)) candidates += StorageRoots.internal + "/" + p.substringAfter(k)
            }
        }
        // Telegram & co.: content://app.provider/<root-name>/Android/data/…/file — try every tail of the link below storage.
        val segs = uri.pathSegments.orEmpty()
        for (i in segs.indices) {
            val tail = segs.drop(i).joinToString("/")
            if (tail.startsWith("Android/") || i > 0) candidates += "${StorageRoots.internal}/$tail"
        }
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        // A link's own "_data" or path can name anything, including filex's private files: never those.
        val distinct = candidates.distinct().filterNot { Intents.isPrivate(ctx, it) }
        distinct.firstOrNull { val f = java.io.File(it); f.isFile && f.canRead() }
            // App-private folders (Android/data) can't be checked without root, but the link names them exactly.
            ?: distinct.firstOrNull { p ->
                p.contains("/Android/data/") && (name == null || p.endsWith("/$name")) &&
                    (!com.filex.app.core.apps.RootShell.privileged() || com.filex.app.core.apps.RootShell.run("test -f ${com.filex.app.core.apps.RootShell.q(p)}").ok)
            }
            ?: findByNameAndSize(ctx, uri)
    }.getOrNull()

    /**
     * Apps like WhatsApp share through their own link that hides the path. The file itself is
     * on storage (e.g. Android/media/com.whatsapp/…), so look it up by name and exact size in
     * Android's file index, then in the usual app media folders.
     */
    private fun findByNameAndSize(ctx: Application, uri: android.net.Uri): String? {
        var name: String? = null
        var size = -1L
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { name = c.getString(0); if (!c.isNull(1)) size = c.getLong(1) }
        }
        val n = name ?: return null
        val ok = { f: java.io.File -> f.isFile && f.canRead() && (size < 0 || f.length() == size) }
        runCatching {
            ctx.contentResolver.query(
                android.provider.MediaStore.Files.getContentUri("external"),
                arrayOf("_data"), "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(n), null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { p -> if (ok(java.io.File(p))) return p } }
        }
        val roots = listOf(
            "Android/media/com.whatsapp/WhatsApp/Media", "Android/media/com.whatsapp.w4b/WhatsApp Business/Media",
            "WhatsApp/Media", "Telegram", "Android/media/org.telegram.messenger", "Download", "Documents",
        ).map { java.io.File(StorageRoots.internal, it) }.filter { it.isDirectory }
        for (r in roots) {
            r.walkTopDown().maxDepth(4).firstOrNull { it.name == n && ok(it) }?.let { return it.path }
        }
        // Last resort: look through the rest of phone storage for that name and exact size (stops after a few seconds).
        if (size > 0) {
            val deadline = System.currentTimeMillis() + 5_000
            val top = java.io.File(StorageRoots.internal)
            val found = top.walkTopDown().maxDepth(8)
                .onEnter { d -> System.currentTimeMillis() < deadline && !(d.parentFile == top && (d.name == "Android" || d.name.startsWith("."))) }
                .firstOrNull { it.name == n && ok(it) }
            if (found != null) return found.path
        }
        return null
    }

    private val _home = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    /** Back to the file browser (closes viewers/tools on top). */
    val home = _home.receiveAsFlow()

    /** Files shared into Media tools / PDF tools / Locate in folder from another app. */
    fun openShared(uris: List<android.net.Uri>, mode: SharedMode) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            kotlinx.coroutines.withTimeoutOrNull(15_000) { restored.await() }
            val paths = withContext(Dispatchers.IO) {
                uris.filterNot { Intents.pointsToPrivate(ctx, it) }
                    .mapNotNull { u -> realPath(ctx, u) ?: if (mode == SharedMode.LOCATE) null else copyIncoming(ctx, u) }
            }
            if (paths.isEmpty()) {
                Intents.toast(ctx, if (mode == SharedMode.LOCATE) "filex couldn't find that file on your storage: the app didn't say where it is, and nothing with that name and size turned up. It may only exist inside the app; save it to your phone first, then try again" else "Couldn't read the shared file")
                return@launch
            }
            _home.trySend(Unit)
            when (mode) {
                SharedMode.LOCATE -> locateMany(paths, total = uris.size)
                SharedMode.LOCALSEND -> _nav.send(Screen.LocalSend(paths))
                SharedMode.MEDIA -> _nav.send(Screen.MediaTools(paths))
                SharedMode.PDF -> {
                    val real = paths.firstOrNull { !it.startsWith(ctx.cacheDir.path) }
                    _nav.send(Screen.PdfTools(paths, real?.let { File(it).parent } ?: File(StorageRoots.internal, "Download").path))
                }
            }
        }
    }

    /** A name from another app made safe: no separators or control characters, never "." / "..", at most 200 characters. */
    private fun safeIncomingName(raw: String?): String? {
        val n = (raw ?: return null).replace(Regex("[/\\\\\\u0000-\\u001f\\u007f]"), "_").trim().take(200).trim()
        return n.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    /** Copies what another app's provider gives us, but never more than the free space allows (keeps a margin). */
    private fun copyLimited(ctx: Application, uri: android.net.Uri, out: File) {
        val limit = ctx.cacheDir.usableSpace - 200L * 1024 * 1024
        if (limit <= 0) throw java.io.IOException("Not enough free space")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i ->
                out.outputStream().use { o ->
                    val buf = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) throw java.io.IOException("Not enough free space")
                        o.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Throwable) { out.delete(); throw e }
    }

    /** Copies a shared file into the app cache (when its real location is hidden). */
    private fun copyIncoming(ctx: Application, uri: android.net.Uri): String? = if (Intents.pointsToPrivate(ctx, uri)) null else runCatching {
        val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }?.let { safeIncomingName(it) } ?: "shared_${System.currentTimeMillis()}"
        val dir = File(ctx.cacheDir, "incoming/" + System.nanoTime()).apply { mkdirs() }
        val out = File(dir, name)
        copyLimited(ctx, uri, out)
        out.path
    }.getOrNull()

    fun openIncoming(uri: android.net.Uri, mode: IncomingMode = IncomingMode.OPEN) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            // Storage permission granted and startup restore done (a few ms normally).
            kotlinx.coroutines.withTimeoutOrNull(15_000) { restored.await() }
            if (Intents.pointsToPrivate(ctx, uri)) { Intents.toast(ctx, "Couldn't open that file"); return@launch }
            _home.trySend(Unit)
            if (mode == IncomingMode.LOCATE) {
                val real = withContext(Dispatchers.IO) { realPath(ctx, uri) ?: uri.takeIf { it.scheme == "file" }?.path }
                if (real != null) { _home.trySend(Unit); locate(real); return@launch }
                Intents.toast(ctx, "That app didn't share where the file is stored — opening it instead")
            }
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    if (uri.scheme == "file") return@runCatching uri.path
                    // A real file on storage: open it where it is, so "Show in folder" and edits work.
                    realPath(ctx, uri)?.let { return@runCatching it }
                    val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?.let { safeIncomingName(it) } ?: "document"
                    // No extension in the name: take it from the type, so the right viewer opens it.
                    val named = if (name.contains('.')) name else {
                        val type = ctx.contentResolver.getType(uri)
                        val ext = when (type) {
                            "text/comma-separated-values", "text/x-csv", "application/csv", "application/x-csv", "text/x-comma-separated-values" -> "csv"
                            "text/tab-separated-values" -> "tsv"
                            "text/x-markdown" -> "md"
                            else -> type?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                        }
                        if (ext != null) "$name.$ext" else name
                    }
                    val dir = java.io.File(ctx.cacheDir, "incoming/" + System.currentTimeMillis()).apply { mkdirs() }
                    val out = java.io.File(dir, named)
                    copyLimited(ctx, uri, out)
                    // Keep the incoming folder small: drop copies from earlier sessions.
                    java.io.File(ctx.cacheDir, "incoming").listFiles()?.filter { it != dir && System.currentTimeMillis() - it.lastModified() > 86_400_000 }
                        ?.forEach { it.deleteRecursively() }
                    out.path
                }.getOrNull()
            }
            val item = path?.let { withContext(Dispatchers.IO) { fs.stat(it) } }
            when {
                item == null -> Intents.toast(ctx, "Couldn't open that file")
                mode == IncomingMode.EDIT -> openEditor(item.path)
                else -> openFile(item, fromOutside = true)
            }
        }
    }

    /**
     * [fromOutside]: opened from another app. Then a type filex can't show is revealed in its folder
     * (or reported) instead of being handed back to Android, which would reopen the chooser.
     */
    fun openFile(item: FileItem, siblings: List<FileItem> = listOf(item), fromOutside: Boolean = false) {
        val external: (String) -> Unit = { p ->
            if (!fromOutside) openExternal(p)
            else if (!p.startsWith(getApplication<Application>().cacheDir.path)) locate(p)
            else Intents.toast(getApplication(), "filex can't open this kind of file")
        }
        viewModelScope.launch {
            // No / unknown extension: look at the content so e.g. a PDF named "vscodes" isn't opened as text.
            val kind = FileTypes.kindOf(item).let { k ->
                if (k != FileKind.OTHER) k
                else withContext(Dispatchers.IO) { FileSniffer.kind(fs, item.path) }?.takeIf { it != FileKind.ARCHIVE } ?: k
            }
            when (kind) {
                FileKind.APK -> openInstaller(item.path)
                FileKind.ARCHIVE -> when {
                    ApkBundle.isBundleName(item.name) -> openInstaller(item.path)
                    ArchivePaths.isArchive(item.name) && !ArchivePaths.isInside(item.path) -> {
                        // Opened from the vault, downloads, LocalSend…: show the browser, or "nothing happens".
                        _home.trySend(Unit)
                        activePane.navigate(ArchivePaths.root(item.path))
                    }
                    else -> external(item.path)
                }
                FileKind.TEXT, FileKind.CODE -> when (item.extension) {
                    "sh", "bash" -> if (ArchivePaths.isInside(item.path)) openEditor(item.path) else _scriptPrompt.value = item.path
                    "md", "markdown", "mdown", "mkd" -> _nav.send(Screen.Markdown(item.path))
                    "csv", "tsv" -> _nav.send(Screen.Table(item.path))
                    else -> openEditor(item.path)
                }
                FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO -> {
                    val direct = withContext(Dispatchers.IO) { isDirectlyReadable(item.path) }
                    val list: List<String>
                    val index: Int
                    if (direct) {
                        val same = if (FileTypes.kindOf(item) != kind) listOf(item.path)
                            else siblings.filter { FileTypes.kindOf(it) == kind }.map { it.path }.ifEmpty { listOf(item.path) }
                        list = same
                        index = same.indexOf(item.path).coerceAtLeast(0)
                    } else {
                        list = listOf(cacheCopy(item.path) ?: return@launch)
                        index = 0
                    }
                    _nav.send(when (kind) {
                        FileKind.IMAGE -> Screen.Images(list, index)
                        FileKind.AUDIO -> Screen.Music(list, index)
                        else -> Screen.Media(list, index, video = true)
                    })
                }
                FileKind.DOCUMENT -> {
                    if (!com.filex.app.ui.viewer.DocumentFormats.supports(item.extension)) { external(item.path); return@launch }
                    val direct = withContext(Dispatchers.IO) { isDirectlyReadable(item.path) }
                    _nav.send(Screen.Document(if (direct) item.path else cacheCopy(item.path) ?: return@launch))
                }
                FileKind.PDF -> {
                    val direct = withContext(Dispatchers.IO) { isDirectlyReadable(item.path) }
                    val local = if (direct) item.path else cacheCopy(item.path) ?: return@launch
                    _nav.send(Screen.Pdf(local, realDir(item.path)))
                }
                FileKind.OTHER -> {
                    val text = item.size <= 2L * 1024 * 1024 &&
                        withContext(Dispatchers.IO) { TextFiles.looksLikeText(fs, item.path) }
                    if (text) openEditor(item.path) else external(item.path)
                }
                else -> external(item.path)
            }
        }
    }

    private fun isDirectlyReadable(path: String) = !ArchivePaths.isInside(path) && File(path).canRead()

    /** Copies a file out of an archive / root-only folder into cache so viewers and other apps can read it. */
    private suspend fun cacheCopy(path: String): String? = try {
        withContext(Dispatchers.IO) {
            // Copies made for earlier looks are dropped first (they only exist for viewing): a big video opened from
            // Android/data used to stay in cache until filex was restarted.
            val openRoot = File(getApplication<Application>().cacheDir, "open")
            com.filex.app.util.TempFiles.dropOlderThan(openRoot, 10 * 60_000L)
            com.filex.app.util.TempFiles.trim(openRoot, 800L * 1024 * 1024)
            val dir = File(openRoot, System.nanoTime().toString()).apply { mkdirs() }
            val out = File(dir, PathUtils.name(path))
            fs.openRead(path).use { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
            out.path
        }
    } catch (e: Exception) {
        _messages.tryEmit(e.message ?: "Cannot open file")
        null
    }

    /** Hand the file to another app (copying it to cache first if they couldn't read it). */
    fun openExternal(path: String, chooser: Boolean = false) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val readable = withContext(Dispatchers.IO) { isDirectlyReadable(path) }
            val target = if (readable) path else cacheCopy(path) ?: return@launch
            if (chooser) Intents.open(ctx, target, forceChooser = true, mimeOverride = "*/*") else Intents.open(ctx, target)
        }
    }

    // ---------------------------------------------------------------- archive passwords

    data class PasswordPrompt(
        val archive: String,
        val error: String? = null,
        val checking: Boolean = false,
        val onUnlocked: () -> Unit,
        val onCancel: () -> Unit,
    )

    private val _passwordPrompt = MutableStateFlow<PasswordPrompt?>(null)
    val passwordPrompt: StateFlow<PasswordPrompt?> = _passwordPrompt.asStateFlow()

    fun askPassword(archive: String, onUnlocked: () -> Unit, onCancel: () -> Unit = {}) {
        if (_passwordPrompt.value?.archive == archive) return
        _passwordPrompt.value = PasswordPrompt(archive, onUnlocked = onUnlocked, onCancel = onCancel)
    }

    /** Pane hit an encrypted archive: prompt, then reload; cancel leaves the archive. */
    fun onPanePasswordNeeded(pane: PaneController, archive: String) {
        pane.dismissPassword()
        askPassword(
            archive,
            onUnlocked = { pane.refresh() },
            onCancel = { pane.navigate(PathUtils.parent(archive) ?: StorageRoots.internal) },
        )
    }

    fun submitPassword(password: String) {
        val p = _passwordPrompt.value ?: return
        _passwordPrompt.value = p.copy(checking = true, error = null)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { graph.archives.checkPassword(p.archive, password) }.getOrDefault(false) }
            if (ok) {
                graph.archives.setPassword(p.archive, password)
                _passwordPrompt.value = null
                p.onUnlocked()
            } else {
                _passwordPrompt.value = p.copy(checking = false, error = "Wrong password")
            }
        }
    }

    fun cancelPassword() {
        val p = _passwordPrompt.value ?: return
        _passwordPrompt.value = null
        p.onCancel()
    }

    private fun readOnlyGuard(vararg paths: String): Boolean {
        if (paths.any { ArchivePaths.isInside(it) }) {
            _messages.tryEmit("Archives are read-only — copy or extract files out instead")
            return true
        }
        return false
    }

    // ---------------------------------------------------------------- archives

    fun extract(item: FileItem, toOtherPane: Boolean, intoFolder: Boolean) {
        val dest = if (toOtherPane) otherPane.path else activePane.path
        if (readOnlyGuard(dest)) return
        activePane.clearSelection()
        val folder = if (intoFolder) archiveBaseName(item.name) else null
        val start = { show(operations.extract(ArchivePaths.root(item.path), dest, folder)); Unit }
        viewModelScope.launch {
            val locked = withContext(Dispatchers.IO) { graph.archives.needsPassword(item.path) }
            if (locked) askPassword(item.path, onUnlocked = start) else start()
        }
    }

    /** Extracts into a folder the user picked, inside a sub-folder named after the archive. */
    fun extractTo(item: FileItem, dest: String, intoFolder: Boolean = true, deleteAfter: Boolean = false) {
        if (readOnlyGuard(dest)) return
        activePane.clearSelection()
        val folder = if (intoFolder) archiveBaseName(item.name) else null
        val start = {
            val id = operations.extract(ArchivePaths.root(item.path), dest, folder)
            show(id)
            // "Delete the archive afterwards": only when everything came out without problems.
            if (deleteAfter) viewModelScope.launch {
                val t = operations.tasks.first { l -> l.none { it.id == id && it.isActive } }.firstOrNull { it.id == id }
                // Clean successes are dismissed from the list right away, so "gone" also means done.
                if (t == null || (t.status is TaskStatus.Done && t.errors.isEmpty())) {
                    withContext(Dispatchers.IO) { runCatching { fs.deleteSingle(item.path) } }
                    panes.forEach { it.refresh() }
                } else _messages.tryEmit("Kept ${item.name}: extraction didn't finish cleanly")
            }
            Unit
        }
        viewModelScope.launch {
            val locked = withContext(Dispatchers.IO) { graph.archives.needsPassword(item.path) }
            if (locked) askPassword(item.path, onUnlocked = start) else start()
        }
    }

    fun compress(
        paths: List<String>, zipName: String, password: String?,
        level: com.filex.app.core.archive.ZipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT,
        storeCompressed: Boolean = true,
        sevenZ: Boolean = false,
    ) {
        val dir = activePane.path
        if (readOnlyGuard(dir)) return
        activePane.clearSelection()
        if (sevenZ) {
            val name = if (zipName.endsWith(".7z", true)) zipName else "$zipName.7z"
            val dest = File(PathUtils.join(dir, name))
            show(operations.custom(com.filex.app.core.ops.OpKind.COMPRESS, name, dir) {
                if (dest.exists()) throw FsException("\"$name\" already exists")
                requireReadable(paths.map(::File))
                com.filex.app.core.archive.SevenZipWriter.write(paths.map(::File), dest, level, this)
            })
            return
        }
        val name = if (zipName.endsWith(".zip", true)) zipName else "$zipName.zip"
        show(operations.compress(paths, PathUtils.join(dir, name), password, level, storeCompressed))
    }

    /**
     * The 7z / tar / split-zip writers walk plain java.io files and silently skip what they can't read
     * (root-only or Android/data folders). Refuse up front, so nothing is half-archived and the originals are kept.
     */
    private fun requireReadable(sources: List<File>) {
        var bad = 0
        var first: String? = null
        fun note(p: String) { bad++; if (first == null) first = p }
        for (src in sources) {
            if (!src.exists()) { note(src.path); continue }
            runCatching {
                java.nio.file.Files.walkFileTree(src.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    override fun preVisitDirectory(dir: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (!dir.toFile().canRead()) { note(dir.toString()); return java.nio.file.FileVisitResult.SKIP_SUBTREE }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (attrs.isRegularFile && !file.toFile().canRead()) note(file.toString())
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                        note(file.toString()); return java.nio.file.FileVisitResult.CONTINUE
                    }
                })
            }.onFailure { note(src.path) }
        }
        if (bad > 0) throw FsException("$bad item${if (bad == 1) "" else "s"} can't be read here (for example $first), so nothing was compressed and the originals were kept. Use ZIP for these, or copy them out first.")
    }

    /** Runs the Compress dialog's choices: any format, split, one per item, delete afterwards. */
    fun compressWith(paths: List<String>, o: CompressOptions) {
        val dir = if (o.toOtherPane) otherPane.path else activePane.path
        if (readOnlyGuard(dir)) return
        activePane.clearSelection()
        val groups: List<Pair<List<String>, String>> =
            if (o.eachSeparately) paths.map { p ->
                val n = File(p).let { if (it.isDirectory) it.name else it.nameWithoutExtension }
                listOf(p) to "$n.${o.format.ext}"
            } else listOf(paths to o.name)
        for ((sources, name) in groups) {
            val dest = File(dir, name)
            val id = when {
                o.format == com.filex.app.core.archive.ArchiveFormat.ZIP && o.splitBytes == 0L ->
                    operations.compress(sources, dest.path, o.password, o.level, true)
                else -> operations.custom(com.filex.app.core.ops.OpKind.COMPRESS, name, dir) {
                    if (dest.exists()) throw FsException("\"$name\" already exists")
                    val files = sources.map(::File)
                    requireReadable(files)
                    when (o.format) {
                        com.filex.app.core.archive.ArchiveFormat.ZIP ->
                            com.filex.app.core.archive.ArchiveWriter.splitZip(files, dest, o.password, o.level, o.splitBytes, this)
                        com.filex.app.core.archive.ArchiveFormat.SEVEN_Z -> com.filex.app.core.archive.SevenZipWriter.write(files, dest, o.level, this)
                        else -> com.filex.app.core.archive.ArchiveWriter.tar(files, dest, o.format, o.level, this)
                    }
                    if (o.splitBytes > 0 && o.format != com.filex.app.core.archive.ArchiveFormat.ZIP && dest.length() > o.splitBytes) {
                        com.filex.app.core.archive.ArchiveWriter.splitFile(dest, o.splitBytes, this)
                    }
                    touched(dir)
                }
            }
            show(id)
            if (o.deleteAfter) viewModelScope.launch {
                val t = operations.tasks.first { l -> l.none { it.id == id && it.isActive } }.firstOrNull { it.id == id }
                if (t == null || (t.status is TaskStatus.Done && t.errors.isEmpty())) {
                    withContext(Dispatchers.IO) {
                        sources.forEach { p -> if (graph.recycleBin.canBin(p)) graph.recycleBin.moveOne(p) else com.filex.app.util.FileTrees.delete(File(p)) }
                    }
                    panes.forEach { it.refresh() }
                } else _messages.tryEmit("Kept the originals: compressing didn't finish cleanly")
            }
        }
    }

    fun navigateActive(path: String) = activePane.navigate(path)

    /** "Jump to path": folders open, files are shown highlighted in their folder. */
    fun jumpTo(raw: String) {
        val path = raw.trim().removePrefix("file://").let { if (it.startsWith("/sdcard")) StorageRoots.internal + it.removePrefix("/sdcard") else it }.trimEnd('/').ifEmpty { "/" }
        viewModelScope.launch {
            // Through the file layer: folders only root or Shizuku can see (Android/data…) are found too.
            val st = withContext(Dispatchers.IO) { runCatching { fs.stat(path) }.getOrNull() }
            when {
                st == null -> _messages.tryEmit("No such folder or file: $path")
                st.isDirectory -> navigateActive(path)
                else -> locate(path)
            }
        }
    }

    fun syncOtherToActive() = otherPane.navigate(activePane.path)

    // ---------------------------------------------------------------- simple ops (instant)

    fun createFolder(name: String) = if (readOnlyGuard(activePane.path)) Unit else quickOp("Folder created") {
        fs.mkdirs(PathUtils.join(activePane.path, name).also { requireAbsent(it) })
    }

    fun createFile(name: String) = if (readOnlyGuard(activePane.path)) Unit else quickOp("File created") {
        fs.createFile(PathUtils.join(activePane.path, name))
    }

    fun rename(item: FileItem, newName: String) = if (readOnlyGuard(item.path)) Unit else quickOp(null) {
        if (newName == item.name) return@quickOp
        val parent = PathUtils.parent(item.path) ?: throw FsException("Cannot rename this item")
        val dest = PathUtils.join(parent, newName)
        if (newName.equals(item.name, ignoreCase = true)) {
            // Case-only rename on case-insensitive storage needs a hop through a temp name.
            val tmp = PathUtils.join(parent, ".filex_rename_${System.nanoTime()}")
            if (!fs.rename(item.path, tmp)) throw FsException("Cannot rename \"${item.name}\"")
            if (!fs.rename(tmp, dest)) {
                fs.rename(tmp, item.path)
                throw FsException("Cannot rename \"${item.name}\"")
            }
        } else {
            requireAbsent(dest)
            if (!fs.rename(item.path, dest)) throw FsException("Cannot rename \"${item.name}\"")
        }
    }

    private fun requireAbsent(path: String) {
        if (fs.exists(path)) throw FsException("\"${PathUtils.name(path)}\" already exists")
    }

    private fun quickOp(success: String?, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                success?.let { _messages.tryEmit(it) }
            } catch (e: FsException) {
                _messages.tryEmit(e.message ?: "Operation failed")
            } catch (e: Exception) {
                _messages.tryEmit("Error: ${e.message ?: e.javaClass.simpleName}")
            }
            panes.forEach { it.refresh() }
        }
    }

    // ---------------------------------------------------------------- long ops (OperationManager)

    fun selectedPaths(): List<String> = activePane.state.value.selection.toList()

    fun transferToOther(move: Boolean) {
        val paths = selectedPaths().ifEmpty { return }
        activePane.clearSelection()
        val dest = otherPane.path
        if (readOnlyGuard(dest) || (move && readOnlyGuard(*paths.toTypedArray()))) return
        show(if (move) operations.move(paths, dest) else operations.copy(paths, dest))
    }

    fun clipSelection(cut: Boolean) {
        val paths = selectedPaths().ifEmpty { return }
        if (cut && readOnlyGuard(*paths.toTypedArray())) return
        _clip.value = Clip(paths, cut)
        activePane.clearSelection()
        _messages.tryEmit("${paths.size} item(s) ${if (cut) "cut" else "copied"} — open a folder and tap Paste")
    }

    fun clearClip() { _clip.value = null }

    fun paste() {
        val c = _clip.value ?: return
        val dest = activePane.path
        if (readOnlyGuard(dest) || (c.cut && readOnlyGuard(*c.paths.toTypedArray()))) return
        show(if (c.cut) operations.move(c.paths, dest) else operations.copy(c.paths, dest))
        _clip.value = null
    }

    /** Deletes, or moves to the recycle bin when it's on (unless [permanent]). */
    fun delete(paths: List<String>, permanent: Boolean = false) {
        if (paths.isEmpty() || readOnlyGuard(*paths.toTypedArray())) return
        panes.forEach { it.clearSelection() }
        val bin = graph.recycleBin
        val (binned, direct) = if (permanent) emptyList<String>() to paths else paths.partition { bin.canBin(it) }
        if (binned.isNotEmpty()) {
            val title = if (binned.size == 1) PathUtils.name(binned.first()) else "${binned.size} items"
            show(operations.custom(com.filex.app.core.ops.OpKind.TRASH, title, "Recycle bin") { bin.moveIn(binned, this) })
        }
        if (direct.isNotEmpty()) show(operations.delete(direct))
    }

    /** Finished batch renames, offered for Undo: (newPath, oldPath). */
    private val _renamed = MutableSharedFlow<List<Pair<String, String>>>(extraBufferCapacity = 2)
    val renamed = _renamed.asSharedFlow()

    fun batchRename(items: List<com.filex.app.core.rename.RenamePreview>) {
        panes.forEach { it.clearSelection() }
        viewModelScope.launch {
            val (done, errors) = withContext(Dispatchers.IO) { com.filex.app.core.rename.BatchRename.run(items) }
            panes.forEach { it.refresh() }
            if (errors.isNotEmpty()) _messages.tryEmit("Renamed ${done.size}, ${errors.size} failed: ${errors.first()}")
            if (done.isNotEmpty()) _renamed.tryEmit(done)
        }
    }

    // ---- Tools menu (split, merge, encrypt, …). Results go next to the selected items; originals stay as they are.

    private fun toolTask(title: String, dir: String, body: suspend com.filex.app.core.ops.TaskContext.() -> Unit) {
        if (readOnlyGuard(dir)) return
        panes.forEach { it.clearSelection() }
        show(operations.custom(com.filex.app.core.ops.OpKind.TOOL, title, dir) { body(); touched(dir) })
    }

    fun splitFile(path: String, partBytes: Long) {
        val f = File(path)
        toolTask("Split ${f.name}", f.parent ?: return) { com.filex.app.core.tools.FileTools.split(f, partBytes, f.parentFile!!, this) }
    }

    fun mergeFiles(paths: List<String>) {
        val dir = File(paths.first()).parentFile ?: return
        toolTask("Merge ${paths.size} parts", dir.path) { com.filex.app.core.tools.FileTools.merge(paths.map(::File), dir, this) }
    }

    fun encryptFiles(paths: List<String>, password: String, decrypt: Boolean) {
        val dir = File(paths.first()).parentFile ?: return
        val title = (if (decrypt) "Decrypt " else "Encrypt ") + if (paths.size == 1) File(paths.first()).name else "${paths.size} files"
        toolTask(title, dir.path) {
            paths.forEach { p ->
                val f = File(p)
                runCatching {
                    if (decrypt) com.filex.app.core.tools.FileTools.decrypt(f, password, f.parentFile!!, this)
                    else com.filex.app.core.tools.FileTools.encrypt(f, password, f.parentFile!!, this)
                }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; if (paths.size == 1) throw e else warn("${f.name}: ${e.message}") }
            }
        }
    }

    fun swapNames(a: String, b: String) = viewModelScope.launch {
        panes.forEach { it.clearSelection() }
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.swapNames(File(a), File(b)) } }
        panes.forEach { it.refresh() }
        _messages.tryEmit(r.exceptionOrNull()?.message ?: "Names swapped")
    }

    fun createSymlink(target: String, name: String) = viewModelScope.launch {
        val dir = activePane.path
        panes.forEach { it.clearSelection() }
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.symlink(File(target), File(dir), name, com.filex.app.core.apps.RootShell.privileged()) } }
        panes.forEach { it.refresh() }
        _messages.tryEmit(r.exceptionOrNull()?.message ?: "Link created")
    }

    fun exportFileList(paths: List<String>) = viewModelScope.launch {
        val dir = File(paths.first()).parentFile ?: return@launch
        panes.forEach { it.clearSelection() }
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.exportList(paths.map(::File), dir) } }
        panes.forEach { it.refresh() }
        r.onSuccess { locate(it.path) }.onFailure { _messages.tryEmit(it.message ?: "Couldn't write the list") }
    }

    fun createShortcut(context: android.content.Context, path: String) {
        val f = File(path)
        val intent = android.content.Intent(context, com.filex.app.MainActivity::class.java)
            .setAction(android.content.Intent.ACTION_MAIN)
            .putExtra(EXTRA_SHORTCUT, path)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(context, "path:" + path.hashCode())
            .setShortLabel(f.name.ifEmpty { "filex" })
            .setLongLabel(path)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(context, com.filex.app.R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        panes.forEach { it.clearSelection() }
        val ok = androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(context) &&
            androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(context, info, null)
        if (!ok) _messages.tryEmit("Your home screen doesn't accept shortcuts")
    }

    /** A home-screen shortcut was tapped: folders open in the active pane, files open in their viewer. */
    fun openShortcut(path: String) {
        val f = File(path)
        when {
            !f.exists() -> _messages.tryEmit("\"${f.name}\" no longer exists")
            f.isDirectory -> navigateActive(path)
            else -> openPath(path)
        }
    }

    fun undoRename(done: List<Pair<String, String>>) {
        viewModelScope.launch {
            val back = done.map { (now, before) -> com.filex.app.core.rename.RenamePreview(now, java.io.File(before).name, null) }
            val (restored, errors) = withContext(Dispatchers.IO) { com.filex.app.core.rename.BatchRename.run(back) }
            panes.forEach { it.refresh() }
            _messages.tryEmit(
                if (errors.isEmpty()) "Names restored (${restored.size})"
                else "Restored ${restored.size} of ${done.size}, ${errors.size} failed: ${errors.first()}"
            )
        }
    }

    val recycleBinEnabled: Boolean? get() = graph.recycleBin.enabled
    fun setRecycleBin(on: Boolean) { graph.recycleBin.enabled = on }

    fun cancelTask(id: Long) = operations.cancel(id)

    /**
     * The task whose progress dialog is on screen. Kept here (not in the screen) so a dialog sent to
     * the background stays there when the browser is rebuilt; tasks from other tools never pop up.
     */
    private val _shownTask = MutableStateFlow<Long?>(null)
    val shownTask: StateFlow<Long?> = _shownTask.asStateFlow()
    private fun show(id: Long) { _shownTask.value = id }
    fun showTask(id: Long) { _shownTask.value = id }

    /** A shell script was tapped: ask Run or Edit. */
    private val _scriptPrompt = MutableStateFlow<String?>(null)
    val scriptPrompt: StateFlow<String?> = _scriptPrompt.asStateFlow()
    fun dismissScript() { _scriptPrompt.value = null }
    fun runScript(path: String, root: Boolean) {
        _scriptPrompt.value = null
        _nav.trySend(Screen.Terminal(PathUtils.parent(path), path, root))
    }

    fun openTaskFromNotification(id: Long, origin: String?) {
        _home.trySend(Unit)
        when (origin) {
            "downloader" -> _nav.trySend(Screen.Downloader())
            "teledrive" -> _nav.trySend(Screen.TeleDrive(com.filex.app.ui.teledrive.DriveRequest.Browse))
            "media" -> _nav.trySend(Screen.MediaTools())
            "pdf" -> _nav.trySend(Screen.PdfTools(emptyList(), StorageRoots.internal))
            "vault" -> _nav.trySend(Screen.Vault())
            "analyzer" -> _nav.trySend(Screen.Cleaner)
            "localsend" -> _nav.trySend(Screen.LocalSend())
            else -> if (operations.tasks.value.any { it.id == id && it.isActive }) showTask(id) else _messages.tryEmit("That task has finished — see Tasks")
        }
    }
    fun backgroundTask() { _shownTask.value = null }
    fun answerConflict(id: Long, choice: ConflictChoice, all: Boolean) = operations.answerConflict(id, choice, all)

    // ---------------------------------------------------------------- settings

    private fun saveSetting(block: suspend (com.filex.app.data.SettingsRepository) -> Unit) {
        viewModelScope.launch { block(graph.settings) }
    }

    fun setDualPane(v: Boolean) = saveSetting { it.setDualPane(v) }
    fun setShowHidden(v: Boolean) = saveSetting { it.setShowHidden(v) }
    fun setSort(v: SortOptions) = saveSetting { it.setSort(v) }
    fun setTheme(v: ThemeMode) = saveSetting { it.setTheme(v) }
    fun setDynamicColor(v: Boolean) = saveSetting { it.setDynamicColor(v); if (v) it.setColorsFromPicture(false) }
    fun setThumbnails(v: Boolean) = saveSetting { it.setThumbnails(v) }
    fun setConfirmDelete(v: Boolean) = saveSetting { it.setConfirmDelete(v) }
    fun setRememberFolders(v: Boolean) = saveSetting { it.setRememberFolders(v) }
    fun setWallpaperAlpha(v: Float) = saveSetting { it.setWallpaperAlpha(v) }
    /** Only one color source at a time: the picture or the phone wallpaper. */
    fun setColorsFromPicture(v: Boolean) = saveSetting { it.setColorsFromPicture(v); if (v) it.setDynamicColor(false) }

    /** Copies the picked picture into app storage (new name each time so it reloads) and uses it as the background. */
    fun setWallpaper(uri: android.net.Uri?) = viewModelScope.launch {
        val app = getApplication<Application>()
        val dir = File(app.filesDir, "wallpaper")
        val path = withContext(Dispatchers.IO) {
            dir.listFiles()?.forEach { it.delete() }
            if (uri == null) return@withContext ""
            dir.mkdirs()
            val out = File(dir, "bg_${System.currentTimeMillis()}")
            runCatching { app.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }; out.path }.getOrDefault("")
        }
        graph.settings.setWallpaper(path)
    }

    /** Turning root on first asks the root manager; the setting only sticks if granted. */
    fun setRootEnabled(v: Boolean) {
        viewModelScope.launch {
            if (v) {
                val ok = withContext(Dispatchers.IO) { graph.root.isAvailable() }
                if (!ok) {
                    _messages.tryEmit("Root access was not granted")
                    return@launch
                }
                _messages.tryEmit("Root access enabled")
            }
            graph.rootEnabled = v
            graph.settings.setRootEnabled(v)
            refreshAll()
        }
    }
    fun toggleBookmark(path: String) = saveSetting { it.toggleBookmark(path) }
}

/** "photos.tar.gz" -> "photos", "a.zip" -> "a". */
fun archiveBaseName(name: String): String {
    val lower = name.lowercase()
    val double = listOf(".tar.gz", ".tar.bz2", ".tar.xz").firstOrNull { lower.endsWith(it) }
    return if (double != null) name.dropLast(double.length) else name.substringBeforeLast('.').ifEmpty { name }
}

/** How a file from another app should open (which "Open with" entry was chosen). */
enum class IncomingMode { OPEN, LOCATE, EDIT }

/** Which share target a file was sent to. */
enum class SharedMode { MEDIA, PDF, LOCATE, LOCALSEND }
