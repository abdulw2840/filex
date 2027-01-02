package com.filex.app.ui.settings

import com.filex.app.ui.common.scrolls
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Image
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.LocalTrayRoom
import com.filex.app.ui.common.MorphTab
import com.filex.app.ui.common.MorphTabs
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.UnderTray
import com.filex.app.ui.common.wallpaper
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.filex.app.ui.theme.pictureStrength
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filex.app.BuildConfig
import com.filex.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.SystemUpdate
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
    ) { padding -> UnderTray(padding) { rest -> Column(Modifier.padding(rest).fillMaxSize()) {
        var part by rememberSaveable { mutableStateOf(Part.LOOK) }
        MorphTabs(Part.entries.map { MorphTab(it, it.icon, it.label) }, part, { part = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), fill = true)
        // Every section is one card, the same as on the tool screens. Each tab starts at its top.
        androidx.compose.runtime.key(part) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp + LocalTrayRoom.current),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                when (part) { Part.LOOK -> LookPart(s, vm); Part.FILES -> FilesPart(s, vm); Part.SAFETY -> SafetyPart(); Part.ABOUT -> { AboutSettings(); TourSettings() } }
            }
        }
    } } }
}

private enum class Part(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    LOOK("Look", Icons.Rounded.Palette), FILES("Files", Icons.Rounded.Folder), SAFETY("Safety", Icons.Rounded.Shield), ABOUT("About", Icons.Rounded.Info)
}

@Composable
private fun LookPart(s: com.filex.app.data.Settings, vm: BrowserViewModel) {
    FxCard("Colors") {
        ColorChoice(s, vm)
        FxLabel("Theme")
        OptionGrid(ThemeMode.entries.map { it to it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, s.themeMode) { vm.setTheme(it) }
        Toggle("Pure black", "True black backgrounds in dark mode, for AMOLED screens", s.pureBlack, vm::setPureBlack)
        Toggle("Glass", glassHint(s), s.glass, vm::setGlass)
    }
    FxCard("Background picture") { WallpaperSettings(s.wallpaper, s.wallpaperAlpha, vm) }
    FxCard("Bars") { BarStyles(s, vm) }
    FxCard("Side menu") {
        FxLabel("How the tools are arranged")
        OptionGrid(com.filex.app.data.ToolsLayout.entries.map { it to it.label }, s.toolsLayout, columns = 3) { vm.setToolsLayout(it) }
        Toggle("Theme button", "Switches between light and dark, beside Settings", s.themeButton, vm::setThemeButton)
    }
    FxCard("Motion") {
        Toggle("Opening animation", "The folder opens and filex appears through it when you start the app", s.openingAnimation, vm::setOpeningAnimation)
        Toggle("Animations", "Screens slide, folders glide, rows move into place. Off: everything switches instantly.", s.animations, vm::setAnimations)
    }
}

@Composable
private fun FilesPart(s: com.filex.app.data.Settings, vm: BrowserViewModel) {
    FxCard("Browser") {
        Toggle("Dual pane", "Two folders side by side. Turn off for one full-width pane.", s.dualPane, vm::setDualPane)
        Toggle("Show hidden files", "Files and folders starting with a dot", s.showHidden, vm::setShowHidden)
        Toggle(stringResource(R.string.settings_fuzzy), stringResource(R.string.settings_fuzzy_hint), s.fuzzySearch, vm::setFuzzySearch)
        Toggle("Thumbnails", "Previews for images and videos", s.thumbnails, vm::setThumbnails)
        Toggle("Reopen last folders", "Off: filex always starts in internal storage", s.rememberFolders, vm::setRememberFolders)
        Toggle("Confirm before deleting", null, s.confirmDelete, vm::setConfirmDelete)
    }
    FxCard("Access to system folders") {
        Toggle(
            "Root access",
            "Browse and edit system folders like /\u2060data and /\u2060system (needs Magisk, KernelSU or APatch)",
            s.rootEnabled, vm::setRootEnabled,
        )
        ShizukuStatus()
    }
}

@Composable
private fun SafetyPart() {
    RecycleBinSettings()
    VaultSettings()
    BackupSettings()
    TempFilesSettings()
}

/** What the glass theme does together with the other choices made here. */
@Composable
private fun glassHint(s: com.filex.app.data.Settings): String = when {
    !s.glass -> "See-through cards, bars and windows, over a soft glow or your background picture"
    s.wallpaper.isNotEmpty() -> "Your background picture shows softly through the cards"
    s.pureBlack && androidx.compose.material3.MaterialTheme.colorScheme.background == androidx.compose.ui.graphics.Color.Black -> "The page stays true black, and the cards are glass on it"
    else -> "Over a soft glow in your color. With a background picture, that shows through instead."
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
    FxCard("Recycle bin") {
        Toggle("Use the recycle bin", "Deleted files can be restored until the bin is emptied", on) { on = it; bin.enabled = it }
        if (on) {
            FxLabel("Keep deleted files for")
            OptionGrid(listOf(1 to "1 day", 3 to "3 days", 7 to "7 days", 30 to "30 days"), days) { days = it; bin.retentionDays = it }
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
    var pin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    FxCard("Vault") {
        Toggle(
            "Lock vault to this phone",
            "A copied vault folder can't be opened on any other device, even with your PIN. " +
                "If you uninstall filex or reset the phone, the vault can't be opened anymore.",
            bound,
        ) { ask = it }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    ask?.let { on ->
        com.filex.app.ui.common.AlertDialog(
            onDismissRequest = { ask = null },
            icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Lock, null) },
            title = { Text(if (on) "Lock the vault to this phone?" else "Remove the phone lock?") },
            text = {
                Column(Modifier.scrolls()) {
                Text(
                    if (on) "The vault's keys get a second lock that lives in this phone's security chip and can't be copied. " +
                        "Copied vault files become useless elsewhere.\n\nImportant: uninstalling filex, clearing its data or resetting the phone " +
                        "destroys that lock, and then nobody can open the vault, not even with the right PIN. Take your files out first if you plan to do that."
                    else "The vault will open with just your PIN again, also after reinstalling filex. Copied vault files could then be attacked by guessing the PIN.",
                )
                if (!on) androidx.compose.material3.OutlinedTextField(
                    pin, { v -> pin = v.filter(Char::isDigit).take(12) }, label = { Text("Your vault PIN") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = on || pin.length >= 4, onClick = {
                    ask = null
                    val typed = pin
                    pin = ""
                    // Working out the key from the PIN takes a moment: not on the main thread.
                    scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { vault.setBoundToDevice(on, typed) } }
                        r.onSuccess { bound = on; error = null }.onFailure { error = it.message }
                    }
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
            val tone = com.filex.app.ui.common.WallpaperState.soft?.tone
            val glass = com.filex.app.ui.theme.LocalLook.current.glass
            val most = androidx.compose.runtime.remember(cs, tone, glass) { cs.pictureStrength(1f, tone, glass) }
            com.filex.app.ui.theme.Unfold(v > most + 0.005f) {
                Text(
                    "With Glass on, this picture shows at ${(most * 100).toInt()}% at most, so text on it stays readable.",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        }
    }
}


/** The welcome tour and the tips: both can be brought back. */
@Composable
private fun TourSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var done by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    FxCard(stringResource(R.string.tour_settings_title)) {
        FxLabel(stringResource(R.string.tour_settings_text))
        com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction(stringResource(R.string.tour_settings_tips), {
                com.filex.app.ui.common.Hints.reset(ctx); done = true
            }, icon = Icons.Rounded.Lightbulb)
            com.filex.app.ui.common.GridAction(stringResource(R.string.tour_settings_tour), {
                ctx.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE).edit().putBoolean("done", false).commit()
                (ctx as? android.app.Activity)?.recreate()
            }, icon = Icons.Rounded.AutoAwesome)
        }
        if (done) Text(stringResource(R.string.tour_settings_tips_done), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/** Version, update check and reminders, the channel, bug reports and the source. */
@Composable
private fun AboutSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val release by com.filex.app.core.update.Updates.available.collectAsState()
    var auto by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.filex.app.core.update.Updates.autoCheck(ctx)) }
    var checking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var result by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var report by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var lastCheck by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(com.filex.app.core.update.Updates.lastCheck(ctx)) }
    fun view(url: String) = com.filex.app.util.Intents.start(
        ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    FxCard(stringResource(R.string.about_title)) {
        Text("filex ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
        val status = when {
            checking -> stringResource(R.string.about_checking)
            result != null -> result!!
            release != null -> stringResource(R.string.about_update_available, release!!.version)
            lastCheck > 0 -> stringResource(
                R.string.about_up_to_date_checked,
                android.text.format.DateUtils.getRelativeTimeSpanString(lastCheck, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
            )
            else -> stringResource(R.string.about_not_checked)
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (release != null && !checking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        val upToDate = stringResource(R.string.about_up_to_date)
        val newer = stringResource(R.string.about_update_available)
        val failed = stringResource(R.string.about_check_failed)
        com.filex.app.ui.common.BalancedGrid {
            release?.let { r ->
                com.filex.app.ui.common.GridAction(stringResource(R.string.about_get_update, r.version), {
                    com.filex.app.ui.common.UpdateUi.open.value = true
                }, icon = Icons.Rounded.SystemUpdate)
            }
            com.filex.app.ui.common.GridAction(stringResource(R.string.about_check_now), {
                scope.launch {
                    checking = true; result = null
                    val r = com.filex.app.core.update.Updates.check(ctx)
                    checking = false
                    lastCheck = com.filex.app.core.update.Updates.lastCheck(ctx)
                    result = when (r) {
                        is com.filex.app.core.update.Updates.Result.Newer -> newer.format(r.release.version)
                        is com.filex.app.core.update.Updates.Result.UpToDate -> upToDate.format(BuildConfig.VERSION_NAME)
                        is com.filex.app.core.update.Updates.Result.Failed -> failed.format(r.reason)
                    }
                    if (r is com.filex.app.core.update.Updates.Result.Newer) com.filex.app.ui.common.UpdateUi.open.value = true
                }
            }, icon = Icons.Rounded.Refresh, enabled = !checking)
        }
        Toggle(stringResource(R.string.about_reminders), stringResource(R.string.about_reminders_text), auto) {
            auto = it
            com.filex.app.core.update.Updates.setAutoCheck(ctx, it)
            com.filex.app.core.update.Updates.markChoiceShown(ctx)
        }
        com.filex.app.ui.common.GridAction(stringResource(R.string.about_channel), { view(com.filex.app.util.Links.TELEGRAM) }, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.Send)
        com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction(stringResource(R.string.about_report), { report = true }, icon = Icons.Rounded.BugReport)
            com.filex.app.ui.common.GridAction(stringResource(R.string.about_source), { view("https://github.com/" + com.filex.app.core.update.Updates.REPO) }, icon = Icons.Rounded.Code)
        }
        FxLabel(stringResource(R.string.about_license))
    }
    if (report) ReportProblemDialog { report = false }
}

/** Save filex's choices to a file, or bring them back from one. */
@Composable
private fun BackupSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val repo = (ctx.applicationContext as com.filex.app.FilexApp).graph.settings
    var msg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var failed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var pending by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.filex.app.data.SettingsBackup.Contents?>(null) }
    var restoring by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { com.filex.app.data.SettingsBackup.export(ctx, repo, uri) }
            failed = r.isFailure
            msg = r.fold({ n -> ctx.resources.getQuantityString(R.plurals.backup_saved, n, n) }, { e -> ctx.getString(R.string.backup_failed, e.message ?: e.javaClass.simpleName) })
        }
    }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching { com.filex.app.data.SettingsBackup.read(ctx, uri) }
                .onSuccess { c -> if (c.count == 0) { failed = true; msg = ctx.getString(R.string.backup_empty) } else { msg = null; pending = c } }
                .onFailure { e -> failed = true; msg = e.message ?: ctx.getString(R.string.backup_not_a_backup) }
        }
    }
    FxCard(stringResource(R.string.backup_title)) {
        FxLabel(stringResource(R.string.backup_text))
        com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction(stringResource(R.string.backup_save), { save.launch(com.filex.app.data.SettingsBackup.suggestedName()) }, icon = Icons.Rounded.SaveAlt)
            com.filex.app.ui.common.GridAction(stringResource(R.string.backup_restore), {
                open.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }, icon = Icons.Rounded.SettingsBackupRestore)
        }
        msg?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    }
    pending?.let { c ->
        val date = androidx.compose.runtime.remember(c) {
            runCatching {
                val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(f.parse(c.saved)!!)
            }.getOrDefault(c.saved)
        }
        com.filex.app.ui.common.AlertDialog(
            onDismissRequest = { if (!restoring) pending = null },
            icon = { Icon(Icons.Rounded.SettingsBackupRestore, null) },
            title = { Text(androidx.compose.ui.res.pluralStringResource(R.plurals.backup_confirm_title, c.count, c.count)) },
            text = { Text(stringResource(R.string.backup_confirm_text, c.version.ifEmpty { "?" }, date)) },
            confirmButton = {
                androidx.compose.material3.Button(enabled = !restoring, onClick = {
                    restoring = true
                    scope.launch {
                        runCatching { com.filex.app.data.SettingsBackup.restore(ctx, repo, c) }
                            .onSuccess { n ->
                                com.filex.app.util.Intents.toast(ctx, ctx.resources.getQuantityString(R.plurals.backup_restored, n, n))
                                // Screens read some choices when they open: start fresh so every one of them applies.
                                (ctx as? android.app.Activity)?.recreate()
                            }
                            .onFailure { e -> restoring = false; pending = null; failed = true; msg = ctx.getString(R.string.backup_failed, e.message ?: e.javaClass.simpleName) }
                    }
                }) { Text(stringResource(R.string.backup_restore_button)) }
            },
            dismissButton = { androidx.compose.material3.TextButton(enabled = !restoring, onClick = { pending = null }) { Text(stringResource(R.string.backup_cancel)) } },
        )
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
    FxCard("Temporary files") {
        Text(size?.let { com.filex.app.util.Format.size(it) } ?: "Measuring…", style = MaterialTheme.typography.headlineSmall)
        FxLabel("Copies filex makes to show files from places other apps can't read (Android/data, archives, TeleDrive), converted documents and previews. They are deleted automatically; nothing here is your own data.")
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
