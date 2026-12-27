package com.filex.app.core.net

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A few logged-in connections to one server, reused. FTP does one thing at a time per connection (a download
 * blocks it until it ends), and one SFTP channel per stream keeps a slow upload from holding up a listing, so a
 * folder can be browsed while a copy runs.
 *
 * A connection that failed at the network level is thrown away, never handed out again; an idle one is checked
 * (FTP NOOP) before reuse.
 */
internal class ClientPool<T : Any>(
    private val max: Int,
    private val open: () -> T,
    /** Still usable after sitting idle for [idleMs]? May talk to the server. */
    private val healthy: (client: T, idleMs: Long) -> Boolean,
    /**
     * Closes one. [politely]: it's idle and fine, so it may say goodbye first. Otherwise it's cut off at once: it failed,
     * or another thread is still in the middle of something on it.
     */
    private val dispose: (client: T, politely: Boolean) -> Unit,
    /** Still usable after what was just done with it? Only looks; says nothing to the server. */
    private val intact: (T) -> Boolean = { true },
) : Closeable {
    private class Idle<T>(val client: T, val since: Long)

    private val permits = Semaphore(max, true)
    private val idle = ConcurrentLinkedDeque<Idle<T>>()
    private val inUse = AtomicInteger()
    /** Lent out right now: closing the pool hangs these up too, so "Disconnect" stops a running transfer. */
    private val lent = java.util.concurrent.ConcurrentHashMap.newKeySet<T>()
    @Volatile private var closed = false

    /** True while a connection is lent out (a listing, a transfer): the session isn't idle. */
    val busy: Boolean get() = inUse.get() > 0
    val isClosed: Boolean get() = closed

    fun borrow(): T {
        if (closed) throw IOException("Disconnected")
        if (!permits.tryAcquire(90, TimeUnit.SECONDS)) throw IOException("The server is busy with other transfers; try again in a moment")
        inUse.incrementAndGet()
        try {
            while (true) {
                if (closed) throw IOException("Disconnected")
                val i = idle.pollLast() ?: break
                val ok = runCatching { healthy(i.client, System.currentTimeMillis() - i.since) }.getOrDefault(false)
                if (ok) return lend(i.client)
                runCatching { dispose(i.client, false) }
            }
            return lend(open())
        } catch (t: Throwable) {
            inUse.decrementAndGet()
            permits.release()
            throw t
        }
    }

    private fun lend(client: T): T {
        lent += client
        // Closed meanwhile: close() may already have gone through the lent ones.
        if (closed) { lent -= client; runCatching { dispose(client, false) }; throw IOException("Disconnected") }
        return client
    }

    /**
     * Do the idle connections still answer [check]? One that doesn't is closed. False only when none did and none is in
     * use; with nothing to ask it says true (there's no sign of trouble).
     */
    fun probe(check: (T) -> Boolean): Boolean {
        var failed = false
        while (true) {
            if (closed) return false
            if (!permits.tryAcquire()) return true
            val i = idle.pollLast()
            if (i == null) { permits.release(); return !failed || busy }
            inUse.incrementAndGet()
            lent += i.client
            val ok = runCatching { check(i.client) }.getOrDefault(false)
            giveBack(i.client, ok)
            if (ok) return true
            failed = true
        }
    }

    /** A connection opened outside [borrow] (the first login) joins the idle ones; nothing was lent out. */
    fun adopt(client: T) {
        idle.addLast(Idle(client, System.currentTimeMillis()))
        if (closed) drain()
    }

    /** [reusable] false: the connection is closed (it failed, or is in an unknown state). */
    fun giveBack(client: T, reusable: Boolean) {
        lent -= client
        try {
            val good = reusable && runCatching { intact(client) }.getOrDefault(false)
            if (good && !closed) idle.addLast(Idle(client, System.currentTimeMillis()))
            else runCatching { dispose(client, good) }
            // Closed while this one was being returned: close() may already have emptied the list.
            if (closed) drain()
        } finally {
            inUse.decrementAndGet()
            permits.release()
        }
    }

    /** Runs [block] on a pooled connection. A network failure (IOException) discards the connection; a refusal keeps it. */
    inline fun <R> use(block: (T) -> R): R {
        val c = borrow()
        var reusable = true
        try {
            return block(c)
        } catch (e: IOException) {
            reusable = e is ServerRefusal
            throw e
        } catch (t: Throwable) {
            reusable = t is com.filex.app.core.fs.FsException
            throw t
        } finally {
            giveBack(c, reusable)
        }
    }

    private fun drain() {
        while (true) {
            val i = idle.pollFirst() ?: break
            runCatching { dispose(i.client, true) }
        }
    }

    override fun close() {
        closed = true
        drain()
        for (c in lent.toList()) runCatching { dispose(c, false) }
    }
}

/**
 * The server answered, but said no (no such file, permission denied, disk full…). The connection is fine and is
 * reused. An IOException so the copy code can tell it from a full storage or a dropped connection by its message.
 */
open class ServerRefusal(message: String) : IOException(message)
