package com.filex.app.ui.net

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
fun NetScreen(startOnShare: Boolean, url: String?, onClose: () -> Unit, onOpenServer: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val store = graph.remoteStore
    val servers by store.servers.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(if (startOnShare) 1 else 0) }
    // The server being added or edited (with its saved password, read off the main thread); null = the lists.
    var editing by remember { mutableStateOf<Edit?>(if (url != null) Edit(null, url) else null) }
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
                    scope.launch { withContext(Dispatchers.IO) { store.remove(s.id) }; say("Removed ${s.title}") }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("FTP & SFTP", fontWeight = FontWeight.SemiBold) },
            )
        },
        floatingActionButton = {
            if (tab == 0 && servers.isNotEmpty()) ExtendedFloatingActionButton(
                onClick = { editing = Edit(null, null) },
                icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Add server") },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, icon = { Icon(Icons.Rounded.Dns, null) }, label = { Text("Servers", maxLines = 1) })
                NavigationBarItem(tab == 1, { tab = 1 }, icon = { Icon(Icons.Rounded.WifiTethering, null) }, label = { Text("Share this phone", maxLines = 1) })
            }
        },
    ) { pad ->
        when (tab) {
            0 -> LazyColumn(
                Modifier.padding(pad).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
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
                            scope.launch { withContext(Dispatchers.IO) { graph.remoteFs.disconnect(s.id) }; say("Disconnected from ${s.title}") }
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
            else -> SharePage(Modifier.padding(pad), ::say)
        }
    }
}

/** [server] null = a new one ([url]: an address to start from). */
private data class Edit(val server: RemoteServer?, val url: String?)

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
    data class Trust(val ask: TrustAsk) : TestResult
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
    val id = remember { initial?.id ?: store.newId() }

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

    /** Fills the form from an address (pasted into the address field, or handed over). */
    fun fill(u: ServerUrl) {
        protocol = u.protocol; host = u.host; port = u.port.toString()
        if (u.user.isNotEmpty()) { user = u.user; anonymous = u.protocol.isFtp && u.user.equals("anonymous", true) }
        if (u.password.isNotEmpty()) password = u.password
        if (u.path.isNotEmpty() && u.path != "/") startPath = u.path
    }
    LaunchedEffect(Unit) { edit.url?.let { ServerUrl.parse(it) }?.let(::fill) }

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
        val sameIdentity = initial != null && initial.host.equals(h, true) && initial.port == portNo && initial.protocol == protocol
        return RemoteServer(
            id = id, name = name.trim(), protocol = protocol, host = h, port = portNo ?: protocol.defaultPort,
            user = if (guest) "" else user.trim(), password = if (guest) "" else password, savePassword = savePassword,
            anonymous = guest, keyFile = if (protocol == RemoteProtocol.SFTP && !dropKey) initial?.keyFile else null,
            keyPassphrase = if (protocol == RemoteProtocol.SFTP) passphrase else "", startPath = startPath.trim(),
            passive = passive, encoding = encoding,
            // A trusted identity belongs to that address: a new address is confirmed again.
            trusted = if (initial == null || sameIdentity) trusted else trusted?.takeIf { test is TestResult.Ok },
        )
    }

    fun key(s: RemoteServer): ByteArray? = if (s.protocol != RemoteProtocol.SFTP) null
        else keyBytes ?: s.keyFile?.let { f -> runCatching { java.io.File(f).readBytes() }.getOrNull() }

    fun runTest() {
        tried = true
        if (!valid) return
        val s = build()
        test = TestResult.Running
        scope.launch {
            val k = withContext(Dispatchers.IO) { key(s) }
            if (!guest && s.password.isEmpty() && k == null) { test = TestResult.Failed("Enter the password (or choose a key) to test the login"); return@launch }
            val r = withContext(Dispatchers.IO) { runCatching { graph.remoteFs.test(s, s.password, k) } }
            test = r.fold(
                onSuccess = { TestResult.Ok(it) },
                onFailure = { e ->
                    if (e is UntrustedServerException) TestResult.Trust(e.ask)
                    else TestResult.Failed(e.message ?: "Couldn't connect")
                },
            )
        }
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
            Surface(color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = ::runTest, enabled = test != TestResult.Running, modifier = Modifier.weight(1f)) { Text("Test") }
                    Button(
                        onClick = {
                            tried = true
                            if (!valid) return@Button
                            val s = build()
                            scope.launch {
                                val err = withContext(Dispatchers.IO) { runCatching { store.save(s, keyBytes, dropKey && keyBytes == null) }.exceptionOrNull() }
                                if (err == null) onClose(s) else test = TestResult.Failed(err.message ?: "Couldn't save")
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save") }
                }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize().imePadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("kind") {
                FxCard("Kind of server") {
                    BalancedGrid(columns = 3) {
                        OptionButton(protocol == RemoteProtocol.SFTP, "SFTP", { setProtocol(RemoteProtocol.SFTP) }, hint = "SSH")
                        OptionButton(protocol == RemoteProtocol.FTP, "FTP", { setProtocol(RemoteProtocol.FTP) }, hint = "plain")
                        OptionButton(protocol.isTls, "FTPS", { if (!protocol.isTls) setProtocol(RemoteProtocol.FTPS) }, hint = "with TLS")
                    }
                    AnimatedVisibility(protocol.isTls) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FxLabel("TLS starts")
                            BalancedGrid(columns = 2) {
                                OptionButton(protocol == RemoteProtocol.FTPS, "After connecting", { setProtocol(RemoteProtocol.FTPS) }, hint = "explicit, port 21")
                                OptionButton(protocol == RemoteProtocol.FTPS_IMPLICIT, "Right away", { setProtocol(RemoteProtocol.FTPS_IMPLICIT) }, hint = "implicit, port 990")
                            }
                        }
                    }
                    AnimatedVisibility(protocol == RemoteProtocol.FTP) {
                        Text("Plain FTP sends the password and files unencrypted. Use it only on a network you trust, or pick SFTP or FTPS.",
                            style = MaterialTheme.typography.bodySmall, color = cs.error)
                    }
                }
            }
            item("where") {
                FxCard("Address") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            host,
                            { v ->
                                // A whole address pasted in (sftp://me@nas:2222/home) fills the form.
                                val u = if (ServerUrl.looksLikeOne(v)) ServerUrl.parse(v) else null
                                if (u != null) fill(u) else host = v.filterNot { it.isWhitespace() }
                                test = null
                            },
                            label = { Text("Server") }, placeholder = { Text("192.168.1.20 or nas.local") }, singleLine = true,
                            isError = tried && hostError != null, supportingText = if (tried && hostError != null) ({ Text(hostError) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            port, { v -> port = v.filter { it.isDigit() }.take(5); test = null }, label = { Text("Port") }, singleLine = true,
                            isError = portError != null, supportingText = if (portError != null) ({ Text(portError) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.width(96.dp),
                        )
                    }
                    Text("Tip: paste a whole address like sftp://me@nas.local/home/me", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            item("login") {
                FxCard("Login") {
                    if (isFtp) FxSwitchRow("Log in as a guest", "Anonymous: for public servers that need no account", anonymous) { anonymous = it; test = null }
                    AnimatedVisibility(!guest) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                user, { user = it.trim(); test = null }, label = { Text("User name") }, singleLine = true,
                                isError = tried && userError != null, supportingText = if (tried && userError != null) ({ Text(userError) }) else null,
                                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                password, { password = it; test = null }, label = { Text("Password") }, singleLine = true,
                                placeholder = { Text(if (protocol == RemoteProtocol.SFTP) "Optional with a key" else "") },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide" else "Show")
                                    }
                                },
                                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                            )
                            FxSwitchRow(
                                "Remember the password",
                                if (savePassword) "Kept encrypted on this phone" else "Asked each time filex connects",
                                savePassword,
                            ) { savePassword = it }
                        }
                    }
                }
            }
            if (protocol == RemoteProtocol.SFTP) item("key") {
                FxCard("Private key") {
                    Text(
                        "Log in with an SSH key instead of (or before) the password. OpenSSH and PEM keys: RSA, ECDSA, Ed25519.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                    val shownKey = if (dropKey) null else keyName
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, null, tint = if (shownKey != null) cs.primary else cs.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(shownKey ?: "No key", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (shownKey != null) TextButton(onClick = { dropKey = true; keyBytes = null; keyName = null; keyError = null; test = null }) { Text("Remove") }
                        FilledTonalButton(onClick = { picking = true }) { Text(if (shownKey == null) "Choose" else "Change") }
                    }
                    keyError?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                    AnimatedVisibility(shownKey != null) {
                        OutlinedTextField(
                            passphrase, { passphrase = it; keyError = null; test = null }, label = { Text("Key passphrase (if it has one)") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text("filex keeps its own copy of the key; the file you picked isn't touched.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            item("more") {
                FxCard("Name and folder") {
                    OutlinedTextField(
                        name, { name = it }, label = { Text("Name (optional)") }, placeholder = { Text(host.ifBlank { "My NAS" }) }, singleLine = true,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        startPath, { startPath = it.trim() }, label = { Text("Open in folder (optional)") }, placeholder = { Text("The server's home folder") },
                        singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item("advanced") {
                FxCard {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { advanced = !advanced }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Advanced", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = cs.primary)
                        Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (advanced) "Hide" else "Show")
                    }
                    AnimatedVisibility(advanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (isFtp) {
                                FxSwitchRow("Passive mode", "Works through routers and mobile networks. Turn off only if the server asks for active mode.", passive) { passive = it; test = null }
                                FxLabel("File name encoding")
                                var open by remember { mutableStateOf(false) }
                                Box {
                                    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text(encoding, Modifier.weight(1f)); Icon(Icons.Rounded.ArrowDropDown, null)
                                    }
                                    DropdownMenu(open, { open = false }) {
                                        encodings.forEach { e -> DropdownMenuItem(text = { Text(e) }, onClick = { open = false; encoding = e; test = null }) }
                                    }
                                }
                                Text("UTF-8 fits almost every server. Change it only if names with accents show wrong.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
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
            }
            item("test") {
                AnimatedVisibility(test != null) {
                    when (val r = test) {
                        TestResult.Running -> Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                LoadingIndicator(Modifier.size(36.dp)); Spacer(Modifier.width(12.dp)); Text("Connecting…")
                            }
                        }
                        is TestResult.Ok -> Surface(shape = RoundedCornerShape(24.dp), color = cs.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = cs.onTertiaryContainer); Spacer(Modifier.width(12.dp))
                                Text("Connected. It opens in ${startPath.ifBlank { r.home }}.", color = cs.onTertiaryContainer)
                            }
                        }
                        is TestResult.Failed -> Surface(shape = RoundedCornerShape(24.dp), color = cs.errorContainer, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ErrorOutline, null, tint = cs.onErrorContainer); Spacer(Modifier.width(12.dp))
                                Text(r.message, color = cs.onErrorContainer)
                            }
                        }
                        is TestResult.Trust -> Surface(shape = RoundedCornerShape(24.dp), color = if (r.ask.changed) cs.errorContainer else cs.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val what = if (r.ask.kind == TrustAsk.Kind.HOST_KEY) "key" else "certificate"
                                Text(
                                    if (r.ask.changed) "The server shows a different $what than the one trusted before. Continue only if you know why."
                                    else "The server answered. Compare its $what with the one the server shows, then trust it:",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                SelectionContainer { Text(r.ask.fingerprint, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                                if (r.ask.detail.isNotBlank()) Text(r.ask.detail, style = MaterialTheme.typography.labelSmall)
                                Button(onClick = { trusted = r.ask.fingerprint; runTest() }) { Text("Trust and test again") }
                            }
                        }
                        null -> Unit
                    }
                }
            }
        }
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
    val sharedName = if (config.folder == StorageRoots.internal) "your files" else PathUtils.name(config.folder).ifEmpty { "your files" }
    // Networks change (Wi-Fi joined, hotspot on): the addresses shown follow.
    LaunchedEffect(state.running) { while (state.running) { withContext(Dispatchers.IO) { share.refreshAddresses() }; delay(5_000) } }
    fun change(c: ShareConfig) = share.update(c)

    if (pickFolder) com.filex.app.ui.common.FolderPickerDialog(graph.fs, config.folder, { pickFolder = false }, memoryKey = "share-folder") { dir ->
        pickFolder = false
        when {
            RemotePaths.isInside(dir) || com.filex.app.core.archive.ArchivePaths.isInside(dir) -> say("Choose a folder on this phone")
            // The servers read with filex's own access (not root): system folders can't be shared.
            !java.io.File(dir).let { it.isDirectory && it.canRead() } -> say("This folder can't be shared: choose one in your storage")
            else -> change(config.copy(folder = dir))
        }
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("hero") {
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
                    onClick = { share.start()?.let(say) }, enabled = !state.starting, modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.starting) { LoadingIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(8.dp)); Text("Starting…") }
                    else { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Start sharing") }
                }
            }
        }
        if (state.running) item("connect") {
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
                urls.firstOrNull()?.let { first ->
                    val qr = remember(first) { runCatching { com.filex.app.core.qr.QrRenderer.bitmap(first, com.filex.app.core.qr.QrStyle(), 480) }.getOrNull() }
                    qr?.let {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Image(it.asImageBitmap(), "QR code for $first", Modifier.size(180.dp).clip(RoundedCornerShape(16.dp)))
                        }
                        Text("Scan to get the address on another phone", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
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
        item("settings") {
            FxCard("Settings") {
                if (locked) Text("Stop sharing to change these.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                FxLabel("Shared folder")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(if (config.folder == StorageRoots.internal) "Internal storage (everything)" else config.folder, Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                    FilledTonalButton(onClick = { pickFolder = true }, enabled = !locked) { Text("Change") }
                }
                FxSwitchRow("Read-only", "Others can open and download, but not change, add or delete anything", config.readOnly, enabled = !locked) {
                    change(config.copy(readOnly = it, anonymous = config.anonymous && it))
                }
                AnimatedVisibility(config.readOnly) {
                    FxSwitchRow("Guests without a password", "FTP only: anyone on this network can browse and download", config.anonymous, enabled = !locked) {
                        change(config.copy(anonymous = it))
                    }
                }
                HorizontalDivider()
                FxSwitchRow("SFTP", "Encrypted. Works with most file apps on computers and phones", config.sftp, enabled = !locked) { change(config.copy(sftp = it)) }
                AnimatedVisibility(config.sftp) {
                    PortField(sftpPortText, enabled = !locked) { t -> sftpPortText = t; t.toIntOrNull()?.let { change(config.copy(sftpPort = it)) } }
                }
                FxSwitchRow("FTP", "Unencrypted. For older devices and apps that only speak FTP", config.ftp, enabled = !locked) { change(config.copy(ftp = it)) }
                AnimatedVisibility(config.ftp) {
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
        if (state.events.isNotEmpty()) item("log") {
            FxCard("Activity") {
                state.events.take(30).forEach { e -> Text(e, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                TextButton(onClick = { share.clearEvents() }) { Text("Clear") }
            }
        }
    }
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
        IconButton(onClick = { Intents.copyText(context, "password", config.password); say("Password copied") }) { Icon(Icons.Rounded.ContentCopy, "Copy password") }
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
