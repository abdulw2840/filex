package com.filex.app.ui.terminal

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.drawBehind
import com.filex.app.ui.common.drawCropped
import com.filex.app.ui.common.wallpaper
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.filex.app.ui.common.fadesAtEnds
import com.filex.app.ui.common.softWallpaper
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.filex.app.FilexApp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.terminal.Term
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * filex terminal: tabs of shells (or a script being run), Termux's terminal emulator, and a row of
 * keys the phone keyboard lacks (Esc, Tab, Ctrl, Alt, arrows…).
 */
@Composable
fun TerminalScreen(page: com.filex.app.ui.Screen.Terminal, onClose: () -> Unit) {
    val (cwd, script, root) = page
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val terms = graph.terminals
    if (!terms.nativeReady) { TerminalUnavailable(onClose); return }
    val density = LocalDensity.current
    var current by remember { mutableStateOf<Term?>(null) }
    var currentId by rememberSaveable { mutableIntStateOf(-1) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var fontPx by rememberSaveable { mutableIntStateOf(with(density) { 13.dp.roundToPx() }.coerceAtLeast(24)) }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    var confirmClose by remember { mutableStateOf<Term?>(null) }
    // Only probe root when Root access is switched on in Settings (no surprise su prompt).
    val hasRoot by produceState(false, graph.rootEnabled) {
        value = graph.rootEnabled && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RootShell.available() }
    }
    var newMenu by remember { mutableStateOf(false) }
    val termux = rememberTermuxLauncher()

    // Open what was asked for (a script run, or a shell) once; otherwise reuse the existing tabs.
    // The page remembers that it did, so a script isn't run again when it comes back from under another page.
    LaunchedEffect(Unit) {
        val t = when {
            page.done -> terms.sessions.firstOrNull { it.id == currentId } ?: terms.sessions.lastOrNull() ?: terms.open(cwd, root)
            script != null -> terms.open(cwd, root, script)
            terms.sessions.isEmpty() || cwd != null -> terms.open(cwd, root)
            else -> terms.sessions.last()
        }
        page.done = true
        current = t
        currentId = t.id
    }
    LaunchedEffect(current?.id) {
        current?.let { currentId = it.id }
        ctrl = false
        alt = false
    }
    DisposableEffect(Unit) { onDispose { terms.view = null } }
    BackHandler(onBack = onClose)

    fun send(s: String) {
        val bytes = s.toByteArray()
        current?.session?.write(bytes, 0, bytes.size)
    }

    fun closeTab(t: Term) {
        val i = terms.sessions.indexOf(t)
        terms.close(t)
        if (current == t) current = terms.sessions.getOrNull(i) ?: terms.sessions.lastOrNull()
        if (terms.sessions.isEmpty()) onClose()
    }

    confirmClose?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmClose = null },
            title = { Text("Close \"${t.title.value.take(22)}\"?") },
            text = { Text("This tab is still running. Closing it stops the shell or command inside it.") },
            confirmButton = { TextButton(onClick = { confirmClose = null; closeTab(t) }) { Text("Close tab") } },
            dismissButton = { TextButton(onClick = { confirmClose = null }) { Text("Keep running") } },
        )
    }

    Scaffold(
        modifier = Modifier.softWallpaper(), containerColor = com.filex.app.ui.common.softWallpaperContainer(),
        topBar = {
            Box {
                Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back (keeps running)") }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        terms.sessions.forEach { t ->
                            val finished = t.exit.value != null
                            InputChip(
                                selected = t == current,
                                onClick = { current = t },
                                label = { Text(t.title.value.take(22) + if (finished) " (done)" else "", maxLines = 1) },
                                leadingIcon = { Icon(if (t.root) Icons.Rounded.AdminPanelSettings else Icons.Rounded.Terminal, null, Modifier.size(16.dp)) },
                                trailingIcon = {
                                    Box(
                                        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable {
                                            if (t.exit.value == null) confirmClose = t else closeTab(t)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Close, "Close tab", Modifier.size(16.dp))
                                    }
                                },
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { newMenu = true }) { Icon(Icons.Rounded.Add, "New tab") }
                        DropdownMenu(newMenu, { newMenu = false }) {
                            DropdownMenuItem(text = { Text("New shell") }, leadingIcon = { Icon(Icons.Rounded.Terminal, null) }, onClick = { newMenu = false; current = terms.open(current?.session?.cwd ?: cwd, false) })
                            DropdownMenuItem(text = { Text("New root shell") }, enabled = hasRoot, leadingIcon = { Icon(Icons.Rounded.AdminPanelSettings, null) },
                                onClick = { newMenu = false; current = terms.open(current?.session?.cwd ?: cwd, true) })
                            DropdownMenuItem(text = { Text("Clear screen & history") }, leadingIcon = { Icon(Icons.Rounded.ClearAll, null) }, onClick = {
                                newMenu = false
                                current?.let { terms.clearScreen(it) }
                            })
                            DropdownMenuItem(text = { Text(if (script != null) "Run in Termux instead" else "Open in Termux") }, leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) }, onClick = {
                                newMenu = false
                                termux(current?.session?.cwd ?: cwd ?: com.filex.app.core.fs.StorageRoots.internal, script, current?.root ?: root)
                            })
                            DropdownMenuItem(text = { Text("Paste") }, leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) }, onClick = {
                                newMenu = false
                                val t = current ?: return@DropdownMenuItem
                                if (t.exit.value != null) { com.filex.app.util.Intents.toast(context, "This tab has already finished"); return@DropdownMenuItem }
                                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.let { t.session.emulator?.paste(it) }
                            })
                            DropdownMenuItem(text = { Text("Bigger text") }, leadingIcon = { Icon(Icons.Rounded.ZoomIn, null) }, onClick = { newMenu = false; fontPx = (fontPx + 4).coerceAtMost(80); view?.setTextSize(fontPx) })
                            DropdownMenuItem(text = { Text("Smaller text") }, leadingIcon = { Icon(Icons.Rounded.ZoomOut, null) }, onClick = { newMenu = false; fontPx = (fontPx - 4).coerceAtLeast(18); view?.setTextSize(fontPx) })
                        }
                    }
                }
            }
        },
        bottomBar = {
            com.filex.app.ui.common.ToolPill {
                Column {
                    current?.exit?.value?.let { code ->
                        Text(
                            "Finished · exit code $code",
                            color = if (code == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                        )
                    }
                    val keys = rememberScrollState()
                    Row(Modifier.fillMaxWidth().fadesAtEnds(keys).horizontalScroll(keys).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Key("ESC") { send("\u001b") }
                        Key("TAB") { send("\t") }
                        Key("CTRL", on = ctrl) { ctrl = !ctrl }
                        Key("ALT", on = alt) { alt = !alt }
                        Key("^C") { send("\u0003") }
                        Key("CLR") { current?.let { terms.clearScreen(it) } }
                        Key("←") { send("\u001b[D") }
                        Key("↑") { send("\u001b[A") }
                        Key("↓") { send("\u001b[B") }
                        Key("→") { send("\u001b[C") }
                        Key("HOME") { send("\u001b[H") }
                        Key("END") { send("\u001b[F") }
                        Key("PGUP") { send("\u001b[5~") }
                        Key("PGDN") { send("\u001b[6~") }
                        listOf("-", "/", "|", "~", "*", "&", ">").forEach { k -> Key(k) { send(k) } }
                    }
                }
            }
        },
    ) { pad ->
        val t = current
        val wp = com.filex.app.ui.common.WallpaperState.path
        val wpPainter = if (wp.isNotEmpty()) com.filex.app.ui.common.rememberWallpaperPainter(wp) else null
        // A card of its own where the page around it isn't black too.
        val card = MaterialTheme.colorScheme.background != Color.Black || com.filex.app.ui.theme.LocalLook.current.glass
        Box(
            Modifier.padding(pad).fillMaxSize().then(if (card) Modifier.padding(horizontal = 10.dp).clip(RoundedCornerShape(20.dp)) else Modifier).background(Color.Black).then(
                // Dimmer than elsewhere so text stays readable.
                if (wpPainter != null) Modifier.drawBehind { with(com.filex.app.ui.common.WallpaperState) { drawCropped(wpPainter, alpha * 0.6f) } } else Modifier,
            ),
        ) {
            if (t != null) AndroidView(
                // Clear of the round corners.
                modifier = Modifier.fillMaxSize().then(if (card) Modifier.padding(8.dp) else Modifier),
                factory = { ctx ->
                    TerminalView(ctx, null).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        setTextSize(fontPx)
                        setTypeface(Typeface.MONOSPACE)
                        isFocusable = true
                        isFocusableInTouchMode = true
                        val tv = this
                        setTerminalViewClient(object : TerminalViewClient {
                            override fun onScale(scale: Float): Float {
                                if (scale < 0.9f || scale > 1.1f) {
                                    fontPx = (fontPx * scale).toInt().coerceIn(18, 80); tv.setTextSize(fontPx); return 1f
                                }
                                return scale
                            }
                            override fun onSingleTapUp(e: MotionEvent?) {
                                tv.requestFocus()
                                (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(tv, 0)
                            }
                            override fun shouldBackButtonBeMappedToEscape() = false
                            override fun shouldEnforceCharBasedInput() = true
                            override fun shouldUseCtrlSpaceWorkaround() = false
                            override fun isTerminalViewSelected() = true
                            override fun copyModeChanged(copyMode: Boolean) {}
                            override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
                            override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
                            override fun onLongPress(event: MotionEvent?) = false
                            override fun readControlKey(): Boolean = ctrl.also { if (it) ctrl = false }
                            override fun readAltKey(): Boolean = alt.also { if (it) alt = false }
                            override fun readShiftKey() = false
                            override fun readFnKey() = false
                            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
                            override fun onEmulatorSet() {}
                            override fun logError(tag: String?, message: String?) {}
                            override fun logWarn(tag: String?, message: String?) {}
                            override fun logInfo(tag: String?, message: String?) {}
                            override fun logDebug(tag: String?, message: String?) {}
                            override fun logVerbose(tag: String?, message: String?) {}
                            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
                            override fun logStackTrace(tag: String?, e: Exception?) {}
                        })
                        terms.view = object : TerminalSessionClient {
                            override fun onTextChanged(changedSession: TerminalSession) { if (changedSession == current?.session) tv.onScreenUpdated() }
                            override fun onTitleChanged(changedSession: TerminalSession) {}
                            override fun onSessionFinished(finishedSession: TerminalSession) { tv.onScreenUpdated() }
                            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                                if (!text.isNullOrEmpty()) com.filex.app.util.Intents.copyText(ctx, "terminal", text)
                            }
                            override fun onPasteTextFromClipboard(session: TerminalSession?) {
                                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.let { session?.emulator?.paste(it) }
                            }
                            override fun onBell(session: TerminalSession) {}
                            override fun onColorsChanged(session: TerminalSession) { tv.invalidate() }
                            override fun onTerminalCursorStateChange(state: Boolean) {}
                            override fun getTerminalCursorStyle(): Int? = null
                            override fun logError(tag: String?, message: String?) {}
                            override fun logWarn(tag: String?, message: String?) {}
                            override fun logInfo(tag: String?, message: String?) {}
                            override fun logDebug(tag: String?, message: String?) {}
                            override fun logVerbose(tag: String?, message: String?) {}
                            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
                            override fun logStackTrace(tag: String?, e: Exception?) {}
                        }
                        attachSession(t.session)
                        requestFocus()
                        view = this
                    }
                },
                update = { v -> if (v.currentSession != t.session) { v.attachSession(t.session); v.onScreenUpdated() } },
                onRelease = { view = null },
            )
        }
    }
}

@Composable
private fun Key(label: String, on: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = RoundedCornerShape(if (on) 24.dp else 16.dp),
        color = if (on) cs.primary else cs.surfaceContainerHighest, contentColor = if (on) cs.onPrimary else cs.onSurface,
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Shown instead of a terminal that couldn't start, so opening it never closes filex. */
@Composable
private fun TerminalUnavailable(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().background(cs.surface).wallpaper().systemBarsPadding().padding(32.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Terminal, null, Modifier.size(48.dp), tint = cs.onSurfaceVariant)
            androidx.compose.material3.Text("The terminal can't start on this phone", style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            androidx.compose.material3.Text("Android couldn't load the part of filex that runs it. Reinstalling filex usually fixes this.",
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            androidx.compose.material3.Button(onClick = onClose) { androidx.compose.material3.Text("Close") }
        }
    }
}
