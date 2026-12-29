package com.filex.app.ui.pdf.live

import com.filex.app.core.pdf.Hands
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfPages
import com.filex.app.core.pdf.PdfTone
import com.filex.app.core.pdf.PdfTools
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Pages with enhanced photos, each as a small PDF of its own: made the way it's saved, so what's shown is what comes
 * out, letters included. They're made once and stay as long as there's room, so going back to a page costs nothing.
 *
 * The file a page comes from is opened once and stays open while pages are taken out of it. The page somebody looks at
 * comes first, on several threads; those that are made ahead ([get] without hurry) wait for it.
 */
internal class LiveTones(private val where: (Int) -> Pair<File, File>?) {
    /** [look]: which state of the file it's from. [full]: as sharp as it's saved, for zooming in; otherwise for the screen. */
    data class Key(val from: PageFrom.Pdf, val look: Int, val tone: LiveTone, val full: Boolean = false)

    sealed interface Out
    /** [reduced]: its photos aren't as sharp as they could be. */
    class Copy(val file: File, val reduced: Boolean) : Out
    /** Nothing changes on this page, and [why]. */
    class Plain(val why: String) : Out

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var closed = false
    private val copies = LinkedHashMap<Key, Copy>(64, 0.75f, true)
    private var size = 0L
    private val locks = ConcurrentHashMap<Key, Mutex>()
    private val hurried = MutableStateFlow(0)
    /** So many that are looked at are worked on at the same time: a whole screen of small pages goes in turns. */
    private val lanes = Semaphore(2)

    fun ready(key: Key): Copy? = synchronized(copies) { copies[key]?.takeIf { it.file.isFile } }

    /** Null: it can't be made any more (the document is being closed). */
    suspend fun get(key: Key, hurry: Boolean): Out? {
        ready(key)?.let { return it }
        // Before it's taken on, never in the middle: whoever is in a hurry may be waiting for this very page.
        if (!hurry) hurried.first { it == 0 } else hurried.update { it + 1 }
        try {
            return locks.getOrPut(key) { Mutex() }.withLock {
                ready(key) ?: if (hurry) lanes.withPermit { make(key, true) } else make(key, false)
            }
        } finally { if (hurry) hurried.update { it - 1 } }
    }

    private suspend fun make(key: Key, hurry: Boolean): Out? {
        val (file, near) = where(key.from.source) ?: return null
        if (closed) return null
        val src = sources.getOrPut(file.path to key.look) { Source(file) }
        val out = File(PdfTools.placeFor(near), "filex_live_tone_${System.nanoTime()}.pdf")
        var small: PDDocument? = null
        var kept = false
        src.turn.withLock { src.users++ }
        try {
            val page = src.turn.withLock {
                withContext(Dispatchers.IO) {
                    val d = PDDocument().also { small = it }
                    val p = PdfPages.bring(d, src.open(), listOf(key.from.index)).single()
                    PdfTone(d, if (key.full) PdfTone.SIDE else PdfTone.SCREEN, if (key.full) 90 else 85).begin(p, key.tone)
                }
            }
            if (page.empty) return Plain("There's no photo or scan on this page, so nothing changes here.")
            runInterruptible(if (hurry) Dispatchers.Default else calm) { page.work(wide = hurry) }
            if (closed) return null
            val done = src.turn.withLock { withContext(Dispatchers.IO) { page.finish().also { if (it.changed > 0) small!!.save(out) } } }
            if (done.changed == 0) return Plain("The photo on this page is of a kind that can't be enhanced.")
            return Copy(out, done.reduced).also { keep(key, it); kept = true }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            return Plain(if (e is OutOfMemoryError) "The photo on this page is too big to enhance on this phone." else "This page can't be enhanced.")
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                src.turn.withLock { runCatching { small?.close() }; src.users--; src.rest() }
                if (!kept) out.delete()
            }
        }
    }

    private fun keep(key: Key, copy: Copy) = synchronized(copies) {
        copies.put(key, copy)?.let { size -= it.file.length(); it.file.delete() }
        size += copy.file.length()
        // What's open stays readable when its file goes.
        while (copies.size > 1 && (copies.size > 5000 || size > ROOM)) { val old = copies.keys.first(); copies.remove(old)?.let { size -= it.file.length(); it.file.delete() } }
    }

    // ---- the files the pages come from

    private val sources = ConcurrentHashMap<Pair<String, Int>, Source>()

    /** One thread at a time ([turn]). Reading a big scan takes seconds: it stays open until nobody has asked for a while. */
    private inner class Source(private val file: File) {
        val turn = Mutex()
        var users = 0
        private var doc: PDDocument? = null
        private var closer: Job? = null

        fun open(): PDDocument {
            closer?.cancel()
            return doc ?: PdfTools.load(file, null).also { it.isAllSecurityToBeRemoved = true; doc = it }
        }

        fun rest() {
            closer?.cancel()
            if (users == 0) closer = scope.launch { delay(12_000); turn.withLock { if (users == 0) shut() } }
        }

        fun shut() { runCatching { doc?.close() }; doc = null }
    }

    /** Waits for what's going on, then nothing of it is left. */
    suspend fun close() {
        closed = true
        scope.cancel()
        withContext(NonCancellable + Dispatchers.IO) {
            sources.values.forEach { s -> s.turn.withLock { s.shut() } }
            synchronized(copies) { copies.values.forEach { it.file.delete() }; copies.clear(); size = 0 }
        }
    }

    private companion object {
        const val ROOM = 400L shl 20

        /** For pages made ahead: a little behind everything that's on the screen. Gone when there's nothing to do. */
        val calm by lazy {
            val n = Hands.few.coerceAtMost(3)
            ThreadPoolExecutor(n, n, 5, TimeUnit.SECONDS, LinkedBlockingQueue(), java.util.concurrent.ThreadFactory { r ->
                Thread({ android.os.Process.setThreadPriority(5); r.run() }, "filex-ahead").apply { isDaemon = true }
            }).apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()
        }
    }
}
