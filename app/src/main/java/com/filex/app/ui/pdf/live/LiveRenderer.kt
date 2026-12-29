package com.filex.app.ui.pdf.live

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfBox
import com.filex.app.core.pdf.PdfOpen
import com.filex.app.core.pdf.PdfRender
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.PhotoTones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Size of a page in points. */
data class PageSize(val width: Float, val height: Float) { val ratio get() = height / width }

/**
 * Pictures of pages, for all files that are open. Android's renderer does one page at a time, so everything waits its
 * turn; what's no longer looked at is cancelled before it starts. Pictures are kept as long as there's room.
 */
@Stable
class LiveRenderer {
    private class Doc(file: File) {
        private val open = PdfOpen.open(file)
        val pdf: PdfRenderer = open.pdf
        fun close() { runCatching { open.close() } }
    }

    private val turn = Mutex()
    private val docs = HashMap<Int, Doc>()
    @Volatile private var closed = false

    private data class Key(val from: PageFrom, val width: Int, val look: Int, val tone: LiveTone?)
    private val kept = object : LruCache<Key, Bitmap>((Runtime.getRuntime().maxMemory() / 5).coerceIn(24L shl 20, 160L shl 20).toInt()) {
        override fun sizeOf(key: Key, value: Bitmap) = value.byteCount
    }

    /** Goes up when a file is shown differently (its answers and comments came in): pages are drawn anew. */
    var look by mutableIntStateOf(0)
        private set
    private val looks = ConcurrentHashMap<Int, Int>()

    /** Sizes measured so far. */
    private val sizes = mutableStateMapOf<PageFrom, PageSize>()
    private val firstSize = ConcurrentHashMap<Int, PageSize>()
    /** Pages Android's renderer gave up on: said on the page, instead of leaving it blank without a word. */
    private val broken = mutableStateMapOf<PageFrom, Boolean>()
    fun isBroken(from: PageFrom) = broken[from] == true

    /** Opens [file] as number [id]; returns how many pages it has. Throws when Android can't read it. */
    suspend fun open(id: Int, file: File): Int = withContext(Dispatchers.IO) {
        turn.withLock {
            if (closed) throw IllegalStateException("closed")
            val d = Doc(file)
            docs.put(id, d)?.close()
            // A first page that can't be drawn doesn't keep the others from being shown.
            if (d.pdf.pageCount > 0) runCatching { d.pdf.openPage(0).use { firstSize[id] = PageSize(it.width.toFloat().coerceAtLeast(1f), it.height.toFloat().coerceAtLeast(1f)) } }
            d.pdf.pageCount
        }
    }

    /** Closes file [id]. */
    suspend fun drop(id: Int) = withContext(Dispatchers.IO) { turn.withLock { docs.remove(id)?.close() } }

    /** Shows file [id] from [file] from now on: the same pages with their comments and answers on them. */
    suspend fun swap(id: Int, file: File): Boolean {
        val ok = withContext(Dispatchers.IO) {
            turn.withLock {
                val old = docs[id]
                if (closed || old == null) return@withLock false
                val d = runCatching { Doc(file) }.getOrNull() ?: return@withLock false
                if (d.pdf.pageCount != old.pdf.pageCount) { d.close(); return@withLock false }
                docs[id] = d
                old.close()
                true
            }
        }
        if (ok) {
            looks[id] = (looks[id] ?: 0) + 1
            untouched.keys.filter { it is PageFrom.Pdf && it.source == id }.forEach { untouched.remove(it) }
            look++
        }
        return ok
    }

    private fun lookOf(from: PageFrom) = if (from is PageFrom.Pdf) looks[from.source] ?: 0 else 0

    /** Size of a page; until it's measured, that of the first page of its file. */
    fun size(from: PageFrom): PageSize = when (from) {
        is PageFrom.Pdf -> sizes[from] ?: firstSize[from.source] ?: PageSize(595f, 842f)
        is PageFrom.Blank -> PageSize(from.width, from.height)
        is PageFrom.Picture -> PageSize(from.width, from.height)
    }

    /** Measured now if it wasn't yet. */
    suspend fun measure(from: PageFrom): PageSize {
        if (from !is PageFrom.Pdf || sizes.containsKey(from)) return size(from)
        page(from) { PageSize(it.width.toFloat().coerceAtLeast(1f), it.height.toFloat().coerceAtLeast(1f)) }?.let { sizes[from] = it }
        return size(from)
    }

    private suspend fun <R> page(from: PageFrom.Pdf, block: (PdfRenderer.Page) -> R): R? = withContext(Dispatchers.IO) {
        turn.withLock {
            val d = docs[from.source]
            if (closed || d == null || from.index !in 0 until d.pdf.pageCount) null else runCatching { d.pdf.openPage(from.index).use(block) }.getOrNull()
        }
    }

    /** Widths pages are drawn at: a few steps, so a slightly different size doesn't mean drawing again. */
    private fun step(width: Int) = when { width <= 200 -> 200; width <= 360 -> 360; width <= 720 -> 720; width <= 1080 -> 1080; else -> 1440 }

    /** The best picture of the page, with its photos in this [tone], that's there already. */
    fun ready(from: PageFrom, width: Int, tone: LiveTone? = null): Bitmap? {
        val l = lookOf(from)
        kept.get(Key(from, step(width), l, tone))?.let { return it }
        for (w in listOf(1440, 1080, 720, 360, 200)) for (k in listOf(l, l - 1)) kept.get(Key(from, w, k, tone))?.let { return it }
        return null
    }

    fun sharpEnough(from: PageFrom, width: Int, tone: LiveTone? = null): Boolean = kept.get(Key(from, step(width), lookOf(from), tone)) != null

    /** The page about [width] pixels wide; null when it can't be drawn. */
    suspend fun picture(from: PageFrom, width: Int, tone: LiveTone? = null, hurry: Boolean = true): Bitmap? {
        val key = Key(from, step(width), lookOf(from), tone)
        kept.get(key)?.let { return it }
        if (tone != null && from is PageFrom.Picture) {
            val plain = picture(from, width) ?: return null
            return withContext(Dispatchers.Default) { runCatching { PhotoTones.apply(plain, tone, wide = hurry) }.getOrNull() }?.also { kept.put(key, it) }
        }
        val made = when (from) {
            is PageFrom.Blank -> return null
            is PageFrom.Picture -> withContext(Dispatchers.IO) { runCatching { PdfTools.decodeSampled(File(from.path), (key.width * 1.5f).toInt()) }.getOrNull() }.also { if (it == null) broken[from] = true }
            is PageFrom.Pdf -> page(from, tone, full = false, hurry) { p ->
                val (w, h) = PdfRender.fit(p.width, p.height, key.width)
                // Android 8 draws small letters fat and unevenly spaced: they're drawn twice as big and made smaller.
                val k = if (Build.VERSION.SDK_INT < 28 && key.width <= 720 && w.toLong() * h < 3_000_000) 2 else 1
                val b = Bitmap.createBitmap(w * k, h * k, Bitmap.Config.ARGB_8888)
                b.eraseColor(Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                PageSize(p.width.toFloat().coerceAtLeast(1f), p.height.toFloat().coerceAtLeast(1f)) to if (k == 1) b else Bitmap.createScaledBitmap(b, w, h, true).also { b.recycle() }
            }.also { if (it == null && !closed) broken[from] = true }?.let { (size, b) -> if (sizes[from] != size) sizes[from] = size; b }
        } ?: return null
        // It didn't work before, for lack of memory perhaps: now it does.
        broken.remove(from)
        kept.put(key, made)
        return made
    }

    /** Only [box] (fractions of the page as its file shows it), [width] × [height] pixels: sharp however far it's zoomed in. */
    suspend fun part(from: PageFrom, box: PdfBox, width: Int, height: Int, tone: LiveTone? = null): Bitmap? {
        if (from !is PageFrom.Pdf || width < 1 || height < 1) return null
        return page(from, tone, full = true, hurry = true) { p ->
            // A page whose file cuts everything off it has no size at all.
            if (p.width < 1 || p.height < 1) return@page null
            val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            val m = Matrix().apply {
                setScale(width / ((box.right - box.left) * p.width), height / ((box.bottom - box.top) * p.height))
                preTranslate(-box.left * p.width, -box.top * p.height)
            }
            p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            b
        }
    }

    // ---- pages with enhanced photos

    /** Where file [id] can be read right now, and where it really is. */
    var where: (Int) -> Pair<File, File>? = { null }
    private val tones = LiveTones { where(it) }
    /** Those that were shown last, opened. */
    private val shown = LinkedHashMap<LiveTones.Key, Doc>(8, 0.75f, true)
    /** Pages nothing changes on when they're enhanced, and why. */
    private val untouched = mutableStateMapOf<PageFrom, String>()
    fun whyPlain(from: PageFrom): String? = untouched[from]

    /** Goes up with every page that's done. */
    private var done by mutableIntStateOf(0)
    private val count = java.util.concurrent.atomic.AtomicInteger()
    private val finished = ConcurrentHashMap.newKeySet<LiveTones.Key>()

    /** Page [from] in this [tone] is made, or there's nothing to make: it can be shown at once. */
    fun toneReady(from: PageFrom, tone: LiveTone): Boolean {
        done
        return from !is PageFrom.Pdf || untouched.containsKey(from) || LiveTones.Key(from, lookOf(from), tone) in finished
    }

    /** The width pages are being shown at. */
    @Volatile var wide = 1080

    /**
     * Gets page [from] ready in this [tone] while nobody waits for it: small, for the overview and for the first moment,
     * and with [near] also as large as it's shown.
     */
    suspend fun ahead(from: PageFrom, tone: LiveTone, near: Boolean) {
        if (near) picture(from, wide, tone, hurry = false)
        else if (from is PageFrom.Pdf) picture(from, 200, tone, hurry = false)
    }

    private suspend fun <R> page(from: PageFrom.Pdf, tone: LiveTone?, full: Boolean, hurry: Boolean, block: (PdfRenderer.Page) -> R): R? {
        if (tone == null || untouched.containsKey(from)) return page(from, block)
        var key = LiveTones.Key(from, lookOf(from), tone)
        var out = tones.get(key, hurry)
        if (out is LiveTones.Plain) untouched[from] = out.why
        if (out != null && finished.add(key)) done = count.incrementAndGet()
        // Zoomed in, the photos have to be as sharp as they'll be saved.
        if (full && (out as? LiveTones.Copy)?.reduced == true) { key = key.copy(full = true); out = tones.get(key, hurry) }
        val copy = out as? LiveTones.Copy ?: return page(from, block)
        val seen = withContext(Dispatchers.IO) {
            turn.withLock {
                if (closed) return@withLock null
                val d = shown[key] ?: runCatching { Doc(copy.file) }.getOrNull()?.also {
                    shown[key] = it
                    while (shown.size > 6) shown.remove(shown.keys.first())?.close()
                } ?: return@withLock null
                runCatching { d.pdf.openPage(0).use(block) }.getOrNull()
            }
        }
        // Its copy just made room for another one: better the page as it is than none.
        return seen ?: page(from, block)
    }

    // ---- pictures and stamps on the pages

    private val stamps = mutableStateMapOf<String, Bitmap>()
    private val asked = HashSet<String>()

    /** A picture that's put on pages, if it's loaded; asks [load] for it the first time. */
    fun stamp(path: String, load: (suspend () -> Unit) -> Unit): Bitmap? {
        stamps[path]?.let { return it }
        if (asked.add(path)) load {
            withContext(Dispatchers.IO) { runCatching { PdfTools.decodeSampled(File(path), 1400) }.getOrNull() }?.let { stamps[path] = it }
        }
        return null
    }

    /** Waits for a page that's being drawn: Android's renderer crashes when its file is closed under it. */
    suspend fun close() = withContext(Dispatchers.IO) {
        closed = true
        tones.close()
        turn.withLock { shown.values.forEach { it.close() }; shown.clear(); docs.values.forEach { it.close() }; docs.clear() }
        kept.evictAll()
    }
}
