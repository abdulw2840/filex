package com.filex.app.ui.pdf.live

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.filex.app.FilexApp
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.BookmarkEntry
import com.filex.app.core.pdf.Face
import com.filex.app.core.pdf.FieldKey
import com.filex.app.core.pdf.FileLook
import com.filex.app.core.pdf.LiveBookmark
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveDraft
import com.filex.app.core.pdf.LiveFile
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveHistory
import com.filex.app.core.pdf.LiveJson
import com.filex.app.core.pdf.LiveLayers
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LivePage
import com.filex.app.core.pdf.LivePainter
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveThing
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.NumberAt
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfEdits
import com.filex.app.core.pdf.PdfOpen
import com.filex.app.core.pdf.PdfPhotos
import com.filex.app.core.pdf.PdfSearch
import com.filex.app.core.pdf.PdfShow
import com.filex.app.core.pdf.PdfTextLayers
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.PhotoTones
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.SheetMap
import com.filex.app.core.pdf.inWidths
import com.filex.app.core.pdf.moved
import com.filex.app.core.pdf.onPage
import com.filex.app.core.pdf.placed
import com.filex.app.core.pdf.reach
import com.filex.app.core.pdf.toPage
import com.filex.app.core.pdf.whereChanged
import com.filex.app.core.pdf.withId
import com.filex.app.ui.PageWork
import com.filex.app.ui.Unfinished
import com.filex.app.util.Intents
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** The three ways to look at the PDF. */
enum class LiveView { READ, EDIT, PAGES }

/** Tools that take over the page while they're open; the others act at once. */
enum class LiveTool(val title: String) {
    ENHANCE("Enhance"), DRAW("Draw"), MARK("Highlight"), SHAPE("Shapes"), HIDE("Redact"), CROP("Crop"),
    WATERMARK("Watermark"), NUMBERS("Page numbers"), LINES("Header & footer"), FORM("Fill form"),
}

/**
 * An opened file, and its [look] at that time. [plain]: what filex reads (without its password); [view]: what's shown,
 * with comments and answers on the pages. [passing]: it's in filex's own folders and gone soon.
 */
class LiveSource(val id: Int, val file: File, val plain: File, val pages: Int, val password: String?, val passing: Boolean, val look: FileLook) {
    var view: File = plain
    /** The answers that are drawn into [view]. */
    var drawn: Map<String, String> = emptyMap()
    val locked get() = plain != file
    /** Another app wrote into the file since it was opened: its pages aren't the ones on the screen any more. */
    val stale get() = plain == file && file.isFile && !look.fits(file)

    private val held = ConcurrentHashMap<File, ParcelFileDescriptor>()
    /**
     * The vault wipes what it opened as soon as filex is left. Whoever has a file open can go on reading it all the same, so
     * [f], [plain] or [view], is kept open: the work isn't lost over a look at another app.
     */
    fun hold(f: File) { if (passing) runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()?.let { held.put(f, it)?.close() } }
    fun holds(f: File) = held.containsKey(f)
    /** Where [f] can be read. */
    fun still(f: File): File = if (f.isFile) f else held[f]?.let { File("/proc/self/fd/${it.fd}") } ?: f
    fun letGo(f: File) { runCatching { held.remove(f)?.close() } }
    fun letGo() { held.keys.toList().forEach(::letGo) }
}

/** A file that needs its password: the screen asks, null = not opened. */
class PasswordAsk(val name: String, val wrong: Boolean) { val answer = CompletableDeferred<String?>() }

/** Something that was done, said over the page for a moment. */
class LiveNotice(val text: String, val action: String? = null, val run: () -> Unit = {})

/** Unsaved work from another time, in its own [folder]. [there]: its files are still just as they were, so one can go on with it. */
class KeptWork(val draft: LiveDraft, val folder: File, val there: Boolean)

/** "Show page [page]"; [soft]: scroll there instead of jumping. [at]: this part of it (0 top, 1 bottom) has to be in view. */
class LiveGo(val page: Long, val soft: Boolean, val at: Float? = null)

/**
 * One PDF being edited live: everything the screen shows and every change to it. Lives as long as its screen is open,
 * also while another one covers it. Unsaved work is written down as a draft after each change.
 */
@Stable
internal class LiveSession(context: Context) : PageWork {
    private val app: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("filex", "Live editing", e)
        say("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
    })
    val renderer = LiveRenderer()

    /** A picture from the vault is in it, or was. */
    private var vaultPicture by mutableStateOf(false)
    /** Something of it comes from the vault. */
    val fromVault get() = vaultPicture || sources.any { com.filex.app.core.vault.Vault.isCopy(app, it.file.path) }

    // ------------------------------------------------------------------------------------------ the document

    var doc by mutableStateOf(LiveDoc(emptyList()))
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    /** There's something that would be lost without saving. */
    var changed by mutableStateOf(false)
        private set
    /** Name without ".pdf". */
    var name by mutableStateOf("document")
    private var clean: LiveDoc = doc
    private val history = LiveHistory(doc) { h ->
        doc = h.doc; canUndo = h.canUndo; canRedo = h.canRedo
        changed = h.doc != clean
        afterChange()
    }

    private var lastId = 0L
    fun id(): Long = ++lastId

    val sources = mutableStateListOf<LiveSource>()
    fun source(id: Int) = sources.firstOrNull { it.id == id }
    /** The files that pages of the document come from. */
    val used: List<LiveSource> get() = sources.filter { s -> doc.pages.any { (it.from as? PageFrom.Pdf)?.source == s.id } }
    val loaded get() = doc.pages.isNotEmpty()

    fun edit(how: (LiveDoc) -> LiveDoc) = history.edit(how)
    fun live(how: (LiveDoc) -> LiveDoc) = history.live(how)
    fun settle() { history.settle() }
    /** The change that's going on is given up: everything as before it. */
    fun giveUp() { history.giveUp() }

    fun undo() = step { history.undo() }
    fun redo() = step { history.redo() }

    /** Undo on another page than the one that's shown would go unnoticed: it's brought into view. */
    private fun step(how: () -> Boolean) {
        val before = doc
        typing = null
        if (!how()) return
        if (selected != null && doc.mark(current, selected ?: 0) == null) selected = null
        (whereChanged(before, doc) ?: whereAnswered(before))?.let { if (it != current) show(it) }
        keepPlace(before)
    }

    /** The page with the answer that's different now. */
    private fun whereAnswered(before: LiveDoc): Long? {
        val key = (before.form.keys + doc.form.keys).firstOrNull { before.form[it] != doc.form[it] } ?: return null
        val at = spots.entries.firstOrNull { (p, l) -> p.source == key.source && l.any { it.field.name == key.name } }?.key ?: return null
        return doc.pages.firstOrNull { it.from == at }?.id
    }

    /** The page that was shown may be gone: the one in its place is shown then. */
    private fun keepPlace(before: LiveDoc) {
        if (doc.indexOf(current) >= 0 || doc.pages.isEmpty()) return
        val at = before.indexOf(current).coerceIn(0, doc.pages.size - 1)
        show(doc.pages[at].id)
    }

    // ------------------------------------------------------------------------------------------ what's shown

    var view by mutableStateOf(LiveView.EDIT)
        private set
    /** The views one came through: "Back" leads there. */
    private val before = ArrayList<LiveView>()

    /** Shows [v]. */
    fun see(v: LiveView) {
        if (v == view) return
        finishTyping()
        leaveTool(keep = true)
        selected = null
        ticked = emptySet()
        // Been there already: that's going back, not further.
        val at = before.indexOf(v)
        if (at < 0) before += view else while (before.size > at) before.removeAt(before.size - 1)
        view = v
    }

    /** To where one was before. False: this was the first view. */
    fun back(): Boolean { see(before.lastOrNull() ?: return false); return true }

    private var ticked by mutableStateOf(emptySet<Long>())
    /** The pages that are chosen in the overview. */
    val chosen: Set<Long> by derivedStateOf { if (ticked.isEmpty()) ticked else doc.pages.mapTo(HashSet()) { it.id }.let { there -> ticked.filterTo(LinkedHashSet()) { it in there } } }
    fun choose(ids: Set<Long>) { ticked = ids }
    /** The page being looked at. */
    var current by mutableStateOf(0L)
    val index get() = doc.indexOf(current).coerceAtLeast(0)
    val page: LivePage? get() = doc.page(current)
    var go by mutableStateOf<LiveGo?>(null)

    fun show(page: Long, soft: Boolean = true, at: Float? = null) { if (doc.indexOf(page) >= 0) { if (page != current) selected = null; current = page; go = LiveGo(page, soft, at) } }

    var notice by mutableStateOf<LiveNotice?>(null)
    fun say(text: String, action: String? = null, run: () -> Unit = {}) { notice = LiveNotice(text, action, run) }

    /** What's being done right now, while nothing else can be. */
    var busy by mutableStateOf<String?>(null)
    var ask by mutableStateOf<PasswordAsk?>(null)

    val painter = LivePainter { stamp(it) }
    /** How high a picture is for its width; null until it's loaded. */
    fun ratio(path: String): Float? = stamp(path)?.let { it.height.toFloat() / it.width }
    private fun stamp(path: String) = renderer.stamp(path) { load -> scope.launch { load() } }

    fun map(p: LivePage, whole: Boolean = false): SheetMap = renderer.size(p.from).let { SheetMap(it.width, it.height, p.turn, if (whole) null else p.crop) }

    // ------------------------------------------------------------------------------------------ tools

    var tool by mutableStateOf<LiveTool?>(null)
        private set
    /** The thing on the current page that has the handles. */
    var selected by mutableStateOf<Long?>(null)
    /** The text that's being typed. */
    var typing by mutableStateOf<Long?>(null)
    /** Steps there were when the tool was opened: cancelling goes back to them. */
    private var toolDepth = 0
    val selection: LiveMark? get() = selected?.let { doc.mark(current, it) }

    private var frozen by mutableStateOf<Boolean?>(null)
    /** One page, or something on it, has all the attention: it gets the room, and what's selected shows its options. */
    val focused get() = frozen ?: (tool != null || typing != null || selection != null)
    /** A finger takes something along: until it lets go, nothing else on the screen moves. */
    fun hold() { frozen = focused }
    fun release() { frozen = null }

    var penColor by mutableIntStateOf(0xFF1565C0.toInt())
    var penWidth by mutableFloatStateOf(0.005f)
    var eraser by mutableStateOf(false)
    var markColor by mutableIntStateOf(0xFFFFEB3B.toInt())
    var markStyle by mutableStateOf(BandStyle.MARK)
    var freehand by mutableStateOf(false)
    var shape by mutableStateOf(ShapeKind.BOX)
    var shapeColor by mutableIntStateOf(0xFFD32F2F.toInt())
    var shapeLine by mutableFloatStateOf(0.005f)
    var shapeFilled by mutableStateOf(false)
    var hideColor by mutableIntStateOf(0xFF000000.toInt())
    var hideWords by mutableStateOf(false)
    var cropAll by mutableStateOf(false)
    /** The joystick, or a finger on the number, moves this page's only. */
    var numberHere by mutableStateOf(false)
    /** The page that was last said for. */
    var numberPage: Long? = null
    var textColor by mutableIntStateOf(0xFF000000.toInt())
    var textFace by mutableStateOf(Face.SANS)

    /**
     * Moves the page number by ([dx], [dy]) page widths from where [from] has it: on this page only ([numberHere]), or on
     * all that don't have a place of their own. With [snap] it keeps to the middle when it comes near; true: it does so now.
     */
    fun moveNumber(dx: Float, dy: Float, from: LiveDoc = doc, snap: Boolean = false): Boolean {
        val p = page ?: return false
        val m = map(p)
        var at = LiveLayers.nudge(from, index, m.width, m.height, dx * m.width, dy * m.width) ?: return false
        val middle = snap && kotlin.math.abs(at.x - 0.5f) < 0.015f
        if (middle) at = at.copy(x = 0.5f)
        live { d -> if (numberHere) d.change(p.id) { it.copy(numberAt = at) } else d.copy(numbers = d.numbers?.copy(at = at)) }
        return middle
    }

    /** Which of the usual places the number on this page is at; null: it was moved by hand. */
    val numberSpot: Anchor? get() {
        val n = doc.numbers ?: return null
        val own = page?.numberAt ?: return if (n.at == null) n.anchor else null
        return Anchor.entries.firstOrNull { a -> spotOf(a)?.let { kotlin.math.abs(it.x - own.x) + kotlin.math.abs(it.y - own.y) < 0.004f } == true }
    }

    private fun spotOf(a: Anchor): NumberAt? {
        val p = page ?: return null
        val m = map(p)
        return LiveLayers.nudge(doc.copy(numbers = doc.numbers?.copy(anchor = a, at = null)).change(p.id) { it.copy(numberAt = null) }, index, m.width, m.height, 0f, 0f)
    }

    /** Puts the number at one of the usual places: on this page only ([numberHere]) or on all of them. */
    fun placeNumber(a: Anchor) {
        val p = page ?: return
        if (!numberHere) edit { d -> d.copy(numbers = d.numbers?.copy(anchor = a, at = null)) }
        else spotOf(a)?.let { at -> edit { d -> d.change(p.id) { it.copy(numberAt = at) } } }
    }

    /** "All pages": this page's number goes back to where the others have theirs. */
    fun numberWithOthers() { numberHere = false; page?.let { p -> edit { it.change(p.id) { x -> x.copy(numberAt = null) } } } }

    fun start(t: LiveTool) {
        finishTyping()
        settle()
        selected = null
        toolDepth = history.depth
        eraser = false
        numberPage = null
        tool = t
    }

    /** What [tool] put on every page is there, and can be taken off again. */
    val removable get() = when (tool) { LiveTool.WATERMARK -> doc.watermark != null; LiveTool.NUMBERS -> doc.numbers != null; LiveTool.LINES -> doc.lines != null; else -> false }

    /** Takes it off all pages. */
    fun removeFromAll() {
        val what = tool ?: return
        edit { d ->
            when (what) {
                LiveTool.WATERMARK -> d.copy(watermark = null)
                LiveTool.NUMBERS -> d.copy(numbers = null, pages = d.pages.map { if (it.numberAt == null) it else it.copy(numberAt = null) })
                LiveTool.LINES -> d.copy(lines = null)
                else -> d
            }
        }
        leaveTool(keep = true)
        say("${what.title} removed", UNDO) { undo() }
    }

    /** [keep] false: whatever was done since the tool was opened is taken back. */
    fun leaveTool(keep: Boolean) {
        if (tool == null) return
        settle()
        selected = null
        if (!keep) history.rewind(toolDepth)
        tool = null
    }

    // ------------------------------------------------------------------------------------------ opening files

    /** Unsaved work from other times, the newest first: offered on the start page. */
    var kept by mutableStateOf<List<KeptWork>>(emptyList())
        private set
    /** Among it, work on the very file that's to be opened: that's asked about first. */
    var again by mutableStateOf<KeptWork?>(null)
    private var begun = false

    /** What the screen was called up with. Happens once, however often the screen comes back. */
    fun begin(paths: List<String>, page: Int, read: Boolean) {
        if (begun) return
        begun = true
        scope.launch {
            // One that was closed for this one is still being written down.
            withTimeoutOrNull(3000) { closing.toList().joinAll() }
            kept = withContext(Dispatchers.IO) { findKept() }
            if (paths.isEmpty()) return@launch
            val first = File(paths.first())
            // Handed over by another app once more, it's a new copy of the same file.
            val look = withContext(Dispatchers.IO) { if (passing(first)) runCatching { FileLook.of(first) }.getOrNull() else null }
            again = kept.firstOrNull { k -> k.there && k.draft.files.firstOrNull()?.let { it.path == first.path || look != null && mine(File(it.path)) && look.same(it.look) } == true }
            if (again == null) start(paths, page, read)
        }
    }

    /** Opens [paths] at page [page]. */
    suspend fun start(paths: List<String>, page: Int, read: Boolean) {
        if (!open(paths)) return
        doc.pages.getOrNull(page)?.let { show(it.id, soft = false) }
        if (read) view = LiveView.READ
    }

    /** Opens [paths] (PDFs and pictures, in that order) as the document, or adds them to it after page [after]. */
    suspend fun open(paths: List<String>, after: Long? = null): Boolean {
        val starting = !loaded
        val new = ArrayList<LivePage>()
        val failed = ArrayList<String>()
        try {
            for (path in paths) {
                val f = File(path)
                busy = "Opening ${f.name}…"
                val r = runCatching { if (f.extension.lowercase() in pictureTypes) listOf(picturePage(f)) else pdfPages(lasting(f)) }
                r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                r.onSuccess { if (it == null) failed += "${f.name} wasn't opened" else new += it }.onFailure { failed += "${f.name}: ${it.message ?: "can't be read"}" }
            }
        } finally { busy = null }
        if (new.isEmpty()) { say(failed.firstOrNull() ?: "Nothing to open"); return false }
        if (starting) {
            name = File(paths.first()).nameWithoutExtension.ifEmpty { "document" }
            // One file as it is counts as unchanged; put together from several, it's already something to save.
            val d = LiveDoc(new)
            clean = if (paths.size == 1 && new.all { it.from is PageFrom.Pdf }) d else LiveDoc(emptyList())
            history.reset(d)
            current = new.first().id
            show(new.first().id, soft = false)
        } else {
            val at = after?.let { doc.indexOf(it) + 1 } ?: doc.pages.size
            edit { it.insert(at, new) }
            show(new.first().id)
            say("Added ${new.size} page${if (new.size == 1) "" else "s"}" + (if (at > 0) " after page $at" else " at the start"), UNDO) { undo() }
        }
        if (failed.isNotEmpty()) say(failed.joinToString("\n"))
        return true
    }

    private fun mine(f: File) = f.startsWith(root(app))
    /** It's in filex's own folders, its cache above all, and gone soon. What's next to a draft stays as long as that does. */
    private fun passing(f: File) = !mine(f) && Intents.isPrivateIncoming(app, f.path)

    /**
     * What another app handed over, and what comes out of an archive or from a server, is a copy in filex's cache that's
     * tidied up sooner or later. This document gets its own, so unsaved work on it survives like any other. Not so from the
     * vault: nothing readable of it may stay behind, so there's no draft of it either.
     */
    private suspend fun lasting(f: File): File = withContext(Dispatchers.IO) {
        val much = f.length() > 300L * 1024 * 1024 || f.length() * 3 > app.filesDir.usableSpace
        if (!passing(f) || much || f.startsWith((app as FilexApp).graph.vault.viewDir())) return@withContext f
        val copy = File(home, "files/${System.nanoTime()}/${f.name}")
        runCatching { f.copyTo(copy) }.getOrElse { copy.delete(); f }
    }

    /** Null: the user didn't give its password. */
    private suspend fun pdfPages(f: File): List<LivePage>? {
        // The same file again: its pages once more, without opening it twice.
        sources.firstOrNull { it.file == f }?.let { s -> return List(s.pages) { LivePage(id(), PageFrom.Pdf(s.id, it)) } }
        val look = withContext(Dispatchers.IO) { runCatching { FileLook.of(f) }.getOrNull() } ?: throw java.io.FileNotFoundException("it isn't there any more, or filex can't read it in that folder")
        var password: String? = null
        var wrong = false
        while (true) {
            // To the end, also when it isn't wanted any more: nobody else would delete the copy then.
            val r = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { PdfTools.decryptedCopy(f, password) } }
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) { r.getOrNull()?.let { if (it != f) it.delete() }; throw CancellationException() }
            val e = r.exceptionOrNull()
            if (e is PdfTools.WrongPassword) {
                val a = PasswordAsk(f.name, wrong)
                ask = a
                val given = try { a.answer.await() } finally { ask = null }
                password = given ?: return null
                wrong = true
                continue
            }
            val plain = r.getOrThrow()
            // Never a number that was used before: pictures of pages are kept under it.
            val id = ++lastSource
            val n = try { renderer.open(id, plain) } catch (e: Throwable) { if (plain != f) plain.delete(); if (e is CancellationException) throw e; throw java.io.IOException(PdfOpen.reason(e, "this PDF can't be shown on Android"), e) }
            if (n == 0) { renderer.drop(id); if (plain != f) plain.delete(); throw java.io.IOException("it has no pages") }
            val s = withContext(Dispatchers.IO) { LiveSource(id, f, plain, n, password, passing(f), look).apply { hold(plain) } }
            sources += s
            prepare(s)
            if (doc.words.isNotEmpty()) findWords()
            return List(n) { LivePage(id(), PageFrom.Pdf(id, it)) }
        }
    }

    private var lastSource = -1

    /** Closes a file that was opened for nothing. */
    private suspend fun drop(s: LiveSource) {
        sources.remove(s)
        contents.remove(s.id)
        spots.keys.filter { it.source == s.id }.forEach { spots.remove(it) }
        redraw.remove(s.id)?.cancel()
        texts.remove(s.id)?.close()
        renderer.drop(s.id)
        withContext(Dispatchers.IO) { if (s.view != s.plain) s.view.delete(); if (s.plain != s.file) s.plain.delete(); s.letGo() }
    }

    private suspend fun picturePage(f: File): LivePage {
        val (copy, w, h) = keepPicture(f)
        // On paper: as large as fits on A4 (turned for a wide picture), so it prints like the pages next to it.
        val long = 842f; val short = 595f
        val (pw, ph) = if (w > h) long to short else short to long
        val k = minOf(pw / w, ph / h)
        return LivePage(id(), PageFrom.Picture(copy.path, w * k, h * k))
    }

    // ------------------------------------------------------------------------------------------ what's in the files

    /** Places to answer in a form, by page. */
    val spots = mutableStateMapOf<PageFrom.Pdf, List<PdfEdits.Spot>>()
    val hasForm get() = spots.isNotEmpty()
    /** The files' own bookmarks. */
    private val contents = mutableStateMapOf<Int, List<BookmarkEntry>>()
    private val redraw = HashMap<Int, Job>()

    /**
     * Reads what a page's picture doesn't show: form, bookmarks, comments, and where the photos are. Editing doesn't wait
     * for it. A big file takes a while to read, so it's all done in one go.
     */
    private fun prepare(s: LiveSource) {
        scope.launch {
            var read = false
            try {
                withContext(Dispatchers.IO) {
                    PdfTools.load(s.still(s.plain)).use { d ->
                        val there = d.pages.asSequence().count()
                        if (there < s.pages) throw java.io.IOException("Only $there of ${s.pages} pages can be read")
                        val found = runCatching { PdfEdits.spotsOf(d) }.getOrDefault(emptyList())
                        val marks = runCatching { PdfEdits.bookmarksOf(d) }.getOrDefault(emptyList())
                        val look = runCatching { PdfShow.needed(d) }.getOrDefault(false)
                        read = true
                        val drawn: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
                        withContext(Dispatchers.Main) {
                            if (s !in sources) return@withContext
                            found.groupBy { it.page }.forEach { (p, l) -> spots[PageFrom.Pdf(s.id, p)] = l }
                            contents[s.id] = marks
                            if (look) answers(s.id).let { now -> drawAnswers(s, now) { PdfShow.copy(d, now, s.plain, drawn) } }
                        }
                        findPhotos(s, d, drawn)
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                // Android shows some damaged files that can't be written again. Better to know before the work than after it.
                if (!read && s in sources) say(when (e) {
                    is PdfTools.WrongPassword -> "Part of ${s.file.name} has a password of its own: you can read it here, but changes can't be saved"
                    is OutOfMemoryError -> "${s.file.name} is very big: this phone may not have the memory to save changes to it"
                    else -> "${s.file.name} is damaged inside: you can read it here, but changes can't be saved"
                })
            }
        }
    }

    /** Looks for the photos on the pages, beginning around the one that's shown. Those are what "Enhance" changes. [but]: what was drawn into the pages of [d]. */
    private suspend fun findPhotos(s: LiveSource, d: PDDocument, but: Set<COSBase>) {
        val pages = d.pages.toList()
        val left = TreeSet((0 until minOf(pages.size, s.pages)).toList())
        while (left.isNotEmpty() && s in sources) {
            val here = withContext(Dispatchers.Main) { (page?.from as? PageFrom.Pdf)?.takeIf { it.source == s.id }?.index ?: 0 }
            val some = HashMap<PageFrom.Pdf, List<PdfBox>>()
            val end = SystemClock.elapsedRealtime() + 150
            do {
                val below = left.floor(here); val above = left.ceiling(here)
                val i = if (below == null || above != null && above - here < here - below) above!! else below
                left.remove(i)
                some[PageFrom.Pdf(s.id, i)] = PdfPhotos.areas(PdfPhotos.on(pages[i], but))
            } while (left.isNotEmpty() && SystemClock.elapsedRealtime() < end)
            withContext(Dispatchers.Main) { renderer.found(some) }
        }
    }

    /** Shows file [s] with [answers] and its comments drawn into the pages; [make] writes the copy that has them. */
    private suspend fun drawAnswers(s: LiveSource, answers: Map<String, String>, make: () -> File? = { PdfShow.copy(s.still(s.plain), null, answers, near = s.plain) }) {
        // Finished even when it isn't wanted any more: nobody else would delete the copy then.
        val copy = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { make()?.also(s::hold) }
        // Not drawn after all (a huge file, say): then the screen goes on drawing them over the page.
        if (copy == null) { if (answers.isEmpty()) s.drawn = answers; return }
        if (!kotlinx.coroutines.currentCoroutineContext().isActive || !renderer.swap(s.id, copy)) { s.letGo(copy); copy.delete(); return }
        val old = s.view
        s.view = copy
        s.drawn = answers
        texts.remove(s.id)?.close()
        if (old != s.plain) { s.letGo(old); old.delete() }
        // The vault was locked meanwhile: nothing readable of it stays in a folder. What's open can still be read.
        if (s.passing && !s.file.isFile && s.holds(copy)) copy.delete()
        // Typed while this was being drawn.
        if (this.answers(s.id) != answers && redraw[s.id]?.let { it.isActive && it != kotlinx.coroutines.currentCoroutineContext()[Job] } != true) redrawSoon(s)
        // A word to black out may be in an answer now.
        if (doc.words.isNotEmpty()) findWords()
    }

    private fun answers(source: Int) = doc.form.filterKeys { it.source == source }.mapKeys { it.key.name }

    fun answer(key: FieldKey, value: String) = live { d -> d.copy(form = d.form + (key to value)) }

    /** What the field says now. */
    fun answerOf(source: Int, spot: PdfEdits.Spot): String = doc.form[FieldKey(source, spot.field.name)] ?: spot.field.value

    /** The answer isn't in the page's picture yet: the screen draws it. */
    fun pending(source: Int, spot: PdfEdits.Spot): Boolean {
        val now = doc.form[FieldKey(source, spot.field.name)] ?: spot.field.value
        return now != (this.source(source)?.drawn?.get(spot.field.name) ?: spot.field.value)
    }

    private fun redrawSoon(s: LiveSource) {
        redraw.remove(s.id)?.cancel()
        redraw[s.id] = scope.launch { delay(700); drawAnswers(s, answers(s.id)) }
    }

    private fun afterChange() {
        // "Undo" under what was said last is about that step, not about this newer one.
        if (notice?.action == UNDO) notice = null
        // Answers typed or undone: the page is drawn again with them once things are quiet.
        for (s in sources) {
            val now = answers(s.id)
            if (now == s.drawn || (now.isEmpty() && s.drawn.isEmpty())) continue
            redrawSoon(s)
        }
        if (doc.words != searched) findWords()
        writeDraft()
    }

    // ---- text of the pages, for selecting, searching and marking

    private val texts = HashMap<Int, PdfTextLayers>()
    suspend fun text(from: PageFrom) = (from as? PageFrom.Pdf)?.let { f -> source(f.source)?.let { s -> texts.getOrPut(s.id) { PdfTextLayers(s.still(s.view)) }.get(f.index) } }

    /** Bookmarks as they'd be saved: the user's own list, else the first file's. */
    val bookmarks: List<LiveBookmark> get() = doc.bookmarks ?: run {
        val base = sources.firstOrNull { s -> doc.pages.any { (it.from as? PageFrom.Pdf)?.source == s.id } } ?: return@run emptyList()
        val at = HashMap<Int, Long>()
        for (p in doc.pages) { val f = p.from as? PageFrom.Pdf ?: continue; if (f.source == base.id && f.index !in at) at[f.index] = p.id }
        contents[base.id].orEmpty().mapNotNull { b -> at[b.page]?.let { LiveBookmark(b.title, it, b.level) } }
    }

    // ---- words to black out

    private var searched: List<String> = emptyList()
    /** Word → page → where it is, in page widths. */
    var hidden by mutableStateOf<Map<String, Map<PageFrom.Pdf, List<PdfBox>>>>(emptyMap())
        private set
    var searching by mutableStateOf<String?>(null)
        private set
    private var search: Job? = null

    private fun findWords() {
        searched = doc.words
        search?.cancel()
        val words = searched
        if (words.isEmpty()) { hidden = emptyMap(); searching = null; return }
        search = scope.launch {
            delay(150)
            val out = words.associateWith { HashMap<PageFrom.Pdf, List<PdfBox>>() }
            for (s in sources.toList()) {
                searching = "Looking for ${if (words.size == 1) "\"${words[0]}\"" else "the words"}…"
                val found = runInterruptible(Dispatchers.IO) {
                    runCatching {
                        PdfSearch.findWords(s.still(s.view), words, { p, n -> if (n > 20) searching = "Looking on page ${p + 1} of $n…" }, { Thread.currentThread().isInterrupted })
                    }.getOrDefault(emptyMap())
                }
                for ((w, pages) in found) for ((p, boxes) in pages) {
                    val from = PageFrom.Pdf(s.id, p)
                    val ratio = renderer.measure(from).ratio
                    out.getValue(w)[from] = boxes.map { it.inWidths(ratio) }
                }
            }
            hidden = out
            searching = null
        }
    }

    /** How often [word] is on the pages that are left; null while it's being looked for. */
    fun count(word: String): Int? {
        val h = hidden[word] ?: return null
        return doc.pages.sumOf { p -> (p.from as? PageFrom.Pdf)?.let { h[it]?.size } ?: 0 }
    }

    // ------------------------------------------------------------------------------------------ pages

    /** False when they can't be removed: all of them are chosen. */
    fun removePages(ids: Set<Long>): Boolean {
        val left = doc.pages.count { it.id !in ids }
        if (left == 0) { say("A PDF needs at least one page"); return false }
        val before = doc
        val n = doc.indexOf(ids.first()) + 1
        selected = null
        if (!edit { it.remove(ids) }) return false
        keepPlace(before)
        say(if (ids.size == 1) "Page $n removed" else "${ids.size} pages removed", UNDO) { undo() }
        return true
    }

    fun turnPages(ids: Set<Long>, by: Int = 90) = edit { it.turn(ids, by) }

    fun duplicatePage(id: Long) {
        val at = doc.indexOf(id)
        edit { it.duplicate(id, ::id) }
        doc.pages.getOrNull(at + 1)?.let { show(it.id) }
        say("Page ${at + 1} copied", UNDO) { undo() }
    }

    /** Copies of all [ids], each after its original. */
    fun duplicatePages(ids: Set<Long>) {
        edit { d -> ids.fold(d) { x, i -> x.duplicate(i, ::id) } }
        say(if (ids.size == 1) "Page copied" else "${ids.size} pages copied", UNDO) { undo() }
    }

    /** Empty pages after page [after] (null: at the end), the size of the page before them. */
    fun addBlank(count: Int, after: Long?) {
        val at = after?.let { doc.indexOf(it) + 1 } ?: doc.pages.size
        val like = doc.pages.getOrNull((at - 1).coerceAtLeast(0))?.let { map(it) }
        val new = List(count) { LivePage(id(), PageFrom.Blank(like?.width ?: 595f, like?.height ?: 842f)) }
        edit { it.insert(at, new) }
        show(new.first().id)
        say(if (count == 1) "Empty page added" else "$count empty pages added", UNDO) { undo() }
    }

    /** Starts with an empty page instead of a file. */
    fun startBlank() {
        val p = LivePage(id(), PageFrom.Blank(595f, 842f))
        clean = LiveDoc(emptyList())
        history.reset(LiveDoc(listOf(p)))
        show(p.id, soft = false)
    }

    // ------------------------------------------------------------------------------------------ things on the pages

    /** Where new things go: the middle of what's in view. Set by the page. */
    var middle: () -> Offset = { Offset(0.5f, 0.6f) }

    fun put(mark: LiveMark, select: Boolean = true) {
        edit { it.put(current, mark) }
        if (select) selected = mark.id
    }

    fun replace(mark: LiveMark) = edit { it.replace(current, mark) }
    /** Part of a longer move (a drag, a slider); [settle] ends it. */
    fun liveReplace(mark: LiveMark) = live { it.replace(current, mark) }

    fun removeMark(id: Long) { if (selected == id) selected = null; typing = null; edit { it.take(current, setOf(id)) } }

    fun duplicateMark(id: Long) {
        val m = doc.mark(current, id) ?: return
        put(moved(m, 0.03f, 0.03f).withId(id()))
    }

    /** The same thing on every page, where it's seen at the same place. */
    fun onEveryPage(id: Long) {
        val m = doc.mark(current, id) as? LiveThing ?: return
        val here = page ?: return
        scope.launch {
            val from = map(here)
            val others = doc.pages.filter { it.id != here.id }
            others.forEach { renderer.measure(it.from) }
            val to = others.associate { it.id to map(it) }
            val done = edit { d ->
                d.copy(pages = d.pages.map { p ->
                    val new = to[p.id]?.let { m.onPage(from, it) } ?: return@map p
                    // Asked for once more, it isn't put there twice.
                    if (p.marks.any { it == new.withId(it.id) }) p else p.copy(marks = p.marks + new.withId(id()))
                })
            }
            if (done) say("Now on all ${doc.pages.size} pages", UNDO) { undo() } else say("It's on every page already")
        }
    }

    fun addText() {
        val at = middle()
        val t = LiveText(id(), at.x, at.y, -(page?.turn ?: 0).toFloat(), "", 0.045f, textColor, textFace)
        live { it.put(current, t) }
        selected = t.id
        typing = t.id
    }

    /**
     * What's typed into [t] so far. [free]: it wasn't given a width of its own, so it's broken where it would run off the
     * page. [fresh]: a new text grows around its middle; one that has its place already keeps the edge it's aligned to.
     * The first line always stays where it is.
     */
    fun type(t: LiveText, text: String, free: Boolean, fresh: Boolean) {
        val (w0, h0) = textSize(t)
        var now = t.copy(text = text, wrap = if (free) 0f else t.wrap)
        if (free) {
            val (back, on) = page?.let { t.reach(map(it)) } ?: (0.45f to 0.45f)
            val room = when { fresh || t.align == 1 -> 2 * minOf(back, on); t.align == 0 -> w0 / 2 + on; else -> back + w0 / 2 } - 0.02f
            val most = room.coerceAtLeast(maxOf(0.25f, t.size * 2))
            if (textSize(now).first > most) now = now.copy(wrap = most)
        }
        val (w1, h1) = textSize(now)
        val dx = when { fresh || t.align == 1 -> 0f; t.align == 0 -> (w1 - w0) / 2; else -> (w0 - w1) / 2 }
        val dy = (h1 - h0) / 2
        val m = t.toPage()
        liveReplace(now.placed(m.x(dx, dy), m.y(dx, dy)))
    }

    /** Typing is over. A text without a letter in it goes again. */
    fun finishTyping() {
        val id = typing ?: return
        typing = null
        val t = doc.mark(current, id) as? LiveText
        if (t != null && t.text.isBlank()) { selected = null; live { it.take(current, setOf(id)) } }
        settle()
    }

    suspend fun addPicture(f: File) {
        val (copy, w, h) = runCatching { keepPicture(f) }.getOrElse { say("${f.name} can't be read as a picture"); return }
        val at = middle()
        val ratio = h / w
        val width = minOf(0.45f, 0.5f / ratio)
        put(LivePicture(id(), at.x, at.y, -(page?.turn ?: 0).toFloat(), copy.path, width, ratio))
    }

    /** Pictures that were enhanced: which one, and how → the copy. */
    private val enhanced = HashMap<Pair<String, Tone>, String>()
    /** The picture and the look that are being made right now. */
    var enhancing by mutableStateOf<Pair<Long, Tone>?>(null)
        private set

    /** The picture [m] enhanced, or (null) as it was. */
    fun enhance(m: LivePicture, tone: Tone?) {
        val on = current
        val plain = m.plain ?: m.path
        if (tone == m.tone || enhancing != null) return
        fun use(path: String) = edit { d -> (d.mark(on, m.id) as? LivePicture)?.let { d.replace(on, it.copy(path = path, tone = tone, plain = if (tone == null) null else plain)) } ?: d }
        if (tone == null) { use(plain); return }
        enhanced[plain to tone]?.let { use(it); return }
        enhancing = m.id to tone
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) {
                    runCatching {
                        val b = PdfTools.decodeSampled(File(plain), 2400) ?: throw java.io.IOException("unreadable")
                        val new = try { PhotoTones.apply(b, LiveTone(tone)) } finally { b.recycle() }
                        // See-through parts stay see-through.
                        val clear = new.hasAlpha()
                        val f = File(assets, "p${System.nanoTime()}.${if (clear) "png" else "jpg"}")
                        try {
                            f.outputStream().use { check(new.compress(if (clear) android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG, 95, it)) }
                        } catch (e: Throwable) { f.delete(); throw e } finally { new.recycle() }
                        f.path
                    }.getOrNull()
                }
                if (f == null) say("This picture can't be enhanced") else { enhanced[plain to tone] = f; use(f) }
            } finally { enhancing = null }
        }
    }

    suspend fun watermarkPicture(f: File) {
        val (copy, _, _) = runCatching { keepPicture(f) }.getOrElse { say("${f.name} can't be read as a picture"); return }
        edit { d -> d.copy(watermark = (d.watermark ?: com.filex.app.core.pdf.WatermarkSpec()).copy(image = copy, rotation = 0f)) }
    }

    // ------------------------------------------------------------------------------------------ saving

    /** The task that's saving right now. It goes on without its sheet, and while another screen covers this one. */
    var saveRun by mutableStateOf<Long?>(null)
        private set
    /** What came of it, for the sheet to say; [made]: its files. */
    var saveEnd by mutableStateOf<TaskState?>(null)
    var made by mutableStateOf<List<File>>(emptyList())
    /** The sheet is there. If not, what came of it is said over the page. */
    var saveShown = false
    private var untilSaved: suspend () -> Unit = {}

    /** Task [id] is saving, [end] waits for it. [show] goes to where a file is. */
    fun saving(id: Long, end: suspend (Long) -> TaskState?, show: ((String) -> Unit)?) {
        saveEnd = null
        saveRun = id
        untilSaved = { end(id) }
        scope.launch {
            val t = try { end(id) } finally { saveRun = null }
            if (saveShown) { saveEnd = t; return@launch }
            val f = made.firstOrNull()
            val how = t?.status
            when {
                f != null && how == TaskStatus.Done -> say((listOf("Saved ${f.name}") + t.errors.distinct()).joinToString("\n"), if (show != null) "Show" else null) { show?.invoke(f.path) }
                how is TaskStatus.Failed -> say("It wasn't saved: ${how.message}")
                else -> say("Cancelled, nothing was saved")
            }
        }
    }

    // ------------------------------------------------------------------------------------------ filex's own copies

    /** Its own folder: several documents can be open on top of each other, and none may touch another's pictures. */
    private var home = File(root(app), java.util.UUID.randomUUID().toString()).also { inUse += it.name }
    private val assets get() = File(home, "assets").apply { mkdirs() }
    private val draftFile get() = File(home, "draft.json")

    /** A copy of picture [f] that stays, whatever happens to the original; with its size in pixels, the right way up. */
    private suspend fun keepPicture(f: File): Triple<File, Float, Float> {
        if (com.filex.app.core.vault.Vault.isCopy(app, f.path)) fromVaultNow()
        return copyPicture(f)
    }

    /** From here on nothing of this is written down for later: a draft would show the vault's picture without its PIN. */
    fun fromVaultNow() { if (!vaultPicture) { vaultPicture = true; forgetDraft() } }

    private suspend fun copyPicture(f: File): Triple<File, Float, Float> = withContext(Dispatchers.IO) {
        val copy = File(assets, "p${System.nanoTime()}.${f.extension.lowercase().ifEmpty { "img" }}")
        try {
            f.inputStream().use { i -> copy.outputStream().use { i.copyTo(it) } }
            val small = PdfTools.decodeSampled(copy, 400) ?: throw java.io.IOException("not a picture Android can read")
            val r = Triple(copy, small.width.toFloat(), small.height.toFloat())
            small.recycle()
            r
        } catch (e: Throwable) { copy.delete(); throw e }
    }

    /** A picture filex made itself (a cut-out signature). */
    suspend fun keepPicture(b: android.graphics.Bitmap): File = withContext(Dispatchers.IO) {
        File(assets, "p${System.nanoTime()}.png").also { f -> f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
    }

    // ------------------------------------------------------------------------------------------ the draft

    private var writing: Job? = null

    /** A file that's gone soon (from the vault, or too big for a copy of its own): there's no going on without it, so no draft. */
    private val keepsDraft get() = !vaultPicture && sources.none { it.passing }

    override val unfinished get() = if (!changed || !loaded) Unfinished.NOTHING else if (keepsDraft) Unfinished.DRAFT else Unfinished.ONLY_HERE
    override val title get() = "$name.pdf"

    private fun writeDraft() {
        writing?.cancel()
        if (!keepsDraft) return
        if (!changed || !loaded) { forgetDraft(); return }
        val no = drafts.get()
        writing = scope.launch {
            delay(800)
            val d = asDraft()
            withContext(Dispatchers.IO) { keep(d, no) }
        }
    }

    private fun asDraft() = LiveDraft(doc, sources.map { LiveFile(it.id, it.file.path, it.look) }, name, System.currentTimeMillis())

    /** Goes up when the draft isn't wanted any more: one that's still on its way then comes too late. */
    private val drafts = java.util.concurrent.atomic.AtomicInteger()

    private fun keep(d: LiveDraft, no: Int) {
        runCatching {
            // One at a time, and on the disk before it takes the place of the last one.
            synchronized(drafts) {
                if (drafts.get() != no) return
                home.mkdirs()
                val tmp = File(home, "draft.new")
                java.io.FileOutputStream(tmp).use { it.write(LiveJson.write(d).toByteArray()); it.fd.sync() }
                tmp.renameTo(draftFile)
            }
        }
    }

    /** Unsaved work of documents that aren't open now. What was left behind without any is cleared away. */
    private fun findKept(): List<KeptWork> = root(app).listFiles().orEmpty().filter { it.name !in inUse }.mapNotNull { f ->
        val d = runCatching { LiveJson.read(File(f, "draft.json").readText()) }.getOrNull()
        if (d == null) { f.deleteRecursively(); null }
        else KeptWork(d, f, d.files.all { it.look.fits(File(it.path)) })
    }.sortedByDescending { it.draft.saved }

    /** The user doesn't want it any more. Also when this is closed a moment later: otherwise it would be offered again. */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    fun forget(k: KeptWork) { kept = kept - k; kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) { k.folder.deleteRecursively() } }

    /** Goes on with [k]. */
    suspend fun resume(k: KeptWork): Boolean {
        val d = k.draft
        val ids = HashMap<Int, Int>()
        try {
            for (f in d.files) {
                val file = File(f.path)
                busy = "Opening ${file.name}…"
                val pages = try { pdfPages(file) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { say("${file.name}: ${e.message ?: "can't be read"}"); null }
                if (pages == null) { ids.values.toSet().mapNotNull(::source).forEach { drop(it) }; return false }
                ids[f.id] = (pages.first().from as PageFrom.Pdf).source
            }
        } finally { busy = null }
        // Its folder is this document's from here on: the pictures in it are needed, and the draft goes on in there.
        inUse += k.folder.name
        inUse -= home.name
        home = k.folder
        kept = kept - k
        val doc = d.doc.copy(
            pages = d.doc.pages.map { p -> (p.from as? PageFrom.Pdf)?.let { p.copy(from = PageFrom.Pdf(ids.getValue(it.source), it.index)) } ?: p },
            form = d.doc.form.mapKeys { (k, _) -> k.copy(source = ids.getValue(k.source)) },
        )
        lastId = maxOf(lastId, doc.pages.maxOf { p -> maxOf(p.id, p.marks.maxOfOrNull { it.id } ?: 0L) })
        name = d.name
        clean = LiveDoc(emptyList())
        history.reset(doc)
        show(doc.pages.first().id, soft = false)
        return true
    }

    fun forgetDraft() {
        writing?.cancel()
        val no = drafts.incrementAndGet()
        // This one, also when the document goes on in another folder a moment later.
        val f = draftFile
        scope.launch(Dispatchers.IO) { synchronized(drafts) { if (drafts.get() == no) f.delete() } }
    }

    /** [d] is saved (or not wanted any more): what's changed counts from there. */
    fun saved(d: LiveDoc = doc) { clean = d; changed = doc != d; if (changed) writeDraft() else forgetDraft() }

    // ------------------------------------------------------------------------------------------ the end

    private var over = false

    /** [keepDraft]: the user didn't decide against the changes (another part of filex was opened, say). */
    fun close(keepDraft: Boolean) {
        if (over) return
        over = true
        // The last changes may not be written down yet.
        val last = if (keepDraft && changed && loaded && keepsDraft) asDraft() else null
        val no = drafts.incrementAndGet()
        val saving = if (saveRun != null) untilSaved else null
        scope.cancel()
        texts.values.forEach { it.close() }
        val opened = sources.toList()
        val mine = opened.flatMap { listOfNotNull(it.plain.takeIf { p -> p != it.file }, it.view.takeIf { v -> v != it.plain }) }
        @Suppress("OPT_IN_USAGE")
        val end = kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) {
            renderer.close()
            // Written down first; a save that's still running needs the files, and may make the draft superfluous.
            if (last != null) keep(last, no)
            saving?.invoke()
            mine.forEach { it.delete() }
            opened.forEach { it.letGo() }
            synchronized(drafts) { if (last == null || last.doc == clean) home.deleteRecursively() }
            inUse -= home.name
        }
        // A save can take long, and what comes of it is only known then.
        if (saving == null) { closing += end; end.invokeOnCompletion { closing -= end } }
    }

    companion object {
        private fun root(app: Context) = File(app.filesDir, "live")
        /** Folders of the documents that are open right now. */
        private val inUse: MutableSet<String> = ConcurrentHashMap.newKeySet()
        /** Documents that are being put away right now. */
        private val closing: MutableSet<Job> = ConcurrentHashMap.newKeySet()
        val pictureTypes = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif")
        const val UNDO = "Undo"
    }
}

/** Size of a text on the page. */
internal val textSize = LiveFonts.size
