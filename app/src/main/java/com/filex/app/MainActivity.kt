package com.filex.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.rememberTransition
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.filex.app.ui.Screen
import com.filex.app.ui.Step
import com.filex.app.ui.cleaner.CleanerScreen
import com.filex.app.ui.pdf.PdfToolsScreen
import com.filex.app.ui.pdf.PdfViewerScreen
import com.filex.app.ui.qr.QrScreen
import com.filex.app.ui.apps.AppManagerScreen
import com.filex.app.ui.apps.InstallerDialog
import com.filex.app.ui.browser.BrowserScreen
import com.filex.app.ui.editor.EditorScreen
import com.filex.app.ui.viewer.ImageViewerScreen
import com.filex.app.ui.viewer.MediaPlayerScreen
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.permission.PermissionScreen
import com.filex.app.ui.permission.StoragePermission
import com.filex.app.ui.settings.SettingsScreen
import com.filex.app.ui.theme.FilexTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background

class MainActivity : ComponentActivity() {
    private val vm: BrowserViewModel by viewModels()
    private val openPlayer = kotlinx.coroutines.flow.MutableStateFlow(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // Later reads of `intent` (and a recreated activity) see the newest one, not the one filex started with.
        setIntent(intent)
        routeIncomingIntent(intent)
    }

    /**
     * Another app's intent can carry extras filex can't even unpack (a class it doesn't know): reading any extra then
     * throws. Such an intent is ignored (filex just opens) instead of crashing on start.
     */
    private fun routeIncomingIntent(intent: android.content.Intent?) {
        try {
            route(intent)
        } catch (e: RuntimeException) {
            android.util.Log.w("filex", "Ignored an intent filex couldn't read", e)
        }
    }

    private fun route(intent: android.content.Intent?) {
        // "Sharing this phone" notification: its screen, with the addresses and the Stop button.
        if (intent?.getBooleanExtra(com.filex.app.core.net.share.ShareService.EXTRA_OPEN, false) == true) {
            intent.removeExtra(com.filex.app.core.net.share.ShareService.EXTRA_OPEN)
            vm.openScreen(com.filex.app.ui.Screen.Net(share = true))
            return
        }
        if (intent?.getBooleanExtra(com.filex.app.core.localsend.LocalSendService.EXTRA_OPEN, false) == true) {
            intent.removeExtra(com.filex.app.core.localsend.LocalSendService.EXTRA_OPEN)
            vm.openScreen(com.filex.app.ui.Screen.LocalSend())
            return
        }
        // A task notification was tapped: open the screen that owns it, or its progress dialog.
        if (intent != null && intent.hasExtra(com.filex.app.core.ops.OperationService.EXTRA_OPEN_TASK)) {
            val id = intent.getLongExtra(com.filex.app.core.ops.OperationService.EXTRA_OPEN_TASK, -1)
            val origin = intent.getStringExtra(com.filex.app.core.ops.OperationService.EXTRA_ORIGIN)
            intent.removeExtra(com.filex.app.core.ops.OperationService.EXTRA_OPEN_TASK)
            vm.openTaskFromNotification(id, origin)
            return
        }
        intent?.getStringExtra(com.filex.app.ui.browser.EXTRA_SHORTCUT)?.let { p ->
            val sig = intent.getStringExtra(com.filex.app.util.Shortcuts.EXTRA_SIG)
            intent.removeExtra(com.filex.app.ui.browser.EXTRA_SHORTCUT)
            intent.removeExtra(com.filex.app.util.Shortcuts.EXTRA_SIG)
            vm.openShortcut(p, sig)
            return
        }
        val action = intent?.action
        // filex downloader: a link from a browser (external download manager) or shared as text.
        if (intent?.component?.className?.endsWith(".DownloadWithFilex") == true && !intent.getBooleanExtra("filex.handled", false)) {
            intent.putExtra("filex.handled", true)
            val link = if (action == android.content.Intent.ACTION_SEND)
                intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.let { Regex("https?://\\S+").find(it)?.value }
            else intent.dataString
            vm.openScreen(com.filex.app.ui.Screen.Downloader(link))
            return
        }
        // Shared into one of filex's share targets (Media tools / PDF tools / Locate in folder).
        if ((action == android.content.Intent.ACTION_SEND || action == android.content.Intent.ACTION_SEND_MULTIPLE) &&
            intent.getBooleanExtra("filex.handled", false).not()
        ) {
            val target = intent.component?.className?.substringAfterLast('.')
            // A malformed share from another app must not crash filex.
            val uris = runCatching {
                if (action == android.content.Intent.ACTION_SEND)
                    listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(intent, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
                else androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
            }.getOrDefault(emptyList())
            val mode = when (target) {
                "ShareToMediaTools" -> com.filex.app.ui.browser.SharedMode.MEDIA
                "ShareToPdfTools" -> com.filex.app.ui.browser.SharedMode.PDF
                "ShareLocate" -> com.filex.app.ui.browser.SharedMode.LOCATE
                "ShareLocalSend" -> com.filex.app.ui.browser.SharedMode.LOCALSEND
                else -> null
            }
            if (mode != null && uris.isNotEmpty()) { intent.putExtra("filex.handled", true); vm.openShared(uris, mode) }
        }
        if ((action == android.content.Intent.ACTION_VIEW || action == android.content.Intent.ACTION_EDIT) &&
            intent.data != null && intent.getBooleanExtra("filex.handled", false).not()
        ) {
            intent.putExtra("filex.handled", true)
            // Which "Open with" entry was picked: the alias name tells.
            val mode = when (intent.component?.className?.substringAfterLast('.')) {
                "LocateInFilex" -> com.filex.app.ui.browser.IncomingMode.LOCATE
                "EditInFilex" -> com.filex.app.ui.browser.IncomingMode.EDIT
                else -> com.filex.app.ui.browser.IncomingMode.OPEN
            }
            vm.openIncoming(intent.data!!, mode)
        }
        if (intent?.getBooleanExtra(com.filex.app.core.recorder.RecorderService.EXTRA_OPEN, false) == true) {
            intent.removeExtra(com.filex.app.core.recorder.RecorderService.EXTRA_OPEN)
            vm.openScreen(com.filex.app.ui.Screen.Recorder)
        }
        if (intent?.getBooleanExtra(com.filex.app.core.media.PlaybackService.EXTRA_OPEN_PLAYER, false) == true) {
            intent.removeExtra(com.filex.app.core.media.PlaybackService.EXTRA_OPEN_PLAYER)
            openPlayer.value = true
        }
    }

    /** While a copy, compression, extraction… is running and filex is open, the screen stays on. */
    /**
     * While the vault is unlocked, its decrypted photos and files must not show up in the recent-apps
     * preview or in screenshots / screen recordings (the same protection banking apps use).
     */
    private val vaultOnScreen = kotlinx.coroutines.flow.MutableStateFlow(false)

    private fun hideVaultFromRecents() {
        val vault = (application as FilexApp).graph.vault
        lifecycleScope.launch {
            // Also on the PIN pad and the recovery question, not only once it's open.
            kotlinx.coroutines.flow.combine(vault.unlocked, vaultOnScreen, com.filex.app.ui.common.PrivateScreens.shown) { open, shown, others -> open || shown || others > 0 }.collect { hide ->
                if (hide) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    private fun keepScreenOnWhileBusy() {
        val ops = (application as FilexApp).graph.operations
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                ops.tasks.collect { list ->
                    if (list.any { it.isActive }) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Leaving filex locks the vault (and wipes anything decrypted for viewing).
        if (!isChangingConfigurations) (application as FilexApp).graph.let { g ->
            g.vault.hide()
            g.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { g.vault.lock() }
        }
    }

    /** Settings → Animations, mirrored here so the opening animation knows before the settings file is read. */
    private val motionPrefs by lazy { getSharedPreferences("filex_motion", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Opening: filex draws the same icon in the same spot, so Android's splash just steps aside and
        // the folder-opening animation carries on from it.
        val opening = savedInstanceState == null && motionPrefs.getBoolean("opening", false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && opening) {
            splashScreen.setOnExitAnimationListener { splash -> splash.remove() }
        }
        if (savedInstanceState == null) {
            routeIncomingIntent(intent)
            com.filex.app.ui.common.Hints.countStart(this)
        }
        lifecycleScope.launch {
            (application as FilexApp).graph.settings.settings.collect { s ->
                com.filex.app.ui.common.WallpaperState.path = s.wallpaper
                com.filex.app.ui.common.WallpaperState.alpha = s.wallpaperAlpha
                if (motionPrefs.getBoolean("on", true) != s.animations || motionPrefs.getBoolean("opening", false) != s.openingAnimation) {
                    motionPrefs.edit().putBoolean("on", s.animations).putBoolean("opening", s.openingAnimation).apply()
                }
            }
        }
        keepScreenOnWhileBusy()
        hideVaultFromRecents()
        // Shortcuts pinned by older versions get signed once, so they keep opening their file.
        Thread { runCatching { com.filex.app.util.Shortcuts.signOldPinned(applicationContext) } }.apply { priority = Thread.MIN_PRIORITY }.start()
        setContent {
            val settings by vm.settings.collectAsState()
            FilexTheme(settings.themeMode, settings.dynamicColor, settings.wallpaper.takeIf { settings.colorsFromPicture && it.isNotEmpty() }, settings.pureBlack, settings.accent, com.filex.app.ui.theme.Look(settings.trayStyle, settings.topStyle, settings.glass)) {
            val motion = remember { motionPrefs.getBoolean("on", true) }.let { early -> if (vm.settingsLoaded) settings.animations else early }
            androidx.compose.runtime.CompositionLocalProvider(com.filex.app.ui.theme.LocalMotion provides motion) {
            var revealing by remember { mutableStateOf(opening) }
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
              val nowDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
              com.filex.app.ui.theme.ThemeRevealHost(
                  this@MainActivity, MaterialTheme.colorScheme.primary,
                  switch = { vm.setTheme(if (nowDark) com.filex.app.data.ThemeMode.LIGHT else com.filex.app.data.ThemeMode.DARK) },
              ) {
                var granted by remember { mutableStateOf(StoragePermission.granted(this@MainActivity)) }
                val stack = vm.stack
                // When all of this goes: the work of documents that are covered by another page is put away.
                DisposableEffect(Unit) { onDispose { if (!isChangingConfigurations) stack.forEach { (it as? Screen.PdfLive)?.onGone?.invoke() } } }
                val pop: () -> Unit = stack::back
                val push: (Screen) -> Unit = stack::open
                // In the order they were asked for: making room after a page has opened would close it again.
                LaunchedEffect(Unit) { vm.steps.collect { st -> when (st) { is Step.Open -> push(st.screen); is Step.To -> stack.front(st.front) } } }
                // Leaving the vault locks it. A viewer opened from it sits on top of it, so the vault stays open for that.
                val inVault = stack.any { it is Screen.Vault }
                // A page with something unsaved outlasts the vault's own; if it shows something from there, that's still not for the recent apps.
                val secret = inVault || stack.any { s -> s is Screen.Editor && s.path?.let(vm::isVaultCopy) == true || s is Screen.PdfLive && s.paths.any(vm::isVaultCopy) }
                LaunchedEffect(secret) { vaultOnScreen.value = secret }
                LaunchedEffect(inVault) {
                    if (!inVault) vm.awaitVaultArchiveLeft()
                    if (!inVault) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { (application as FilexApp).graph.vault.lock() }
                }
                // Tapping the music notification brings the player back.
                LaunchedEffect(Unit) {
                    openPlayer.collect { if (it && stack.lastOrNull() !is Screen.Music) push(Screen.Music(emptyList(), 0)); openPlayer.value = false }
                }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    granted = StoragePermission.granted(this@MainActivity)
                    if (granted) vm.start()
                }
                                val fs = (application as FilexApp).graph.fs
                // "Show in folder" from any viewer: back to the browser, file highlighted.
                val locate: (String) -> Unit = { p -> stack.showFiles(); vm.locate(p) }
                val showFolder: (String) -> Unit = { dir -> stack.showFiles(); vm.navigateActive(dir) }
                // Open one item of a list (Recent galleries): swipe through the pictures / videos of that list.
                val openList: (List<String>, Int) -> Unit = { list, i ->
                    val p = list[i]
                    val kind = com.filex.app.core.fs.FileTypes.kindOf(com.filex.app.core.fs.FileItem(p, java.io.File(p).name, false, 0, 0))
                    val same = list.filter { com.filex.app.core.fs.FileTypes.kindOf(com.filex.app.core.fs.FileItem(it, java.io.File(it).name, false, 0, 0)) == kind }
                    when (kind) {
                        com.filex.app.core.fs.FileKind.IMAGE -> push(Screen.Images(same, same.indexOf(p)))
                        com.filex.app.core.fs.FileKind.VIDEO -> push(Screen.Media(same, same.indexOf(p), video = true))
                        com.filex.app.core.fs.FileKind.AUDIO -> push(Screen.Music(same, same.indexOf(p)))
                        else -> vm.openPath(p)
                    }
                }
                val openInTool: (String) -> Unit = { p ->
                    val kind = com.filex.app.core.fs.FileTypes.kindOf(com.filex.app.core.fs.FileItem(p, java.io.File(p).name, false, 0, 0))
                    if (kind == com.filex.app.core.fs.FileKind.PDF) push(Screen.PdfTools(listOf(p), java.io.File(p).parent ?: com.filex.app.core.fs.StorageRoots.internal))
                    else push(Screen.MediaTools(listOf(p)))
                }
                com.filex.app.ui.common.CrashReportDialog()
                var onboarded by remember { mutableStateOf(com.filex.app.ui.permission.Onboarding.done(this@MainActivity)) }
                // The tour was already done when filex opened: the post-tour prompt then speaks to a returning user.
                val onboardedAtStart = remember { onboarded }
                if (!granted || !onboarded) {
                    com.filex.app.ui.permission.OnboardingScreen {
                        onboarded = true
                        granted = StoragePermission.granted(this@MainActivity)
                        if (granted) vm.start()
                    }
                } else androidx.compose.runtime.CompositionLocalProvider(com.filex.app.ui.common.LocalLocate provides locate, com.filex.app.ui.common.LocalOpenInTool provides openInTool,
                    com.filex.app.ui.common.LocalReadQr provides { p -> push(Screen.Qr(p)) },
                    com.filex.app.ui.common.LocalShowTask provides vm.operations::show) {
                    com.filex.app.ui.common.InterruptedWorkDialog()
                    // A script was opened, from whatever screen: run it or edit it?
                    com.filex.app.ui.browser.ScriptPrompt(vm)
                    com.filex.app.ui.browser.TaskDialogs(vm)
                    // A server connection asking to be trusted, for a password or a code: over whatever screen is open.
                    com.filex.app.ui.net.RemotePromptDialog()
                    // Another device wants to send something: also over any screen.
                    com.filex.app.ui.localsend.LocalSendOffers()
                    val leaving by vm.vaultExternal.collectAsState()
                    leaving?.let { p ->
                        com.filex.app.ui.common.AlertDialog(
                            onDismissRequest = { vm.answerVaultExternal(false) },
                            title = { androidx.compose.material3.Text("Open outside the vault?") },
                            text = {
                                androidx.compose.material3.Text("filex can't show \"${java.io.File(p).name}\" itself. Another app would get a readable copy of it, " +
                                    "and could keep one. filex deletes its own copy when the vault locks.")
                            },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.answerVaultExternal(true) }) { androidx.compose.material3.Text("Open with an app") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.answerVaultExternal(false) }) { androidx.compose.material3.Text("Cancel") } },
                        )
                    }
                    com.filex.app.ui.common.SetupDoneDialog(justFinishedTour = !onboardedAtStart)
                    // Update reminder: at most one check a day, only after the user has seen that choice.
                    LaunchedEffect(Unit) { com.filex.app.core.update.Updates.checkIfDue(applicationContext) }
                    com.filex.app.ui.common.UpdatePrompt()
                    // filex closes to be updated: not while something here would be lost with it.
                    androidx.compose.runtime.DisposableEffect(stack) {
                        val check = { stack.toList().firstOrNull { it.unfinished == com.filex.app.ui.Unfinished.ONLY_HERE }?.title }
                        com.filex.app.core.update.UpdateInstall.unsaved = check
                        onDispose { if (com.filex.app.core.update.UpdateInstall.unsaved === check) com.filex.app.core.update.UpdateInstall.unsaved = { null } }
                    }
                    // The page on top (the installer floats over it as a dialog) and how deep it sits, so opening slides
                    // forward and Back slides back.
                    val pageIndex = stack.indexOfLast { it !is Screen.Installer }
                    val page = Page(stack.getOrNull(pageIndex), pageIndex + 1)
                    // Seekable, so a back swipe moves the pages with the finger (predictive back).
                    val pages = remember { androidx.compose.animation.core.SeekableTransitionState(page) }
                    val scheme = MaterialTheme.motionScheme
                    // Edge of the back swipe that is moving the pages; null when none is.
                    var swipe by remember { mutableStateOf<Int?>(null) }
                    val backScope = rememberCoroutineScope()
                    val settling = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
                    LaunchedEffect(page) {
                        // A page easing back after a swipe that was let go must not pull this one away again.
                        settling[0]?.let { it.cancel(); it.join() }
                        try {
                            when {
                                pages.currentState == page && pages.targetState == page -> Unit
                                !motion -> pages.snapTo(page)
                                // A swipe let go past the point of no return: the rest plays out from where the finger left it.
                                swipe != null && pages.targetState == page -> pages.animateTo(page, scheme.defaultEffectsSpec())
                                // Opening a screen or Back: the transition's own Expressive springs.
                                else -> pages.animateTo(page)
                            }
                        } finally {
                            swipe = null
                        }
                    }
                    androidx.activity.compose.PredictiveBackHandler(enabled = stack.isNotEmpty()) { events ->
                        val from = page
                        val below = stack.subList(0, pageIndex.coerceAtLeast(0)).indexOfLast { it !is Screen.Installer }
                        val to = Page(stack.getOrNull(below), below + 1)
                        // The installer dialog, animations off, or the pages still moving from a tap: an ordinary Back.
                        if (stack.lastOrNull() is Screen.Installer || !motion || pageIndex < 0 || pages.targetState != from || pages.currentState != from) {
                            events.collect { }
                            pop()
                            return@PredictiveBackHandler
                        }
                        try {
                            events.collect { e ->
                                // A back button sends no progress: it takes the ordinary spring animation instead.
                                if (e.progress > 0f) {
                                    if (swipe == null) swipe = e.swipeEdge
                                    pages.seekTo(e.progress * com.filex.app.ui.theme.Motion.SWIPE_SHARE, to)
                                }
                            }
                            pop()
                        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                            // Let go too early: the page eases back into place.
                            settling[0] = backScope.launch {
                                try { com.filex.app.ui.theme.Motion.settleBack(pages, from, to, scheme) } finally { swipe = null }
                            }
                            throw e
                        }
                    }
                    rememberTransition(pages, label = "screens").AnimatedContent(
                        transitionSpec = {
                            with(com.filex.app.ui.theme.Motion) {
                                screens(forward = targetState.depth >= initialState.depth, on = motion, scheme = scheme, swipeEdge = swipe)
                            }
                        },
                    ) { shown ->
                    // Held by a back swipe, the page lifts off with rounded corners, like the system's own back preview.
                    val corner by transition.animateDp(label = "corner") { s ->
                        if (s == androidx.compose.animation.EnterExitState.PostExit && swipe != null) 28.dp else 0.dp
                    }
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxSize()
                            .then(if (corner > 0.dp) androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(corner)) else androidx.compose.ui.Modifier)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                    // Each page's floating bar goes by what's on that page.
                    val behind = remember { com.filex.app.ui.common.Behind() }
                    androidx.compose.runtime.CompositionLocalProvider(com.filex.app.ui.common.LocalBehind provides behind) {
                    when (val top = shown.screen) {
                    null, Screen.Files -> BrowserScreen(vm) { push(Screen.Settings) }
                    Screen.Settings -> SettingsScreen(vm, pop)
                    is Screen.Editor -> key(shown) { EditorScreen(fs, top) { pop(); vm.refreshAll() } }
                    is Screen.Images -> key(shown) { ImageViewerScreen(top.paths, top.index, pop) }
                    is Screen.Document -> key(shown) { com.filex.app.ui.viewer.DocumentScreen(top.path, pop) }
                    is Screen.Music -> key(shown) { com.filex.app.ui.viewer.MusicPlayerScreen(top, pop) }
                    is Screen.Media -> key(shown) { MediaPlayerScreen(top.paths, top.index, top.video, pop) }
                    Screen.AppManager -> AppManagerScreen(pop)
                    is Screen.Pdf -> key(shown) { PdfViewerScreen(top.path, pop, onLive = { page -> push(Screen.PdfLive(listOf(top.path), top.dir, page)) }) { push(Screen.PdfTools(listOf(top.path), top.dir)) } }
                    is Screen.PdfLive -> key(shown) {
                        com.filex.app.ui.pdf.live.PdfLiveScreen(top, isOpen = { stack.any { it === top } }, onClose = { pop(); vm.refreshAll() }, onOpen = { p -> push(Screen.Pdf(p, java.io.File(p).parent ?: com.filex.app.core.fs.StorageRoots.internal)) })
                    }
                    is Screen.PdfTools -> key(shown) { PdfToolsScreen(top.paths, top.dir, onClose = { pop(); vm.refreshAll() }, onShowFolder = showFolder, onOpen = openList, onLocate = locate, onLive = { push(Screen.PdfLive(top.paths, top.dir)) }) }
                    is Screen.Qr -> key(shown) { QrScreen(top, onServer = { push(Screen.Net(url = it, scanned = true)) }, onClose = pop) }
                    Screen.WifiDns -> com.filex.app.ui.net.WifiDnsScreen(pop)
                    is Screen.Markdown -> key(shown) { com.filex.app.ui.viewer.MarkdownViewerScreen(top.path, pop) { push(Screen.Editor(top.path, com.filex.app.core.fs.PathUtils.parent(top.path) ?: "/")) } }
                    is Screen.Table -> key(shown) { com.filex.app.ui.viewer.TableViewerScreen(top.path, pop) { push(Screen.Editor(top.path, com.filex.app.core.fs.PathUtils.parent(top.path) ?: "/")) } }
                    Screen.Cleaner -> CleanerScreen(onClose = { pop(); vm.refreshAll() }, onLocate = locate, onShowFolder = showFolder)
                    is Screen.Downloader -> key(shown) {
                        com.filex.app.ui.download.DownloaderScreen(
                            // The handed-over link is offered once; it used to pop up again every time the screen came back.
                            remember(top) { if (top.url != null && Screen.Downloader.offered.add(top.launch)) top.url else null },
                            onClose = { pop(); vm.refreshAll() }, onOpen = { vm.openPath(it) }, onLocate = locate,
                            onBrowser = { push(Screen.Browser) },
                        )
                    }
                    is Screen.Terminal -> key(shown) { com.filex.app.ui.terminal.TerminalScreen(top, onClose = { pop(); vm.refreshAll() }) }
                    is Screen.LocalSend -> key(shown) {
                        com.filex.app.ui.localsend.LocalSendScreen(top.paths, onClose = { pop(); vm.refreshAll() }, onOpen = { vm.openPath(it) }, onLocate = locate)
                    }
                    Screen.Browser -> com.filex.app.ui.download.WebBrowserScreen(onClose = pop) {
                        // Downloads: back to the downloader if we came from it, else open it.
                        if (stack.getOrNull(stack.lastIndex - 1) is Screen.Downloader) pop() else push(Screen.Downloader())
                    }
                    Screen.RecycleBin -> com.filex.app.ui.trash.RecycleBinScreen(onClose = { pop(); vm.refreshAll() }, onLocate = showFolder)
                    is Screen.MediaTools -> key(shown) { com.filex.app.ui.media.MediaToolsScreen(
                        top.paths, onClose = { pop(); vm.refreshAll() }, onShowFolder = showFolder,
                        onOpen = openList, onLocate = locate,
                    ) }
                    Screen.Recorder -> com.filex.app.ui.recorder.RecorderScreen(
                        onClose = pop,
                        onPlay = { paths, i -> push(Screen.Music(paths, i)) },
                        onLocate = locate,
                        onShowFolder = showFolder,
                    )
                    is Screen.Vault -> key(shown) {
                        com.filex.app.ui.vault.VaultScreen(top, onClose = { pop(); vm.refreshAll() }, onOpenLocal = { vm.openPath(it) })
                    }
                    is Screen.TeleDrive -> key(shown) {
                        com.filex.app.ui.teledrive.TeleDriveScreen(
                            top.request, onClose = { pop(); vm.refreshAll() },
                            onOpenLocal = { vm.openPath(it) },
                            onShowLocal = { p -> if (java.io.File(p).isDirectory) showFolder(p) else locate(p) },
                        )
                    }
                    is Screen.Net -> key(shown) {
                        com.filex.app.ui.net.NetScreen(top, onClose = { pop(); vm.refreshAll() }, onOpenServer = vm::openServer)
                    }
                    // Never the page itself: it floats over the page below (see after this block).
                    is Screen.Installer -> Unit
                    } } }
                    }
                    // Installer is a compact dialog floating over whatever page is open.
                    (stack.lastOrNull() as? Screen.Installer)?.let { inst -> key(inst) { InstallerDialog(inst.path, pop) } }
                } }
              // Opening animation on top of the first screen, once per launch.
              if (revealing) com.filex.app.ui.theme.OpeningReveal { revealing = false }
            }
            }
            }
        }
    }
}

/** What the screen area shows: [screen] null (or [Screen.Files]) = the file browser; [depth] = how many pages are open. */
private class Page(val screen: Screen?, val depth: Int) {
    // The page itself, not one that's just like it: the same file opened anew is another page, with work of its own.
    override fun equals(other: Any?) = other is Page && other.screen === screen && other.depth == depth
    override fun hashCode() = System.identityHashCode(screen) * 31 + depth
}
