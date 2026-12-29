package com.filex.app.ui.pdf.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.InsertPageBreak
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.filex.app.FilexApp
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfEdits
import com.filex.app.core.pdf.afterTurn
import com.filex.app.core.pdf.beforeTurn
import com.filex.app.core.pdf.boxAround
import com.filex.app.core.pdf.inWidths
import com.filex.app.ui.Screen
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.IconOption
import com.filex.app.ui.pdf.PdfPasswordDialog
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private enum class Pick { OPEN_PDF, OPEN_PICTURES, ADD_PDF, ADD_PICTURES, PICTURE, SIGN, WATERMARK }

/**
 * Live editing: one PDF, everything on one screen. Read it, work on its pages, see all pages at once; add, turn, move and
 * remove pages, write, sign, draw, mark, black out, and save it smaller or with a password. [isOpen] tells whether this
 * page is still there (covered by another one, or gone).
 */
@Composable
fun PdfLiveScreen(screen: Screen.PdfLive, isOpen: () -> Boolean, onClose: () -> Unit, onOpen: (String) -> Unit) =
    // Places on a page count from the left, also on a phone set to a language that runs the other way.
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
        LiveScreen(screen, isOpen, onClose, onOpen)
    }

@Composable
private fun LiveScreen(screen: Screen.PdfLive, isOpen: () -> Boolean, onClose: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val s = remember(screen) { (screen.session as? LiveSession) ?: LiveSession(context).also { screen.session = it } }
    val reading = remember(s) { (screen.reading as? LiveReading) ?: LiveReading().also { screen.reading = it } }
    DisposableEffect(s) {
        screen.onGone = null
        onDispose {
            val end = { s.close(keepDraft = true); screen.session = null }
            if (isOpen()) screen.onGone = end else end()
        }
    }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var adding by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    var signPhoto by remember { mutableStateOf<File?>(null) }
    var saving by remember { mutableStateOf(false) }
    var savingPages by remember { mutableStateOf<Set<Long>?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf<Pair<PageFrom.Pdf, PdfEdits.Spot>?>(null) }

    LaunchedEffect(s) { s.begin(screen.paths, screen.page, screen.read) }

    fun leave() { if (s.saveRun != null) s.say("Still saving, one moment…") else if (s.changed) leaving = true else onClose() }
    BackHandler(onBack = ::leave)

    // Wider than high: the tools go beside the pages instead of below them, and the three views into the bar.
    val window = LocalWindowInfo.current.containerSize
    val side = with(LocalDensity.current) { window.width > window.height && window.width >= 600.dp.toPx() }
    // A keyboard on such a screen leaves room for little more than the line that's typed.
    val low = side && window.height < with(LocalDensity.current) { 600.dp.toPx() }
    LaunchedEffect(s.current) { s.enhanceAhead() }
    // The table the pages lie on: paper has to stand out from it, in daylight too.
    val table = if (!s.loaded) MaterialTheme.colorScheme.surface else if (s.view == LiveView.PAGES) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHighest
    Surface(Modifier.fillMaxSize(), color = table) {
        // What takes a while belongs to the session: it goes on when another screen covers this one.
        if (!s.loaded) StartPage(s, onClose, onPdf = { pick = Pick.OPEN_PDF }, onPictures = { pick = Pick.OPEN_PICTURES })
        else Column(Modifier.fillMaxSize()) {
            val quiet = s.view == LiveView.READ && reading.alone || low && s.view == LiveView.EDIT && (s.typing != null || spot != null)
            AnimatedVisibility(!quiet, enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects())) {
                Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                    Bar(s, reading, side, ::leave) { s.finishTyping(); s.leaveTool(keep = true); saving = true }
                    AnimatedVisibility(!side && !s.focused, enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects())) { Views(s, Modifier.fillMaxWidth().padding(bottom = 10.dp)) }
                }
            }
            // Not under a camera or a bar at the side.
            val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            val fade = motionEffects<Float>()
            AnimatedContent(s.view, Modifier.weight(1f).fillMaxWidth().then(sides), transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "view") { view ->
                when (view) {
                    LiveView.READ -> LiveRead(s, reading, remember { LazyListState(s.index) })
                    LiveView.PAGES -> LiveGrid(s, side) { savingPages = it }
                    LiveView.EDIT -> {
                        val stage = remember { LiveStage(s, LazyListState(s.index)) }
                        EditArea(
                            s, stage, side, low, spot, onSpot = { f, x -> spot = takeAnswer(s, f, x) }, onAnswered = { spot = null },
                            does = LiveActions(
                                add = { adding = true }, picture = { pick = Pick.PICTURE }, sign = { signPhoto = null; signing = true }, info = { info = true },
                                watermarkPicture = { pick = Pick.WATERMARK },
                                startCrop = { s.page?.let { p -> stage.crop = p.crop?.afterTurn(p.turn) ?: Margins(0f, 0f, 0f, 0f); s.start(LiveTool.CROP) } },
                                finishCrop = { keep -> if (keep) crop(s, stage.crop); s.leaveTool(keep = true) },
                            ),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            if (!s.loaded) LiveNotices(s, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            s.busy?.let { Busy(it) }
        }
    }

    // ---- questions and pickers
    s.ask?.let { a -> PdfPasswordDialog(a.name, if (a.wrong) "Wrong password" else null, false, onDismiss = { a.answer.complete(null) }, onSubmit = { a.answer.complete(it) }) }
    s.again?.let { k ->
        AlertDialog(
            onDismissRequest = { s.again = null; onClose() }, properties = DialogProperties(dismissOnClickOutside = false),
            icon = { Icon(Icons.Rounded.Restore, null) }, title = { Text("Go on where you left off?") },
            text = { Text("You changed \"${k.draft.name}\" (${Format.date(k.draft.saved)}) and didn't save it. If you start again, those changes are gone.") },
            confirmButton = { TextButton(onClick = { s.again = null; s.scope.launch { s.resume(k) } }) { Text("Go on") } },
            dismissButton = { TextButton(onClick = { s.again = null; s.forget(k); s.scope.launch { s.start(screen.paths, screen.page, screen.read) } }) { Text("Start again") } },
        )
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false }, title = { Text("Save your changes?") }, text = { Text("\"${s.name}\" has changes that aren't saved yet.") },
        confirmButton = { TextButton(onClick = { leaving = false; saving = true }) { Text("Save") } },
        dismissButton = { Row { TextButton(onClick = { leaving = false; s.saved(); onClose() }) { Text("Discard", color = MaterialTheme.colorScheme.error) }; TextButton(onClick = { leaving = false }) { Text("Keep editing") } } },
    )
    if (adding) AddSheet(
        "after page ${s.index + 1}", { adding = false }, onPdf = { adding = false; pick = Pick.ADD_PDF }, onPictures = { adding = false; pick = Pick.ADD_PICTURES }, onBlank = { adding = false; s.addBlank(1, s.current) },
    )
    if (info) InfoDialog(s) { info = false }
    if (signing) SignSheet(s, signPhoto, onPhoto = { signing = false; pick = Pick.SIGN }, onDismiss = { signing = false })
    if (saving || savingPages != null) LiveSaveSheet(s, savingPages, onDismiss = { saving = false; savingPages = null }, onOpen = { saving = false; savingPages = null; onOpen(it) }, onLeave = { saving = false; savingPages = null; onClose() })
    pick?.let { what ->
        val pdfs = what == Pick.OPEN_PDF || what == Pick.ADD_PDF
        val many = what in setOf(Pick.OPEN_PDF, Pick.ADD_PDF, Pick.OPEN_PICTURES, Pick.ADD_PICTURES)
        FilePickerDialog(
            graph.fs, screen.dir.ifEmpty { StorageRoots.internal }, if (pdfs) setOf("pdf") else LiveSession.pictureTypes, many,
            when (what) {
                Pick.OPEN_PDF -> "Open a PDF"; Pick.ADD_PDF -> "Add PDFs (tap in order)"; Pick.OPEN_PICTURES, Pick.ADD_PICTURES -> "Choose pictures (tap in order)"
                Pick.PICTURE -> "Choose a picture"; Pick.SIGN -> "Choose a photo of your signature"; Pick.WATERMARK -> "Choose a picture for the watermark"
            },
            onDismiss = { pick = null; if (what == Pick.SIGN) signing = true }, memoryKey = if (pdfs) "pdf.input" else "pdf.images",
        ) { paths ->
            pick = null
            if (paths.isEmpty()) return@FilePickerDialog
            when (what) {
                Pick.OPEN_PDF, Pick.OPEN_PICTURES -> s.scope.launch { s.open(paths) }
                Pick.ADD_PDF, Pick.ADD_PICTURES -> s.scope.launch { s.open(paths, after = s.current) }
                Pick.PICTURE -> s.scope.launch { s.addPicture(File(paths.first())) }
                Pick.SIGN -> { signPhoto = File(paths.first()); signing = true }
                Pick.WATERMARK -> s.scope.launch { s.watermarkPicture(File(paths.first())) }
            }
        }
    }
}

/** A field was tapped: boxes and buttons answer at once, the others are typed or chosen. Returns the one to type in. */
private fun takeAnswer(s: LiveSession, from: PageFrom.Pdf, spot: PdfEdits.Spot): Pair<PageFrom.Pdf, PdfEdits.Spot>? {
    val key = com.filex.app.core.pdf.FieldKey(from.source, spot.field.name)
    return when (spot.field.kind) {
        com.filex.app.core.pdf.FieldKind.CHECK -> { s.edit { d -> d.copy(form = d.form + (key to (s.answerOf(from.source, spot) != "true").toString())) }; null }
        com.filex.app.core.pdf.FieldKind.RADIO -> { spot.on?.let { on -> s.edit { d -> d.copy(form = d.form + (key to on)) } }; null }
        else -> { s.settle(); from to spot }
    }
}

/** The crop that was chosen for the page as it's seen now, on it or on every page. */
private fun crop(s: LiveSession, m: Margins) {
    val any = m.top + m.bottom + m.left + m.right > 0.002f
    val page = s.page ?: return
    s.edit { d ->
        if (s.cropAll) d.copy(pages = d.pages.map { it.copy(crop = if (any) m.beforeTurn(it.turn) else null) })
        else d.change(page.id) { it.copy(crop = if (any) m.beforeTurn(it.turn) else null) }
    }
}

@Composable
private fun Bar(s: LiveSession, r: LiveReading, side: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    TopAppBar(
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
        title = {
            Column {
                Text(s.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleMedium)
                Text(if (s.changed) "Not saved" else "${s.doc.pages.size} page${if (s.doc.pages.size == 1) "" else "s"}", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        actions = {
            if (side) AnimatedVisibility(!s.focused, enter = expandHorizontally(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkHorizontally(motionSpatial()) + fadeOut(motionEffects())) { Views(s, Modifier.padding(horizontal = 12.dp)) }
            if (s.view == LiveView.READ) IconButton(onClick = { r.finding = !r.finding; if (!r.finding) r.query = "" }) { Icon(Icons.Rounded.Search, "Find in document") }
            IconButton(onClick = { s.undo() }, enabled = s.canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
            IconButton(onClick = { s.redo() }, enabled = s.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
            Button(onClick = onSave, enabled = s.tool != LiveTool.CROP, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
        },
    )
}

/** Read, edit, all pages. */
@Composable
private fun Views(s: LiveSession, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        LiveView.entries.forEach { v ->
            IconOption(s.view == v, when (v) { LiveView.READ -> Icons.AutoMirrored.Rounded.MenuBook; LiveView.EDIT -> Icons.Rounded.Edit; LiveView.PAGES -> Icons.Rounded.GridView }, v.label, { s.finishTyping(); s.selected = null; s.view = v }, Modifier.widthIn(min = 64.dp))
        }
    }
}

/** The pages, the tools under or beside them, and what's typed over the keyboard. */
@Composable
private fun EditArea(
    s: LiveSession, stage: LiveStage, side: Boolean, low: Boolean, spot: Pair<PageFrom.Pdf, PdfEdits.Spot>?,
    onSpot: (PageFrom.Pdf, PdfEdits.Spot) -> Unit, onAnswered: () -> Unit, does: LiveActions,
) {
    val typing = s.typing
    val density = LocalDensity.current
    var bar by remember { mutableIntStateOf(0) }
    var tall by remember { mutableIntStateOf(0) }
    var start by remember { mutableFloatStateOf(0f) }
    var root by remember { mutableFloatStateOf(0f) }
    BackHandler(enabled = s.tool != null) { if (s.tool == LiveTool.CROP) does.finishCrop(false) else s.leaveTool(keep = true) }
    BackHandler(enabled = s.selected != null && s.tool == null) { s.selected = null }
    BackHandler(enabled = typing != null) { s.finishTyping() }
    BackHandler(enabled = spot != null) { s.settle(); onAnswered() }
    LaunchedEffect(s.tool) { if (s.tool != LiveTool.FORM) onAnswered() }

    // The keyboard comes up over the page: what's being typed is pushed up until it can be seen.
    val page = s.page
    val covered = if (typing == null && spot == null) 0f else (tall - bar).toFloat().let { free ->
        val at = page?.let { stage.placed(it) }
        val b = if (at == null) null else if (typing != null) (s.doc.mark(s.current, typing) as? LiveText)?.let { at.toScreen(boxAround(it, textSize)) }
            else spot?.takeIf { it.first == page.from }?.let { at.toScreen(it.second.box.inWidths(at.map.ratio)) }
        if (b == null || bar == 0) 0f else {
            val top = start - root + b.top; val bottom = start - root + b.bottom
            val room = with(density) { 20.dp.toPx() }
            (bottom + room - free).coerceAtLeast(0f).coerceAtMost((top - (start - root) - room / 2).coerceAtLeast(0f))
        }
    }
    val push by animateFloatAsState(-covered, motionSpatial(), label = "push")

    val pages = @Composable { m: Modifier ->
        // Pushed up above the keyboard, a page goes behind the title bar, not over it.
        Box(m.clipToBounds()) {
            LiveEdit(s, stage, Modifier.fillMaxSize().onGloballyPositioned { if (push == 0f) start = it.positionInRoot().y }.graphicsLayer { translationY = push }, onAdd = does.add, onSpot = onSpot)
            LiveNotices(s, Modifier.align(Alignment.BottomCenter))
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { tall = it.height }.onGloballyPositioned { root = it.positionInRoot().y }) {
        if (side) Row(Modifier.fillMaxSize()) {
            pages(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding())
            // While something is typed, the page needs the room more than the tools do.
            AnimatedVisibility(!low || typing == null && spot == null, enter = expandHorizontally(motionSpatial()) + fadeIn(motionEffects()), exit = shrinkHorizontally(motionSpatial()) + fadeOut(motionEffects())) { LiveBottom(s, stage, does, side = true) }
        } else Column(Modifier.fillMaxSize()) {
            pages(Modifier.weight(1f).fillMaxWidth())
            LiveBottom(s, stage, does)
        }
        if (typing != null) TypingBar(s, typing, low, Modifier.align(Alignment.BottomCenter).onSizeChanged { bar = it.height })
        else if (spot != null) AnswerBar(s, spot.first, spot.second, low, onSpot, onAnswered, Modifier.align(Alignment.BottomCenter).onSizeChanged { bar = it.height })
        else LaunchedEffect(Unit) { bar = 0 }
    }
}

/** What was just done, with the way back. Always over the pages, never over an open tool. */
@Composable
internal fun LiveNotices(s: LiveSession, modifier: Modifier) {
    val n = s.notice
    var shown by remember { mutableStateOf(n) }
    if (n != null) shown = n
    LaunchedEffect(n) { if (n != null) { delay(if (n.action != null) 5_000 else 3_500 + n.text.length * 25L); if (s.notice === n) s.notice = null } }
    AnimatedVisibility(
        n != null, modifier.padding(16.dp),
        enter = slideInVertically(motionSpatial()) { it } + fadeIn(motionEffects()), exit = slideOutVertically(motionSpatial()) { it } + fadeOut(motionEffects()),
    ) {
        val x = shown ?: return@AnimatedVisibility
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface, shadowElevation = 6.dp) {
            Row(Modifier.padding(start = 18.dp, end = if (x.action != null) 6.dp else 18.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(x.text, Modifier.weight(1f, fill = false).padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                if (x.action != null) TextButton(onClick = { s.notice = null; x.run() }) { Text(x.action, color = MaterialTheme.colorScheme.inversePrimary) }
            }
        }
    }
}

@Composable
private fun Busy(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.padding(32.dp)) {
            Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(32.dp)); Spacer(Modifier.width(14.dp)); Text(text, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}

/** Before there's a document. */
@Composable
private fun StartPage(s: LiveSession, onClose: () -> Unit, onPdf: () -> Unit, onPictures: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var forget by remember { mutableStateOf<KeptWork?>(null) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } }, title = { Text("Live editing") })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(18.dp))
            Surface(shape = RoundedCornerShape(36.dp), color = cs.primaryContainer, modifier = Modifier.size(112.dp)) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.AutoAwesomeMotion, null, Modifier.size(56.dp), tint = cs.onPrimaryContainer) } }
            Text("Your PDF, live", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text("Move pages with a finger. Write, sign, draw, black out. All on one screen, all on your phone.", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            if (s.kept.isNotEmpty()) FxCard("Not saved yet") {
                s.kept.forEach { k ->
                    val n = k.draft.doc.pages.size
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(k.draft.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(if (k.there) "$n page${if (n == 1) "" else "s"} · ${Format.date(k.draft.saved)}" else "Its file was changed or moved since then", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        IconButton(onClick = { forget = k }) { Icon(Icons.Rounded.Close, "Drop the changes to ${k.draft.name}") }
                        FilledTonalButton(onClick = { s.scope.launch { s.resume(k) } }, enabled = k.there && s.busy == null) { Text("Go on") }
                    }
                }
            }
            Button(onClick = onPdf, enabled = s.busy == null, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Icon(Icons.Rounded.PictureAsPdf, null); Spacer(Modifier.width(10.dp)); Text("Open a PDF") }
            // As high as the longer name needs with large letters, both of them.
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = onPictures, enabled = s.busy == null, modifier = Modifier.weight(1f).heightIn(min = 52.dp).fillMaxHeight()) { Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Pictures", textAlign = TextAlign.Center) }
                FilledTonalButton(onClick = { s.startBlank() }, enabled = s.busy == null, modifier = Modifier.weight(1f).heightIn(min = 52.dp).fillMaxHeight()) { Icon(Icons.Rounded.InsertPageBreak, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Empty page", textAlign = TextAlign.Center) }
            }
        }
    }
    forget?.let { k ->
        AlertDialog(
            onDismissRequest = { forget = null }, title = { Text("Drop your changes?") }, text = { Text("What you changed in \"${k.draft.name}\" and didn't save will be gone. The PDF itself stays as it is.") },
            confirmButton = { TextButton(onClick = { forget = null; s.forget(k) }) { Text("Drop them", color = cs.error) } },
            dismissButton = { TextButton(onClick = { forget = null }) { Text("Keep them") } },
        )
    }
}
