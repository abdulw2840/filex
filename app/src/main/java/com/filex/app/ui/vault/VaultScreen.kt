package com.filex.app.ui.vault

import com.filex.app.ui.common.scrolls
import com.filex.app.ui.common.wallpaper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.vault.VaultCategory
import com.filex.app.core.vault.VaultItem
import com.filex.app.core.vault.WrongPinException
import com.filex.app.ui.browser.FileIcon
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VaultScreen(page: com.filex.app.ui.Screen.Vault, onClose: () -> Unit, onOpenLocal: (String) -> Unit) {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val vault = graph.vault
    val unlocked by vault.unlocked.collectAsState()
    BackHandler(onBack = onClose)
    val vaultExists = remember(unlocked) { vault.exists() }
    if (!unlocked) PinScreen(create = !vaultExists, importing = if (page.done) 0 else page.importPaths.size, onClose = onClose)
    else VaultBrowser(page, onClose, onOpenLocal)
}

// ---------------------------------------------------------------------------------------- PIN

@Composable
private fun PinScreen(create: Boolean, importing: Int, onClose: () -> Unit) {
    val vault = (LocalContext.current.applicationContext as FilexApp).graph.vault
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var first by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var waitMs by remember { mutableLongStateOf(vault.lockoutRemaining()) }
    var recovering by remember { mutableStateOf(false) }
    val question = remember { vault.recoveryQuestion() }
    val shake = remember { Animatable(0f) }
    val minLength = if (create) com.filex.app.core.vault.Vault.MIN_NEW_PIN else 4
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(waitMs) { if (waitMs > 0) { delay(1000); waitMs = vault.lockoutRemaining() } }

    fun submit() {
        if (busy || pin.length < minLength || waitMs > 0) return
        if (create && first == null) { first = pin; pin = ""; return }
        if (create && first != pin) {
            error = "PINs didn't match — start again"; first = null; pin = ""
            scope.launch { repeat(3) { shake.animateTo(14f, tween(40)); shake.animateTo(-14f, tween(40)) }; shake.animateTo(0f) }
            return
        }
        busy = true; error = null
        val entered = pin
        scope.launch {
            try {
                // unlock() clears the wrong-PIN count itself, before the screen is replaced.
                withContext(Dispatchers.Default) { if (create) vault.create(entered) else vault.unlock(entered) }
            } catch (e: com.filex.app.core.vault.VaultWaitException) {
                waitMs = e.waitMs
                pin = ""
            } catch (e: WrongPinException) {
                waitMs = vault.lockoutRemaining()
                error = if (waitMs > 0) "Too many wrong PINs" else "Wrong PIN"
                pin = ""
                repeat(3) { shake.animateTo(14f, tween(40)); shake.animateTo(-14f, tween(40)) }; shake.animateTo(0f)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't open the vault"
                pin = ""
            }
            busy = false
        }
    }

    if (recovering && question != null) RecoverDialog(question) { recovering = false; waitMs = vault.lockoutRemaining() }
    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        topBar = {
            TopAppBar(
                title = { Text("Vault") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        // Spread over tall screens; on short ones (or with big text) it scrolls, so no key is ever cut off.
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(88.dp).clip(RoundedCornerShape(30.dp)).background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(if (create) Icons.Rounded.Shield else Icons.Rounded.Lock, null, Modifier.size(44.dp), tint = cs.onPrimaryContainer) }
            Spacer(Modifier.height(16.dp))
            Text(
                when {
                    create && first == null -> "Choose a PIN"
                    create -> "Enter it again"
                    else -> "Enter your PIN"
                },
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    waitMs > 0 -> "Try again in ${(waitMs + 999) / 1000} s"
                    error != null -> error!!
                    create -> "6 to 12 digits; longer is safer (a short PIN can be guessed on a computer if someone copies the vault folder). " +
                        "If you forget it, only a recovery question can reset it: you can set one up next."
                    importing > 0 -> "Unlock to move $importing item${if (importing == 1) "" else "s"} into the vault"
                    else -> "Your files are encrypted until you unlock"
                },
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = if (error != null || waitMs > 0) cs.error else cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Row(Modifier.graphicsLayer { translationX = shake.value }, horizontalArrangement = Arrangement.spacedBy(if (pin.length > 9) 8.dp else 12.dp)) {
                val shown = maxOf(minLength, pin.length)
                repeat(shown) { i ->
                    val filled = i < pin.length
                    Box(
                        Modifier.size(16.dp).clip(CircleShape)
                            .background(if (filled) cs.primary else Color.Transparent)
                            .border(2.dp, if (filled) cs.primary else cs.outline, CircleShape),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.width(140.dp)) else Spacer(Modifier.height(4.dp))
            if (!create && question != null) TextButton(onClick = { recovering = true }) { Text("Forgot PIN?") }
            }
            PinPad(
                enabled = !busy && waitMs == 0L,
                canSubmit = pin.length >= minLength,
                onDigit = { if (pin.length < 12) { pin += it; error = null } },
                onBack = { pin = pin.dropLast(1) },
                onSubmit = ::submit,
            )
        }
        }
    }
}

@Composable
private fun RecoverDialog(question: String, onDismiss: () -> Unit) {
    val vault = (LocalContext.current.applicationContext as FilexApp).graph.vault
    val scope = rememberCoroutineScope()
    var answer by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(vault.lockoutRemaining()) }
    LaunchedEffect(wait) { if (wait > 0) { delay(1000); wait = vault.lockoutRemaining() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Key, null) },
        title = { Text("Reset your PIN") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(question, style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(answer, { answer = it }, label = { Text("Your answer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PinField(pin, "New PIN (6–12 digits)") { pin = it }
                PinField(again, "New PIN again") { again = it }
                when {
                    wait > 0 -> Text("Too many wrong tries. Wait ${(wait + 999) / 1000} s.", color = MaterialTheme.colorScheme.error)
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                    again.isNotEmpty() && pin != again -> Text("The new PINs don't match", color = MaterialTheme.colorScheme.error)
                }
                if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && wait == 0L && answer.isNotBlank() && pin.length >= com.filex.app.core.vault.Vault.MIN_NEW_PIN && pin == again, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        withContext(Dispatchers.Default) { vault.recover(answer, pin) }
                        onDismiss()
                    } catch (e: com.filex.app.core.vault.VaultWaitException) {
                        wait = e.waitMs
                    } catch (e: WrongPinException) {
                        wait = vault.lockoutRemaining()
                        error = "That answer isn't right"
                    } catch (e: Exception) {
                        error = e.message ?: "Couldn't change the PIN"
                    }
                    busy = false
                }
            }) { Text("Reset PIN") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PinField(v: String, label: String, on: (String) -> Unit) = OutlinedTextField(
    v, { on(it.filter(Char::isDigit).take(12)) }, label = { Text(label) }, singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
)

private val QUESTIONS = listOf(
    "What was the name of your first pet?",
    "What is your favourite hobby?",
    "In which city were you born?",
    "What is your childhood best friend's name?",
    "What was the name of your favourite teacher?",
    "What was your first phone?",
)

/** Set or change the question that can reset a forgotten PIN. */
@Composable
private fun RecoverySetupDialog(current: String?, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val vault = (LocalContext.current.applicationContext as FilexApp).graph.vault
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf(current ?: QUESTIONS.first()) }
    var custom by remember { mutableStateOf(current != null && current !in QUESTIONS) }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Key, null) },
        title = { Text("Recovery question") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "If you forget your PIN, answering this resets it. Pick something only you know — anyone who can answer it can open the vault.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    OutlinedCard(onClick = { pick = true }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (custom) "My own question" else question, Modifier.weight(1f))
                            Icon(Icons.Rounded.ArrowDropDown, null)
                        }
                    }
                    DropdownMenu(pick, { pick = false }) {
                        QUESTIONS.forEach { q -> DropdownMenuItem(text = { Text(q) }, onClick = { question = q; custom = false; pick = false }) }
                        DropdownMenuItem(text = { Text("Write my own question…") }, onClick = { custom = true; question = ""; pick = false })
                    }
                }
                if (custom) OutlinedTextField(question, { question = it.take(120) }, label = { Text("Your question") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(answer, { answer = it.take(80) }, label = { Text("Answer") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    supportingText = {
                        val short = answer.isNotEmpty() && answer.filter { it.isLetterOrDigit() }.length < com.filex.app.core.vault.Vault.MIN_ANSWER
                        Text(if (short) "Use at least ${com.filex.app.core.vault.Vault.MIN_ANSWER} letters or digits" else "Capitals and spaces don't matter")
                    })
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && question.isNotBlank() && answer.filter { it.isLetterOrDigit() }.length >= com.filex.app.core.vault.Vault.MIN_ANSWER, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        withContext(Dispatchers.Default) { vault.setRecovery(question, answer) }
                        onDone("Recovery question saved")
                    } catch (e: Exception) { error = e.message ?: "Couldn't save it" }
                    busy = false
                }
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(enabled = !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { vault.removeRecovery() }
                            onDone("Recovery question removed")
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            error = e.message ?: "Couldn't remove it"
                        }
                        busy = false
                    }
                }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text(if (current == null) "Not now" else "Cancel") }
            }
        },
    )
}

@Composable
private fun PinPad(enabled: Boolean, canSubmit: Boolean, onDigit: (Char) -> Unit, onBack: () -> Unit, onSubmit: () -> Unit) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { r.forEach { d -> Key(d.toString(), enabled) { onDigit(d) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            FilledTonalIconButton(onClick = onBack, enabled = enabled, modifier = Modifier.size(76.dp)) { Icon(Icons.AutoMirrored.Rounded.Backspace, "Delete") }
            Key("0", enabled) { onDigit('0') }
            FilledIconButton(onClick = onSubmit, enabled = enabled && canSubmit, modifier = Modifier.size(76.dp)) { Icon(Icons.Rounded.Check, "OK") }
        }
    }
}

@Composable
private fun Key(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(76.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.headlineMedium) }
    }
}

// ---------------------------------------------------------------------------------------- browser

private sealed interface VaultDialog {
    data object Add : VaultDialog
    data object Export : VaultDialog
    data object Delete : VaultDialog
    data object Restore : VaultDialog
    data object ChangePin : VaultDialog
    data object Recovery : VaultDialog
}

@Composable
private fun VaultBrowser(page: com.filex.app.ui.Screen.Vault, onClose: () -> Unit, onOpenLocal: (String) -> Unit) {
    val importPaths = page.importPaths
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val vault = graph.vault
    val tasks = graph.vaultTasks
    val items by vault.items.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Page 0 is everything, then one page per category: swiping and the row on top both move between them.
    val pager = rememberPagerState { VaultCategory.entries.size + 1 }
    val motion = com.filex.app.ui.theme.LocalMotion.current
    fun goTo(page: Int) { scope.launch { if (motion) pager.animateScrollToPage(page) else pager.scrollToPage(page) } }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf<VaultDialog?>(null) }
    var hidden by remember { mutableStateOf(vault.hiddenFromMenu) }
    val cs = MaterialTheme.colorScheme

    var askSecurity by remember { mutableStateOf(!vault.securityChosen) }
    var securityBusy by remember { mutableStateOf(false) }
    if (askSecurity) SecurityChoiceDialog(vault.hardenedDefault) { hardened ->
        if (!securityBusy) {
            securityBusy = true
            scope.launch {
                try {
                    // Creating the device key and re-wrapping the key file is slow disk work.
                    if (hardened) withContext(Dispatchers.IO) { vault.setBoundToDevice(true) }
                    vault.securityChosen = true
                    askSecurity = false
                    if (vault.recoveryQuestion() == null && !vault.recoveryOffered) { vault.recoveryOffered = true; dialog = VaultDialog.Recovery }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Stay on the choice so the user can pick Standard instead.
                    snackbar.showSnackbar("Couldn't turn on Hardened: ${e.message ?: "unknown error"}")
                } finally { securityBusy = false }
            }
        }
    }
    LaunchedEffect(Unit) {
        // Offer the recovery question once, right after the vault is created.
        if (vault.securityChosen && vault.recoveryQuestion() == null && !vault.recoveryOffered) { vault.recoveryOffered = true; dialog = VaultDialog.Recovery }
        // Once: not again after locking and unlocking, or on the way back from a picture that was opened here.
        if (importPaths.isNotEmpty() && !page.done) {
            page.done = true
            graph.operations.show(tasks.moveIn(importPaths))
        }
    }

    val newest = remember(items) { items.sortedByDescending { it.added } }
    val byCategory = remember(newest) { newest.groupBy { it.category } }
    fun shownOn(page: Int) = if (page == 0) newest else byCategory[VaultCategory.entries[page - 1]].orEmpty()
    val selecting = selected.isNotEmpty()
    val selItems = items.filter { it.id in selected }
    // Forget selected items that were removed (restored, deleted, or gone after a lock).
    LaunchedEffect(items) {
        if (selected.isNotEmpty()) {
            val ids = items.mapTo(HashSet()) { it.id }
            if (selected.any { it !in ids }) selected = selected.filter { it in ids }.toSet()
        }
    }

    BackHandler(enabled = selecting) { selected = emptySet() }

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    if (selecting) Text("${selected.size} selected")
                    else Column {
                        Text("Vault", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (vault.missingCount > 0) "${vault.missingCount} listed file${if (vault.missingCount == 1) "" else "s"} can't be found in the vault folder"
                            else "Encrypted with AES-256",
                            style = MaterialTheme.typography.labelSmall, color = if (vault.missingCount > 0) cs.error else cs.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    if (selecting) IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Rounded.Close, "Clear selection") }
                    else IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    if (selecting) IconButton(onClick = { selected = shownOn(pager.currentPage).map { it.id }.toSet() }) { Icon(Icons.Rounded.SelectAll, "Select all") }
                    else {
                        IconButton(onClick = { vault.hide(); graph.appScope.launch(Dispatchers.IO) { vault.lock() } }) { Icon(Icons.Rounded.Lock, "Lock now") }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Change PIN") }, leadingIcon = { Icon(Icons.Rounded.Password, null) }, onClick = { menu = false; dialog = VaultDialog.ChangePin })
                                DropdownMenuItem(text = { Text("Recovery question") }, leadingIcon = { Icon(Icons.Rounded.Key, null) }, onClick = { menu = false; dialog = VaultDialog.Recovery })
                                DropdownMenuItem(
                                    text = { Text("Hide vault from the menu") },
                                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                                    trailingIcon = { Checkbox(hidden, onCheckedChange = null) },
                                    onClick = {
                                        hidden = !hidden; vault.hiddenFromMenu = hidden
                                        scope.launch { snackbar.showSnackbar(if (hidden) "Hidden. To open it: side menu → long-press \"filex\"" else "Vault is back in the menu") }
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (!selecting) ExtendedFloatingActionButton(onClick = { dialog = VaultDialog.Add }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Add files") })
        },
        bottomBar = {
            if (selecting) Surface(color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().height(60.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    BarAction(Icons.Rounded.Restore, "Restore") { dialog = VaultDialog.Restore }
                    BarAction(Icons.Rounded.Download, "Export copy") { dialog = VaultDialog.Export }
                    BarAction(Icons.Rounded.DeleteForever, "Delete") { dialog = VaultDialog.Delete }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            com.filex.app.ui.common.MorphTabs(
                listOf(com.filex.app.ui.common.MorphTab(0, Icons.Rounded.GridView, "All", "${items.size}")) + VaultCategory.entries.map { c ->
                    com.filex.app.ui.common.MorphTab(c.ordinal + 1, c.icon, c.label, "${byCategory[c]?.size ?: 0}")
                },
                selected = pager.targetPage, onPick = { selected = emptySet(); goTo(it) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            // While selecting, a stray swipe would drop the selection: the pages stay put until it's cleared.
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), userScrollEnabled = !selecting, key = { it }) { page ->
                VaultPage(
                    if (page == 0) null else VaultCategory.entries[page - 1], shownOn(page), byCategory, selected, onCategory = { goTo(it.ordinal + 1) },
                    onClick = { item ->
                        if (selecting) selected = if (item.id in selected) selected - item.id else selected + item.id
                        else scope.launch {
                            try {
                                // The cache check and folder prep touch the disk: keep them off the main thread.
                                val id = withContext(Dispatchers.IO) { tasks.open(item) { path -> scope.launch { onOpenLocal(path) } } }
                                if (id != null) graph.operations.show(id)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                snackbar.showSnackbar("Couldn't open ${item.name}: ${e.message ?: "error"}")
                            }
                        }
                    },
                    onLongClick = { item -> selected = if (item.id in selected) selected - item.id else selected + item.id },
                )
            }
        }
    }

    when (dialog) {
        null -> Unit
        VaultDialog.Add -> FilePickerDialog(
            graph.fs, StorageRoots.internal, emptySet(), multiple = true, title = "Move into the vault",
            onDismiss = { dialog = null }, memoryKey = "vault-add",
        ) { paths ->
            dialog = null
            if (paths.isNotEmpty()) graph.operations.show(tasks.moveIn(paths))
        }
        VaultDialog.Export -> FolderPickerDialog(graph.fs, StorageRoots.internal, { dialog = null }, memoryKey = "vault-export") { dir ->
            dialog = null
            graph.operations.show(tasks.takeOut(selItems, dir, keep = true)); selected = emptySet()
        }
        VaultDialog.Restore -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Rounded.Restore, null) },
            title = { Text("Restore ${selItems.size} item${if (selItems.size == 1) "" else "s"}?") },
            text = { Text("They're decrypted back to the folders they came from and leave the vault.") },
            confirmButton = { TextButton(onClick = {
                dialog = null
                graph.operations.show(tasks.takeOut(selItems, null, keep = false)); selected = emptySet()
            }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        VaultDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null) },
            title = { Text("Delete for good?") },
            text = { Text("${selItems.size} item${if (selItems.size == 1) "" else "s"} will be destroyed. They exist only in the vault, so this can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    val ids = selected
                    selected = emptySet()
                    scope.launch {
                        try {
                            // working{} keeps the keys alive even if the vault is locked while this runs.
                            withContext(Dispatchers.IO) { vault.working { vault.remove(ids) } }
                            snackbar.showSnackbar("Deleted ${Format.count(ids.size, "item")}")
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            snackbar.showSnackbar("Couldn't delete: ${e.message ?: "the vault was locked"}")
                        }
                    }
                }) { Text("Delete", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        VaultDialog.Recovery -> RecoverySetupDialog(remember { vault.recoveryQuestion() }, { dialog = null }) { msg -> dialog = null; scope.launch { snackbar.showSnackbar(msg) } }
        VaultDialog.ChangePin -> ChangePinDialog({ dialog = null }) { msg -> dialog = null; scope.launch { snackbar.showSnackbar(msg) } }
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

private val VaultCategory.icon: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        VaultCategory.PHOTOS -> Icons.Rounded.Image
        VaultCategory.VIDEOS -> Icons.Rounded.Movie
        VaultCategory.AUDIO -> Icons.Rounded.MusicNote
        VaultCategory.DOCUMENTS -> Icons.Rounded.Description
        VaultCategory.ARCHIVES -> Icons.Rounded.FolderZip
        VaultCategory.OTHER -> Icons.Rounded.MoreHoriz
    }

@Composable
private fun VaultCategory.color(): Color {
    val cs = MaterialTheme.colorScheme
    return when (this) {
        VaultCategory.PHOTOS -> cs.primary
        VaultCategory.VIDEOS -> cs.tertiary
        VaultCategory.AUDIO -> cs.secondary
        VaultCategory.DOCUMENTS -> cs.primary.copy(alpha = 0.55f)
        VaultCategory.ARCHIVES -> cs.tertiary.copy(alpha = 0.55f)
        VaultCategory.OTHER -> cs.outline
    }
}

/** One page: pictures and videos as a wall of tiles, everything else as rows with name, size and date. [category] null = all. */
@Composable
private fun VaultPage(
    category: VaultCategory?, items: List<VaultItem>, byCategory: Map<VaultCategory, List<VaultItem>>, selected: Set<String>,
    onCategory: (VaultCategory) -> Unit, onClick: (VaultItem) -> Unit, onLongClick: (VaultItem) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (items.isEmpty()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 32.dp, end = 32.dp, top = 32.dp, bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(36.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(category?.icon ?: Icons.Rounded.Lock, null, Modifier.size(52.dp), tint = cs.onPrimaryContainer)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                when (category) { null -> "Your vault is empty"; VaultCategory.OTHER -> "No other files yet"; else -> "No ${category.label.lowercase()} yet" },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (category == null) "Files you add are encrypted and removed from their old place, so they vanish from the gallery and other apps. " +
                    "You can also select files in the browser and choose Vault."
                else "What you add shows up here by itself, sorted by its type.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        return
    }
    val (media, files) = remember(items) { items.partition(::isMedia) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (category == null) item(key = "overview", span = { GridItemSpan(maxLineSpan) }, contentType = "overview") { VaultOverview(items, byCategory, onCategory) }
        if (category == null && media.isNotEmpty() && files.isNotEmpty()) item(key = "media", span = { GridItemSpan(maxLineSpan) }, contentType = "head") { PageHead("Photos and videos") }
        items(media, key = { it.id }, contentType = { "tile" }) { item -> Tile(item, item.id in selected, { onClick(item) }, { onLongClick(item) }) }
        if (category == null && media.isNotEmpty() && files.isNotEmpty()) item(key = "files", span = { GridItemSpan(maxLineSpan) }, contentType = "head") { PageHead("Files") }
        items(files, key = { it.id }, span = { GridItemSpan(maxLineSpan) }, contentType = { "row" }) { item ->
            FileRow(item, item.id in selected, { onClick(item) }, { onLongClick(item) })
        }
    }
}

@Composable
private fun PageHead(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp))

/** How much the vault holds and of what; a name opens its page. */
@Composable
private fun VaultOverview(items: List<VaultItem>, byCategory: Map<VaultCategory, List<VaultItem>>, onCategory: (VaultCategory) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val total = remember(items) { items.sumOf { it.size } }
    val parts = remember(byCategory) {
        VaultCategory.entries.mapNotNull { c -> byCategory[c]?.takeIf { it.isNotEmpty() }?.let { l -> c to l.sumOf { it.size } } }
    }
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Shield, null, Modifier.size(28.dp), tint = cs.onPrimaryContainer)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(Format.size(total), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("${Format.count(items.size, "file")} locked away", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                // A small kind still shows as a sliver.
                parts.forEach { (c, size) ->
                    Box(Modifier.weight((if (total > 0) size.toFloat() / total else 1f).coerceAtLeast(0.03f)).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(c.color()))
                }
            }
            com.filex.app.ui.common.BalancedGrid(gap = 4.dp) {
                parts.forEach { (c, size) ->
                    Row(
                        Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(onClick = { onCategory(c) }).padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.color()))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(c.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Format.size(size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** The item's picture, or the icon of its type. */
@Composable
private fun Thumb(item: VaultItem, icon: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val vault = (LocalContext.current.applicationContext as FilexApp).graph.vault
    val thumb by produceState<ImageBitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) { vault.thumbnail(item)?.asImageBitmap() }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val t = thumb
        if (t != null) Image(t, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else FileIcon(FileItem(item.name, item.name, false, item.size, item.modified), icon, false)
    }
}

/** A picture or video: just the picture. Selected, it draws in and gets a tick. */
@Composable
private fun Tile(item: VaultItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val inset by androidx.compose.animation.core.animateFloatAsState(if (selected) 8f else 0f, com.filex.app.ui.theme.motionFastSpatial(), label = "inset")
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(if (selected) cs.primaryContainer else cs.surfaceContainerHigh)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Thumb(item, 48.dp, Modifier.fillMaxSize().padding(inset.coerceAtLeast(0f).dp).clip(RoundedCornerShape(if (selected) 14.dp else 18.dp)))
        if (item.category == VaultCategory.VIDEOS) Icon(
            Icons.Rounded.PlayCircle, null, tint = Color.White, modifier = Modifier.size(34.dp).background(Color.Black.copy(alpha = 0.3f), CircleShape),
        )
        if (selected) Icon(
            Icons.Rounded.CheckCircle, "Selected", tint = cs.primary, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(cs.surface, CircleShape),
        )
    }
}

@Composable
private fun FileRow(item: VaultItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (selected) cs.secondaryContainer else cs.surfaceContainerLow)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item, 30.dp, Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                listOf(Format.size(item.size), Format.date(item.added)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1,
            )
        }
        if (selected) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.CheckCircle, "Selected", tint = cs.primary) }
    }
}

private fun isMedia(item: VaultItem) = item.category == VaultCategory.PHOTOS || item.category == VaultCategory.VIDEOS

@Composable
private fun ChangePinDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val vault = (LocalContext.current.applicationContext as FilexApp).graph.vault
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    @Composable
    fun field(v: String, label: String, on: (String) -> Unit) = OutlinedTextField(
        v, { on(it.filter(Char::isDigit).take(12)) }, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change PIN") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(old, "Current PIN") { old = it }
                field(new, "New PIN (6–12 digits)") { new = it }
                field(again, "New PIN again") { again = it }
                (error ?: "The new PINs don't match".takeIf { again.isNotEmpty() && new != again })?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && old.length >= 4 && new.length >= com.filex.app.core.vault.Vault.MIN_NEW_PIN && new == again, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        withContext(Dispatchers.Default) { vault.changePin(old, new) }
                        onDone("PIN changed")
                    } catch (e: WrongPinException) {
                        error = "The current PIN is wrong"
                    } catch (e: Exception) {
                        error = e.message ?: "Couldn't change the PIN"
                    }
                    busy = false
                }
            }) { Text("Change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Asked once per vault: Standard (PIN only) or Hardened (also locked to this phone's security chip). */
@Composable
private fun SecurityChoiceDialog(default: Boolean, onPick: (Boolean) -> Unit) {
    var hardened by remember { mutableStateOf(default) }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Rounded.Shield, null) },
        title = { Text("Vault security") },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(false, "Standard", "Encrypted with your PIN. Can be opened again after reinstalling filex."),
                    Triple(true, "Hardened", "Also locked to this phone's security chip. Copied vault files are useless on any other device."),
                ).forEach { (v, title, sub) ->
                    val on = hardened == v
                    Surface(shape = RoundedCornerShape(18.dp), color = if (on) cs.secondaryContainer else cs.surfaceContainerHighest, onClick = { hardened = v }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(on, { hardened = v })
                            Column(Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.titleSmall)
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (hardened) Text(
                    "Risky: uninstalling filex, clearing its data or resetting the phone makes a Hardened vault impossible to open, even with the right PIN.",
                    style = MaterialTheme.typography.bodySmall, color = cs.error,
                )
            }
        },
        confirmButton = { Button(onClick = { onPick(hardened) }) { Text("Continue") } },
    )
}
