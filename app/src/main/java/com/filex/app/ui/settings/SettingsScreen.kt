package com.filex.app.ui.settings

import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Image
import com.filex.app.ui.common.wallpaper
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filex.app.BuildConfig
import com.filex.app.data.ThemeMode
import com.filex.app.ui.browser.BrowserViewModel

@Composable
fun SettingsScreen(vm: BrowserViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val s by vm.settings.collectAsState()
    // The browser isn't on screen while Settings is open, so its messages (e.g. "Root access was not granted") would be lost.
    val msgCtx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(vm) { vm.messages.collect { com.filex.app.util.Intents.toast(msgCtx, it) } }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        // Every section is one card, the same as on the tool screens.
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            com.filex.app.ui.common.FxCard("Appearance") {
                com.filex.app.ui.common.FxLabel("Theme")
                com.filex.app.ui.common.OptionGrid(ThemeMode.entries.map { it to it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, s.themeMode) { vm.setTheme(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Toggle("Dynamic color", "Use colors from your phone's wallpaper", s.dynamicColor, vm::setDynamicColor)
                }
                if (s.wallpaper.isNotEmpty()) Toggle(
                    "Colors from background picture", "Build the app's colors from the picture you chose below, instead of the phone wallpaper",
                    s.colorsFromPicture, vm::setColorsFromPicture,
                )
            }
            com.filex.app.ui.common.FxCard("Browser") {
                Toggle("Dual pane", "Two folders side by side. Turn off for one full-width pane.", s.dualPane, vm::setDualPane)
                Toggle("Show hidden files", "Files and folders starting with a dot", s.showHidden, vm::setShowHidden)
                Toggle("Thumbnails", "Previews for images and videos", s.thumbnails, vm::setThumbnails)
                Toggle("Confirm before deleting", null, s.confirmDelete, vm::setConfirmDelete)
                Toggle("Reopen last folders", "Off: filex always starts in internal storage", s.rememberFolders, vm::setRememberFolders)
            }
            com.filex.app.ui.common.FxCard("Background picture") { WallpaperSettings(s.wallpaper, s.wallpaperAlpha, vm) }
            RecycleBinSettings()
            VaultSettings()
            TempFilesSettings()
            TourSettings()
            com.filex.app.ui.common.FxCard("Advanced") {
                Toggle(
                    "Root access",
                    "Browse and edit system folders like /data and /system (needs Magisk, KernelSU or APatch)",
                    s.rootEnabled, vm::setRootEnabled,
                )
                ShizukuStatus()
            }
            com.filex.app.ui.common.FxCard("About") {
                Text("filex ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                val ctx = androidx.compose.ui.platform.LocalContext.current
                com.filex.app.ui.common.GridAction("Updates & support on Telegram · @AGitLord", {
                    com.filex.app.util.Intents.start(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.filex.app.util.Links.TELEGRAM)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.Send)
            }
            Spacer(Modifier.size(12.dp))
        }
    }
}


@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    com.filex.app.ui.common.FxSwitchRow(title, subtitle, checked, onChange = onChange)

/** Shizuku: lets the app manager freeze / hide / uninstall without root. */
@Composable
private fun ShizukuStatus() {
    var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(tick) {
        status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                com.filex.app.core.apps.RootShell.hasShizuku() -> 2
                com.filex.app.core.apps.RootShell.shizukuNeedsPermission() -> 1
                else -> 0
            }
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++ }
    DisposableShizukuListener { tick++ }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Shizuku", style = MaterialTheme.typography.bodyLarge)
            Text(
                when (status) {
                    2 -> "Active. Works with Shizuku and forks such as Shizuku Next. Without root it opens Android/data and other hidden folders and powers the app manager."
                    1 -> "Running, but filex isn't allowed yet"
                    else -> "Not active. Start Shizuku (or a fork such as Shizuku Next) from its own app, then come back. Only needed without root."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (status == 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // No "open Shizuku's website" button: it's no longer maintained and forks are what people use.
        // The button shows the state; it is only pressable when there's something to do (allowing filex).
        androidx.compose.material3.FilledTonalButton(
            onClick = { com.filex.app.core.apps.RootShell.requestShizuku() },
            enabled = status == 1,
        ) { Text(when (status) { 2 -> "Active"; 1 -> "Allow"; else -> "Not active" }, maxLines = 1, softWrap = false) }
    }
}

@Composable
private fun DisposableShizukuListener(onChange: () -> Unit) {
    val cb = androidx.compose.runtime.rememberUpdatedState(onChange)
    androidx.compose.runtime.DisposableEffect(Unit) {
        val l = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> cb.value() }
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(l) }
        onDispose { runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(l) } }
    }
}

@Composable
private fun RecycleBinSettings() {
    val bin = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.filex.app.FilexApp).graph.recycleBin
    var on by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(bin.enabled == true) }
    var days by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(bin.retentionDays) }
    com.filex.app.ui.common.FxCard("Recycle bin") {
        Toggle("Use the recycle bin", "Deleted files can be restored until the bin is emptied", on) { on = it; bin.enabled = it }
        if (on) {
            com.filex.app.ui.common.FxLabel("Keep deleted files for")
            com.filex.app.ui.common.OptionGrid(listOf(1 to "1 day", 3 to "3 days", 7 to "7 days", 30 to "30 days"), days) { days = it; bin.retentionDays = it }
        }
    }
}

@Composable
private fun VaultSettings() {
    val vault = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.filex.app.FilexApp).graph.vault
    // Reads files: off the main thread.
    val info by androidx.compose.runtime.produceState<Pair<Boolean, Boolean>?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { vault.exists() to vault.boundToDevice }.getOrDefault(false to false) }
    }
    val (exists, boundNow) = info ?: return
    if (!exists) return
    var bound by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(boundNow) }
    var ask by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    com.filex.app.ui.common.FxCard("Vault") {
        Toggle(
            "Lock vault to this phone",
            "A copied vault folder can't be opened on any other device, even with your PIN. " +
                "If you uninstall filex or reset the phone, the vault can't be opened anymore.",
            bound,
        ) { ask = it }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    ask?.let { on ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ask = null },
            icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Lock, null) },
            title = { Text(if (on) "Lock the vault to this phone?" else "Remove the phone lock?") },
            text = {
                Text(
                    if (on) "The vault's keys get a second lock that lives in this phone's security chip and can't be copied. " +
                        "Copied vault files become useless elsewhere.\n\nImportant: uninstalling filex, clearing its data or resetting the phone " +
                        "destroys that lock, and then nobody can open the vault, not even with the right PIN. Take your files out first if you plan to do that."
                    else "The vault will open with just your PIN again, also after reinstalling filex. Copied vault files could then be attacked by guessing the PIN.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    ask = null
                    runCatching { vault.setBoundToDevice(on) }.onSuccess { bound = on; error = null }.onFailure { error = it.message }
                }) { Text(if (on) "Lock to this phone" else "Remove lock") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { ask = null }) { Text("Cancel") } },
        )
    }
}

/** Own picture behind the file lists, with how strongly it shows. No picture = the normal plain background. */
@Composable
private fun WallpaperSettings(path: String, alpha: Float, vm: com.filex.app.ui.browser.BrowserViewModel) {
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) vm.setWallpaper(uri) }
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (path.isNotEmpty()) coil3.compose.AsyncImage(
                java.io.File(path), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
            )
            Column(Modifier.weight(1f).padding(start = if (path.isNotEmpty()) 12.dp else 0.dp)) {
                Text(if (path.isEmpty()) "Off: plain background" else "Shown behind the file lists and tools",
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        com.filex.app.ui.common.BalancedGrid(Modifier.padding(top = 10.dp)) {
            com.filex.app.ui.common.GridAction(if (path.isEmpty()) "Choose picture" else "Change", {
                pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }, icon = Icons.Rounded.Image)
            if (path.isNotEmpty()) com.filex.app.ui.common.GridAction("Remove", { vm.setWallpaper(null) }, icon = Icons.Rounded.Close)
        }
        if (path.isNotEmpty()) {
            // Capped at 60 %: a fully visible picture makes the file names hard to read.
            var v by androidx.compose.runtime.remember(alpha) { androidx.compose.runtime.mutableFloatStateOf(alpha.coerceIn(0.05f, 0.6f)) }
            Text("Visibility ${(v * 100).toInt()}%", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
            androidx.compose.material3.Slider(v, { v = it }, valueRange = 0.05f..0.6f, onValueChangeFinished = { vm.setWallpaperAlpha(v) })
        }
    }
}


/** Shows the swipe-through welcome tour again (it only appears by itself on the very first start). */
@Composable
private fun TourSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    com.filex.app.ui.common.FxCard("Welcome tour") {
        com.filex.app.ui.common.FxLabel("The pages that introduce filex and its permissions. Nothing you've set up is changed.")
        com.filex.app.ui.common.GridAction("Show the tips again", {
            com.filex.app.ui.common.Hints.reset(ctx)
            com.filex.app.util.Intents.toast(ctx, "Tips will show again")
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.AutoAwesome)
        com.filex.app.ui.common.GridAction("Show the welcome tour again", {
            ctx.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE).edit().putBoolean("done", false).commit()
            (ctx as? android.app.Activity)?.recreate()
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.AutoAwesome)
    }
}

/** How much room filex's temporary copies take, and a way to clear them. */
@Composable
private fun TempFilesSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val size by androidx.compose.runtime.produceState<Long?>(null, tick) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.util.TempFiles.size(ctx) }
    }
    com.filex.app.ui.common.FxCard("Temporary files") {
        Text(size?.let { com.filex.app.util.Format.size(it) } ?: "Measuring…", style = MaterialTheme.typography.headlineSmall)
        com.filex.app.ui.common.FxLabel("Copies filex makes to show files from places other apps can't read (Android/data, archives, TeleDrive), converted documents and previews. They are deleted automatically; nothing here is your own data.")
        com.filex.app.ui.common.GridAction("Clear now", {
            scope.launch {
                val before = size ?: 0L
                val after = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.util.TempFiles.clear(ctx); com.filex.app.util.TempFiles.size(ctx) }
                com.filex.app.util.Intents.toast(ctx, "Freed ${com.filex.app.util.Format.size((before - after).coerceAtLeast(0))}")
                tick++
            }
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Close, enabled = (size ?: 0L) > 0L)
    }
}
