package com.filex.app.ui.localsend

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.Send
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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

/** LocalSend: send to / receive from any LocalSend app nearby (same Wi-Fi). */
@Composable
fun LocalSendScreen(initial: List<String>, onClose: () -> Unit, onOpen: (String) -> Unit, onLocate: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val ls = graph.localSend
    val peers by ls.peers.collectAsState()
    val running by ls.running.collectAsState()
    val history by ls.history.collectAsState()
    val status by ls.status.collectAsState()
    var files by remember { mutableStateOf(initial) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<Peer?>(null) }
    var settings by remember { mutableStateOf(ls.settings) }
    val cs = MaterialTheme.colorScheme
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Opening the screen makes filex visible; it stays receiving until you switch it off.
    LaunchedEffect(Unit) { if (!running) LocalSendService.start(context); kotlinx.coroutines.delay(800); ls.scan() }
    BackHandler(onBack = onClose)

    fun sendTo(p: Peer, pin: String? = null) {
        if (files.isEmpty()) { picking = true; return }
        val list = files.map(::File)
        ls.send(p, list, pin) { result ->
            if (result == "PIN") pinFor = p
            else scope.launch { snackbar.showSnackbar("Sent to ${p.alias}") }
        }
        scope.launch { snackbar.showSnackbar("Waiting for ${p.alias} to accept…") }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("LocalSend") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Settings, "LocalSend settings") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // ---------------------------------------------------------------- this phone
            item {
                Surface(shape = RoundedCornerShape(32.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 22.dp, horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Radar(running, cs.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(settings.alias, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Text(
                            if (running) "Visible to nearby devices · ${ls.localIp() ?: "no Wi-Fi"}" else "Hidden: turn on to receive",
                            style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer.copy(alpha = 0.75f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(14.dp))
                        Surface(shape = RoundedCornerShape(50), color = cs.surface.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.WifiTethering, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("Receive files", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1)
                                Switch(running, { on -> if (on) LocalSendService.start(context) else LocalSendService.stop(context) })
                            }
                        }
                    }
                }
                status?.let { Text(it, color = cs.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp, start = 4.dp)) }
            }
            // ---------------------------------------------------------------- what to send
            item {
                Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("To send", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                            if (files.isNotEmpty()) Badge(containerColor = cs.primary) { Text("${files.size}", modifier = Modifier.padding(horizontal = 4.dp)) }
                        }
                        if (files.isEmpty()) Text("Pick files, then tap a device below.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        else androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(files, key = { it }) { p ->
                                AssistChip(
                                    onClick = { files = files - p },
                                    label = { Text(File(p).name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 140.dp)) },
                                    trailingIcon = { Icon(Icons.Rounded.Close, "Remove", Modifier.size(16.dp)) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add files", maxLines = 1)
                            }
                            OutlinedButton(onClick = { files = emptyList() }, enabled = files.isNotEmpty(), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.ClearAll, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Clear", maxLines = 1)
                            }
                        }
                    }
                }
            }
            // ---------------------------------------------------------------- nearby
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                    Text("Nearby devices", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { ls.scan() }) { Icon(Icons.Rounded.Refresh, "Scan again") }
                }
            }
            if (peers.isEmpty()) item {
                Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth(0.6f))
                        Text("Looking for devices…", style = MaterialTheme.typography.titleSmall)
                        Text("Open LocalSend on the other device, on the same Wi-Fi or hotspot.", style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            items(peers.chunked(2), key = { row -> row.joinToString { it.fingerprint + it.ip } }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { p ->
                        val fav = p.fingerprint in settings.favorites
                        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainer, onClick = { sendTo(p) }, modifier = Modifier.weight(1f).height(150.dp)) {
                            Column(Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.Top) {
                                    Box(Modifier.size(44.dp).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                                        Icon(
                                            when (p.type) { "desktop" -> Icons.Rounded.Computer; "web" -> Icons.Rounded.Language; "server" -> Icons.Rounded.Dns; else -> Icons.Rounded.PhoneAndroid },
                                            null, tint = cs.onSecondaryContainer,
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    IconButton(onClick = {
                                        settings = settings.copy(favorites = if (fav) settings.favorites - p.fingerprint else settings.favorites + p.fingerprint)
                                        ls.settings = settings
                                    }, modifier = Modifier.size(36.dp)) {
                                        Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Remove favourite" else "Favourite",
                                            tint = if (fav) cs.tertiary else cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                Text(p.alias, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(p.model ?: p.ip, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (peers.isNotEmpty()) item {
                Text(if (files.isEmpty()) "Tap a device to pick files and send." else "Tap a device to send ${files.size} item${if (files.size == 1) "" else "s"}.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
            // ---------------------------------------------------------------- history
            if (history.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) {
                        Text("This session", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.weight(1f))
                        TextButton(onClick = { ls.clearHistory() }) { Text("Clear") }
                    }
                }
                items(history.take(100)) { h ->
                    Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth(),
                        onClick = { if (h.incoming && h.path != null) onOpen(h.path) }) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp).clip(CircleShape).background(if (h.incoming) cs.primaryContainer else cs.tertiaryContainer), contentAlignment = Alignment.Center) {
                                Icon(if (h.incoming) Icons.Rounded.Download else Icons.Rounded.Upload, null, Modifier.size(18.dp),
                                    tint = if (h.incoming) cs.onPrimaryContainer else cs.onTertiaryContainer)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text("${if (h.incoming) "From" else "To"} ${h.peer} · ${Format.size(h.size)}", style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (h.incoming && h.path != null) IconButton(onClick = { onLocate(h.path) }) { Icon(Icons.Rounded.FolderOpen, "Show in folder", Modifier.size(20.dp)) }
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- dialogs
    val offer by ls.offer.collectAsState()
    offer?.let { o -> OfferDialog(o, { ls.answer(o, it) }) }
    if (picking) FilePickerDialog(graph.fs, StorageRoots.internal, emptySet(), multiple = true, title = "Files to send", onDismiss = { picking = false }, memoryKey = "localsend") { p ->
        picking = false; files = (files + p).distinct()
    }
    pinFor?.let { p ->
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pinFor = null },
            title = { Text("PIN for ${p.alias}") },
            text = { OutlinedTextField(pin, { pin = it }, singleLine = true, label = { Text("PIN shown on the other device") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(enabled = pin.isNotEmpty(), onClick = { pinFor = null; sendTo(p, pin) }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { pinFor = null }) { Text("Cancel") } },
        )
    }
    if (editing) SettingsDialog(settings, { editing = false }) { s -> settings = s; ls.settings = s; editing = false; ls.announce() }
}

private fun Modifier.androidxClickable(onClick: () -> Unit) = this.clickable(onClick = onClick)

@Composable
private fun OfferDialog(o: Offer, onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    if (o.isText) {
        val text = o.files.joinToString("\n\n") { it.preview.orEmpty() }
        AlertDialog(
            onDismissRequest = { onAnswer(false) },
            icon = { Icon(Icons.Rounded.Chat, null) },
            title = { Text("Message from ${o.sender.alias}") },
            text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(text) } },
            confirmButton = { TextButton(onClick = { Intents.copyText(context, "message", text); Intents.toast(context, "Copied"); onAnswer(true) }) { Text("Copy") } },
            dismissButton = { TextButton(onClick = { onAnswer(true) }) { Text("Close") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Rounded.Download, null) },
        title = { Text("${o.sender.alias} wants to send you ${o.files.size} file${if (o.files.size == 1) "" else "s"}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${Format.size(o.files.sumOf { it.size })} · ${o.sender.model ?: o.sender.ip}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                o.files.take(8).forEach { Text("• ${it.name} (${Format.size(it.size)})", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
                if (o.files.size > 8) Text("…and ${o.files.size - 8} more", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onAnswer(true) }) { Text("Accept") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Decline") } },
    )
}

@Composable
private fun SettingsDialog(s: com.filex.app.core.localsend.Settings, onDismiss: () -> Unit, onSave: (com.filex.app.core.localsend.Settings) -> Unit) {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    var alias by remember { mutableStateOf(s.alias) }
    var dir by remember { mutableStateOf(s.dir) }
    var auto by remember { mutableStateOf(s.autoAccept) }
    var pin by remember { mutableStateOf(s.pin) }
    var pickDir by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("LocalSend settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(alias, { alias = it.take(40) }, singleLine = true, label = { Text("Device name others see") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Save received files to", style = MaterialTheme.typography.labelMedium)
                        Text(dir.removePrefix(StorageRoots.internal).ifEmpty { "Internal storage" }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                    TextButton(onClick = { pickDir = true }) { Text("Change") }
                }
                Text("Accept automatically", style = MaterialTheme.typography.labelMedium)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("ask" to "Always ask", "favorites" to "Favourites", "all" to "Everyone").forEachIndexed { i, (k, l) ->
                        SegmentedButton(auto == k, { auto = k }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(l, maxLines = 1) }
                    }
                }
                OutlinedTextField(pin, { pin = it.take(12) }, singleLine = true, label = { Text("PIN for senders (optional)") }, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("If set, others must type it before sending to you") })
            }
        },
        confirmButton = { TextButton(enabled = alias.isNotBlank(), onClick = { onSave(s.copy(alias = alias.trim(), dir = dir, autoAccept = auto, pin = pin.trim())) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (pickDir) FolderPickerDialog(graph.fs, dir, { pickDir = false }, memoryKey = "localsend-dir") { dir = it; pickDir = false }
}

/** Avatar with soft radar rings while receiving. */
@Composable
private fun Radar(on: Boolean, color: androidx.compose.ui.graphics.Color) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "radar")
    val wave by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable<Float>(androidx.compose.animation.core.tween<Float>(2200)), label = "wave")
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        if (on) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            for (k in 0..1) {
                val f = (wave + k * 0.5f) % 1f
                drawCircle(color.copy(alpha = (1f - f) * 0.35f), radius = size.minDimension / 2 * (0.45f + 0.55f * f))
            }
        }
        Box(Modifier.size(64.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Smartphone, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(30.dp))
        }
    }
}
