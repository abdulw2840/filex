package com.filex.app.ui.net

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.AlertDialog
import com.filex.app.ui.common.TopAppBar
import com.filex.app.ui.common.FloatingActions
import com.filex.app.ui.common.FloatingButton
import com.filex.app.ui.common.LocalTrayRoom
import com.filex.app.ui.common.MainButton
import com.filex.app.ui.common.MorphTab
import com.filex.app.ui.common.MorphTabs
import com.filex.app.ui.common.UnderTray
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.net.RemoteServer
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.net.SftpConnection
import com.filex.app.core.net.TrustAsk
import com.filex.app.core.net.UntrustedServerException
import com.filex.app.core.net.share.ShareConfig
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.HeroCard
import com.filex.app.ui.common.OptionButton
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.wallpaper
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * FTP & SFTP. Servers: saved FTP, FTPS and SFTP logins, opened in the browser like folders. Share this phone: FTP and
 * SFTP servers on this phone, so a computer or another phone on the same Wi-Fi can open its files.
 */
@Composable
fun NetScreen(page: com.filex.app.ui.Screen.Net, onClose: () -> Unit, onOpenServer: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val store = graph.remoteStore
    val servers by store.servers.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(if (page.share) 1 else 0) }
    // The server being added or edited (with its saved password, read off the main thread); null = the lists.
    var editing by remember { mutableStateOf(if (page.url != null && !page.done) Edit(null, page.url, scanned = page.scanned) else null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val connected by produceState(emptySet<String>()) {
        while (true) {
            value = withContext(Dispatchers.IO) { runCatching { graph.remoteFs.connected() }.getOrDefault(emptySet()) }
            delay(2_000)
        }
    }
    fun say(m: String) { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(m) } }

    val edit = editing
    if (edit != null) {
        ServerEditor(edit, onClose = { saved ->
            page.done = true
            editing = null
            if (saved != null) scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val r = snackbar.showSnackbar("Saved ${saved.title}", actionLabel = "Open", duration = SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) onOpenServer(saved.id)
            }
        })
        return
    }

    BackHandler(onBack = onClose)
    var removing by remember { mutableStateOf<RemoteServer?>(null) }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null) },
            title = { Text("Remove ${s.title}?") },
            text = { Text("Its saved login is deleted from this phone. Nothing on the server changes.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { withContext(Dispatchers.IO) { store.remove(s.id); graph.leaveServer(s.id); graph.settings.forgetServer(s.id) }; say("Removed ${s.title}") }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("FTP & SFTP", fontWeight = FontWeight.SemiBold) },
                actions = {
                    if (tab == 0 && servers.isNotEmpty()) IconButton(onClick = { editing = Edit(null, null, scan = true) }) { Icon(Icons.Rounded.QrCodeScanner, "Add a server from its QR code") }
                },
            )
        },
        floatingActionButton = {
            if (tab == 0 && servers.isNotEmpty()) MainButton(Icons.Rounded.Add, "Add server") { editing = Edit(null, null) }
        },
    ) { pad -> UnderTray(pad) { rest -> Column(Modifier.padding(rest).fillMaxSize()) {
        val sharing by graph.share.state.collectAsState()
        MorphTabs(
            listOf(
                MorphTab(0, Icons.Rounded.Dns, "Servers", if (servers.isEmpty()) "None yet" else "${servers.size} saved", "Servers"),
                MorphTab(1, Icons.Rounded.WifiTethering, "Share this phone", if (sharing.running) "On" else "Off", "Share"),
            ),
            tab, { tab = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), fill = true,
        )
        when (tab) {
            0 -> LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp + LocalTrayRoom.current),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (servers.isEmpty()) item("empty") {
                    HeroCard(
                        Icons.Rounded.Dns, "Your servers, like folders",
                        "Browse a computer, NAS, Raspberry Pi or web host. Copy, move, rename, delete and edit files there as on this phone.",
                    ) {
                        Text("SFTP (SSH), FTP and FTPS", style = MaterialTheme.typography.labelLarge)
                        Button(onClick = { editing = Edit(null, null) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add a server")
                        }
                        FilledTonalButton(onClick = { editing = Edit(null, null, scan = true) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("Scan another phone's code")
                        }
                    }
                }
                items(servers, key = { it.id }) { s ->
                    ServerRow(
                        s, connected = s.id in connected,
                        onOpen = { onOpenServer(s.id) },
                        onEdit = {
                            scope.launch {
                                val full = withContext(Dispatchers.IO) { store.get(s.id) }
                                if (full == null) say("This server isn't saved any more") else editing = Edit(full, null)
                            }
                        },
                        onDisconnect = {
                            scope.launch { withContext(Dispatchers.IO) { graph.leaveServer(s.id) }; say("Disconnected from ${s.title}") }
                        },
                        onCopy = { Intents.copyText(context, "address", s.baseUrl()); say("Address copied") },
                        onRemove = { removing = s },
                    )
                }
                if (servers.isNotEmpty()) item("hint") {
                    Text(
                        "Saved servers are also under Servers in the side menu. Passwords are kept encrypted on this phone and never leave it.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            else -> SharePage(Modifier.weight(1f).consumeWindowInsets(pad), ::say)
        }
    } } }
}

/** [server] null = a new one ([url]: an address to start from; [scanned]: read from a QR code elsewhere). [scan]: opens the scanner first. */
private class Edit(val server: RemoteServer?, val url: String?, val scan: Boolean = false, val scanned: Boolean = false)

@Composable
private fun ServerRow(
    s: RemoteServer, connected: Boolean, onOpen: () -> Unit, onEdit: () -> Unit, onDisconnect: () -> Unit,
    onCopy: () -> Unit, onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Surface(onClick = onOpen, shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(if (connected) cs.primary else cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Dns, null, tint = if (connected) cs.onPrimary else cs.onPrimaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.baseUrl(), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    s.protocol.label + if (connected) " · connected" else "",
                    style = MaterialTheme.typography.labelSmall, color = if (connected) cs.primary else cs.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Open") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, onClick = { menu = false; onEdit() })
                    if (connected) DropdownMenuItem(text = { Text("Disconnect") }, leadingIcon = { Icon(Icons.Rounded.LinkOff, null) }, onClick = { menu = false; onDisconnect() })
                    DropdownMenuItem(text = { Text("Copy address") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; onCopy() })
                    DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ add / edit

private sealed interface TestResult {
    data object Running : TestResult
    data class Ok(val home: String) : TestResult
    data class Failed(val message: String) : TestResult
    /** [address]: the one that was tested, the only one this identity can be trusted for. */
    data class Trust(val ask: TrustAsk, val address: String) : TestResult
}

private val encodings = listOf("UTF-8", "ISO-8859-1", "windows-1252", "windows-1251", "KOI8-R", "GBK", "Big5", "Shift_JIS", "EUC-KR", "ISO-8859-2", "windows-1250")

@Composable
private fun ServerEditor(edit: Edit, onClose: (saved: RemoteServer?) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val store = graph.remoteStore
    val initial = edit.server
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val ownId = remember { initial?.id ?: store.newId() }
    /** A saved server that a scanned code belongs to (it has the same key): updated on Save, unless that's switched off. */
    var match by remember { mutableStateOf<RemoteServer?>(null) }
    var updating by remember { mutableStateOf(false) }
    var codeName by remember { mutableStateOf("") }
    val base = initial ?: match.takeIf { updating }
    val id = base?.id ?: ownId
    var scanning by remember { mutableStateOf(edit.scan) }
    /** What the scanned code did to the form. */
    var note by remember { mutableStateOf<String?>(null) }

    var protocol by remember { mutableStateOf(initial?.protocol ?: RemoteProtocol.SFTP) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: RemoteProtocol.SFTP.defaultPort).toString()) }
    var user by remember { mutableStateOf(initial?.user ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var savePassword by remember { mutableStateOf(initial?.savePassword ?: true) }
    var anonymous by remember { mutableStateOf(initial?.anonymous ?: false) }
    var startPath by remember { mutableStateOf(initial?.startPath ?: "") }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var passive by remember { mutableStateOf(initial?.passive ?: true) }
    var encoding by remember { mutableStateOf(initial?.encoding ?: "UTF-8") }
    var trusted by remember { mutableStateOf(initial?.trusted) }
    // The address that identity was confirmed for: another address has to be confirmed on its own.
    fun address(p: RemoteProtocol, h: String, n: Int) = p.name + "|" + h.lowercase() + "|" + n
    var trustedFor by remember { mutableStateOf(initial?.let { address(it.protocol, it.host, it.port) }) }
    // The private key: the saved one (kept unless removed) or one picked now.
    var keyBytes by remember { mutableStateOf<ByteArray?>(null) }
    var keyName by remember { mutableStateOf(initial?.keyFile?.let { "Saved key" }) }
    var dropKey by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf(initial?.keyPassphrase ?: "") }
    var keyError by remember { mutableStateOf<String?>(null) }
    var showPassword by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<TestResult?>(null) }
    var tried by remember { mutableStateOf(false) }
    var discardAsk by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    /** Fills the form from an address (pasted into the address field, or handed over). */
    fun fill(u: ServerUrl) {
        protocol = u.protocol; host = u.host; port = u.port.toString()
        if (u.user.isNotEmpty()) { user = u.user; anonymous = u.protocol.isFtp && u.user.equals("anonymous", true) }
        if (u.password.isNotEmpty()) password = u.password
        if (u.path.isNotEmpty() && u.path != "/") startPath = u.path
    }

    fun setProtocol(p: RemoteProtocol) {
        // The port follows the kind of server, unless one of its own was typed.
        if (port.isBlank() || port.toIntOrNull() == protocol.defaultPort) port = p.defaultPort.toString()
        protocol = p
        test = null
    }

    val isFtp = protocol.isFtp
    val guest = isFtp && anonymous
    val portNo = port.toIntOrNull()
    val hostError = when {
        host.isBlank() -> "Enter the server's address"
        host.any { it.isWhitespace() || it == '/' } -> "Only the address here (for example 192.168.1.20 or nas.local)"
        else -> null
    }
    val portError = if (portNo == null || portNo !in 1..65535) "1 to 65535" else null
    val userError = if (!guest && user.isBlank()) "Enter the user name" else null
    val valid = hostError == null && portError == null && userError == null

    fun build(): RemoteServer {
        val h = host.trim().removePrefix("[").removeSuffix("]")
        return RemoteServer(
            id = id, name = name.trim(), protocol = protocol, host = h, port = portNo ?: protocol.defaultPort,
            user = if (guest) "" else user.trim(), password = if (guest) "" else password, savePassword = savePassword,
            anonymous = guest, keyFile = if (protocol == RemoteProtocol.SFTP && !dropKey) base?.keyFile else null,
            keyPassphrase = if (protocol == RemoteProtocol.SFTP) passphrase else "", startPath = startPath.trim(),
            passive = passive, encoding = encoding,
            trusted = trusted?.takeIf { trustedFor == address(protocol, h, portNo ?: protocol.defaultPort) },
        )
    }

    fun key(s: RemoteServer): ByteArray? = if (s.protocol != RemoteProtocol.SFTP) null
        else keyBytes ?: runCatching { store.key(s) }.getOrNull()

    fun runTest() {
        tried = true
        if (!valid) return
        val s = build()
        // What's tested: a result that comes after one of these was changed says nothing about the form any more.
        fun fields() = listOf(protocol, host, port, user, password, anonymous)
        val at = fields()
        testing?.cancel()
        test = TestResult.Running
        testing = scope.launch {
            val k = withContext(Dispatchers.IO) { key(s) }
            if (!guest && s.password.isEmpty() && k == null) { test = TestResult.Failed("Enter the password (or choose a key) to test the login"); return@launch }
            val r = withContext(Dispatchers.IO) { runCatching { graph.remoteFs.test(s, s.password, k) } }
            if (fields() != at) { if (test == TestResult.Running) test = null; return@launch }
            test = r.fold(
                onSuccess = { TestResult.Ok(it) },
                onFailure = { e ->
                    if (e is UntrustedServerException) TestResult.Trust(e.ask, address(s.protocol, s.host, s.port))
                    else TestResult.Failed(e.message ?: "Couldn't connect")
                },
            )
        }
    }

    /** Saves into the entry the scanned code belongs to, or as a server of its own. */
    fun update(known: RemoteServer, on: Boolean) {
        updating = on
        keyName = if (on && known.keyFile != null) "Saved key" else null
        passphrase = ""
        if (!on) { name = codeName; startPath = ""; return }
        name = known.name; startPath = known.startPath; savePassword = known.savePassword
        passive = known.passive; encoding = known.encoding
        // What the code doesn't have stays as it was saved. Only ever sent to a server that proves it has the trusted key.
        scope.launch {
            val full = withContext(Dispatchers.IO) { runCatching { store.get(known.id) }.getOrNull() } ?: return@launch
            if (match?.id != known.id || !updating) return@launch
            if (passphrase.isEmpty()) passphrase = full.keyPassphrase
            if (user.isEmpty()) user = full.user
            if (password.isEmpty() && user == full.user) password = full.password
        }
    }

    /**
     * The code of a shared phone (or any sftp:// / ftp:// address): fills the form in. Nothing is connected to until the
     * user has seen the address and taps Test or Save. Says what's wrong with the code otherwise.
     */
    fun scanned(text: String): String? {
        if (!ServerUrl.looksLikeOne(text)) return "That code isn't a server's address. On the other phone, open FTP & SFTP → Share this phone"
        val u = ServerUrl.parse(text) ?: return "The address in that code can't be read"
        val here = address(u.protocol, u.host, u.port)
        // The same phone at a new address (routers hand them out anew): its saved entry can be updated instead of doubled.
        val known = if (initial != null || u.key.isEmpty()) null else store.servers.value
            .filter { it.trusted == u.key && it.protocol == u.protocol }.let { l -> l.firstOrNull { it.user == u.user } ?: l.firstOrNull() }
        // Editing a saved server: is the code still about that one?
        val same = initial != null && (address(initial.protocol, initial.host, initial.port) == here || (u.key.isNotEmpty() && u.key == initial.trusted))
        // Only what the code says counts: nothing left over from another server, least of all its login or private key.
        testing?.cancel(); test = null
        user = ""; password = ""; anonymous = false; startPath = if (same) initial.startPath else ""
        keyBytes = null; keyError = null
        dropKey = !same && initial?.keyFile != null
        keyName = if (same && initial.keyFile != null) "Saved key" else null
        passphrase = if (same) initial.keyPassphrase else ""
        if (initial == null) { passive = true; encoding = "UTF-8" }
        fill(u)
        codeName = u.name
        if (same && user.isEmpty()) user = initial.user
        if (same && password.isEmpty() && user == initial.user) password = initial.password
        if (initial == null || name.isBlank()) name = u.name
        // The key was read off that phone's own screen, so it needn't be compared by hand. One already trusted for this
        // very address is never replaced quietly: if it differs, connecting asks.
        val differs = trusted != null && trustedFor == here && u.key.isNotEmpty() && trusted != u.key
        if (!differs && (u.key.isNotEmpty() || trustedFor != here)) { trusted = u.key.ifEmpty { null }; trustedFor = here }
        match = known
        updating = false
        if (known != null) update(known, true)
        note = when {
            differs -> "Filled in from the code. Its key isn't the one you trusted for this address before, so filex asks you when it connects."
            password.isEmpty() && known == null && !anonymous -> "Filled in from the code. It has no password in it, so type that yourself."
            else -> "Filled in from the code. Check the address, then tap Test or Save."
        }
        scanning = false
        return null
    }
    // Handed over: a code read in the QR studio counts like one scanned here.
    LaunchedEffect(Unit) { edit.url?.let { u -> if (edit.scanned) scanned(u)?.let { note = it } else ServerUrl.parse(u)?.let(::fill) } }

    if (scanning) {
        // The form's fields stay as they are behind it.
        com.filex.app.ui.qr.QrScanner(
            title = "Scan QR code",
            hint = "Point the camera at the code on the other phone: FTP & SFTP → Share this phone",
            // Opened straight from the list: back goes there again.
            onClose = { if (edit.scan && host.isBlank()) onClose(null) else scanning = false },
            accept = ::scanned,
        )
        return
    }

    // Back with unsaved changes asks first.
    val close: () -> Unit = {
        val b = build()
        val changed = keyBytes != null || dropKey ||
            if (initial == null) b.host.isNotEmpty() || b.user.isNotEmpty() || b.password.isNotEmpty() else b != initial
        if (changed) discardAsk = true else onClose(null)
    }
    BackHandler(onBack = close)
    if (discardAsk) AlertDialog(
        onDismissRequest = { discardAsk = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = { discardAsk = false; onClose(null) }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discardAsk = false }) { Text("Keep editing") } },
    )

    if (picking) com.filex.app.ui.common.FilePickerDialog(
        graph.fs, StorageRoots.internal, emptySet(), multiple = false, title = "Choose the private key",
        onDismiss = { picking = false }, memoryKey = "sftp-key",
    ) { picked ->
        picking = false
        val path = picked.firstOrNull() ?: return@FilePickerDialog
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val st = graph.fs.stat(path) ?: error("The file is gone")
                    if (st.size > 64 * 1024) error("That's too big to be a private key")
                    val bytes = graph.fs.openRead(path).use { it.readBytes() }
                    // Checked now, so a wrong file is said here and not at the first connection.
                    graph.remoteFs // sets up the SSH library
                    val problem = runCatching { SftpConnection.loadKey(bytes, "") }.exceptionOrNull()?.message
                    if (problem != null && !problem.contains("passphrase", true)) error(problem)
                    bytes to (problem != null)
                }
            }
            r.onSuccess { (bytes, locked) ->
                keyBytes = bytes; keyName = PathUtils.name(path); dropKey = false; keyError = null; test = null
                if (locked && passphrase.isEmpty()) keyError = "This key is protected: enter its passphrase below"
            }.onFailure { keyError = it.message ?: "Couldn't read that file" }
        }
    }

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text(if (initial == null) "Add server" else "Edit server", fontWeight = FontWeight.SemiBold) },
            )
        },
        bottomBar = {
            // Lifted above the keyboard; the test result sits here, always in view.
            FloatingActions(above = {
                com.filex.app.ui.theme.Unfold(test != null) { TestCard(test, startPath, onRefuse = { test = null }, onTrust = { r ->
                    trusted = r.ask.fingerprint
                    trustedFor = r.address
                    runTest()
                }) }
            }) {
                FloatingButton("Test", Modifier.weight(1f), Icons.Rounded.NetworkCheck, enabled = test != TestResult.Running, onClick = ::runTest)
                FloatingButton(if (initial == null && updating) "Update" else "Save", Modifier.weight(1.6f), Icons.Rounded.Check, main = true) {
                    tried = true
                    if (valid) {
                        val s = build()
                        scope.launch {
                            val err = withContext(Dispatchers.IO) { runCatching { store.save(s, keyBytes, dropKey && keyBytes == null) }.exceptionOrNull() }
                            if (err == null) onClose(s) else test = TestResult.Failed(err.message ?: "Couldn't save")
                        }
                    }
                }
            }
        },
    ) { pad ->
        // A plain scrolling column (not a lazy list): a field being typed in is never dropped when the keyboard
        // opens, and the focused field is scrolled into view by itself.
        UnderTray(pad) { rest -> Column(
            Modifier.padding(rest).fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp + LocalTrayRoom.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(onClick = { scanning = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(10.dp)); Text("Scan QR code")
            }
            note?.let { Text(it, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = cs.primary) }
            match?.let { m ->
                FxCard("Saved before") {
                    FxSwitchRow(
                        "Update \"${m.title}\"",
                        if (updating) "It has the same key. Its address and login are replaced when you save." else "Off: saved as another server, \"${m.title}\" stays as it is.",
                        updating,
                    ) { update(m, it); test = null }
                }
            }
            FxCard("Server") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val kinds = listOf("SFTP" to RemoteProtocol.SFTP, "FTP" to RemoteProtocol.FTP, "FTPS" to RemoteProtocol.FTPS)
                    kinds.forEachIndexed { i, (label, p) ->
                        val on = if (p == RemoteProtocol.FTPS) protocol.isTls else protocol == p
                        SegmentedButton(
                            selected = on, onClick = { if (!on) setProtocol(p) },
                            shape = SegmentedButtonDefaults.itemShape(i, kinds.size),
                        ) { Text(label) }
                    }
                }
                com.filex.app.ui.theme.Unfold(protocol.isTls) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("TLS", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        FilterChip(protocol == RemoteProtocol.FTPS, { setProtocol(RemoteProtocol.FTPS) }, label = { Text("Explicit · 21") })
                        FilterChip(protocol == RemoteProtocol.FTPS_IMPLICIT, { setProtocol(RemoteProtocol.FTPS_IMPLICIT) }, label = { Text("Implicit · 990") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        host,
                        { v ->
                            // A whole address pasted in (sftp://me@nas:2222/home) fills the form.
                            val u = if (ServerUrl.looksLikeOne(v)) ServerUrl.parse(v) else null
                            if (u != null) fill(u) else host = v.filterNot { it.isWhitespace() }
                            test = null
                        },
                        label = { Text("Address") }, placeholder = { Text("192.168.1.20") }, singleLine = true,
                        isError = tried && hostError != null, supportingText = if (tried && hostError != null) ({ Text(hostError) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        port, { v -> port = v.filter { it.isDigit() }.take(5); test = null }, label = { Text("Port") }, singleLine = true,
                        isError = portError != null, supportingText = if (portError != null) ({ Text(portError) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.width(92.dp),
                    )
                }
                Text(
                    if (protocol == RemoteProtocol.FTP) "Plain FTP sends the password and files unencrypted: use it only on a network you trust."
                    else "Tip: paste a whole address like sftp://me@nas.local/home/me",
                    style = MaterialTheme.typography.bodySmall, color = if (protocol == RemoteProtocol.FTP) cs.error else cs.onSurfaceVariant,
                )
            }
            FxCard("Login") {
                if (isFtp) FxSwitchRow("Log in as a guest", "Anonymous, for public servers", anonymous) { anonymous = it; test = null }
                com.filex.app.ui.theme.Unfold(!guest) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            user, { user = it.filterNot { c -> c == '\n' || c == '\r' }; test = null }, label = { Text("User name") }, singleLine = true,
                            isError = tried && userError != null, supportingText = if (tried && userError != null) ({ Text(userError) }) else null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            password, { password = it; test = null }, label = { Text(if (protocol == RemoteProtocol.SFTP) "Password (optional with a key)" else "Password") }, singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide" else "Show")
                                }
                            },
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        FxSwitchRow("Remember the password", if (savePassword) "Kept encrypted on this phone" else "Asked each time", savePassword) { savePassword = it }
                    }
                }
                if (protocol == RemoteProtocol.SFTP) {
                    HorizontalDivider()
                    val shownKey = if (dropKey) null else keyName
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, null, tint = if (shownKey != null) cs.primary else cs.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("SSH key", style = MaterialTheme.typography.bodyLarge)
                            Text(shownKey ?: "None (OpenSSH or PEM: RSA, ECDSA, Ed25519)", style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                        if (shownKey != null) TextButton(onClick = { dropKey = true; keyBytes = null; keyName = null; keyError = null; test = null }) { Text("Remove") }
                        FilledTonalButton(onClick = { picking = true }) { Text(if (shownKey == null) "Choose" else "Change") }
                    }
                    keyError?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                    com.filex.app.ui.theme.Unfold(shownKey != null) {
                        OutlinedTextField(
                            passphrase, { passphrase = it; keyError = null; test = null }, label = { Text("Key passphrase (if it has one)") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            FxCard {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { advanced = !advanced }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("More options", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = cs.primary)
                        Text(
                            listOfNotNull(name.trim().ifEmpty { null }, startPath.ifEmpty { null }, if (isFtp && !passive) "active mode" else null, if (isFtp && encoding != "UTF-8") encoding else null)
                                .joinToString(" · ").ifEmpty { "Name, start folder" + if (isFtp) ", mode, encoding" else ", trusted key" },
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (advanced) "Hide" else "Show")
                }
                com.filex.app.ui.theme.Unfold(advanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            name, { name = it }, label = { Text("Name (optional)") }, placeholder = { Text(host.ifBlank { "My NAS" }) }, singleLine = true,
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            startPath, { startPath = it.filterNot { c -> c == '\n' || c == '\r' } }, label = { Text("Open in folder (optional)") }, placeholder = { Text("The server's home folder") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        if (isFtp) {
                            FxSwitchRow("Passive mode", "Works through routers. Turn off only if the server needs active mode.", passive) { passive = it; test = null }
                            var open by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Names: $encoding", Modifier.weight(1f)); Icon(Icons.Rounded.ArrowDropDown, null)
                                }
                                DropdownMenu(open, { open = false }) {
                                    encodings.forEach { e -> DropdownMenuItem(text = { Text(e) }, onClick = { open = false; encoding = e; test = null }) }
                                }
                            }
                        }
                        val t = trusted
                        FxLabel(if (protocol == RemoteProtocol.SFTP) "Trusted host key" else "Trusted certificate")
                        if (t == null) Text(
                            if (isFtp && !protocol.isTls) "Plain FTP has no identity to check." else "None yet: filex asks you to confirm it on the first connection.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        ) else Row(verticalAlignment = Alignment.CenterVertically) {
                            SelectionContainer(Modifier.weight(1f)) { Text(t, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                            TextButton(onClick = { trusted = null; test = null }) { Text("Forget") }
                        }
                    }
                }
            }
        } }
    }
}

@Composable
private fun TestCard(shown: TestResult?, startPath: String, onRefuse: () -> Unit, onTrust: (TestResult.Trust) -> Unit) {
    val cs = MaterialTheme.colorScheme
    // Keeps the last result while the card slides away.
    var test by remember { mutableStateOf(shown) }
    if (shown != null) test = shown
    when (val r = test) {
        TestResult.Running -> Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(32.dp)); Spacer(Modifier.width(12.dp)); Text("Connecting…")
            }
        }
        is TestResult.Ok -> Surface(shape = RoundedCornerShape(20.dp), color = cs.tertiaryContainer, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = cs.onTertiaryContainer); Spacer(Modifier.width(12.dp))
                Text("Connected. It opens in ${startPath.ifBlank { r.home }}.", color = cs.onTertiaryContainer)
            }
        }
        is TestResult.Failed -> Surface(shape = RoundedCornerShape(20.dp), color = cs.errorContainer, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = cs.onErrorContainer); Spacer(Modifier.width(12.dp))
                Text(r.message, Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()), color = cs.onErrorContainer)
            }
        }
        is TestResult.Trust -> Surface(shape = RoundedCornerShape(20.dp), color = if (r.ask.changed) cs.errorContainer else cs.secondaryContainer, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            // Scrolls on its own: with the keyboard open or big text it must not push the buttons off the screen.
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val what = if (r.ask.kind == TrustAsk.Kind.HOST_KEY) "key" else "certificate"
                Text(
                    if (r.ask.changed) "The server shows a different $what than the one trusted before. Continue only if you know why."
                    else "Compare the server's $what with the one it shows, then trust it:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                r.ask.before?.let {
                    Text("Trusted until now", style = MaterialTheme.typography.labelMedium)
                    SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    Text("Shown now", style = MaterialTheme.typography.labelMedium)
                }
                SelectionContainer { Text(r.ask.fingerprint, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                if (r.ask.detail.isNotBlank()) Text(r.ask.detail, style = MaterialTheme.typography.labelSmall)
                // When it changed, the safe answer is the one that stands out.
                if (r.ask.changed) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRefuse) { Text("Don't trust it") }
                    TextButton(onClick = { onTrust(r) }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = cs.onErrorContainer)) { Text("Trust the new $what") }
                } else Button(onClick = { onTrust(r) }) { Text("Trust and test again") }
            }
        }
        null -> Unit
    }
}

// ------------------------------------------------------------------------------------------------ share this phone

@Composable
private fun SharePage(modifier: Modifier, say: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val share = graph.share
    val config by share.config.collectAsState()
    val state by share.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    var pickFolder by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var ftpPortText by remember(config.ftpPort) { mutableStateOf(config.ftpPort.toString()) }
    var sftpPortText by remember(config.sftpPort) { mutableStateOf(config.sftpPort.toString()) }
    var userText by remember(config.user) { mutableStateOf(config.user) }
    val fingerprint by produceState<String?>(null, state.running) { value = withContext(Dispatchers.IO) { share.fingerprint } }
    val locked = state.running || state.starting
    val sharedName = if (config.folder == StorageRoots.internal) "your files" else StorageRoots.friendlyName(config.folder)
    // Networks change (Wi-Fi joined, hotspot on): the addresses shown follow.
    LaunchedEffect(state.running) { while (state.running) { withContext(Dispatchers.IO) { share.refreshAddresses() }; delay(5_000) } }
    fun change(c: ShareConfig) = share.update(c)
    // Sharing starts either way; the notification is only how it's seen and stopped from outside filex.
    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        share.start()?.let(say)
    }

    if (pickFolder) com.filex.app.ui.common.FolderPickerDialog(graph.fs, config.folder, { pickFolder = false }, memoryKey = "share-folder") { dir ->
        pickFolder = false
        when {
            RemotePaths.isInside(dir) || com.filex.app.core.archive.ArchivePaths.isInside(dir) -> say("Choose a folder on this phone")
            // The servers read with filex's own access (not root): system folders can't be shared.
            com.filex.app.core.fs.PrivatePlaces.isPrivate(dir) -> say("This folder is filex's own: choose another one")
            !java.io.File(dir).let { it.isDirectory && it.canRead() } -> say("This folder can't be shared: choose one in your storage")
            else -> change(config.copy(folder = dir))
        }
    }

    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp + LocalTrayRoom.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        run {
            HeroCard(
                Icons.Rounded.WifiTethering,
                if (state.running) "Sharing this phone" else "Share this phone",
                if (state.running) "Devices on the same Wi-Fi can open $sharedName" + (if (config.readOnly) " (read-only)" else "")
                else "Open this phone's files from a computer or another phone on the same Wi-Fi, with any FTP or SFTP app.",
                tone = if (state.running) com.filex.app.ui.common.TileTone.TERTIARY else com.filex.app.ui.common.TileTone.PRIMARY,
            ) {
                state.error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodyMedium) }
                if (state.running) FilledTonalButton(onClick = { share.stop() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Stop, null); Spacer(Modifier.width(8.dp)); Text("Stop sharing")
                } else Button(
                    onClick = {
                        // What's typed right now counts, not the last value that was valid.
                        val typed = when {
                            userText.isBlank() -> "Enter a user name"
                            config.sftp && sftpPortText.toIntOrNull() != config.sftpPort -> "SFTP port: pick a number from 1024 to 65535"
                            config.ftp && ftpPortText.toIntOrNull() != config.ftpPort -> "FTP port: pick a number from 1024 to 65535"
                            else -> null
                        }
                        if (typed != null) say(typed) else {
                            // Without the notification there's no sign that sharing is on once filex is left.
                            if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            } else share.start()?.let(say)
                        }
                    }, enabled = !state.starting, modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.starting) { LoadingIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(8.dp)); Text("Starting…") }
                    else { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Start sharing") }
                }
            }
        }
        if (state.running) run {
            FxCard("Connect with") {
                if (state.addresses.isEmpty()) {
                    Text("This phone isn't on Wi-Fi. Join a Wi-Fi network or turn on its hotspot, and connect the other device to it.",
                        style = MaterialTheme.typography.bodyMedium, color = cs.error)
                }
                val urls = state.addresses.flatMap { a ->
                    listOfNotNull(state.sftpPort?.let { "sftp://$a:$it" }, state.ftpPort?.let { "ftp://$a:$it" })
                }
                urls.forEach { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                        IconButton(onClick = { Intents.copyText(context, "address", u); say("Address copied") }) { Icon(Icons.Rounded.ContentCopy, "Copy $u") }
                    }
                }
                if (urls.isNotEmpty()) ShareCode(state, config, fingerprint)
                HorizontalDivider()
                LoginRows(config, showPassword, { showPassword = it }, say)
                if (state.sftpPort != null) fingerprint?.let { fp ->
                    FxLabel("SFTP key of this phone (the other app shows it on the first connection)")
                    SelectionContainer { Text(fp, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
                if (state.ftpPort != null) Text("FTP is unencrypted: on a network you don't trust, connect with SFTP.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        run {
            FxCard("Settings") {
                if (locked) Text("Stop sharing to change these.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                FxLabel("Shared folder")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(if (config.folder == StorageRoots.internal) "Internal storage (everything)" else StorageRoots.shown(config.folder), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                    FilledTonalButton(onClick = { pickFolder = true }, enabled = !locked) { Text("Change") }
                }
                FxSwitchRow("Read-only", "Others can open and download, but not change, add or delete anything", config.readOnly, enabled = !locked) {
                    change(config.copy(readOnly = it, anonymous = config.anonymous && it))
                }
                com.filex.app.ui.theme.Unfold(config.readOnly) {
                    FxSwitchRow("Guests without a password", "FTP only: anyone on this network can browse and download", config.anonymous, enabled = !locked) {
                        change(config.copy(anonymous = it))
                    }
                }
                HorizontalDivider()
                FxSwitchRow("SFTP", "Encrypted. Works with most file apps on computers and phones", config.sftp, enabled = !locked) { change(config.copy(sftp = it)) }
                com.filex.app.ui.theme.Unfold(config.sftp) {
                    PortField(sftpPortText, enabled = !locked) { t -> sftpPortText = t; t.toIntOrNull()?.let { change(config.copy(sftpPort = it)) } }
                }
                FxSwitchRow("FTP", "Unencrypted. For older devices and apps that only speak FTP", config.ftp, enabled = !locked) { change(config.copy(ftp = it)) }
                com.filex.app.ui.theme.Unfold(config.ftp) {
                    PortField(ftpPortText, enabled = !locked) { t -> ftpPortText = t; t.toIntOrNull()?.let { change(config.copy(ftpPort = it)) } }
                }
                HorizontalDivider()
                FxLabel("Login")
                OutlinedTextField(
                    userText, { v -> userText = v.trim(); if (userText.isNotEmpty()) change(config.copy(user = userText)) }, enabled = !locked,
                    label = { Text("User name") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showPassword) config.password else "•".repeat(config.password.length.coerceAtMost(12)), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                    IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide" else "Show") }
                    TextButton(onClick = { change(config.copy(password = ShareConfig.newPassword())); showPassword = true }, enabled = !locked) { Text("New password") }
                }
                config.checks()?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (state.events.isNotEmpty()) run {
            FxCard("Activity") {
                state.events.take(30).forEach { e -> Text(e, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                TextButton(onClick = { share.clearEvents() }) { Text("Clear") }
            }
        }
    }
}

/** The code another phone scans: address, login and this phone's SFTP key, so nothing has to be typed or compared there. */
@Composable
private fun ShareCode(state: com.filex.app.core.net.share.Share.State, config: ShareConfig, fingerprint: String?) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val ways = state.addresses.flatMap { a ->
        listOfNotNull(state.sftpPort?.let { Triple(RemoteProtocol.SFTP, a, it) }, state.ftpPort?.let { Triple(RemoteProtocol.FTP, a, it) })
    }
    var picked by remember { mutableStateOf(ways.first()) }
    // A network that went away takes its address with it.
    val way = picked.takeIf { it in ways } ?: ways.first()
    var withLogin by rememberSaveable { mutableStateOf(true) }
    val device = remember {
        (runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL ?: "Phone").trim().take(30)
    }
    if (ways.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ways.forEach { w -> FilterChip(w == way, { picked = w }, label = { Text(w.first.name + if (state.addresses.size > 1) " · ${w.second}" else "") }) }
    }
    val link = ServerUrl(
        way.first, way.second, way.third, if (withLogin) config.user else "", if (withLogin) config.password else "", "",
        key = if (way.first == RemoteProtocol.SFTP) fingerprint.orEmpty() else "", name = device,
    ).toLink()
    val qr by produceState<android.graphics.Bitmap?>(null, link) {
        value = withContext(Dispatchers.Default) { runCatching { com.filex.app.core.qr.QrRenderer.bitmap(link, com.filex.app.core.qr.QrStyle(), 720) }.getOrNull() }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        qr?.let { Image(it.asImageBitmap(), "QR code to connect to this phone", Modifier.size(240.dp).clip(RoundedCornerShape(16.dp))) }
            ?: Spacer(Modifier.size(240.dp))
    }
    Text(
        "On the other phone, in filex: FTP & SFTP → Add server → Scan QR code. " +
            if (withLogin) "The code has the password in it: show it only to people you trust." else "The password isn't in the code and has to be typed there.",
        Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    FxSwitchRow("Password in the code", "The other phone connects without typing anything", withLogin) { withLogin = it }
}

@Composable
private fun LoginRows(config: ShareConfig, shown: Boolean, onShown: (Boolean) -> Unit, say: (String) -> Unit) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            FxLabel("User")
            Text(config.user, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
        }
        IconButton(onClick = { Intents.copyText(context, "user", config.user); say("User name copied") }) { Icon(Icons.Rounded.ContentCopy, "Copy user name") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            FxLabel("Password")
            Text(if (shown) config.password else "•".repeat(config.password.length.coerceAtMost(12)), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
        }
        IconButton(onClick = { onShown(!shown) }) { Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (shown) "Hide" else "Show") }
        IconButton(onClick = { Intents.copyText(context, "password", config.password, secret = true); say("Password copied") }) { Icon(Icons.Rounded.ContentCopy, "Copy password") }
    }
    if (config.guestsAllowed) Text("Guests can also log in as \"anonymous\" without a password (FTP, read-only).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PortField(text: String, enabled: Boolean, onChange: (String) -> Unit) {
    val n = text.toIntOrNull()
    val bad = n == null || n !in 1024..65535
    OutlinedTextField(
        text, { v -> onChange(v.filter { it.isDigit() }.take(5)) }, enabled = enabled, label = { Text("Port") }, singleLine = true,
        isError = bad, supportingText = if (bad) ({ Text("1024 to 65535") }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
    )
}
