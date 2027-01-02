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
import com.filex.app.ui.Front
import com.filex.app.ui.Pages
import com.filex.app.ui.Screen
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.io.File

data class Clip(val paths: List<String>, val cut: Boolean)

const val EXTRA_SHORTCUT = com.filex.app.util.Shortcuts.EXTRA_PATH

class BrowserViewModel(app: Application) : AndroidViewModel(app) {
    /** A failure nobody caught (a full disk, a file that vanished) becomes a message instead of closing filex. */
    private val failed = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("filex", "Unhandled error", e)
        say("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
    }
    private val graph = (app as FilexApp).graph
    private val fs = graph.fs
    val operations = graph.operations

    private val unreadSettings = Settings()
    val settings: StateFlow<Settings> =
        graph.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, unreadSettings)
    /** False until the stored settings have been read (until then [settings] holds the defaults). */
    val settingsLoaded: Boolean get() = settings.value !== unreadSettings

    val panes: List<PaneController> = List(2) { index ->
        // With the failure handler: an unexpected error in a pane shows a message instead of closing filex.
        PaneController(fs, viewModelScope + failed, StorageRoots.internal) { path ->
            viewModelScope.launch(failed) { graph.settings.setPanePath(index, path) }
        }
    }

    /** The pages over the browser (settings, editor, viewers). Kept here, so they outlast a window that Android starts anew. */
    val stack = Pages()

    private val _active = MutableStateFlow(0)
    val active: StateFlow<Int> = _active.asStateFlow()

    private val _clip = MutableStateFlow<Clip?>(null)
    val clip: StateFlow<Clip?> = _clip.asStateFlow()

    private val _roots = MutableStateFlow<List<StorageRoot>>(emptyList())
    val roots: StateFlow<List<StorageRoot>> = _roots.asStateFlow()

    private val _savedFile = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** A file made in the background, to say so with a Show button. */
    val savedFile: kotlinx.coroutines.flow.SharedFlow<String> = _savedFile
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    /** Said where the user is: a screen that shows [messages] itself does so, over any other one it's a toast. */
    private fun say(text: String) { if (_messages.subscriptionCount.value > 0) _messages.tryEmit(text) else Intents.toast(getApplication(), text) }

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
        viewModelScope.launch(failed) {
            val s = graph.settings.settings.first()
            graph.rootEnabled = s.rootEnabled
            // First, so a folder on a drive has its name from the start.
            refreshDrives()
            val initial = (if (s.rememberFolders) listOf(s.leftPath, s.rightPath) else listOf(null, null)).map { p ->
                // Through the file layer: Android/data or root folders stay when root (if on) or Shizuku can open them.
                // A folder on a server isn't reopened at start (it would connect, maybe ask for a password); the list of servers is.
                p?.takeIf { !ArchivePaths.isInside(it) && (!RemotePaths.isInside(it) || RemotePaths.isServerList(it)) && withContext(Dispatchers.IO) { runCatching { fs.stat(it)?.isDirectory == true }.getOrDefault(false) } } ?: StorageRoots.internal
            }
            panes.forEachIndexed { i, pane -> pane.navigate(initial[i]) }
            restored.complete(Unit)
            withContext(Dispatchers.IO) {
                File(getApplication<Application>().cacheDir, "open").deleteRecursively()
                File(getApplication<Application>().cacheDir, SERVER_CACHE).deleteRecursively()
            }
            refreshRoots()
        }
        viewModelScope.launch(failed) { graph.serversLeft.collect { id -> panes.forEach { it.leaveServer(id, StorageRoots.internal) } } }
        viewModelScope.launch(failed) { Installer.results.collect { say(it) } }
        viewModelScope.launch(failed) {
            settings.collect { s -> panes.forEach { it.setOptions(ViewOptions(s.sort, s.showHidden, s.fuzzySearch)) } }
        }
        viewModelScope.launch(failed) {
            operations.finished.collect { task ->
                // Cheap enough to always refresh both panes; covers deleted/moved current folders too.
                panes.forEach { it.refresh() }
                refreshRoots()
                when (val st = task.status) {
                    is TaskStatus.Failed -> say("${task.kind.verb} failed: ${st.message}")
                    is TaskStatus.Cancelled -> say("${task.kind.verb} cancelled")
                    is TaskStatus.Done -> if (task.errors.isNotEmpty()) {
                        say("${task.kind.verb} finished with ${com.filex.app.util.Format.count(task.errors.size, "problem")} — see Tasks")
                    } else {
                        // "Save as APK" from the installer: its window is long gone, so this is the only word that it's done.
                        if (task.kind == com.filex.app.core.ops.OpKind.CONVERT) task.destination?.let { _savedFile.tryEmit(it) }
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

    fun refreshRoots() { viewModelScope.launch(failed) { refreshDrives() } }

    private val driveLock = kotlinx.coroutines.sync.Mutex()
    private val _driveIn = MutableSharedFlow<StorageRoot>(extraBufferCapacity = 4)
    /** An SD card or USB drive was just connected: said with a button that opens it. */
    val driveIn = _driveIn.asSharedFlow()

    /** Reads the list of drives again. One that came is announced; one that went takes the panes showing it back to the phone. */
    private suspend fun refreshDrives() = driveLock.withLock {
        val before = _roots.value
        val now = withContext(Dispatchers.IO) { StorageRoots.list(getApplication()) }
        if (now == before) return@withLock
        _roots.value = now
        if (before.isEmpty()) return@withLock
        val gone = before.filter { b -> now.none { it.path == b.path } }
        val came = now.filter { n -> n.removable && before.none { it.path == n.path } }
        for (r in gone) {
            panes.forEach { if (PathUtils.isSameOrInside(it.path, r.path) || StorageRoots.sameDrive(it.path, r.path)) it.navigate(StorageRoots.internal) }
            _clip.update { c -> c?.takeUnless { it.paths.all { p -> PathUtils.isSameOrInside(p, r.path) } } }
            say("${r.label} was removed")
        }
        came.forEach { _driveIn.tryEmit(it) }
        // Android's own file picker lists them too.
        if (gone.isNotEmpty() || came.isNotEmpty()) runCatching {
            val who = com.filex.app.core.provider.FilexDocumentsProvider.AUTHORITY
            getApplication<Application>().contentResolver.notifyChange(android.provider.DocumentsContract.buildRootsUri(who), null)
        }
    }

    /**
     * Runs while the files are on screen: SD cards and USB drives appear and go by themselves. Android tells apps about cards,
     * but not about USB drives (it only says that something was plugged in, before the drive is ready): so it's also looked at
     * every few seconds.
     */
    suspend fun watchDrives() {
        val app = getApplication<Application>()
        val news = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val heard = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: android.content.Intent) { news.trySend(Unit) }
        }
        val cards = android.content.IntentFilter().apply {
            listOf(
                android.content.Intent.ACTION_MEDIA_MOUNTED, android.content.Intent.ACTION_MEDIA_UNMOUNTED, android.content.Intent.ACTION_MEDIA_EJECT,
                android.content.Intent.ACTION_MEDIA_REMOVED, android.content.Intent.ACTION_MEDIA_BAD_REMOVAL,
            ).forEach(::addAction)
            addDataScheme("file")
        }
        val usb = android.content.IntentFilter().apply {
            addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        val exported = androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        androidx.core.content.ContextCompat.registerReceiver(app, heard, cards, exported)
        androidx.core.content.ContextCompat.registerReceiver(app, heard, usb, exported)
        try {
            while (true) {
                refreshDrives()
                kotlinx.coroutines.withTimeoutOrNull(2_500) { news.receive() }
            }
        } finally {
            runCatching { app.unregisterReceiver(heard) }
        }
    }

    fun setActive(i: Int) { _active.value = i }

    /** Single-pane mode: flip which pane is visible. */
    fun swapActive() { _active.value = 1 - _active.value }

    // A channel, not a SharedFlow: a destination asked for before the UI collects (Open with filex at launch) is kept.
    // One for both: a page that opens and the others making room for it have to happen in the order they were asked for.
    private val _steps = kotlinx.coroutines.channels.Channel<com.filex.app.ui.Step>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    /** Full-screen destinations (editor, viewers) for the activity to show, and what comes to the front. */
    val steps = _steps.receiveAsFlow()
    private fun go(s: Screen) { _steps.trySend(com.filex.app.ui.Step.Open(s)) }
    /** The open pages make way: for one that opens next, or for the file browser. */
    private fun front(f: Front) { _steps.trySend(com.filex.app.ui.Step.To(f)) }

    /** Folder or archive → browse it. Anything else → built-in viewer/editor, or another app. */
    fun open(paneIndex: Int, item: FileItem) {
        _active.value = paneIndex
        when {
            // A saved server in the list: connect, then open its start folder.
            RemotePaths.isServerRoot(item.path) && RemotePaths.isServerList(panes[paneIndex].path) ->
                RemotePaths.split(item.path)?.first?.let { connect(paneIndex, it) }
            item.isDirectory -> panes[paneIndex].navigate(item.path)
            // On a server: the archive reader needs the file on this phone, so it's downloaded first (with progress).
            RemotePaths.isInside(item.path) && (ArchivePaths.isArchive(item.name) && !ApkBundle.isBundleName(item.name) && item.extension != "apk") ->
                openServerArchive(paneIndex, item)
            RemotePaths.isInside(item.path) && item.extension == "bin" -> openFile(item, panes[paneIndex].state.value.items)
            item.extension == "apk" || ApkBundle.isBundleName(item.name) -> openInstaller(item.path)
            // payload.bin of a ROM / OTA update opens like a zip of its partition images; any other .bin opens as before.
            // Also from inside a zip: it's read in place, nothing is unpacked first.
            item.extension == "bin" -> viewModelScope.launch(failed) {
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
        viewModelScope.launch(failed) {
            val local = if (withContext(Dispatchers.IO) { isDirectlyReadable(path) }) path else cacheCopy(path) ?: return@launch
            go(Screen.Installer(local))
        }
    }

    // ---------------------------------------------------------------- servers (FTP, FTPS, SFTP)

    private val _connecting = MutableStateFlow<String?>(null)
    /** The server being connected to (shown while it logs in), or null. */
    val connecting: StateFlow<String?> = _connecting.asStateFlow()
    private var connectJob: kotlinx.coroutines.Job? = null

    /** Connects to saved server [id] (asking for its password or to trust it when needed), then opens its start folder. */
    fun connect(paneIndex: Int, id: String, target: String? = null) {
        // One at a time: the question of an earlier, slower one must not come up over this one.
        cancelConnect()
        _connecting.value = RemotePaths.label(id)
        connectingId = id
        connectJob = viewModelScope.launch(failed) {
            try {
                val r = withContext(Dispatchers.IO) { runCatching { graph.remoteFs.open(id) } }
                r.onSuccess { start ->
                    val pane = panes[paneIndex]
                    val to = target ?: start
                    if (pane.path == to) pane.refresh() else pane.navigate(to)
                    _active.value = paneIndex
                }
                    .onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) say(e.message ?: "Couldn't connect") }
            } finally {
                if (connectJob == coroutineContext[kotlinx.coroutines.Job]) { _connecting.value = null; connectingId = null }
            }
        }
    }

    /** "Connect again" on a server folder that failed to open: logs in afresh, then shows that folder. */
    fun reconnect(paneIndex: Int, path: String) {
        val id = RemotePaths.split(path)?.first ?: return
        connect(paneIndex, id, target = path)
    }

    /** The pane leaves a server that can't be reached: disconnected, back to the folder it showed before. */
    fun leaveServer(path: String) {
        val id = RemotePaths.split(path)?.first ?: return
        viewModelScope.launch(failed) { withContext(Dispatchers.IO) { graph.leaveServer(id) } }
    }

    /**
     * Runs while the panes are on screen: when the server a pane shows has gone (its sharing was stopped, the hotspot is
     * off), the folder is read again, so the pane says so instead of showing files that can't be reached any more.
     */
    suspend fun watchServers() {
        var back = true
        while (true) {
            val shown = panes.filter { p -> RemotePaths.split(p.path) != null && p.state.value.let { !it.loading && it.error == null } }
                .groupBy { RemotePaths.split(it.path)!!.first }
            for ((id, on) in shown) {
                val gone = withContext(Dispatchers.IO) { graph.remoteFs.lost(id, closedToo = back) }
                if (gone) on.forEach { p -> if (RemotePaths.split(p.path)?.first == id) p.refresh() }
            }
            back = false
            kotlinx.coroutines.delay(5_000)
        }
    }

    /** Gives up on connecting: its question goes away, and a login that still succeeds is dropped. */
    fun cancelConnect() {
        connectJob?.cancel(); connectJob = null
        _connecting.value = null
        val id = connectingId ?: return
        connectingId = null
        // First, so the login sees it's over when the question comes back unanswered. Done right here and not in the
        // background: later it would hit the next login to the same server instead.
        graph.remoteFs.cancelLogin(id)
        graph.remotePrompt.dismiss(id)
    }
    @Volatile private var connectingId: String? = null

    /** The Servers entry: the list of saved servers, or the screen to add one when there are none. */
    fun openServers() {
        if (graph.remoteStore.servers.value.isEmpty()) go(Screen.Net())
        else activePane.navigate(RemotePaths.ROOT)
    }

    /** A server's folder from the FTP & SFTP screen ("Open"): the browser shows it in the active pane. */
    fun openServer(id: String) { front(Front.FILES); connect(_active.value, id) }

    /** An archive on a server: downloaded into filex's cache, then browsed; going up from it returns to the server folder. */
    private fun openServerArchive(paneIndex: Int, item: FileItem) {
        val from = panes[paneIndex].path
        viewModelScope.launch(failed) {
            val local = fromServer(listOf(item.path))?.first() ?: return@launch
            val pane = panes[paneIndex]
            pane.exitTo(ArchivePaths.root(local), from)
            pane.navigate(ArchivePaths.root(local))
        }
    }

    /**
     * Files from a server copied into filex's cache, for what needs them on this phone (viewers, other apps, LocalSend,
     * media and PDF tools). One download task with progress; files already on this phone pass through unchanged.
     * Returns the paths in the same order, or null when it couldn't be done (the reason has been said).
     */
    private suspend fun fromServer(paths: List<String>): List<String>? {
        val remote = paths.filter { RemotePaths.isInside(it) }.distinct()
        if (remote.isEmpty()) return paths
        val ctx = getApplication<Application>()
        val items = ArrayList<FileItem>()
        val problem = withContext(Dispatchers.IO) {
            for (p in remote) {
                val st = try { fs.stat(p) } catch (e: Exception) { return@withContext e.message ?: "Couldn't reach the server" }
                    ?: return@withContext "\"${PathUtils.name(p)}\" isn't on the server any more"
                if (st.isDirectory) return@withContext "Folders on a server can't be used here: copy them to this phone first"
                items += st
            }
            null
        }
        if (problem != null) { say(problem); return null }
        val root = File(ctx.cacheDir, SERVER_CACHE)
        val total = items.sumOf { it.size }
        val free = withContext(Dispatchers.IO) {
            // Copies from earlier (a viewer closed long ago) make room; the ones of the last hours may still be in use.
            com.filex.app.util.TempFiles.dropOlderThan(root, 6 * 3_600_000L)
            ctx.cacheDir.usableSpace
        }
        if (total > free - 300L * 1024 * 1024) {
            say("Not enough free space on this phone: needs ${com.filex.app.util.Format.size(total)}, ${com.filex.app.util.Format.size((free - 300L * 1024 * 1024).coerceAtLeast(0))} free")
            return null
        }
        val dir = File(root, System.nanoTime().toString())
        // One folder per file: two files with the same name from different folders don't overwrite each other.
        val outs = items.mapIndexed { i, it -> File(File(dir, i.toString()), PathUtils.name(it.path)) }
        val ok = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val title = if (items.size == 1) items[0].name else "${items.size} files"
        val id = operations.custom(com.filex.app.core.ops.OpKind.DOWNLOAD, title, "This phone") {
            try {
                setTotals(items.size, total)
                items.forEachIndexed { i, st ->
                    val out = outs[i]
                    out.parentFile!!.mkdirs()
                    status(st.name)
                    fs.openRead(st.path).use { input ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(256 * 1024)
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                progressBytes(n.toLong())
                            }
                        }
                    }
                    step(st.name)
                }
                ok.complete(true)
            } catch (e: Throwable) {
                // Nothing half-downloaded is left behind.
                dir.deleteRecursively()
                ok.complete(false)
                throw e
            }
        }
        show(id)
        if (!ok.await()) return null
        val byPath = remote.zip(outs.map { it.path }).toMap()
        return paths.map { byPath[it] ?: it }
    }

    /** [paths] made available on this phone (downloaded from a server when needed), then [then] runs with them. */
    fun fromServer(paths: List<String>, then: suspend (List<String>) -> Unit) {
        viewModelScope.launch(failed) { fromServer(paths)?.let { then(it) } }
    }

    /** Tools that work on files on this phone only (split, encrypt, links, the vault…). */
    private fun localOnlyGuard(vararg paths: String): Boolean {
        if (paths.any { RemotePaths.isInside(it) }) {
            say("Not for files on a server: copy them to this phone first")
            return true
        }
        return false
    }

    /** The list of servers holds servers, not files: nothing is copied into it or out of it as a folder. */
    private fun serverListGuard(dest: String?, sources: List<String> = emptyList()): Boolean {
        if (dest != null && RemotePaths.isServerList(dest)) {
            say("Open a server first, then paste or save there")
            return true
        }
        if (sources.any { RemotePaths.isServerList(it) || RemotePaths.isServerRoot(it) }) {
            say("Open the server and select its files (a whole server isn't copied as a folder)")
            return true
        }
        return false
    }

    fun openLocalSend(paths: List<String>) {
        if (serverListGuard(null, paths)) return
        fromServer(paths) { go(Screen.LocalSend(it)) }
    }

    fun openMediaTools(paths: List<String>) {
        if (serverListGuard(null, paths)) return
        fromServer(paths) { go(Screen.MediaTools(it)) }
    }

    fun openVault(paths: List<String>) {
        if (serverListGuard(null, paths)) return
        if (paths.any { RemotePaths.isInside(it) }) {
            say("Files on a server can't go into the vault directly: copy them to this phone first")
            return
        }
        go(Screen.Vault(paths))
    }

    fun openAppManager() { go(Screen.AppManager) }
    fun openQr() { go(Screen.Qr()) }
    fun openCleaner() { go(Screen.Cleaner) }
    fun openRecycleBin() { go(Screen.RecycleBin) }
    fun openScreen(s: Screen) { go(s) }
    fun openTeleDrive(uploadPaths: List<String> = emptyList()) {
        if (serverListGuard(null, uploadPaths)) return
        if (uploadPaths.isEmpty()) { go(Screen.TeleDrive(com.filex.app.ui.teledrive.DriveRequest.Browse)); return }
        // Files on a server go to TeleDrive from a downloaded copy.
        fromServer(uploadPaths) { go(Screen.TeleDrive(com.filex.app.ui.teledrive.DriveRequest.UploadPaths(it))) }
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
    private fun locateMany(rawPaths: List<String>, total: Int) {
        val ctx = getApplication<Application>()
        // "/sdcard/x" and "/storage/emulated/0/x" are the same folder.
        val paths = rawPaths.map { if (it == "/sdcard" || it.startsWith("/sdcard/")) StorageRoots.internal + it.removePrefix("/sdcard") else it }.distinct()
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

    private fun realDir(path: String?): String {
        fun usable(p: String?) = p?.takeUnless { ArchivePaths.isInside(it) || RemotePaths.isInside(it) }
        // A file from a server: results are saved in Download on this phone (tools write files here, not on servers).
        if (path != null && RemotePaths.isInside(path)) return File(StorageRoots.internal, "Download").path
        return usable(path?.let { PathUtils.parent(it) }) ?: usable(activePane.path) ?: StorageRoots.internal
    }

    /** PDF tools, optionally pre-filled with the selected PDFs / images (copied out of archives if needed). */
    fun openPdfTools(paths: List<String> = emptyList()) {
        if (serverListGuard(null, paths)) return
        viewModelScope.launch(failed) {
            val fetched = fromServer(paths) ?: return@launch
            val local = fetched.mapNotNull { p -> if (withContext(Dispatchers.IO) { isDirectlyReadable(p) }) p else cacheCopy(p) }
            go(Screen.PdfTools(local, realDir(paths.firstOrNull())))
        }
    }

    fun openAsArchive(item: FileItem) {
        if (RemotePaths.isInside(item.path)) openServerArchive(_active.value, item)
        else activePane.navigate(ArchivePaths.root(item.path))
    }

    fun openEditor(path: String?) {
        // A new file is saved in the folder shown, also on a server (the editor writes through the file layer).
        val here = activePane.path.takeUnless { ArchivePaths.isInside(it) || RemotePaths.isServerList(it) }
        go(Screen.Editor(path, path?.let { PathUtils.parent(it) } ?: here ?: StorageRoots.internal))
    }

    /** A file shared/opened from another app ("Open with filex"): copied in, then shown in the right viewer. */
    /**
     * The file behind a content:// link, when the sending app exposes it and filex can read it.
     * [search]: when the link hides the path, look for a file with the same name and size (only for "Locate":
     * opening, editing or sending a look-alike would act on a different file than the one shared).
     */
    private fun realPath(ctx: Application, uri: android.net.Uri, search: Boolean = false): String? = runCatching {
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
        // A link's own "_data" or path can name anything, including filex's private files (cache, its own Android/data): never those.
        val distinct = candidates.distinct().filterNot { isPrivateIncoming(ctx, it) }
        distinct.firstOrNull { val f = java.io.File(it); f.isFile && f.canRead() }
            // App-private folders (Android/data): only when root (if turned on in settings) or Shizuku can confirm the file is there.
            ?: distinct.firstOrNull { p ->
                p.contains("/Android/data/") && (name == null || p.endsWith("/$name")) && helperAvailable() &&
                    runCatching { fs.stat(p) }.getOrNull()?.let { !it.isDirectory } == true
            }
            ?: if (search) findByNameAndSize(ctx, uri) else null
    }.getOrNull()

    /** Root (only when turned on in settings) or Shizuku can look inside Android/data. */
    private fun helperAvailable(): Boolean =
        (graph.rootEnabled && com.filex.app.core.apps.RootShell.available()) || com.filex.app.core.apps.RootShell.hasShizuku()

    /**
     * A path named by another app's link that filex must never open on its behalf: filex's private data, its whole
     * cache (shared copies, vault views) and its own Android/data|obb|media folders on any storage.
     */
    private fun isPrivateIncoming(ctx: Application, path: String): Boolean = Intents.isPrivateIncoming(ctx, path)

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
        // Without a size, a name alone could match any file.
        if (size < 0) return null
        val hiddenDirs = com.filex.app.core.trash.RecycleBin.HIDDEN_ROOT_DIRS
        val isLink = { f: java.io.File -> java.nio.file.Files.isSymbolicLink(f.toPath()) }
        val ok = { f: java.io.File ->
            f.isFile && !isLink(f) && f.canRead() && f.length() == size &&
                f.path.split('/').none { it in hiddenDirs } && !isPrivateIncoming(ctx, f.path) &&
                sameStart(ctx, uri, f) != false
        }
        runCatching {
            ctx.contentResolver.query(
                android.provider.MediaStore.Files.getContentUri("external"),
                arrayOf("_data"), "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(n), null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { p -> if (ok(java.io.File(p))) return p } }
        }
        // One time limit for the whole search, checked at every file (not only when entering a folder).
        val deadline = System.currentTimeMillis() + 6_000
        val inTime = { _: java.io.File -> System.currentTimeMillis() < deadline }
        val roots = listOf(
            "Android/media/com.whatsapp/WhatsApp/Media", "Android/media/com.whatsapp.w4b/WhatsApp Business/Media",
            "WhatsApp/Media", "Telegram", "Android/media/org.telegram.messenger", "Download", "Documents",
        ).map { java.io.File(StorageRoots.internal, it) }.filter { it.isDirectory && !isLink(it) }
        for (r in roots) {
            r.walkTopDown().maxDepth(4).onEnter { d -> !isLink(d) && d.name !in hiddenDirs }
                .takeWhile(inTime).firstOrNull { it.name == n && ok(it) }?.let { return it.path }
        }
        // Last resort: look through the rest of phone storage for that name and exact size (stops after a few seconds).
        if (size > 0) {
            val top = java.io.File(StorageRoots.internal)
            val found = top.walkTopDown().maxDepth(8)
                .onEnter { d -> !isLink(d) && d.name !in hiddenDirs && !(d.parentFile == top && (d.name == "Android" || d.name.startsWith("."))) }
                .takeWhile(inTime)
                .firstOrNull { it.name == n && ok(it) }
            if (found != null) return found.path
        }
        return null
    }

    /** Whether [f] starts with the same 64 KB the link gives; null when the link can't be read to compare. */
    private fun sameStart(ctx: Application, uri: android.net.Uri, f: java.io.File): Boolean? {
        fun head(i: java.io.InputStream): ByteArray {
            val buf = ByteArray(64 * 1024)
            var n = 0
            while (n < buf.size) { val r = i.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            return buf.copyOf(n)
        }
        val shared = runCatching { ctx.contentResolver.openInputStream(uri)?.use { head(it) } }.getOrNull() ?: return null
        val local = runCatching { f.inputStream().use { head(it) } }.getOrNull() ?: return false
        return shared.contentEquals(local)
    }


    /** Files shared into Media tools / PDF tools / Locate in folder from another app. */
    fun openShared(uris: List<android.net.Uri>, mode: SharedMode) {
        viewModelScope.launch(failed) {
            val ctx = getApplication<Application>()
            kotlinx.coroutines.withTimeoutOrNull(15_000) { restored.await() }
            val paths = withContext(Dispatchers.IO) {
                uris.filterNot { Intents.pointsToPrivate(ctx, it) }
                    .mapNotNull { u ->
                        if (mode == SharedMode.LOCATE) {
                            // A plain file:// link already says where the file is.
                            u.takeIf { it.scheme == "file" }?.path?.takeIf { !isPrivateIncoming(ctx, it) && File(it).exists() }
                                ?: realPath(ctx, u, search = true)
                        } else realPath(ctx, u) ?: copyIncoming(ctx, u)
                    }
            }
            if (paths.isEmpty()) {
                Intents.toast(ctx, if (mode == SharedMode.LOCATE) "filex couldn't find that file on your storage: the app didn't say where it is, and nothing with that name and size turned up. It may only exist inside the app; save it to your phone first, then try again" else "Couldn't read the shared file")
                return@launch
            }
            front(if (mode == SharedMode.LOCATE) Front.FILES else Front.PAGE)
            when (mode) {
                SharedMode.LOCATE -> locateMany(paths, total = uris.size)
                SharedMode.LOCALSEND -> go(Screen.LocalSend(paths))
                SharedMode.MEDIA -> go(Screen.MediaTools(paths))
                SharedMode.PDF -> {
                    val real = paths.firstOrNull { !it.startsWith(ctx.cacheDir.path) }
                    go(Screen.PdfTools(paths, real?.let { File(it).parent } ?: File(StorageRoots.internal, "Download").path))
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
        viewModelScope.launch(failed) {
            val ctx = getApplication<Application>()
            // Storage permission granted and startup restore done (a few ms normally).
            kotlinx.coroutines.withTimeoutOrNull(15_000) { restored.await() }
            if (Intents.pointsToPrivate(ctx, uri)) { Intents.toast(ctx, "Couldn't open that file"); return@launch }
            front(Front.PAGE)
            if (mode == IncomingMode.LOCATE) {
                val real = withContext(Dispatchers.IO) { realPath(ctx, uri, search = true) ?: uri.takeIf { it.scheme == "file" }?.path }
                if (real != null) { front(Front.FILES); locate(real); return@launch }
                Intents.toast(ctx, "That app didn't share where the file is stored — opening it instead")
            }
            var failure: String? = null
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
                    val dir = java.io.File(ctx.cacheDir, "incoming/" + System.nanoTime()).apply { mkdirs() }
                    val out = java.io.File(dir, named)
                    copyLimited(ctx, uri, out)
                    // Keep the incoming folder small: drop copies from earlier sessions.
                    java.io.File(ctx.cacheDir, "incoming").listFiles()?.filter { it != dir && System.currentTimeMillis() - it.lastModified() > 86_400_000 }
                        ?.forEach { it.deleteRecursively() }
                    out.path
                }.onFailure { failure = it.message }.getOrNull()
            }
            val item = path?.let { withContext(Dispatchers.IO) { fs.stat(it) } }
            when {
                item == null -> Intents.toast(ctx, "Couldn't open that file" + (failure?.let { ": $it" } ?: ""))
                mode == IncomingMode.EDIT -> openEditor(item.path)
                else -> openFile(item, fromOutside = true)
            }
        }
    }

    /** Whether [p] is a readable copy of something in the vault. */
    fun isVaultCopy(p: String) = com.filex.app.core.vault.Vault.isCopy(getApplication(), p)

    /** A file from the vault that filex can't show: another app would get a readable copy, so that's asked first. */
    private val _vaultExternal = MutableStateFlow<String?>(null)
    val vaultExternal: StateFlow<String?> = _vaultExternal.asStateFlow()
    fun answerVaultExternal(open: Boolean) {
        val p = _vaultExternal.value
        _vaultExternal.value = null
        if (open && p != null) openExternal(p)
    }

    /** An archive from the vault being looked into in the browser: the vault stays open until it's left. */
    private var vaultArchive: String? = null
    suspend fun awaitVaultArchiveLeft() {
        val a = vaultArchive ?: return
        vaultArchive = null
        fun inside() = panes.any { it.path.startsWith(a) }
        kotlinx.coroutines.withTimeoutOrNull(15_000) { while (!inside()) kotlinx.coroutines.delay(200) }
        while (inside()) kotlinx.coroutines.delay(1_000)
    }

    /**
     * [fromOutside]: opened from another app. Then a type filex can't show is revealed in its folder
     * (or reported) instead of being handed back to Android, which would reopen the chooser.
     */
    fun openFile(item: FileItem, siblings: List<FileItem> = listOf(item), fromOutside: Boolean = false) {
        val external: (String) -> Unit = { p ->
            if (isVaultCopy(p)) _vaultExternal.value = p
            else if (!fromOutside) openExternal(p)
            else if (!p.startsWith(getApplication<Application>().cacheDir.path)) { front(Front.FILES); locate(p) }
            else Intents.toast(getApplication(), "filex can't open this kind of file")
        }
        viewModelScope.launch(failed) {
            // No / unknown extension: look at the content so e.g. a PDF named "vscodes" isn't opened as text.
            val kind = FileTypes.kindOf(item).let { k ->
                if (k != FileKind.OTHER) k
                else withContext(Dispatchers.IO) { FileSniffer.kind(fs, item.path) }?.takeIf { it != FileKind.ARCHIVE } ?: k
            }
            when (kind) {
                FileKind.APK -> openInstaller(item.path)
                FileKind.ARCHIVE -> when {
                    RemotePaths.isInside(item.path) && ArchivePaths.isArchive(item.name) && !ApkBundle.isBundleName(item.name) -> {
                        front(Front.FILES)
                        openServerArchive(_active.value, item)
                    }
                    ApkBundle.isBundleName(item.name) -> openInstaller(item.path)
                    ArchivePaths.isArchive(item.name) && !ArchivePaths.isInside(item.path) -> {
                        if (isVaultCopy(item.path)) vaultArchive = item.path
                        // Opened from the vault, downloads, LocalSend…: show the browser, or "nothing happens".
                        front(Front.FILES)
                        activePane.navigate(ArchivePaths.root(item.path))
                    }
                    else -> external(item.path)
                }
                FileKind.TEXT, FileKind.CODE -> when (item.extension) {
                    "sh", "bash" -> if (ArchivePaths.isInside(item.path) || RemotePaths.isInside(item.path)) openEditor(item.path) else _scriptPrompt.value = item.path
                    "md", "markdown", "mdown", "mkd" -> go(Screen.Markdown(item.path))
                    "csv", "tsv" -> go(Screen.Table(item.path))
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
                    go(when (kind) {
                        FileKind.IMAGE -> Screen.Images(list, index)
                        FileKind.AUDIO -> Screen.Music(list, index)
                        else -> Screen.Media(list, index, video = true)
                    })
                }
                FileKind.DOCUMENT -> {
                    if (!com.filex.app.ui.viewer.DocumentFormats.supports(item.extension)) { external(item.path); return@launch }
                    val direct = withContext(Dispatchers.IO) { isDirectlyReadable(item.path) }
                    go(Screen.Document(if (direct) item.path else cacheCopy(item.path) ?: return@launch))
                }
                FileKind.PDF -> {
                    val direct = withContext(Dispatchers.IO) { isDirectlyReadable(item.path) }
                    val local = if (direct) item.path else cacheCopy(item.path) ?: return@launch
                    go(Screen.Pdf(local, realDir(item.path)))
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
    private suspend fun cacheCopy(path: String): String? = if (RemotePaths.isInside(path)) fromServer(listOf(path))?.first() else try {
        withContext(Dispatchers.IO) {
            // Copies made for earlier looks are dropped first (they only exist for viewing): a big video opened from
            // Android/data used to stay in cache until filex was restarted.
            // What's inside an archive from the vault is wiped with it.
            val openRoot = if (isVaultCopy(path)) File(graph.vault.viewDir(), "open") else File(getApplication<Application>().cacheDir, "open")
            com.filex.app.util.TempFiles.dropOlderThan(openRoot, 10 * 60_000L)
            com.filex.app.util.TempFiles.trim(openRoot, 800L * 1024 * 1024)
            val dir = File(openRoot, System.nanoTime().toString()).apply { mkdirs() }
            val out = File(dir, PathUtils.name(path))
            try {
                fs.openRead(path).use { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
            } catch (e: Throwable) {
                // No half-written copy left behind.
                dir.deleteRecursively(); throw e
            }
            out.path
        }
    } catch (e: Exception) {
        say(e.message ?: "Cannot open file")
        null
    }

    /** Hand the file to another app (copying it to cache first if they couldn't read it). */
    fun openExternal(path: String, chooser: Boolean = false) {
        viewModelScope.launch(failed) {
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
        val shown = p.copy(checking = true, error = null)
        _passwordPrompt.value = shown
        viewModelScope.launch(failed) {
            val ok = withContext(Dispatchers.IO) { runCatching { graph.archives.checkPassword(p.archive, password) }.getOrDefault(false) }
            // Cancelled meanwhile, or another archive's prompt is up now: this late answer must not touch it.
            if (_passwordPrompt.value !== shown) return@launch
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
            say("Archives are read-only — copy or extract files out instead")
            return true
        }
        return false
    }

    // ---------------------------------------------------------------- archives

    fun extract(item: FileItem, toOtherPane: Boolean, intoFolder: Boolean) =
        extractTo(item, if (toOtherPane) otherPane.path else activePane.path, intoFolder)

    /** Extracts into a folder the user picked, inside a sub-folder named after the archive. */
    fun extractTo(item: FileItem, dest: String, intoFolder: Boolean = true, deleteAfter: Boolean = false) {
        if (readOnlyGuard(dest) || serverListGuard(dest, listOf(item.path))) return
        val folder = if (intoFolder) archiveBaseName(item.name) else null
        viewModelScope.launch(failed) {
            // On a server: the archive reader needs the file on this phone, so it's downloaded first (with progress).
            val onServer = RemotePaths.isInside(item.path)
            val archive = if (onServer) fromServer(listOf(item.path))?.first() ?: return@launch else item.path
            var leftOut = 0
            val start = {
                // Listening starts before the task does, so its end can't be missed (a dismissed task used to count as "done").
                val watch = if (deleteAfter || onServer) TaskWatch() else null
                val id = operations.extract(ArchivePaths.root(archive), dest, folder)
                show(id)
                if (watch != null) viewModelScope.launch(failed) {
                    val (t, conflicted) = watch.await(id)
                    leftOut = withContext(Dispatchers.IO) { graph.archives.leftOut(archive) }
                    // "Delete the archive afterwards": only when everything came out without problems and nothing was skipped.
                    if (deleteAfter) when {
                        t.status !is TaskStatus.Done || t.errors.isNotEmpty() -> say("Kept ${item.name}: extraction didn't finish cleanly")
                        conflicted -> say("Kept ${item.name}: some files already existed there, so not everything may have come out")
                        leftOut > 0 -> say("Kept ${item.name}: $leftOut link${if (leftOut == 1) "" else "s"} in it can't be extracted here")
                        else -> {
                            val problem = withContext(Dispatchers.IO) { removeOriginal(item.path) }
                            panes.forEach { it.refresh() }
                            if (problem != null) say("Extracted, but couldn't delete ${item.name}: $problem")
                        }
                    }
                    // The downloaded copy has done its job.
                    if (onServer) withContext(Dispatchers.IO) { dropServerCopy(archive) }
                }
                Unit
            }
            val locked = withContext(Dispatchers.IO) { graph.archives.needsPassword(archive) }
            if (locked) askPassword(archive, onUnlocked = start, onCancel = { if (onServer) viewModelScope.launch(Dispatchers.IO) { dropServerCopy(archive) } }) else start()
        }
    }

    /** Deletes a copy [fromServer] made (its whole folder), and nothing else. */
    private fun dropServerCopy(path: String) {
        val root = File(getApplication<Application>().cacheDir, SERVER_CACHE).canonicalFile
        val dir = File(path).parentFile?.parentFile?.canonicalFile ?: return
        if (dir.parentFile == root) dir.deleteRecursively()
    }

    /**
     * Watches for the end of a task that is about to be started. Subscribes right away (before the task exists),
     * so even a task that ends at once is seen; also notes whether it ever stopped to ask about a name clash.
     */
    private inner class TaskWatch {
        private val ended = kotlinx.coroutines.channels.Channel<com.filex.app.core.ops.TaskState>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        private val conflicted: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private val jobs = listOf(
            viewModelScope.launch(failed, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { operations.finished.collect { ended.trySend(it) } },
            viewModelScope.launch(failed, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                operations.tasks.collect { l -> l.forEach { if (it.status is TaskStatus.Conflict) conflicted += it.id } }
            },
        )

        /** The final state of task [id], and whether it asked about an existing file (Skip / Overwrite) on the way. */
        suspend fun await(id: Long): Pair<com.filex.app.core.ops.TaskState, Boolean> = try {
            var t = ended.receive()
            while (t.id != id) t = ended.receive()
            t to (id in conflicted)
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    /** Removes a source after a clean extract / compress: into the recycle bin when it's on and allowed, else deleted. Returns a problem or null. */
    private fun removeOriginal(path: String): String? {
        if (RemotePaths.isInside(path)) return runCatching {
            fs.deleteSingle(path)
            if (fs.exists(path)) "it's still there" else null
        }.getOrElse { it.message ?: "delete failed" }
        val f = File(path)
        if (java.nio.file.Files.isSymbolicLink(f.toPath())) return "it's a link, kept"
        val bin = graph.recycleBin
        if (bin.canBin(path)) return if (bin.moveOne(path)) null else "couldn't move it to the recycle bin"
        return runCatching {
            fs.deleteSingle(path)
            if (fs.exists(path)) "it's still there" else null
        }.getOrElse { it.message ?: "delete failed" }
    }

    /** True when a folder holds a symbolic link somewhere inside (archives leave links out, so deleting the folder would lose them). */
    private fun containsSymlink(dir: File): Boolean {
        var found = false
        runCatching {
            java.nio.file.Files.walkFileTree(dir.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    if (attrs.isSymbolicLink) { found = true; return java.nio.file.FileVisitResult.TERMINATE }
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException) = java.nio.file.FileVisitResult.CONTINUE
            })
        }.onFailure { found = true }
        return found
    }

    fun compress(
        paths: List<String>, zipName: String, password: String?,
        level: com.filex.app.core.archive.ZipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT,
        storeCompressed: Boolean = true,
        sevenZ: Boolean = false,
    ) {
        val dir = activePane.path
        if (readOnlyGuard(dir) || serverListGuard(dir, paths)) return
        if (sevenZ && localOnlyGuard(dir, *paths.toTypedArray())) return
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
        val dir = o.outputDir ?: if (o.toOtherPane) otherPane.path else activePane.path
        if (readOnlyGuard(dir) || serverListGuard(dir, paths)) return
        // Only plain ZIP streams straight from and to a server; the other formats and split archives need files on this phone.
        val zipStream = o.format == com.filex.app.core.archive.ArchiveFormat.ZIP && o.splitBytes == 0L
        if (!zipStream && (paths + dir).any { RemotePaths.isInside(it) }) {
            say("With files on a server, pick ZIP (one file); other formats need the files on this phone")
            return
        }
        viewModelScope.launch(failed) { compressGroups(paths, o, dir) }
    }

    private suspend fun compressGroups(paths: List<String>, o: CompressOptions, dir: String) {
        val onServer = RemotePaths.isInside(dir)
        // One archive per item: names never clash (notes.txt + notes.pdf → notes.zip, notes (1).zip), and a dotfile keeps its whole name (.gitignore.zip).
        val reserved = HashSet<String>()
        val groups: List<Pair<List<String>, String>> =
            if (o.eachSeparately) paths.map { p ->
                val n = withContext(Dispatchers.IO) {
                    if (RemotePaths.isInside(p)) {
                        val isDir = runCatching { fs.stat(p)?.isDirectory }.getOrNull() == true
                        val nm = PathUtils.name(p)
                        if (isDir) nm else nm.substringBeforeLast('.').ifEmpty { nm }
                    } else File(p).let { if (it.isDirectory) it.name else it.nameWithoutExtension.ifEmpty { it.name } }
                }
                var candidate = "$n.${o.format.ext}"
                var i = 1
                val taken: (String) -> Boolean = { c ->
                    if (onServer) runCatching { fs.exists(PathUtils.join(dir, c)) }.getOrDefault(false) else File(dir, c).exists()
                }
                while (candidate.lowercase() in reserved || withContext(Dispatchers.IO) { taken(candidate) }) { candidate = "$n ($i).${o.format.ext}"; i++ }
                reserved += candidate.lowercase()
                listOf(p) to candidate
            } else listOf(paths to o.name)
        for ((sources, name) in groups) {
            val dest = File(PathUtils.join(dir, name))
            val watch = if (o.deleteAfter) TaskWatch() else null
            val id = when {
                o.format == com.filex.app.core.archive.ArchiveFormat.ZIP && o.splitBytes == 0L ->
                    operations.compress(sources, dest.path, o.password, o.level, true, o.zipEncryption)
                else -> operations.custom(com.filex.app.core.ops.OpKind.COMPRESS, name, dir) {
                    if (dest.exists()) throw FsException("\"$name\" already exists")
                    // An archive saved inside a folder being compressed would be deleted with it ("Delete the originals").
                    for (src in sources) if (com.filex.app.core.ops.SamePlace.inside(dest.path, src)) {
                        throw FsException("Can't save \"$name\" inside \"${File(src).name}\", which is being compressed. Choose another folder.")
                    }
                    val files = sources.map(::File)
                    requireReadable(files)
                    when (o.format) {
                        com.filex.app.core.archive.ArchiveFormat.ZIP ->
                            com.filex.app.core.archive.ArchiveWriter.splitZip(files, dest, o.password, o.level, o.splitBytes, this, o.zipEncryption)
                        com.filex.app.core.archive.ArchiveFormat.SEVEN_Z -> com.filex.app.core.archive.SevenZipWriter.write(files, dest, com.filex.app.core.archive.SevenZOptions(
                            level = o.levelValue, solid = o.solid, threads = o.threads, password = o.password?.takeIf { it.isNotEmpty() },
                            headerEncryption = o.headerEncryption, volumeBytes = o.splitBytes), this)
                        else -> com.filex.app.core.archive.ArchiveWriter.tar(files, dest, o.format, o.level, this, o.levelValue)
                    }
                    if (o.splitBytes > 0 && o.format != com.filex.app.core.archive.ArchiveFormat.ZIP && o.format != com.filex.app.core.archive.ArchiveFormat.SEVEN_Z && dest.length() > o.splitBytes) {
                        com.filex.app.core.archive.ArchiveWriter.splitFile(dest, o.splitBytes, this)
                    }
                    touched(dir)
                }
            }
            show(id)
            if (watch != null) viewModelScope.launch(failed) {
                val (t, conflicted) = watch.await(id)
                if (t.status is TaskStatus.Done && t.errors.isEmpty() && !conflicted) {
                    // On a server: deleted there, as its own task with progress. The ones on this phone go to the recycle bin as always.
                    val (remote, local) = sources.partition { RemotePaths.isInside(it) }
                    if (remote.isNotEmpty()) show(operations.delete(remote))
                    if (local.isEmpty()) return@launch
                    var links = 0
                    var failed = 0
                    var firstProblem: String? = null
                    withContext(Dispatchers.IO) {
                        local.forEach { p ->
                            val f = File(p)
                            // Links aren't stored in the archive: deleting them (or a folder holding them) would lose them.
                            if (java.nio.file.Files.isSymbolicLink(f.toPath()) || (f.isDirectory && containsSymlink(f))) { links++; return@forEach }
                            val problem = if (graph.recycleBin.canBin(p)) {
                                if (graph.recycleBin.moveOne(p)) null else "couldn't move ${f.name} to the recycle bin"
                            } else if (!com.filex.app.util.FileTrees.delete(f) || f.exists()) "couldn't delete ${f.name}" else null
                            if (problem != null) { failed++; if (firstProblem == null) firstProblem = problem }
                        }
                    }
                    panes.forEach { it.refresh() }
                    if (failed > 0) say("Couldn't delete $failed of ${local.size} originals ($firstProblem)")
                    if (links > 0) say("Kept $links original${if (links == 1) "" else "s"} that are or contain links (links aren't stored in archives)")
                } else say("Kept the originals: compressing didn't finish cleanly")
            }
        }
    }

    fun navigateActive(path: String) {
        // A folder on a server (a bookmark, a typed address): opened by the user, so it logs in when it has to.
        val server = RemotePaths.split(path)?.first
        if (server != null) connect(_active.value, server, target = path) else activePane.navigate(path)
    }

    /** "Jump to path": folders open, files are shown highlighted in their folder. */
    fun jumpTo(raw: String) {
        val typed = raw.trim()
        // "sftp://me@nas/home/me": a saved server with that address opens there; otherwise it can be added.
        com.filex.app.core.net.ServerUrl.parse(typed)?.let { u ->
            val match = graph.remoteStore.servers.value.firstOrNull { u.matches(it) }
            if (match == null) { go(Screen.Net(url = typed)); return }
            if (u.path.isEmpty() || u.path == "/") connect(_active.value, match.id)
            else navigateActive(RemotePaths.of(match.id, u.path))
            return
        }
        val path = raw.trim().removePrefix("file://").let { if (it == "/sdcard" || it.startsWith("/sdcard/")) StorageRoots.internal + it.removePrefix("/sdcard") else it }.trimEnd('/').ifEmpty { "/" }
        viewModelScope.launch(failed) {
            // Through the file layer: folders only root or Shizuku can see (Android/data…) are found too.
            val found = withContext(Dispatchers.IO) { runCatching { fs.stat(path) } }
            val st = found.getOrNull()
            val why = found.exceptionOrNull()
            when {
                // On a server that can't be reached right now: opened like a folder, which logs in again or says why not.
                why != null && RemotePaths.split(path) != null -> navigateActive(path)
                why != null -> say("Couldn't open $path: ${why.message ?: why.javaClass.simpleName}")
                st == null -> say("No such folder or file: $path")
                st.isDirectory -> navigateActive(path)
                else -> locate(path)
            }
        }
    }

    fun syncOtherToActive() = otherPane.navigate(activePane.path)

    // ---------------------------------------------------------------- simple ops (instant)

    fun createFolder(name: String) = if (readOnlyGuard(activePane.path) || serverListGuardNew()) Unit else quickOp("Folder created") {
        fs.mkdirs(PathUtils.join(activePane.path, name).also { requireAbsent(it) })
    }

    fun createFile(name: String) = if (readOnlyGuard(activePane.path) || serverListGuardNew()) Unit else quickOp("File created") {
        fs.createFile(PathUtils.join(activePane.path, name))
    }

    /** "New folder / file" in the list of servers: servers are added in their own screen. */
    private fun serverListGuardNew(): Boolean {
        if (!RemotePaths.isServerList(activePane.path)) return false
        say("Add servers in Tools → FTP & SFTP")
        return true
    }

    fun rename(item: FileItem, newName: String) = if (readOnlyGuard(item.path)) Unit else quickOp(null) {
        if (newName == item.name) return@quickOp
        // A saved server in the list: its name changes (nothing on the server does).
        if (RemotePaths.isServerRoot(item.path)) {
            val id = RemotePaths.split(item.path)?.first ?: return@quickOp
            graph.remoteStore.rename(id, newName)
            return@quickOp
        }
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
        viewModelScope.launch(failed) {
            try {
                withContext(Dispatchers.IO) { block() }
                success?.let { say(it) }
            } catch (e: FsException) {
                say(e.message ?: "Operation failed")
            } catch (e: Exception) {
                say("Error: ${e.message ?: e.javaClass.simpleName}")
            }
            panes.forEach { it.refresh() }
        }
    }

    // ---------------------------------------------------------------- long ops (OperationManager)

    /** Only what is selected and shown: hidden or filtered-out items are never acted on. */
    fun selectedPaths(): List<String> = activePane.state.value.selectedItems.map { it.path }

    fun transferToOther(move: Boolean) {
        transferTo(move, otherPane.path)
    }

    /** Copy / move the selection to [dest] (the folder shown in the confirm dialog, not wherever the other pane is now). */
    fun transferTo(move: Boolean, dest: String) {
        val paths = selectedPaths().ifEmpty { return }
        if (readOnlyGuard(dest) || (move && readOnlyGuard(*paths.toTypedArray())) || serverListGuard(dest, paths)) return
        activePane.clearSelection()
        show(if (move) operations.move(paths, dest) else operations.copy(paths, dest))
    }

    fun clipSelection(cut: Boolean) {
        val paths = selectedPaths().ifEmpty { return }
        if ((cut && readOnlyGuard(*paths.toTypedArray())) || serverListGuard(null, paths)) return
        _clip.value = Clip(paths, cut)
        activePane.clearSelection()
        say("${com.filex.app.util.Format.count(paths.size, "item")} ${if (cut) "cut" else "copied"} — open a folder and tap Paste")
    }

    fun clearClip() { _clip.value = null }

    fun paste() {
        val c = _clip.value ?: return
        val dest = activePane.path
        if (readOnlyGuard(dest) || (c.cut && readOnlyGuard(*c.paths.toTypedArray())) || serverListGuard(dest)) return
        viewModelScope.launch(failed) {
            // Items deleted, renamed or moved since they were copied are left out (and said so).
            val checked = withContext(Dispatchers.IO) { runCatching { c.paths.filter { p -> fs.exists(p) } } }
            // Not being able to look (the server is away) isn't the same as gone: what was copied stays ready to paste.
            val present = checked.getOrElse { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                say("Nothing pasted: ${e.message ?: "couldn't read the copied items"}. They're still ready to paste")
                return@launch
            }
            // A second tap on Paste while the first was still looking pastes nothing twice.
            if (!_clip.compareAndSet(c, null)) return@launch
            if (present.isEmpty()) { say("Nothing to paste: the copied items are gone"); return@launch }
            if (present.size < c.paths.size) say("${c.paths.size - present.size} of ${c.paths.size} copied items are gone; pasting the rest")
            show(if (c.cut) operations.move(present, dest) else operations.copy(present, dest))
        }
    }

    /** Deletes, or moves to the recycle bin when it's on (unless [permanent]). */
    fun delete(paths: List<String>, permanent: Boolean = false) {
        if (paths.isEmpty() || readOnlyGuard(*paths.toTypedArray())) return
        if (paths.any { RemotePaths.isServerRoot(it) || RemotePaths.isServerList(it) }) {
            say("To remove a saved server, open Tools → FTP & SFTP")
            return
        }
        panes.forEach { it.clearSelection() }
        val bin = graph.recycleBin
        val (binned, direct) = if (permanent) emptyList<String>() to paths else bin.split(paths)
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
        if (items.any { RemotePaths.isServerRoot(it.from) }) { say("Rename saved servers one at a time"); return }
        panes.forEach { it.clearSelection() }
        viewModelScope.launch(failed) {
            val (done, errors) = withContext(Dispatchers.IO) { com.filex.app.core.rename.BatchRename.run(items, fs = fs) }
            panes.forEach { it.refresh() }
            if (errors.isNotEmpty()) say("Renamed ${done.size}, ${errors.size} failed: ${errors.first()}")
            if (done.isNotEmpty()) _renamed.tryEmit(done)
        }
    }

    // ---- Tools menu (split, merge, encrypt, …). Results go next to the selected items; originals stay as they are.

    private fun toolTask(title: String, dir: String, body: suspend com.filex.app.core.ops.TaskContext.() -> Unit) {
        if (readOnlyGuard(dir)) return
        show(operations.custom(com.filex.app.core.ops.OpKind.TOOL, title, dir) { body(); touched(dir) })
    }

    fun splitFile(path: String, partBytes: Long) {
        if (localOnlyGuard(path)) return
        val f = File(path)
        toolTask("Split ${f.name}", f.parent ?: return) { com.filex.app.core.tools.FileTools.split(f, partBytes, f.parentFile!!, this) }
    }

    fun mergeFiles(paths: List<String>) {
        if (paths.isEmpty() || localOnlyGuard(*paths.toTypedArray())) return
        val dir = File(paths.first()).parentFile ?: return
        toolTask("Merge ${paths.size} parts", dir.path) { com.filex.app.core.tools.FileTools.merge(paths.map(::File), dir, this) }
    }

    fun encryptFiles(paths: List<String>, password: String, decrypt: Boolean) {
        if (paths.isEmpty() || localOnlyGuard(*paths.toTypedArray())) return
        val dir = File(paths.first()).parentFile ?: return
        val title = (if (decrypt) "Decrypt " else "Encrypt ") + if (paths.size == 1) File(paths.first()).name else "${paths.size} files"
        toolTask(title, dir.path) {
            val each = if (paths.size == 1) this else com.filex.app.core.tools.FileTools.OneOfMany(this)
            if (paths.size > 1) setTotals(paths.size, paths.sumOf { File(it).length() })
            paths.forEach { p ->
                val f = File(p)
                runCatching {
                    if (decrypt) com.filex.app.core.tools.FileTools.decrypt(f, password, f.parentFile!!, each)
                    else com.filex.app.core.tools.FileTools.encrypt(f, password, f.parentFile!!, each)
                }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; if (paths.size == 1) throw e else warn("${f.name}: ${e.message}") }
            }
        }
    }

    fun swapNames(a: String, b: String) = viewModelScope.launch(failed) {
        if (readOnlyGuard(a, b) || localOnlyGuard(a, b)) return@launch
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.swapNames(File(a), File(b)) } }
        panes.forEach { it.refresh() }
        say(r.exceptionOrNull()?.message ?: "Names swapped")
    }

    fun createSymlink(target: String, name: String) = viewModelScope.launch(failed) {
        val dir = activePane.path
        if (readOnlyGuard(dir) || localOnlyGuard(dir, target)) return@launch
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.symlink(File(target), File(dir), name, com.filex.app.core.apps.RootShell.privileged()) } }
        panes.forEach { it.refresh() }
        say(r.exceptionOrNull()?.message ?: "Link created")
    }

    fun exportFileList(paths: List<String>) = viewModelScope.launch(failed) {
        if (paths.isEmpty() || localOnlyGuard(*paths.toTypedArray())) return@launch
        val dir = File(paths.first()).parentFile ?: return@launch
        if (readOnlyGuard(dir.path)) return@launch
        panes.forEach { it.clearSelection() }
        val r = withContext(Dispatchers.IO) { runCatching { com.filex.app.core.tools.FileTools.exportList(paths.map(::File), dir) } }
        panes.forEach { it.refresh() }
        r.onSuccess { locate(it.path) }.onFailure { say(it.message ?: "Couldn't write the list") }
    }

    fun createShortcut(context: android.content.Context, path: String) {
        val f = File(path)
        val intent = android.content.Intent(context, com.filex.app.MainActivity::class.java)
            .setAction(android.content.Intent.ACTION_MAIN)
            .putExtra(EXTRA_SHORTCUT, path)
            // Signed: any app can start filex, only a shortcut filex made itself may open a file.
            .putExtra(com.filex.app.util.Shortcuts.EXTRA_SIG, com.filex.app.util.Shortcuts.sign(context, path))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(context, "path:" + path.hashCode())
            .setShortLabel(f.name.ifEmpty { "filex" })
            .setLongLabel(path)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(context, com.filex.app.R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        val ok = androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(context) &&
            androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(context, info, null)
        if (!ok) say("Your home screen doesn't accept shortcuts")
    }

    /**
     * A home-screen shortcut was tapped: folders open in the active pane, files open in their viewer.
     * Any app can send filex these extras, so a file only opens when [sig] proves filex made the shortcut;
     * otherwise it's only shown in its folder (nothing is opened, run or handed to another app), and filex's
     * own private files aren't even shown.
     */
    fun openShortcut(path: String, sig: String?) {
        viewModelScope.launch(failed) {
            // Wait for the saved folders to be restored, or they'd replace the shortcut's folder on a cold start.
            kotlinx.coroutines.withTimeoutOrNull(15_000) { restored.await() }
            val ctx = getApplication<Application>()
            val trusted = withContext(Dispatchers.IO) { runCatching { com.filex.app.util.Shortcuts.verify(ctx, path, sig) }.getOrDefault(false) }
            if (!trusted && withContext(Dispatchers.IO) { Intents.isPrivateIncoming(ctx, path) }) {
                say("Couldn't open that shortcut")
                return@launch
            }
            // Through the file layer: root, Android/data and archive shortcuts work too.
            val st = withContext(Dispatchers.IO) {
                // A server that can't be reached isn't the same as a file that's gone.
                runCatching { fs.stat(path) }.onFailure { e -> if (RemotePaths.isInside(path)) { say(e.message ?: "Couldn't connect"); return@withContext null to true } }.getOrNull() to false
            }.let { (found, said) -> if (said) return@launch else found }
            when {
                st == null -> say("\"${PathUtils.name(path)}\" no longer exists")
                st.isDirectory -> { front(Front.FILES); navigateActive(path) }
                trusted -> openFile(st)
                else -> {
                    front(Front.FILES)
                    locate(path)
                    say("Shown in its folder: tap it to open")
                }
            }
        }
    }

    fun undoRename(done: List<Pair<String, String>>) {
        viewModelScope.launch(failed) {
            val back = done.map { (now, before) -> com.filex.app.core.rename.RenamePreview(now, java.io.File(before).name, null) }
            val (restored, errors) = withContext(Dispatchers.IO) { com.filex.app.core.rename.BatchRename.run(back, fs = fs) }
            panes.forEach { it.refresh() }
            say(
                if (errors.isEmpty()) "Names restored (${restored.size})"
                else "Restored ${restored.size} of ${done.size}, ${errors.size} failed: ${errors.first()}"
            )
        }
    }

    val recycleBinEnabled: Boolean? get() = graph.recycleBin.enabled
    /** Whether [path] would go to the recycle bin on delete (Android/data, system or root folders can't). Reads the storage list: call off the main thread. */
    fun canBin(path: String): Boolean = graph.recycleBin.canBin(path)
    fun setRecycleBin(on: Boolean) { graph.recycleBin.enabled = on }

    fun cancelTask(id: Long) = operations.cancel(id)

    /**
     * The task whose progress dialog is on screen. Kept here (not in the screen) so a dialog sent to
     * the background stays there when the browser is rebuilt; tasks from other tools never pop up.
     */
    private fun show(id: Long) = operations.show(id)
    fun showTask(id: Long) = operations.show(id)
    /** The file browser has a window of its own open: a task's progress waits until it's closed. */
    private val window = androidx.compose.runtime.mutableStateOf(false)
    var windowOpen: Boolean
        get() = window.value
        set(v) { window.value = v }

    /** A shell script was tapped: ask Run or Edit. */
    private val _scriptPrompt = MutableStateFlow<String?>(null)
    val scriptPrompt: StateFlow<String?> = _scriptPrompt.asStateFlow()
    fun dismissScript() { _scriptPrompt.value = null }
    fun runScript(path: String, root: Boolean) {
        _scriptPrompt.value = null
        go(Screen.Terminal(PathUtils.parent(path), path, root))
    }

    fun openTaskFromNotification(id: Long, origin: String?) {
        // Over whatever is open: nothing has to make room for it.
        if (origin == com.filex.app.core.update.UpdateInstall.ORIGIN) { com.filex.app.ui.common.UpdateUi.open.value = true; return }
        front(Front.PAGE)
        when (origin) {
            "downloader" -> go(Screen.Downloader())
            "teledrive" -> go(Screen.TeleDrive(com.filex.app.ui.teledrive.DriveRequest.Browse))
            "media" -> go(Screen.MediaTools())
            "pdf" -> go(Screen.PdfTools(emptyList(), StorageRoots.internal))
            "vault" -> go(Screen.Vault())
            "analyzer" -> go(Screen.Cleaner)
            "localsend" -> go(Screen.LocalSend())
            else -> {
                front(Front.FILES)
                if (operations.tasks.value.any { it.id == id && it.isActive }) showTask(id) else say("That task has finished — see Tasks")
            }
        }
    }
    fun backgroundTask() = operations.show(null)
    fun answerConflict(id: Long, choice: ConflictChoice, all: Boolean) = operations.answerConflict(id, choice, all)

    // ---------------------------------------------------------------- settings

    private fun saveSetting(block: suspend (com.filex.app.data.SettingsRepository) -> Unit) {
        viewModelScope.launch(failed) { block(graph.settings) }
    }

    fun setDualPane(v: Boolean) = saveSetting { it.setDualPane(v) }
    fun setShowHidden(v: Boolean) = saveSetting { it.setShowHidden(v) }
    fun setFuzzySearch(v: Boolean) = saveSetting { it.setFuzzySearch(v) }
    fun setSort(v: SortOptions) = saveSetting { it.setSort(v) }
    fun setTheme(v: ThemeMode) = saveSetting { it.setTheme(v) }
    fun setPureBlack(v: Boolean) = saveSetting { it.setPureBlack(v) }
    fun setAnimations(v: Boolean) = saveSetting { it.setAnimations(v) }
    fun setOpeningAnimation(v: Boolean) = saveSetting { it.setOpeningAnimation(v) }
    fun setToolsLayout(v: com.filex.app.data.ToolsLayout) = saveSetting { it.setToolsLayout(v) }
    fun setGlass(v: Boolean) = saveSetting { it.setGlass(v) }
    fun setTrayStyle(v: com.filex.app.data.TrayStyle) = saveSetting { it.setTrayStyle(v) }
    fun setTopStyle(v: com.filex.app.data.TopStyle) = saveSetting { it.setTopStyle(v) }
    fun setDock(v: Boolean) = saveSetting { it.setDock(v) }
    fun setDockNames(v: Boolean) = saveSetting { it.setDockNames(v) }
    fun setDockActions(v: List<com.filex.app.data.DockAction>) = saveSetting { it.setDockActions(v) }
    fun setThemeButton(v: Boolean) = saveSetting { it.setThemeButton(v) }
    fun setAccent(id: String) = saveSetting { it.setColors(id, fromPhone = false, fromPicture = false) }
    fun setColorsFromPhone() = saveSetting { it.setColors(null, fromPhone = true, fromPicture = false) }
    fun setColorsFromPicture() = saveSetting { it.setColors(null, fromPhone = false, fromPicture = true) }
    fun setThumbnails(v: Boolean) = saveSetting { it.setThumbnails(v) }
    fun setConfirmDelete(v: Boolean) = saveSetting { it.setConfirmDelete(v) }
    fun setRememberFolders(v: Boolean) = saveSetting { it.setRememberFolders(v) }
    fun setWallpaperAlpha(v: Float) = saveSetting { it.setWallpaperAlpha(v) }

    /** Copies the picked picture into app storage (new name each time so it reloads) and uses it as the background. */
    fun setWallpaper(uri: android.net.Uri?) = viewModelScope.launch(failed) {
        val app = getApplication<Application>()
        val dir = File(app.filesDir, "wallpaper")
        val path = withContext(Dispatchers.IO) {
            if (uri == null) { dir.listFiles()?.forEach { it.delete() }; return@withContext "" }
            dir.mkdirs()
            val out = File(dir, "bg_${System.currentTimeMillis()}")
            // The old picture is removed only once the new copy is complete.
            runCatching { app.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }; out.path }
                .onSuccess { dir.listFiles()?.forEach { if (it != out) it.delete() } }
                .onFailure { out.delete() }
                .getOrNull()
        }
        if (path == null) { say("Couldn't read that picture; the background wasn't changed"); return@launch }
        graph.settings.setWallpaper(path)
    }

    /** Turning root on first asks the root manager; the setting only sticks if granted. */
    fun setRootEnabled(v: Boolean) {
        viewModelScope.launch(failed) {
            if (v) {
                val ok = withContext(Dispatchers.IO) { graph.root.isAvailable() }
                if (!ok) {
                    say("Root access was not granted")
                    return@launch
                }
                say("Root access enabled")
            }
            graph.rootEnabled = v
            graph.settings.setRootEnabled(v)
            refreshAll()
        }
    }
    fun toggleBookmark(path: String) = saveSetting { it.toggleBookmark(path) }
    /** From a menu or the dock. What it did is said: the folder itself looks the same afterwards. */
    fun bookmark(path: String) {
        val had = path in settings.value.bookmarks
        toggleBookmark(path)
        say(if (had) "Bookmark removed" else "Bookmarked: you'll find it in the side menu")
    }
}

/** Where copies of files from servers are kept in the cache (for viewers, other apps and tools). */
const val SERVER_CACHE = "server"

/** "photos.tar.gz" -> "photos", "a.zip" -> "a". */
fun archiveBaseName(name: String): String {
    val lower = name.lowercase()
    val double = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.lzma", ".tar.lz4", ".7z.001").firstOrNull { lower.endsWith(it) }
    return if (double != null) name.dropLast(double.length) else name.substringBeforeLast('.').ifEmpty { name }
}

/** How a file from another app should open (which "Open with" entry was chosen). */
enum class IncomingMode { OPEN, LOCATE, EDIT }

/** Which share target a file was sent to. */
enum class SharedMode { MEDIA, PDF, LOCATE, LOCALSEND }
