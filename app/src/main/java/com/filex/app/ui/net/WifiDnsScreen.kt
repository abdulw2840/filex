package com.filex.app.ui.net

import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Dns
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.net.SavedWifi
import com.filex.app.core.net.WifiDns
import com.filex.app.core.qr.QrFields
import com.filex.app.core.qr.QrPayload
import com.filex.app.core.qr.QrRenderer
import com.filex.app.core.qr.QrStyle
import com.filex.app.core.qr.QrType
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.BusyIndicator
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.OptionButton
import com.filex.app.ui.common.wallpaper
import com.filex.app.ui.common.wallpaperContainer
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private DNS presets and saved Wi-Fi passwords. Nothing else (no status or data usage). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiDnsScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var tick by remember { mutableIntStateOf(0) }
    var privileged by remember { mutableStateOf<Boolean?>(null) }
    var root by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("opportunistic" to (null as String?)) }
    var dnsMessage by remember { mutableStateOf<String?>(null) }
    /** The preset being tested and switched to right now (the check takes a few seconds). */
    var switching by remember { mutableStateOf<String?>(null) }
    var networks by remember { mutableStateOf<List<SavedWifi>?>(null) }
    var wifiError by remember { mutableStateOf<String?>(null) }
    var loadingWifi by remember { mutableStateOf(false) }
    var qrFor by remember { mutableStateOf<SavedWifi?>(null) }

    // Passwords on screen: keep them out of screenshots and the recent-apps preview.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val w = (ctx as? android.app.Activity)?.window
        w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!(ctx.applicationContext as com.filex.app.FilexApp).graph.vault.unlocked.value) w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }

    LaunchedEffect(tick) {
        val (p, r) = withContext(Dispatchers.IO) { RootShell.privileged() to RootShell.available() }
        privileged = p; root = r
        current = WifiDns.currentDns(ctx)
    }

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = { Text("Wi-Fi & DNS") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ------------------------------------------------------------ Private DNS
            item {
                if (Build.VERSION.SDK_INT < 28) {
                    FxCard("Private DNS") { Text("Private DNS needs Android 9 or newer.", style = MaterialTheme.typography.bodyMedium) }
                    return@item
                }
                val (mode, host) = current
                val active = WifiDns.presets.firstOrNull { p ->
                    when (p.host) {
                        null -> mode == "off"
                        "" -> mode == "opportunistic" || mode.isNullOrEmpty()
                        else -> mode == "hostname" && host.equals(p.host, true)
                    }
                }
                // What's in use now, big, with how filex can change it.
                com.filex.app.ui.common.HeroCard(
                    if (mode == "off") Icons.Rounded.GppBad else Icons.Rounded.Shield,
                    active?.name ?: host ?: "Automatic",
                    when (mode) {
                        "off" -> "Off: your network's own DNS, not encrypted"
                        "hostname" -> "$host · encrypted on Wi-Fi and mobile data"
                        else -> "Encrypted whenever the network supports it"
                    },
                    tone = if (mode == "off") com.filex.app.ui.common.TileTone.NEUTRAL else com.filex.app.ui.common.TileTone.PRIMARY,
                ) {
                    switching?.let { name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BusyIndicator(Modifier.size(32.dp))
                            Text("Checking $name can be reached, then switching…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    dnsMessage?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                    if (privileged == false) Text(
                        "Without root or Shizuku, tapping a choice copies its address and opens Android's settings: paste it under Private DNS.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            item {
                val (mode, host) = current
                val activeName = WifiDns.presets.firstOrNull { p ->
                    when (p.host) {
                        null -> mode == "off"
                        "" -> mode == "opportunistic" || mode.isNullOrEmpty()
                        else -> mode == "hostname" && host.equals(p.host, true)
                    }
                }?.name
                if (Build.VERSION.SDK_INT >= 28) FxCard("Choose a DNS") {
                    com.filex.app.ui.common.ActionTiles(
                        WifiDns.presets.map { p -> com.filex.app.ui.common.TileOption(p.name, dnsIcon(p.name), p.name, p.note) },
                        activeName,
                    ) { name ->
                        val p = WifiDns.presets.first { it.name == name }
                        // Still checking for root/Shizuku: ignore taps instead of sending the user to Settings by mistake.
        if (switching != null || privileged == null) return@ActionTiles
                        if (privileged == true) scope.launch {
                            switching = p.name; dnsMessage = null
                            dnsMessage = withContext(Dispatchers.IO) { WifiDns.applyDns(p) }
                            switching = null
                            tick++
                        } else {
                            // No permission to change it: hand the address to the system screen.
                            p.host?.takeIf { it.isNotEmpty() }?.let { Intents.copyText(ctx, "Private DNS", it) }
                            Intents.start(ctx, Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                }
            }
            // ------------------------------------------------------------ saved Wi-Fi
            item {
                com.filex.app.ui.common.HeroCard(
                    Icons.Rounded.Wifi, "Saved Wi-Fi passwords",
                    networks?.let { "${it.size} network${if (it.size == 1) "" else "s"}" } ?: "Every network this phone remembers",
                    tone = com.filex.app.ui.common.TileTone.SECONDARY,
                ) {
                    if (!root) {
                        Text(
                            "Needs root: Android keeps saved Wi-Fi passwords in a system file that no app (and not Shizuku) can read. " +
                                "Without root you can still see one: Android Settings → Wi-Fi → the network → Share.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                        return@HeroCard
                    }
                    if (networks == null && !loadingWifi) GridAction("Show saved networks", {
                        scope.launch {
                            loadingWifi = true
                            val r = withContext(Dispatchers.IO) { runCatching { WifiDns.savedNetworks() } }
                            networks = r.getOrNull(); wifiError = r.exceptionOrNull()?.message
                            loadingWifi = false
                        }
                    }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Wifi)
                    if (loadingWifi) BusyIndicator(Modifier.fillMaxWidth())
                    wifiError?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                    networks?.let { if (it.isEmpty()) Text("No saved networks.", style = MaterialTheme.typography.bodySmall) }
                }
            }
            // Two saved configs can share name and password: the position keeps keys unique.
            itemsIndexed(networks.orEmpty(), key = { i, _ -> "wifi:$i" }) { _, w -> WifiRow(w, onQr = { qrFor = w }) }
        }
    }

    qrFor?.let { w ->
        // Drawn off the main thread: rendering a 640 px QR code can stall the dialog's first frame.
        val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, w) {
            value = withContext(Dispatchers.Default) {
                runCatching {
                    val payload = QrPayload.build(QrType.WIFI, QrFields(ssid = w.ssid, wifiPassword = w.password.orEmpty(), wifiSecurity = w.security))
                    payload?.let { QrRenderer.bitmap(it, QrStyle(), 640).asImageBitmap() }
                }.getOrNull()
            }
        }
        AlertDialog(
            onDismissRequest = { qrFor = null },
            title = { Text(w.ssid, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    bmp?.let { Image(it, "Wi-Fi QR code", Modifier.size(260.dp)) }
                    Text("Scan with another phone's camera to join.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { qrFor = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun WifiRow(w: SavedWifi, onQr: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(w.ssid, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        w.password == null -> "Open network (no password)"
                        shown -> w.password
                        else -> "•".repeat(w.password.length.coerceIn(8, 16))
                    },
                    style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                    color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (w.password != null) {
                IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (shown) "Hide" else "Show") }
                IconButton(onClick = { Intents.copyText(ctx, "Wi-Fi password", w.password, secret = true) }) { Icon(Icons.Rounded.ContentCopy, "Copy password") }
            }
            IconButton(onClick = onQr) { Icon(Icons.Rounded.QrCode2, "Share as QR code") }
        }
    }
}

/** A picture for each DNS choice. */
private fun dnsIcon(name: String): androidx.compose.ui.graphics.vector.ImageVector = when {
    name.startsWith("Off") -> Icons.Rounded.CloudOff
    name.startsWith("Automatic") -> Icons.Rounded.AutoMode
    name.contains("Family") -> Icons.Rounded.FamilyRestroom
    name.contains("Security") -> Icons.Rounded.Security
    name.startsWith("Google") -> Icons.Rounded.Public
    name.startsWith("Cloudflare") -> Icons.Rounded.Bolt
    name.startsWith("Quad9") -> Icons.Rounded.Shield
    name.startsWith("AdGuard") -> Icons.Rounded.Block
    name.startsWith("Mullvad") -> Icons.Rounded.VisibilityOff
    else -> Icons.Rounded.Dns
}
