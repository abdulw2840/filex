package com.filex.app.ui.teledrive

import com.filex.app.ui.common.scrolls
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.ArrowDropDown
import com.filex.app.ui.common.wallpaper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.teledrive.DriveAuth
import com.filex.app.core.teledrive.DriveChat
import com.filex.app.core.teledrive.DriveFile
import com.filex.app.core.teledrive.DriveIndex
import com.filex.app.core.teledrive.DrivePaths
import com.filex.app.ui.browser.FileRow
import com.filex.app.ui.browser.NameDialog
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** What the screen was opened for. */
sealed interface DriveRequest {
    data object Browse : DriveRequest
    /** "Upload to TeleDrive" from the file browser: pick a folder, then upload these local paths. */
    data class UploadPaths(val paths: List<String>) : DriveRequest
    /** Shared into filex from another app. */
    data class UploadShared(val uris: List<Uri>, val text: String?, val subject: String?) : DriveRequest
}

@Composable
fun TeleDriveScreen(
    request: DriveRequest,
    onClose: () -> Unit,
    /** Opens a downloaded file in filex's viewers; null where that isn't possible (share screen). */
    onOpenLocal: ((String) -> Unit)? = null,
    /** Shows a local folder in the file browser. */
    onShowLocal: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val drive = graph.teleDrive
    LaunchedEffect(Unit) { drive.ensureStarted() }
    val auth by drive.auth.collectAsState()
    val ready = auth as? DriveAuth.Ready
    if (ready == null) {
        Scaffold(
            modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
            topBar = {
                TopAppBar(
                    title = { Text("TeleDrive") },
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                )
            },
        ) { pad ->
            BackHandler(onBack = onClose)
            Box(Modifier.padding(pad).fillMaxSize()) { SetupFlow(auth) }
        }
    } else {
        DriveBrowser(request, ready, onClose, onOpenLocal, onShowLocal)
    }
}

// ---------------------------------------------------------------------------------------- sign-in

@Composable
private fun SetupFlow(auth: DriveAuth) {
    val context = LocalContext.current
    val drive = (context.applicationContext as FilexApp).graph.teleDrive
    val scope = rememberCoroutineScope()
    var busy by remember(auth) { mutableStateOf(false) }
    var error by remember(auth) { mutableStateOf<String?>(null) }
    var input by remember(auth) { mutableStateOf("") }
    var input2 by remember(auth) { mutableStateOf("") }
    fun run(block: suspend () -> Unit) {
        busy = true; error = null
        scope.launch {
            try { block() } catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Something went wrong" }
            finally { busy = false }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(84.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.CloudQueue, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Text("TeleDrive", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "Use your Telegram account as free cloud storage. Files go to your Saved Messages (or a private channel you choose), up to 2 GB each.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        ElevatedCard(Modifier.fillMaxWidth().widthIn(max = 480.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (auth) {
                    DriveAuth.NeedsKeys -> {
                        StepTitle("1. Get your Telegram app keys")
                        Text(
                            "Telegram requires every app to have its own keys. It takes a minute:\n" +
                                "• Open my.telegram.org and sign in with your number\n" +
                                "• Tap \"API development tools\" and create an app (any name works)\n" +
                                "• Copy App api_id and App api_hash below",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(onClick = {
                            com.filex.app.util.Intents.start(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Open my.telegram.org") }
                        OutlinedTextField(input, { input = it.filter(Char::isDigit) }, label = { Text("api_id") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(input2, { input2 = it.trim() }, label = { Text("api_hash") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        val ok = input.toIntOrNull() != null && input2.length >= 16
                        Button(onClick = {
                            val id = input.toIntOrNull() ?: 0
                            if (id <= 0) error = "api_id must be a number above 0" else { error = null; drive.saveKeys(id, input2) }
                        }, enabled = ok, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
                    }
                    DriveAuth.Starting -> Row(verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(Modifier.size(40.dp)); Spacer(Modifier.width(12.dp)); Text("Connecting to Telegram…")
                    }
                    DriveAuth.WaitPhone -> {
                        StepTitle("2. Sign in to Telegram")
                        Text("Enter your phone number with the country code.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(input, { input = it.filter { c -> c.isDigit() || c == '+' || c == ' ' } }, label = { Text("Phone number") },
                            placeholder = { Text("+91 98765 43210") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                        Button(onClick = { run { drive.submitPhone(input.replace(" ", "")) } }, enabled = !busy && input.count(Char::isDigit) >= 7, modifier = Modifier.fillMaxWidth()) { Text("Send code") }
                    }
                    is DriveAuth.WaitCode -> {
                        StepTitle("3. Enter the code")
                        Text("Telegram sent a code ${auth.via} to ${auth.phone}.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(input, { input = it.filter(Char::isDigit).take(8) }, label = { Text("Code") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                        Button(onClick = { run { drive.submitCode(input) } }, enabled = !busy && input.length >= 4, modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { drive.startOver() }) { Text("Wrong number?") }
                            TextButton(onClick = { run { drive.resendCode() } }, enabled = !busy) { Text("Send again") }
                        }
                    }
                    is DriveAuth.WaitPassword -> {
                        StepTitle("Two-step verification")
                        Text("Your account has a cloud password." + if (auth.hint.isNotBlank()) " Hint: ${auth.hint}" else "", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(input, { input = it }, label = { Text("Password") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                        Button(onClick = { run { drive.submitPassword(input) } }, enabled = !busy && input.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                    }
                    DriveAuth.WaitEmail -> {
                        StepTitle("Email for sign-in codes")
                        Text("Telegram asks for an email address to send sign-in codes to.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(input, { input = it.trim() }, label = { Text("Email") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                        Button(onClick = { run { drive.submitEmail(input) } }, enabled = !busy && input.contains('@'), modifier = Modifier.fillMaxWidth()) { Text("Continue") }
                    }
                    is DriveAuth.WaitEmailCode -> {
                        StepTitle("Check your email")
                        Text("Enter the code sent to ${auth.pattern.ifBlank { "your email" }}.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(input, { input = it.trim() }, label = { Text("Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = { run { drive.submitEmailCode(input) } }, enabled = !busy && input.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Continue") }
                    }
                    is DriveAuth.Failed -> {
                        StepTitle("Couldn't connect")
                        Text(auth.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { drive.clearFailure() }, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
                        TextButton(onClick = { drive.reset() }) { Text("Enter different app keys") }
                    }
                    is DriveAuth.Ready -> Unit
                }
                if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Text(
            "Your session stays on this phone. filex talks only to Telegram — no other servers.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StepTitle(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

// ---------------------------------------------------------------------------------------- browser

private sealed interface DriveDialog {
    data object NewFolder : DriveDialog
    data object Upload : DriveDialog
    data object Storage : DriveDialog
    data object SignOut : DriveDialog
    data object Download : DriveDialog
    data object Move : DriveDialog
    data object Delete : DriveDialog
    data class RenameFile(val f: DriveFile) : DriveDialog
    data class RenameFolder(val path: String) : DriveDialog
    /** Some files exceed Telegram's per-file limit: say so before starting. */
    data class TooLarge(val paths: List<String>, val big: List<Pair<String, Long>>) : DriveDialog
}

@Composable
private fun DriveBrowser(
    request: DriveRequest,
    me: DriveAuth.Ready,
    onClose: () -> Unit,
    onOpenLocal: ((String) -> Unit)?,
    onShowLocal: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val drive = graph.teleDrive
    val tasks = graph.driveTasks
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val index by drive.index.collectAsState()
    val scanning by drive.scanning.collectAsState()
    val chat by drive.chat.collectAsState()
    var folder by rememberSaveable { mutableStateOf("/") }
    var selFiles by remember { mutableStateOf(setOf<Long>()) }
    var selFolders by remember { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf<DriveDialog?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    val selecting = selFiles.isNotEmpty() || selFolders.isNotEmpty()
    val uploading = request !is DriveRequest.Browse

    fun clearSel() { selFiles = emptySet(); selFolders = emptySet() }

    /** Uploads local paths, but first warns about files Telegram won't take. */
    fun uploadChecked(paths: List<String>, after: (Long) -> Unit) {
        if (preparing) return
        preparing = true
        scope.launch {
            try {
                val limit = drive.maxFileSize
                val (big, rest) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val b = paths.flatMap { p -> com.filex.app.util.FileTrees.walk(File(p)).filter { it.isFile && it.length() > limit }.map { it.name to it.length() }.take(20).toList() }
                    // Single files that are over the limit are left out of "Upload the rest".
                    b to paths.filter { p -> File(p).let { !(it.isFile && it.length() > limit) } }
                }
                if (big.isEmpty()) after(tasks.uploadPaths(paths, folder))
                else dialog = DriveDialog.TooLarge(rest, big)
            } finally { preparing = false }
        }
    }
    var afterUpload by remember { mutableStateOf<(Long) -> Unit>({}) }
    fun say(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }
    val showTask = com.filex.app.ui.common.LocalShowTask.current
    /** Task [id] has begun: its progress window, or [otherwise] where there is none. */
    fun began(id: Long, otherwise: () -> Unit = {}) { if (showTask != null) showTask(id) else otherwise() }

    val idx = index ?: DriveIndex()
    val (subfolders, files) = remember(idx, folder, filter) {
        val (d, f) = idx.list(folder)
        val q = filter?.trim().orEmpty()
        if (q.isEmpty()) d to f else d.filter { it.contains(q, true) } to f.filter { it.name.contains(q, true) }
    }
    // Forget selected items that a refresh removed.
    LaunchedEffect(index) {
        val cur = index ?: return@LaunchedEffect
        // The open folder is gone (deleted or renamed elsewhere): show the nearest one that's still there.
        while (folder != "/" && folder !in cur.folders) folder = DrivePaths.parent(folder) ?: "/"
        if (selFiles.any { it !in cur.files }) selFiles = selFiles.filter { it in cur.files }.toSet()
        if (selFolders.any { it !in cur.folders }) selFolders = selFolders.filter { it in cur.folders }.toSet()
    }
    // From the whole folder: a search typed while files are selected must not drop some of them without a word.
    val selectedFiles = remember(idx, selFiles) { selFiles.mapNotNull { idx.files[it] } }
    val selectedFolders = selFolders.toList()

    val goBack: () -> Unit = {
        when {
            selecting -> clearSel()
            filter != null -> filter = null
            folder != "/" -> folder = DrivePaths.parent(folder) ?: "/"
            else -> onClose()
        }
    }
    BackHandler(onBack = goBack)

    Scaffold(

        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text("${selFiles.size + selFolders.size} selected") },
                    navigationIcon = { IconButton(onClick = ::clearSel) { Icon(Icons.Rounded.Close, "Clear selection") } },
                    actions = {
                        IconButton(onClick = {
                            selFiles = files.map { it.messageId }.toSet()
                            selFolders = subfolders.map { DrivePaths.join(folder, it) }.toSet()
                        }) { Icon(Icons.Rounded.SelectAll, "Select all") }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(if (folder == "/") "TeleDrive" else DrivePaths.name(folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Tap to change where files are kept (Saved Messages or a channel).
                            Row(
                                Modifier.clip(RoundedCornerShape(8.dp)).clickable { dialog = DriveDialog.Storage },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${chat?.title ?: "…"} · ${me.name}",
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                                )
                                Icon(Icons.Rounded.ArrowDropDown, "Change location", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    },
                    navigationIcon = { IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    actions = {
                        IconButton(onClick = { filter = if (filter == null) "" else null }) { Icon(Icons.Rounded.Search, "Search this folder") }
                        IconButton(onClick = { dialog = DriveDialog.NewFolder }) { Icon(Icons.Rounded.CreateNewFolder, "New folder") }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Refresh") }, leadingIcon = { Icon(Icons.Rounded.Refresh, null) }, onClick = {
                                    menu = false
                                    if (!refreshing) scope.launch { refreshing = true; runCatching { drive.rescan() }.onFailure { say(it.message ?: "Couldn't refresh") }; refreshing = false }
                                })
                                DropdownMenuItem(text = { Text("Storage location…") }, leadingIcon = { Icon(Icons.Rounded.Storage, null) }, onClick = { menu = false; dialog = DriveDialog.Storage })
                                DropdownMenuItem(text = { Text("Sign out") }, leadingIcon = { Icon(Icons.Rounded.Logout, null) }, onClick = { menu = false; dialog = DriveDialog.SignOut })
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selecting && !uploading) {
                ExtendedFloatingActionButton(
                    onClick = { dialog = DriveDialog.Upload },
                    icon = { Icon(Icons.Rounded.CloudUpload, null) },
                    text = { Text("Upload") },
                )
            }
        },
        bottomBar = {
            when {
                selecting -> SelectionBar(
                    single = selFiles.size + selFolders.size == 1,
                    hasFiles = selectedFiles.isNotEmpty(),
                    onDownload = { dialog = DriveDialog.Download },
                    onShare = {
                        val out = File(context.cacheDir, "teledrive-share-out/${System.nanoTime()}").path
                        began(tasks.download(selectedFiles, emptyList(), out) { paths ->
                            // The task finishes on a background thread; sharing (and its toasts) must run on Main.
                            if (paths.isNotEmpty()) graph.appScope.launch(kotlinx.coroutines.Dispatchers.Main) { Intents.share(context, paths) }
                        })
                        clearSel()
                    },
                    onMove = { dialog = DriveDialog.Move },
                    onRename = {
                        dialog = selectedFiles.singleOrNull()?.let { DriveDialog.RenameFile(it) }
                            ?: selectedFolders.singleOrNull()?.let { DriveDialog.RenameFolder(it) }
                    },
                    onDelete = { dialog = DriveDialog.Delete },
                )
                uploading -> UploadHereBar(request, folder, preparing, onCancel = onClose) {
                    val toast = { android.widget.Toast.makeText(context, "Uploading to TeleDrive — progress is in the notification", android.widget.Toast.LENGTH_SHORT).show() }
                    when (request) {
                        is DriveRequest.UploadPaths -> {
                            afterUpload = { id -> began(id) { toast() }; onClose() }
                            uploadChecked(request.paths) { id -> began(id) { toast() }; onClose() }
                        }
                        is DriveRequest.UploadShared -> {
                            preparing = true
                            var id = 0L
                            id = tasks.uploadShared(request.uris, request.text, request.subject, folder) { scope.launch { began(id) { toast() }; onClose() } }
                        }
                        DriveRequest.Browse -> Unit
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            DriveCrumbs(folder) { folder = it; filter = null; clearSel() }
            filter?.let { q ->
                OutlinedTextField(
                    q, { filter = it }, singleLine = true, placeholder = { Text("Search this folder") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { IconButton(onClick = { filter = null }) { Icon(Icons.Rounded.Close, "Close search") } },
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            if (index == null || scanning != null) {
                // While pulling to refresh, the pull bubble is already spinning: don't add a second one.
                if (!refreshing) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
                Text(
                    if (index == null) "Reading your files from Telegram… ${scanning ?: 0}" else "Checking for changes…",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            com.filex.app.ui.common.FxPullToRefresh(
                isRefreshing = refreshing,
                onRefresh = { if (!refreshing) scope.launch { refreshing = true; runCatching { drive.rescan() }.onFailure { say(it.message ?: "Couldn't refresh") }; refreshing = false } },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (folder != "/") item(key = "..") {
                        Row(
                            Modifier.fillMaxWidth().clickable { folder = DrivePaths.parent(folder) ?: "/"; filter = null; clearSel() }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, "Up", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(16.dp)); Text("..")
                        }
                    }
                    items(subfolders, key = { "d:$it" }) { name ->
                        val path = DrivePaths.join(folder, name)
                        val count = remember(idx, path) { idx.list(path).let { it.first.size + it.second.size } }
                        FileRow(
                            item = FileItem(path, name, true, 0, 0, childCount = count),
                            selected = path in selFolders, compact = false, thumbnails = false,
                            onClick = {
                                if (selecting) selFolders = if (path in selFolders) selFolders - path else selFolders + path
                                else { folder = path; filter = null }
                            },
                            onLongClick = { selFolders = if (path in selFolders) selFolders - path else selFolders + path },
                        )
                    }
                    items(files, key = { "f:${it.messageId}" }) { f ->
                        FileRow(
                            item = FileItem("/teledrive${f.path}", f.name, false, f.size, f.date),
                            selected = f.messageId in selFiles, compact = false, thumbnails = false,
                            onClick = {
                                if (selecting) selFiles = if (f.messageId in selFiles) selFiles - f.messageId else selFiles + f.messageId
                                else if (onOpenLocal != null) {
                                    if (!opening) {
                                        opening = true
                                        scope.launch {
                                            try {
                                                // Cache checks and trimming touch the disk: keep them off the main thread.
                                                val id = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    tasks.fetchForViewing(f) { local -> scope.launch { onOpenLocal(local) } }
                                                }
                                                if (id != null) began(id) { say("Downloading ${f.name}…") }
                                            } catch (e: Exception) {
                                                if (e is CancellationException) throw e
                                                say(e.message ?: "Couldn't open ${f.name}")
                                            } finally { opening = false }
                                        }
                                    }
                                } else say("Open filex to view files")
                            },
                            onLongClick = { selFiles = if (f.messageId in selFiles) selFiles - f.messageId else selFiles + f.messageId },
                        )
                    }
                    if (index != null && subfolders.isEmpty() && files.isEmpty()) item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 64.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.CloudQueue, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (filter.isNullOrBlank()) (if (uploading) "Empty folder — upload here or open another" else "Nothing here yet. Tap Upload to add files.") else "No matches",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- dialogs
    when (val d = dialog) {
        null -> Unit
        DriveDialog.NewFolder -> NameDialog("New folder", "", "Create", { dialog = null }) { name ->
            dialog = null
            scope.launch { runCatching { drive.createFolder(folder, name) }.onSuccess { folder = it }.onFailure { say(it.message ?: "Couldn't create the folder") } }
        }
        DriveDialog.Upload -> FilePickerDialog(
            graph.fs, StorageRoots.internal, emptySet(), multiple = true, title = "Upload to ${if (folder == "/") "TeleDrive" else DrivePaths.name(folder)}",
            onDismiss = { dialog = null }, memoryKey = "teledrive-upload",
        ) { paths ->
            dialog = null
            if (paths.isNotEmpty()) {
                afterUpload = { id -> began(id) }
                uploadChecked(paths) { id -> began(id) }
            }
        }
        DriveDialog.Download -> FolderPickerDialog(
            graph.fs, File(StorageRoots.internal, "Download").path, { dialog = null }, memoryKey = "teledrive-download",
        ) { dest ->
            dialog = null
            began(tasks.download(selectedFiles, selectedFolders, dest) { saved ->
                scope.launch {
                    val r = snackbar.showSnackbar("Saved ${com.filex.app.util.Format.count(saved.size, "file")} to ${File(dest).name}", actionLabel = if (onShowLocal != null) "Show" else null, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) onShowLocal?.invoke(saved.singleOrNull() ?: dest)
                }
            })
            clearSel()
        }
        DriveDialog.Move -> DriveFolderPicker(idx, folder, "Move here", { dialog = null }) { target ->
            dialog = null
            began(tasks.move(selectedFiles, selectedFolders, target))
            clearSel()
        }
        is DriveDialog.RenameFile -> NameDialog("Rename", d.f.name, "Rename", { dialog = null }) { name ->
            dialog = null; clearSel()
            scope.launch { runCatching { drive.relocate(d.f, d.f.folder, name) }.onFailure { say(it.message ?: "Couldn't rename") } }
        }
        is DriveDialog.RenameFolder -> NameDialog("Rename folder", DrivePaths.name(d.path), "Rename", { dialog = null }) { name ->
            dialog = null; clearSel()
            began(tasks.renameFolder(d.path, name))
        }
        DriveDialog.Delete -> {
            val inside = selectedFolders.sumOf { idx.filesUnder(it).size }
            AlertDialog(
                onDismissRequest = { dialog = null },
                icon = { Icon(Icons.Rounded.DeleteForever, null) },
                title = { Text("Delete from Telegram?") },
                text = {
                    Text(
                        "${com.filex.app.util.Format.count(selectedFiles.size + inside, "file")}" + (if (selectedFolders.isNotEmpty()) " in ${com.filex.app.util.Format.count(selectedFolders.size, "folder")}" else "") +
                            " will be deleted from your Telegram storage. This can't be undone.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = { dialog = null; began(tasks.delete(selectedFiles, selectedFolders)); clearSel() }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        DriveDialog.Storage -> StorageDialog(chat, { dialog = null }) { c -> dialog = null; folder = "/"; drive.useChat(c) }
        is DriveDialog.TooLarge -> {
            val limitGb = if (me.premium) 4 else 2
            val all = d.paths.isEmpty()
            AlertDialog(
                onDismissRequest = { dialog = null },
                icon = { Icon(Icons.Rounded.Warning, null) },
                title = { Text("Too large for Telegram") },
                text = {
                    Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Telegram stores files up to $limitGb GB each${if (me.premium) "" else " (4 GB with Premium)"}. These will be skipped:")
                        d.big.forEach { (n, size) -> Text("• $n — ${Format.size(size)}", style = MaterialTheme.typography.bodySmall) }
                        Text(
                            "Tip: split it into parts smaller than the limit first, then upload the parts.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    if (!all) TextButton(onClick = { dialog = null; afterUpload(tasks.uploadPaths(d.paths, folder)) }) { Text("Upload the rest") }
                    else TextButton(onClick = { dialog = null }) { Text("OK") }
                },
                dismissButton = { if (!all) TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        DriveDialog.SignOut -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Sign out of Telegram?") },
            text = { Text("Your files stay in Telegram. This only removes the session from this phone.") },
            confirmButton = { TextButton(onClick = { dialog = null; drive.signOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DriveCrumbs(folder: String, onGo: (String) -> Unit) {
    val parts = remember(folder) {
        val out = mutableListOf("TeleDrive" to "/")
        var acc = ""
        DrivePaths.normalize(folder).split('/').filter { it.isNotEmpty() }.forEach { acc += "/$it"; out += it to acc }
        out
    }
    val cs = MaterialTheme.colorScheme
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(folder) { state.scrollToItem((parts.size - 1).coerceAtLeast(0)) }
    androidx.compose.foundation.lazy.LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().height(36.dp).background(cs.surfaceContainer).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(parts.size) { i ->
            val (label, path) = parts[i]
            val last = i == parts.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (last) cs.onSurface else cs.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onGo(path) }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                if (!last) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SelectionBar(
    single: Boolean,
    hasFiles: Boolean,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDownload) { Icon(Icons.Rounded.Download, "Download") }
            IconButton(onClick = onShare, enabled = hasFiles) { Icon(Icons.Rounded.Share, "Share") }
            IconButton(onClick = onMove) { Icon(Icons.Rounded.DriveFileMove, "Move") }
            IconButton(onClick = onRename, enabled = single) { Icon(Icons.Rounded.DriveFileRenameOutline, "Rename") }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "Delete") }
        }
    }
}

@Composable
private fun UploadHereBar(request: DriveRequest, folder: String, preparing: Boolean, onCancel: () -> Unit, onUpload: () -> Unit) {
    val count = when (request) {
        is DriveRequest.UploadPaths -> request.paths.size
        is DriveRequest.UploadShared -> request.uris.size.coerceAtLeast(if (request.text != null) 1 else 0)
        DriveRequest.Browse -> 0
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Upload $count item${if (count == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                Text("to ${if (folder == "/") "TeleDrive" else folder}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (preparing) {
                LoadingIndicator(Modifier.size(36.dp)); Spacer(Modifier.width(8.dp)); Text("Preparing…")
            } else {
                TextButton(onClick = onCancel) { Text("Cancel") }
                Button(onClick = onUpload, enabled = count > 0) { Text("Upload here") }
            }
        }
    }
}

/** Folder chooser inside TeleDrive (for Move). */
@Composable
private fun DriveFolderPicker(idx: DriveIndex, start: String, confirm: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var at by remember { mutableStateOf(start) }
    val drive = (LocalContext.current.applicationContext as FilexApp).graph.teleDrive
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val subs = remember(idx, at) { idx.list(at).first }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (at == "/") "TeleDrive" else DrivePaths.name(at), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                if (at != "/") item {
                    Row(Modifier.fillMaxWidth().clickable { at = DrivePaths.parent(at) ?: "/" }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ArrowUpward, null); Spacer(Modifier.width(12.dp)); Text("..")
                    }
                }
                items(subs) { name ->
                    Row(Modifier.fillMaxWidth().clickable { at = DrivePaths.join(at, name) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (subs.isEmpty()) item { Text("No folders here", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp)) }
                item {
                    TextButton(onClick = { naming = true }) { Icon(Icons.Rounded.CreateNewFolder, null); Spacer(Modifier.width(8.dp)); Text("New folder") }
                    failed?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(at) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (naming) NameDialog("New folder", "", "Create", { naming = false }) { name ->
        naming = false; failed = null
        scope.launch { runCatching { drive.createFolder(at, name) }.onSuccess { at = it }.onFailure { failed = it.message ?: "Couldn't create the folder" } }
    }
}

@Composable
private fun StorageDialog(current: DriveChat?, onDismiss: () -> Unit, onPick: (DriveChat) -> Unit) {
    val drive = (LocalContext.current.applicationContext as FilexApp).graph.teleDrive
    val scope = rememberCoroutineScope()
    var choices by remember { mutableStateOf<List<DriveChat>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { drive.storageChoices() }.onSuccess { choices = it }.onFailure { error = it.message } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Where to keep files") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Saved Messages is private to you. A private channel keeps TeleDrive separate from your notes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val list = choices
                when {
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                    list == null -> LoadingIndicator(Modifier.align(Alignment.CenterHorizontally))
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(list, key = { it.id }) { c ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(c) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = current?.id == c.id, onClick = { onPick(c) })
                                Icon(if (c.savedMessages) Icons.Rounded.Bookmark else Icons.Rounded.Campaign, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !creating, onClick = {
                creating = true
                scope.launch { runCatching { drive.createChannel("filex drive") }.onSuccess { onPick(it) }.onFailure { error = it.message }; creating = false }
            }) { Text("New private channel") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
