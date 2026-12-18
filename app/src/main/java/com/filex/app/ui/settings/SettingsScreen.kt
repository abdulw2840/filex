package com.filex.app.ui.settings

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
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Header("Appearance")
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("Theme", style = MaterialTheme.typography.bodyLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    ThemeMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = s.themeMode == m,
                            onClick = { vm.setTheme(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                            icon = {},
                        ) { Text(m.name.lowercase().replaceFirstChar { it.uppercase() }) }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Toggle("Dynamic color", "Use colors from your phone's wallpaper", s.dynamicColor, vm::setDynamicColor)
            }
            if (s.wallpaper.isNotEmpty()) Toggle(
                "Colors from background picture", "Build the app's colors from the picture you chose below, instead of the phone wallpaper",
                s.colorsFromPicture, vm::setColorsFromPicture,
            )
            Header("Browser")
            Toggle("Dual pane", "Two folders side by side. Turn off for one full-width pane.", s.dualPane, vm::setDualPane)
            Toggle("Show hidden files", "Files and folders starting with a dot", s.showHidden, vm::setShowHidden)
            Toggle("Thumbnails", "Previews for images and videos", s.thumbnails, vm::setThumbnails)
            Toggle("Confirm before deleting", null, s.confirmDelete, vm::setConfirmDelete)
            Toggle("Reopen last folders", "Off: filex always starts in internal storage", s.rememberFolders, vm::setRememberFolders)
            WallpaperSettings(s.wallpaper, s.wallpaperAlpha, vm)
            RecycleBinSettings()
            VaultSettings()
            Header("Advanced")
            Toggle(
                "Root access",
                "Browse and edit system folders like /data and /system (needs Magisk, KernelSU or APatch)",
                s.rootEnabled, vm::setRootEnabled,
            )
            ShizukuStatus()
            Header("About")
            Text(
                "filex ${BuildConfig.VERSION_NAME}",
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Header(t: String) {
    Text(
        t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = onChange)
    }
}

/** Shizuku: lets the app manager freeze / hide / uninstall without root. */
@Composable
private fun ShizukuStatus() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Shizuku", style = MaterialTheme.typography.bodyLarge)
            Text(
                when (status) {
                    2 -> "Allowed: the app manager can freeze, hide and uninstall without root"
                    1 -> "Running, but filex isn't allowed yet"
                    else -> "Not running or not installed. Without root, Shizuku unlocks app-manager actions."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (status == 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (status) {
            1 -> androidx.compose.material3.FilledTonalButton(onClick = { com.filex.app.core.apps.RootShell.requestShizuku() }) { Text("Allow") }
            0 -> androidx.compose.material3.TextButton(onClick = {
                val launch = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                runCatching {
                    ctx.startActivity(
                        launch ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/"))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }) { Text("Open") }
            else -> androidx.compose.material3.Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
        }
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
    Header("Recycle bin")
    Toggle("Use the recycle bin", "Deleted files can be restored until the bin is emptied", on) { on = it; bin.enabled = it }
    if (on) Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Keep deleted files for", style = MaterialTheme.typography.bodyLarge)
        val opts = listOf(1 to "1 day", 3 to "3 days", 7 to "7 days", 30 to "30 days")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            opts.forEachIndexed { i, (d, label) ->
                SegmentedButton(
                    selected = days == d, onClick = { days = d; bin.retentionDays = d },
                    shape = SegmentedButtonDefaults.itemShape(i, opts.size), icon = {},
                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
private fun VaultSettings() {
    val vault = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.filex.app.FilexApp).graph.vault
    if (!vault.exists()) return
    var bound by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(vault.boundToDevice) }
    var ask by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    Header("Vault")
    Toggle(
        "Lock vault to this phone",
        "A copied vault folder can't be opened on any other device, even with your PIN. " +
            "If you uninstall filex or reset the phone, the vault can't be opened anymore.",
        bound,
    ) { ask = it }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp)) }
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (path.isNotEmpty()) coil3.compose.AsyncImage(
                java.io.File(path), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
            )
            Column(Modifier.weight(1f).padding(start = if (path.isNotEmpty()) 12.dp else 0.dp)) {
                Text("Background picture", style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                Text(if (path.isEmpty()) "Off: plain background" else "Shown behind the file lists",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilledTonalButton(onClick = {
                pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text(if (path.isEmpty()) "Choose picture" else "Change") }
            if (path.isNotEmpty()) androidx.compose.material3.OutlinedButton(onClick = { vm.setWallpaper(null) }) { Text("Remove") }
        }
        if (path.isNotEmpty()) {
            var v by androidx.compose.runtime.remember(alpha) { androidx.compose.runtime.mutableFloatStateOf(alpha) }
            Text("Visibility ${(v * 100).toInt()}%", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
            androidx.compose.material3.Slider(v, { v = it }, valueRange = 0.05f..1f, onValueChangeFinished = { vm.setWallpaperAlpha(v) })
        }
    }
}
