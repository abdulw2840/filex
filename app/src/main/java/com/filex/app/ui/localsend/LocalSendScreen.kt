package com.filex.app.ui.localsend

import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LoadingIndicator
import kotlinx.coroutines.flow.first
import com.filex.app.ui.common.wallpaper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.Send
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import com.filex.app.FilexApp
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.localsend.LocalSendService
import com.filex.app.core.localsend.Offer
import com.filex.app.core.localsend.Peer
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import com.filex.app.util.Intents
import java.io.File

/** LocalSend: send to / receive from any LocalSend app nearby (same Wi-Fi). Tabs: Receive · Send · Settings. */
@Composable
fun LocalSendScreen(initial: List<String>, onClose: () -> Unit, onOpen: (String) -> Unit, onLocate: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val ls = graph.localSend
    val peers by ls.peers.collectAsState()
    val running by ls.running.collectAsState()
    val history by ls.history.collectAsState()
    val status by ls.status.collectAsState()
    val tasks by graph.operations.tasks.collectAsState()
    var tab by remember { mutableIntStateOf(if (initial.isNotEmpty()) 1 else 0) }
    var files by remember { mutableStateOf(initial.distinct()) }
    var picking by remember { mutableStateOf(false) }
    var pickingFolder by remember { mutableStateOf(false) }
    var writingText by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf(false) }
    var historyView by remember { mutableIntStateOf(0) } // 0 received, 1 sent, 2 all
    var pickDir by remember { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<Peer?>(null) }
    var settings by remember { mutableStateOf(ls.settings) }
    // Unsaved name / PIN edits live here, so switching tabs doesn't wipe them.
    var aliasDraft by remember { mutableStateOf(settings.alias) }
    var pinDraft by remember { mutableStateOf(settings.pin) }
    var showPin by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scanning by ls.scanning.collectAsState()
    val refused by ls.refused.collectAsState()
    fun scanNow() {
        if (scanning) return
        ls.scan()
        scope.launch {
            kotlinx.coroutines.delay(300)
            ls.scanning.first { !it }
            val n = ls.peers.value.size
            snackbar.showSnackbar(if (n == 0) "No devices found. Is LocalSend open on the other device?" else "Found $n ${if (n == 1) "device" else "devices"}")
        }
    }
    // Reading the network interfaces can be slow: off the main thread, refreshed now and then (Wi-Fi changes).
    val ip by androidx.compose.runtime.produceState("…") {
        while (true) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { ls.localIp() }.getOrNull() } ?: "no Wi-Fi"
            kotlinx.coroutines.delay(5_000)
        }
    }
    val identity by ls.identity.collectAsState()
    val encrypted by ls.encrypted.collectAsState()
    val shortFp = identity.take(6).uppercase()
    // Without notifications, an offer that comes in while filex is closed would never be seen. Asked once; receiving works either way.
    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val asked = context.getSharedPreferences("localsend", android.content.Context.MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !asked.getBoolean("askedNotifications", false) &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            asked.edit().putBoolean("askedNotifications", true).apply()
            runCatching { askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    LaunchedEffect(Unit) { if (!running) LocalSendService.start(context); kotlinx.coroutines.delay(800); ls.scan() }
    val goBack: () -> Unit = { if (tab != 0 && initial.isEmpty()) tab = 0 else onClose() }
    BackHandler(onBack = goBack)

    fun save(s: com.filex.app.core.localsend.Settings) { settings = s; ls.settings = s }
    fun sendTo(p: Peer, pin: String? = null) {
        if (files.isEmpty()) { scope.launch { snackbar.showSnackbar("Pick files to send first") }; return }
        scope.launch { snackbar.showSnackbar("Waiting for ${p.alias} to accept…") }
        ls.send(p, files.map(::File), pin) { r ->
            // The result replaces the "Waiting…" message instead of queueing behind it.
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                if (r.pin) { pinFor = p; return@launch }
                val total = r.sent + r.failed + r.skipped
                snackbar.showSnackbar(when {
                    r.error != null -> "Not sent: ${r.error}"
                    r.sent == 0 && r.failed == 0 -> "Not sent: ${p.alias} didn't accept the files"
                    r.sent == 0 -> "Not sent: ${p.alias} refused the upload (${r.failed} failed)"
                    r.failed > 0 || r.skipped > 0 -> "Sent ${r.sent} of $total to ${p.alias}" + if (r.failed > 0) " (${r.failed} failed)" else " (the rest was skipped)"
                    else -> "Sent to ${p.alias}"
                })
            }
        }
    }

    Scaffold(

        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text("LocalSend", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "$ip:${com.filex.app.core.localsend.LocalSend.PORT} · " + if (running) "receiving" else "offline",
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    when (tab) {
                        // The pull-down bubble is the one spinner while scanning; this button just starts it.
                        1 -> IconButton(onClick = ::scanNow, enabled = !scanning) { Icon(Icons.Rounded.Refresh, "Scan for devices") }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, icon = { Icon(Icons.Rounded.Download, null) }, label = { Text("Receive", maxLines = 1) })
                NavigationBarItem(tab == 1, { tab = 1 }, icon = {
                    BadgedBox(badge = { if (files.isNotEmpty()) Badge { Text("${files.size}") } }) { Icon(Icons.Rounded.Upload, null) }
                }, label = { Text("Send", maxLines = 1) })
                NavigationBarItem(tab == 2, { tab = 2 }, icon = { Icon(Icons.Rounded.Settings, null) }, label = { Text("Settings", maxLines = 1) })
            }
        },
    ) { pad ->
      // Pull down on the Send tab to look for devices again.
      com.filex.app.ui.common.FxPullToRefresh(isRefreshing = tab == 1 && scanning, onRefresh = { if (tab == 1) scanNow() }, modifier = Modifier.padding(pad).fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Live transfers, on every tab.
            val live = tasks.filter { it.origin == "localsend" && it.isActive }
            items(live, key = { "t" + it.id }) { t ->
                Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (t.kind == com.filex.app.core.ops.OpKind.RECEIVE) Icons.Rounded.Download else Icons.Rounded.Upload, null, tint = cs.onPrimaryContainer)
                            Spacer(Modifier.width(10.dp))
                            Text("${t.kind.ing} ${t.title}", style = MaterialTheme.typography.titleSmall, color = cs.onPrimaryContainer,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = { graph.operations.cancel(t.id) }) { Text("Cancel", maxLines = 1, softWrap = false) }
                        }
                        val p = t.progress
                        if (p != null) LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                        Row {
                            Text("${t.doneItems}/${t.totalItems} · ${Format.size(t.doneBytes)} / ${Format.size(t.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(t.speedText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer, maxLines = 1)
                        }
                    }
                }
            }
            when (tab) {
                // ------------------------------------------------------------ RECEIVE
                0 -> {
                    item {
                        val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
                        val scale by pulse.animateFloat(
                            0.94f, if (running) 1.07f else 0.94f,
                            androidx.compose.animation.core.infiniteRepeatable<Float>(androidx.compose.animation.core.tween<Float>(1300), androidx.compose.animation.core.RepeatMode.Reverse),
                            label = "scale",
                        )
                        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier.size(124.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
                                    .background(if (running) cs.primaryContainer else cs.surfaceContainerHigh)
                                    .clickable { if (running) LocalSendService.stop(context) else LocalSendService.start(context) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.WifiTethering, "Turn receiving on or off", Modifier.size(56.dp), tint = if (running) cs.onPrimaryContainer else cs.onSurfaceVariant)
                            }
                            Text(settings.alias, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Surface(shape = CircleShape, color = cs.secondaryContainer) {
                                Text(if (shortFp.isEmpty()) ip else "#$shortFp · $ip", style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), maxLines = 1)
                            }
                            Text(
                                if (!running) "Offline: tap the circle to receive" else if (encrypted) "Ready to receive (encrypted)" else "Ready to receive (not encrypted)",
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                            )
                            status?.let { Text(it, color = cs.error, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center) }
                        }
                    }
                    item {
                        Card("Quick save") {
                            Text("When incoming files are accepted without asking.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            com.filex.app.ui.common.OptionGrid(listOf("ask" to "Off", "favorites" to "Favourites", "all" to "On"), settings.autoAccept) { save(settings.copy(autoAccept = it)) }
                        }
                    }
                    // Transfers right here (last 200): tap to open, hold to show in its folder. The chip switches the view.
                    val shown = when (historyView) { 0 -> history.filter { it.incoming }; 1 -> history.filter { !it.incoming }; else -> history }
                    item {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                var open by remember { mutableStateOf(false) }
                                Surface(onClick = { open = true }, shape = CircleShape, color = cs.secondaryContainer) {
                                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${listOf("Received", "Sent", "All transfers")[historyView]} · ${shown.size}",
                                            style = MaterialTheme.typography.titleSmall, color = cs.onSecondaryContainer)
                                        Icon(Icons.Rounded.ArrowDropDown, "Choose what to show", tint = cs.onSecondaryContainer)
                                    }
                                }
                                DropdownMenu(open, { open = false }) {
                                    listOf("Received", "Sent", "All transfers").forEachIndexed { i, l ->
                                        DropdownMenuItem(text = { Text(l) }, onClick = { historyView = i; open = false },
                                            leadingIcon = { if (i == historyView) Icon(Icons.Rounded.Check, null) else Spacer(Modifier.size(24.dp)) })
                                    }
                                    if (history.isNotEmpty()) {
                                        HorizontalDivider()
                                        DropdownMenuItem(text = { Text("Clear history") }, onClick = { ls.clearHistory(); open = false },
                                            leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) })
                                    }
                                }
                            }
                        }
                    }
                    if (shown.isEmpty()) item {
                        Text(when (historyView) { 1 -> "Files you send will show here."; else -> "Files you receive will show here. Tap one to open it, hold to see it in its folder." },
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    items(shown.size, key = { i -> "h$i:${shown[i].time}" }) { i ->
                        val h = shown[i]
                        ReceivedRow(h, onOpen = { h.path?.let(onOpen) }, onLocate = { h.path?.let(onLocate) })
                    }
                    item {
                        Card("Saving to") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                                Spacer(Modifier.width(10.dp))
                                Text(settings.dir.removePrefix(StorageRoots.internal).ifEmpty { "Internal storage" }, style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                                TextButton(onClick = { pickDir = true }) { Text("Change", maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
                // ------------------------------------------------------------ SEND
                1 -> {
                    item {
                        Card("Selection") {
                            if (files.isEmpty()) Text("Nothing selected yet.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            else {
                                Text("${files.size} item${if (files.size == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium)
                                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(files, key = { it }) { p ->
                                        InputChip(selected = false, onClick = { files = files - p },
                                            label = { Text(File(p).name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 140.dp)) },
                                            trailingIcon = { Icon(Icons.Rounded.Close, "Remove", Modifier.size(16.dp)) })
                                    }
                                }
                            }
                            // Even rows: Files + Folder on top, Text (and Clear, once something is picked) below.
                            com.filex.app.ui.common.BalancedGrid {
                                com.filex.app.ui.common.GridAction("Files", { picking = true }, icon = Icons.Rounded.Description)
                                com.filex.app.ui.common.GridAction("Folder", { pickingFolder = true }, icon = Icons.Rounded.Folder)
                                com.filex.app.ui.common.GridAction("Text", { writingText = true }, icon = Icons.Rounded.TextFields)
                                if (files.isNotEmpty()) com.filex.app.ui.common.GridAction("Clear", { files = emptyList() }, icon = Icons.Rounded.Close)
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) {
                            Text("Nearby devices", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                            TextButton(onClick = { manualIp = true }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Manual IP", maxLines = 1, softWrap = false) }
                        }
                    }
                    if (peers.isEmpty()) item {
                        com.filex.app.ui.common.FxCard {
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (scanning) "Looking for devices…" else "No nearby LocalSend devices found", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                                Text("Open LocalSend on the other device, on the same Wi-Fi or hotspot.", style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    refused?.let { r ->
                        item(key = "refused") {
                            com.filex.app.ui.common.FxCard("${r.alias} isn't shown") {
                                Text("filex knows this device with encryption. Now something at ${r.ip} answers in its name without proving it, so it could be somebody else. " +
                                    "If you turned encryption off on that device yourself, forget what filex knew about it.",
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                OutlinedButton(onClick = { ls.forget(r); settings = ls.settings }, modifier = Modifier.fillMaxWidth()) { Text("Forget and show it") }
                            }
                        }
                    }
                    items(peers, key = { "p${it.fingerprint}|${it.ip}|${it.port}" }) { p ->
                        val fp = p.fingerprint.trim().lowercase()
                        val fav = fp in settings.favorites
                        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                                    Icon(when (p.type) { "desktop" -> Icons.Rounded.Computer; "web" -> Icons.Rounded.Language; "server" -> Icons.Rounded.Dns; else -> Icons.Rounded.PhoneAndroid },
                                        null, tint = cs.onSecondaryContainer)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.alias, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(listOfNotNull(p.model, p.ip).joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    // Encryption is turned off on that device: anyone on the network could read along.
                                    if (!p.https) Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.LockOpen, null, Modifier.size(12.dp), tint = cs.error)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Not encrypted", style = MaterialTheme.typography.labelSmall, color = cs.error, maxLines = 1)
                                    }
                                }
                                // Only a device with its own certificate can be recognised again.
                                if (p.https && fp.isNotEmpty()) IconButton(onClick = { save(settings.copy(favorites = if (fav) settings.favorites - fp else settings.favorites + fp)) }) {
                                    Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Remove favourite" else "Favourite", tint = if (fav) cs.tertiary else cs.onSurfaceVariant)
                                }
                                Button(onClick = { sendTo(p) }, enabled = files.isNotEmpty(), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Send", maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
                // ------------------------------------------------------------ SETTINGS
                else -> {
                    item {
                        Card("General") {
                            OutlinedTextField(aliasDraft, { aliasDraft = it.take(40) }, singleLine = true, label = { Text("Device name") }, modifier = Modifier.fillMaxWidth(),
                                trailingIcon = { if (aliasDraft != settings.alias && aliasDraft.isNotBlank()) TextButton(onClick = { save(settings.copy(alias = aliasDraft.trim())); ls.announce() }) { Text("Save") } })
                            OutlinedButton(onClick = { pickDir = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                                Text(settings.dir.removePrefix(StorageRoots.internal).ifEmpty { "Internal storage" }, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            }
                        }
                    }
                    item {
                        Card("Network & security") {
                            com.filex.app.ui.common.FxSwitchRow("Receive server", "Port ${com.filex.app.core.localsend.LocalSend.PORT} · " + if (encrypted) "encrypted (HTTPS)" else "not encrypted", running) { on ->
                                if (on) LocalSendService.start(context) else LocalSendService.stop(context)
                            }
                            OutlinedTextField(pinDraft, { pinDraft = it.take(12) }, singleLine = true, label = { Text("PIN for senders (optional)") }, modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (showPin) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                leadingIcon = { IconButton(onClick = { showPin = !showPin }) { Icon(if (showPin) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPin) "Hide the PIN" else "Show the PIN") } },
                                trailingIcon = { if (pinDraft != settings.pin) TextButton(onClick = { save(settings.copy(pin = pinDraft.trim())) }) { Text("Save") } },
                                supportingText = { Text("If set, others must type it before sending to you") })
                            if (identity.isNotEmpty()) Text("This phone's fingerprint: #${identity.take(16).uppercase()}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                    item {
                        Card("Favourites (${settings.favorites.size})") {
                            if (settings.favorites.isEmpty()) Text("Star a device in Send to trust it for Quick save.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            settings.favorites.forEach { fp ->
                                val name = peers.firstOrNull { it.fingerprint.equals(fp, ignoreCase = true) }?.alias ?: "#${fp.take(12).uppercase()}"
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Star, null, tint = cs.tertiary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { save(settings.copy(favorites = settings.favorites - fp)) }) { Icon(Icons.Rounded.Close, "Remove") }
                                }
                            }
                        }
                    }
                }
            }
        }
      }
    }

    // ---------------------------------------------------------------- dialogs
    if (picking) FilePickerDialog(graph.fs, StorageRoots.internal, emptySet(), multiple = true, title = "Files to send", onDismiss = { picking = false }, memoryKey = "localsend") { p ->
        picking = false; files = (files + p).distinct()
    }
    if (pickingFolder) FolderPickerDialog(graph.fs, StorageRoots.internal, { pickingFolder = false }, memoryKey = "localsend-folder") { p ->
        pickingFolder = false; files = (files + p).distinct()
    }
    if (pickDir) FolderPickerDialog(graph.fs, settings.dir, { pickDir = false }, memoryKey = "localsend-dir") { d -> pickDir = false; save(settings.copy(dir = d)) }
    if (writingText) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { writingText = false },
            title = { Text("Send text") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Message or link") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    val time = java.text.SimpleDateFormat("HH.mm.ss", java.util.Locale.US).format(java.util.Date())
                    val body = text
                    writingText = false
                    scope.launch {
                        val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val dir = File(context.cacheDir, "localsend").apply { mkdirs() }
                                // Two messages in the same second are two files.
                                val free = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "Message $time.txt" else "Message $time ($it).txt") }.first { it.createNewFile() }
                                free.also { it.writeText(body) }
                            }.getOrNull()
                        }
                        if (f != null) files = (files + f.path).distinct() else snackbar.showSnackbar("Couldn't add the message")
                    }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { writingText = false }) { Text("Cancel") } },
        )
    }
    if (manualIp) {
        var addr by remember { mutableStateOf(ls.localIp()?.substringBeforeLast('.')?.plus(".") ?: "") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { manualIp = false },
            title = { Text("Add device by IP") },
            text = {
                OutlinedTextField(addr, { addr = it.trim() }, singleLine = true, label = { Text("IP address (e.g. 192.168.1.42)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), isError = err != null, supportingText = { err?.let { Text(it) } })
            },
            confirmButton = {
                TextButton(enabled = !busy && addr.count { it == '.' } == 3, onClick = {
                    busy = true; err = null
                    scope.launch {
                        val r = runCatching { ls.addByIp(addr) }
                        busy = false
                        r.onSuccess { p -> manualIp = false; snackbar.showSnackbar("Added ${p.alias}") }.onFailure { err = it.message ?: "No LocalSend found at $addr" }
                    }
                }) { Text(if (busy) "Checking…" else "Add") }
            },
            dismissButton = { TextButton(onClick = { manualIp = false }) { Text("Cancel") } },
        )
    }
    pinFor?.let { p ->
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pinFor = null },
            title = { Text("PIN for ${p.alias}", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = { OutlinedTextField(pin, { pin = it }, singleLine = true, label = { Text("PIN set on the other device") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) },
            confirmButton = { TextButton(enabled = pin.isNotEmpty(), onClick = { pinFor = null; sendTo(p, pin) }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { pinFor = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) = com.filex.app.ui.common.FxCard(title, content = content)


private fun Modifier.androidxClickable(onClick: () -> Unit) = this.clickable(onClick = onClick)

/** Someone wants to send something: asked over whatever screen is open. With filex in the background, a notification asks instead. */
@Composable
fun LocalSendOffers() {
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        com.filex.app.core.localsend.Offers.onScreen.value = true
        onStopOrDispose { com.filex.app.core.localsend.Offers.onScreen.value = false }
    }
    val offer by com.filex.app.core.localsend.Offers.open.collectAsState()
    offer?.let { o -> key(o.id) { OfferDialog(o) { com.filex.app.core.localsend.Offers.answer(o, it) } } }
}

@Composable
private fun OfferDialog(o: Offer, onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    if (o.isText) {
        val text = o.files.joinToString("\n\n") { it.preview.orEmpty() }
        AlertDialog(
            onDismissRequest = { onAnswer(false) },
            icon = { Icon(Icons.Rounded.Chat, null) },
            title = { Text("Message from ${o.sender.alias}", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (o.doubtful) Doubt()
                    // Copy takes all of it; laying out a whole book here would freeze the screen.
                    androidx.compose.foundation.text.selection.SelectionContainer { Text(if (text.length > 20_000) text.take(20_000) + "…" else text) }
                }
            },
            confirmButton = { TextButton(onClick = { Intents.copyText(context, "message", text); Intents.toast(context, "Copied"); onAnswer(true) }) { Text("Copy") } },
            dismissButton = { TextButton(onClick = { onAnswer(true) }) { Text("Close") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Rounded.Download, null) },
        title = { Text("${o.sender.alias} wants to send you ${o.files.size} file${if (o.files.size == 1) "" else "s"}", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (o.doubtful) Doubt()
                Text("${Format.size(o.files.sumOf { it.size })} · ${o.sender.model ?: o.sender.ip}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                o.files.take(8).forEach { Text("• ${com.filex.app.util.PlainText.line(it.name, 200)} (${Format.size(it.size)})", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
                if (o.files.size > 8) Text("…and ${o.files.size - 8} more", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onAnswer(true) }) { Text("Accept") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Decline") } },
    )
}




@Composable
private fun Doubt() {
    Row {
        Icon(Icons.Rounded.GppMaybe, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text("It says it's a device you know, but couldn't prove it. Only accept if you're expecting this.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReceivedRow(h: com.filex.app.core.localsend.HistoryItem, onOpen: () -> Unit, onLocate: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val exists by androidx.compose.runtime.produceState(false, h.path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { h.path?.let { File(it).exists() } == true }
    }
    val kind = remember(h.path) { com.filex.app.core.fs.FileTypes.kindOf(com.filex.app.core.fs.FileItem(h.path ?: h.name, h.name, false, h.size, 0)) }
    Surface(
        shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).combinedClickable(
            enabled = exists, onClick = onOpen,
            onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLocate() },
        ),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                if (exists && (kind == com.filex.app.core.fs.FileKind.IMAGE || kind == com.filex.app.core.fs.FileKind.VIDEO))
                    coil3.compose.AsyncImage(File(h.path!!), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                else Icon(Icons.Rounded.Description, null, tint = cs.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(h.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (exists) "${if (h.incoming) "From" else "To"} ${h.peer} · ${Format.size(h.size)} · ${Format.date(h.time)}" else "Moved or deleted",
                    style = MaterialTheme.typography.labelSmall, color = if (exists) cs.onSurfaceVariant else cs.error, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
