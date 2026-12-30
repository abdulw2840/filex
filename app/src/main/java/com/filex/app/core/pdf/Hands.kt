package com.filex.app.core.pdf

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Several threads for work on pictures: reading, changing and packing them takes nearly all the time a PDF of photos needs. */
internal object Hands {
    val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val room = Runtime.getRuntime().maxMemory()
    /** At once: half of the cores, and no more than there's memory for. */
    val few = minOf(cores / 2, (room / (120L shl 20)).toInt()).coerceIn(1, 4)
    /** Pictures may take this much together while they're being worked on. */
    private val most = (room / 3).coerceIn(64L shl 20, 256L shl 20)

    /**
     * For each of [items], in their order: [start] prepares it on this thread and gives back the heavy part, which runs on
     * another one; [take] gets what came of it on this thread again. So a PDF, which only one thread may touch, can be read
     * and written while its pictures are worked on side by side. [bytes]: about how much an item takes. Nothing goes on
     * after this returns or throws.
     */
    fun <A, B> inOrder(items: Iterable<A>, bytes: (A) -> Long = { 0L }, start: (A) -> (() -> B), take: (A, B) -> Unit) {
        class Waiting(val item: A, val size: Long, val result: Future<B>)
        val pool = Executors.newFixedThreadPool(few) { r -> Thread(r, "filex-pictures").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
        val waiting = ArrayDeque<Waiting>()
        var held = 0L
        fun next() {
            val w = waiting.removeFirst()
            val r = try { w.result.get() } catch (e: ExecutionException) { throw e.cause ?: e }
            held -= w.size
            take(w.item, r)
        }
        try {
            for (x in items) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val size = bytes(x)
                while (waiting.isNotEmpty() && (waiting.size > few || held + size > most)) next()
                val work = start(x)
                held += size
                waiting.addLast(Waiting(x, size, pool.submit(Callable { work() })))
            }
            while (waiting.isNotEmpty()) next()
        } finally {
            pool.shutdownNow()
            // Whoever comes next may close the PDF or delete files: what still runs is waited for, a cancelled one too.
            val stopped = Thread.interrupted()
            try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            if (stopped) Thread.currentThread().interrupt()
        }
    }
}
