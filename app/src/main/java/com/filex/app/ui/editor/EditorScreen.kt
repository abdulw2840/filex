package com.filex.app.ui.editor

import com.filex.app.ui.common.scrolls
import com.filex.app.ui.common.FindBar
import com.filex.app.ui.common.pane
import com.filex.app.ui.common.softWallpaper
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.Checkbox
import com.filex.app.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material3.TextButton
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.text.TextFiles
import com.filex.app.ui.Screen
import com.filex.app.ui.common.FolderPickerDialog
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.Charset

/** The file being edited and its text. Belongs to the page: what isn't saved yet outlasts another page on top of it, and a window that Android starts anew. */
private class EditorWork(path: String?) {
    var path by mutableStateOf(path)
    var loading by mutableStateOf(path != null)
    var loadError by mutableStateOf<String?>(null)
    var modified by mutableStateOf(false)
    /** Counts edits, so typing during a save isn't marked as saved. */
    var edits = 0L
    /** The file's date when opened or last saved: a newer one means another app changed it. */
    var stamp = 0L
    var charset: Charset = Charsets.UTF_8
    var bom: ByteArray? = null
    /** The file doesn't say how its letters are stored, and it isn't UTF-8: what's shown may not be what it says. */
    var guessed = false
    var wrap by mutableStateOf(false)
    /** The text with its cursor and undo steps, from the last time an editor showed it. */
    var text: Content? = null
}

/**
 * Code/text editor on sora-editor (fast for big files, syntax highlighting via TextMate).
 * "Save as" accepts any name + extension, so pasted code can be saved as .py, .kt, .sh, …
 */
@Composable
fun EditorScreen(fs: FileSystem, page: Screen.Editor, onClose: () -> Unit) {
    val initialPath = page.path
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val work = remember(page) { (page.work as? EditorWork) ?: EditorWork(initialPath).also { page.work = it } }
    var path by work::path
    var loading by work::loading
    var loadError by work::loadError
    var modified by work::modified
    var edits by work::edits
    var stamp by work::stamp
    var charset by work::charset
    var bom by work::bom
    var wrap by work::wrap
    var saving by remember { mutableStateOf(false) }
    var ignoreChanges by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    // How many places the words were found at; null while that isn't known.
    var matches by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showSaveAs by remember { mutableStateOf(false) }
    // What to do once "Save as" finishes (closing, when it was started from the unsaved-changes dialog).
    var afterSaveAs by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmExit by remember { mutableStateOf(false) }

    val editor = remember {
        CodeEditor(context).apply {
            typefaceText = Typeface.MONOSPACE
            setTextSize(14f)
            isWordwrap = work.wrap
            // Back from under another page: the same text, there before anything can be tapped.
            work.text?.let { setText(it, true, null); post { runCatching { ensureSelectionVisible() } } }
            subscribeEvent(ContentChangeEvent::class.java) { _, _ -> if (!ignoreChanges) { modified = true; edits++ } }
            // Also comes when a search is stopped: then there's nothing to count.
            subscribeEvent(PublishSearchResultEvent::class.java) { _, _ -> matches = if (searcher.hasQuery()) runCatching { searcher.matchedPositionCount }.getOrNull() else null }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { editor.searcher.stopSearch() }
            editor.release()
            if (!work.loading && work.loadError == null) work.text = editor.text
        }
    }
    // What decides whether this page may be replaced when another file is opened.
    val (file, unsaved) = path to modified
    SideEffect { page.work = work; page.file = file; page.unsaved = unsaved }
    val cs = MaterialTheme.colorScheme
    val solid = com.filex.app.ui.theme.LocalSolid.current
    val glass = com.filex.app.ui.theme.LocalLook.current.glass
    // In the glass theme a card of its own over the picture, but a solid one: the colours of the words are made for one ground.
    val paper = if (glass) solid.surfaceContainerLow else cs.background
    LaunchedEffect(cs, solid, paper) {
        withContext(Dispatchers.IO) { runCatching { SoraSetup.init(context) } }
        SoraSetup.setTheme(dark)
        runCatching { editor.colorScheme = EditorColors(ThemeRegistry.getInstance().currentThemeModel, paper, cs, solid) }
    }
    LaunchedEffect(path) {
        withContext(Dispatchers.IO) { runCatching { SoraSetup.init(context) } }
        if (editor.text.length <= 1_500_000) editor.setEditorLanguage(SoraSetup.languageFor(path?.let { PathUtils.name(it) } ?: ""))
    }
    LaunchedEffect(initialPath) {
        if (initialPath == null || work.text != null) return@LaunchedEffect
        loading = true
        loadError = null
        try {
            val loaded = withContext(Dispatchers.IO) { TextFiles.read(fs, initialPath) }
            stamp = withContext(Dispatchers.IO) { runCatching { fs.stat(initialPath)?.lastModified }.getOrNull() ?: 0L }
            charset = loaded.charset
            bom = loaded.bom
            work.guessed = loaded.guessed
            // Syntax highlighting on multi-MB files makes the editor crawl: show them as plain text.
            if (loaded.text.length > 1_500_000) {
                editor.setEditorLanguage(io.github.rosemoe.sora.lang.EmptyLanguage())
                editor.isWordwrap = false
            }
            ignoreChanges = true
            editor.setText(loaded.text)
            ignoreChanges = false
            modified = false
        } catch (e: CancellationException) {
            throw e // covered by another page while loading: it loads when the page is back
        } catch (e: OutOfMemoryError) {
            loadError = "This file is too big to open here (not enough memory)"
        } catch (e: Exception) {
            loadError = e.message ?: "Cannot open file"
        }
        loading = false
    }

    // While the file is still loading (or failed to load) the editor is empty: saving would replace the real file with nothing.
    val canSave = !loading && loadError == null

    fun save(target: String, force: Boolean = false, after: () -> Unit = {}) {
        if (saving) return // a second tap while saving would write the same temporary file twice
        if (loading || loadError != null) {
            scope.launch { snackbar.showSnackbar(if (loading) "Still loading: wait before saving" else "Can't save: the file didn't open") }
            return
        }
        val text = try { editor.text.toString() } catch (e: OutOfMemoryError) {
            scope.launch { snackbar.showSnackbar("Save failed: this file is too big to save here (not enough memory)") }
            return
        }
        val at = edits
        saving = true
        scope.launch {
            try {
                // Another app changed the file since it was opened: ask before replacing its version.
                if (!force && target == path && stamp > 0) {
                    val now = withContext(Dispatchers.IO) { runCatching { fs.stat(target)?.lastModified }.getOrNull() }
                    if (now != null && now != stamp) {
                        saving = false
                        val r = snackbar.showSnackbar("Another app changed this file since you opened it", actionLabel = "Overwrite", duration = SnackbarDuration.Long)
                        if (r == SnackbarResult.ActionPerformed) save(target, force = true, after = after)
                        return@launch
                    }
                }
                // Characters the file's old encoding can't hold would be saved as "?": switch to UTF-8 instead.
                var note = ""
                var useCharset = charset
                var useBom = bom
                val fits = useCharset.newEncoder().canEncode(text)
                // If the guess was wrong, turning it into UTF-8 would garble every other letter for good.
                if (!fits && work.guessed && !force) {
                    saving = false
                    val r = snackbar.showSnackbar("This file isn't UTF-8, and a character you added doesn't fit in it. Saved as UTF-8, its other special letters may come out wrong.", actionLabel = "Save anyway", duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) save(target, force = true, after = after)
                    return@launch
                }
                if (!fits) { useCharset = Charsets.UTF_8; useBom = null; note = " (now UTF-8, so every character fits)" }
                // To the end, also when another page covers this one meanwhile.
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        val vault = (context.applicationContext as com.filex.app.FilexApp).graph.vault
                        val copy = com.filex.app.core.vault.Vault.isCopy(context, target)
                        // Any name in that folder leads to the same file in the vault: a copy saved there would take its place.
                        if (copy && target != path) throw IllegalStateException("that folder only holds a passing copy from your vault. Choose another one")
                        if (copy && !vault.unlocked.value) throw IllegalStateException("the vault is locked. Use \"Save as\" to keep your changes")
                        TextFiles.write(fs, target, text, useCharset, useBom)?.let { note += ". $it" }
                        // The file is a copy that's wiped when the vault locks: what counts is the one in the vault.
                        if (copy) { vault.update(target); note += " in the vault" }
                    }
                    if (!fits) work.guessed = false
                    // Only after the write really succeeded.
                    charset = useCharset; bom = useBom
                    stamp = withContext(Dispatchers.IO) { runCatching { fs.stat(target)?.lastModified }.getOrNull() ?: 0L }
                    path = target
                    modified = edits != at
                    page.file = target
                    page.unsaved = modified
                }
                saving = false
                // Covered meanwhile: what comes next, like closing, would hit the page that's on top now.
                ensureActive()
                scope.launch { snackbar.showSnackbar("Saved ${PathUtils.name(target)}$note") }
                after()
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                saving = false
                snackbar.showSnackbar("Save failed: this file is too big to save here (not enough memory)")
            } catch (e: Exception) {
                saving = false
                snackbar.showSnackbar("Save failed: ${e.message}")
            }
        }
    }

    fun requestClose() { if (modified) confirmExit = true else onClose() }
    fun closeFind() { searching = false; query = ""; runCatching { editor.searcher.stopSearch() } }
    BackHandler { if (searching) closeFind() else requestClose() }

    Scaffold(
        modifier = Modifier.softWallpaper(), containerColor = com.filex.app.ui.common.softWallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::requestClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(
                            (path?.let { PathUtils.name(it) } ?: "Untitled") + if (modified) " •" else "",
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                        )
                        path?.let { Text(com.filex.app.core.fs.StorageRoots.shown(PathUtils.parent(it) ?: ""), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall) }
                    }
                },
                // Only Save and ⋮ up here so the file name has room; editing tools sit in the bar below.
                actions = {
                    IconButton(enabled = canSave, onClick = { path?.let { save(it) } ?: run { showSaveAs = true } }) { Icon(Icons.Rounded.Save, "Save") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Save as…") }, enabled = canSave, onClick = { menu = false; showSaveAs = true })
                            DropdownMenuItem(
                                text = { Text("Word wrap") },
                                trailingIcon = { Checkbox(wrap, onCheckedChange = null) },
                                onClick = { wrap = !wrap; editor.isWordwrap = wrap; menu = false },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            com.filex.app.ui.common.ToolPill {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { editor.undo() }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
                    IconButton(onClick = { editor.redo() }) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
                    IconButton(onClick = { if (searching) closeFind() else searching = true }) {
                        Icon(Icons.Rounded.Search, "Find")
                    }
                    IconButton(onClick = { wrap = !wrap; editor.isWordwrap = wrap }) {
                        Icon(Icons.AutoMirrored.Rounded.WrapText, if (wrap) "Word wrap on" else "Word wrap off", tint = if (wrap) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                    if (!modified) com.filex.app.ui.common.LocateButton(path)
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().consumeWindowInsets(padding)) {
            if (searching) FindBar(
                query, {
                    query = it
                    runCatching {
                        if (it.isEmpty()) editor.searcher.stopSearch()
                        else editor.searcher.search(it, EditorSearcher.SearchOptions(true, false))
                    }
                },
                "Find in this file", onClose = ::closeFind,
                says = if (query.isEmpty()) null else when (matches) { null -> "Searching…"; 0 -> "No matches"; 1 -> "1 match"; else -> "$matches matches" }, found = (matches ?: 0) > 0,
                onMove = { runCatching { if (it > 0) editor.searcher.gotoNext() else editor.searcher.gotoPrevious() } },
                replacement = replacement, onReplacement = { replacement = it },
                onReplace = { all ->
                    fun say(what: String) { scope.launch { snackbar.showSnackbar(what) } }
                    runCatching {
                        if (!all) editor.searcher.replaceCurrentMatch(replacement)
                        else {
                            val n = editor.searcher.matchedPositionCount
                            if (n == 0) say("Nothing to replace")
                            else editor.searcher.replaceAll(replacement) { say("Replaced ${com.filex.app.util.Format.count(n, "place")}") }
                        }
                    }.onFailure { say("Couldn't replace: ${it.message}") }
                },
            )
            Box(Modifier.weight(1f).fillMaxWidth().then(if (glass) Modifier.padding(horizontal = 12.dp).pane(RoundedCornerShape(20.dp), paper) else Modifier)) {
                AndroidView(factory = { editor }, modifier = Modifier.fillMaxSize())
                when {
                    loading -> LoadingIndicator(Modifier.align(Alignment.Center))
                    loadError != null -> Surface(Modifier.fillMaxSize(), color = paper) {
                        Box(contentAlignment = Alignment.Center) { Text(loadError!!, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    if (showSaveAs && canSave) {
        SaveAsDialog(
            fs = fs,
            initialName = path?.let { PathUtils.name(it) } ?: "untitled.txt",
            initialDir = listOfNotNull(path?.let { PathUtils.parent(it) }, page.dir)
                .firstOrNull { !com.filex.app.core.vault.Vault.isCopy(context, "$it/") } ?: com.filex.app.core.fs.StorageRoots.internal,
            onDismiss = { showSaveAs = false; afterSaveAs = null },
        ) { target -> showSaveAs = false; val next = afterSaveAs; afterSaveAs = null; save(target, after = next ?: {}) }
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("Unsaved changes") },
            text = { Text("Save before closing?") },
            confirmButton = {
                TextButton(enabled = canSave, onClick = {
                    confirmExit = false
                    path?.let { save(it, after = onClose) } ?: run { afterSaveAs = onClose; showSaveAs = true }
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmExit = false; onClose() }) { Text("Discard") }
                    TextButton(onClick = { confirmExit = false }) { Text("Cancel") }
                }
            },
        )
    }
}

@Composable
private fun SaveAsDialog(fs: FileSystem, initialName: String, initialDir: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    var dir by remember { mutableStateOf(initialDir) }
    var picking by remember { mutableStateOf(false) }
    var existsWarned by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val error = PathUtils.validateName(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save as") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it; existsWarned = null }, singleLine = true,
                    label = { Text("File name (any extension)") },
                    isError = error != null || existsWarned != null,
                    supportingText = { Text(error ?: existsWarned?.let { "That name is taken. Tap Save again to replace the file" } ?: "e.g. script.py, Main.kt, notes.md") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Folder", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(com.filex.app.core.fs.StorageRoots.shown(dir), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                TextButton(onClick = { picking = true }) { Text("Change folder") }
            }
        },
        confirmButton = {
            TextButton(enabled = error == null, onClick = {
                val target = PathUtils.join(dir, name.trim())
                scope.launch {
                    val exists = withContext(Dispatchers.IO) { runCatching { fs.exists(target) }.getOrDefault(false) }
                    if (exists && existsWarned != target) existsWarned = target else onSave(target)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (picking) FolderPickerDialog(fs, dir, onDismiss = { picking = false }) { dir = it; picking = false; existsWarned = null }
}
