package com.filex.app.core.download

import android.content.Context
import android.media.MediaScannerConnection
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.SpaceGuard
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.teledrive.DriveTasks
import com.filex.app.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class DlState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED }

/** A byte range of the file fetched by one connection; [end] inclusive. */
data class Segment(val start: Long, val end: Long, val done: Long) {
    val finished get() = end >= 0 && start + done > end
}

data class Download(
    val id: Long,
    val url: String,
    val name: String,
    val dir: String,
    val total: Long = -1,
    val done: Long = 0,
    val state: DlState = DlState.QUEUED,
    val error: String? = null,
    val created: Long = System.currentTimeMillis(),
    val finished: Long = 0,
    val connections: Int = 8,
    val resumable: Boolean = false,
    val segments: List<Segment> = emptyList(),
    val mime: String? = null,
    /** Final file once done. */
    val path: String? = null,
    /** filex task running it right now (for speed / time left). */
    val taskId: Long? = null,
    /** Cookie / User-Agent / Referer from the browser page, for links that need them. */
    val headers: Map<String, String> = emptyMap(),
    /** Which version of the file this is, in the server's words (ETag, Last-Modified): a resume must get the same one. */
    val etag: String? = null,
    val lastModified: String? = null,
) {
    val part: File get() = File(dir, ".$name.$id.filex-download")
    val active get() = state == DlState.RUNNING || state == DlState.QUEUED
}

/** What a server says about a link before downloading. */
/** [page]: the link answered with a web page, not a file (it needs its website first: login, countdown, captcha). */
data class Probe(val url: String, val name: String, val size: Long, val resumable: Boolean, val mime: String?, val page: Boolean = false, val etag: String? = null, val lastModified: String? = null)

/**
 * filex downloader: multi-connection, resumable HTTP(S) downloads. Each running download is a
 * filex task (progress, speed and time left in Tasks and the notification, with Pause / Cancel).
 * The list survives restarts; unfinished downloads come back paused and continue where they were.
 */
class Downloads(context: Context, private val ops: OperationManager, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val store = File(app.filesDir, "downloads.json")
    /** Downloads that were running or queued when filex was last closed or killed (they come back paused). */
    private val stoppedEarlier = ArrayList<Long>()
    private val _items = MutableStateFlow(load())
    /** Still paused from the last run (kept until [forgetInterrupted], so turning the phone doesn't lose the list). */
    fun interrupted(): List<Long> = synchronized(stoppedEarlier) { stoppedEarlier.filter { id -> find(id)?.state == DlState.PAUSED } }
    fun forgetInterrupted() = synchronized(stoppedEarlier) { stoppedEarlier.clear() }
    val items: StateFlow<List<Download>> = _items.asStateFlow()
    private val pausing = ConcurrentHashMap.newKeySet<Long>()
    var maxParallel = 3

    // ------------------------------------------------------------------ public

    /** Asks the server for the file name, size and whether it can resume. */
    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()): Probe = withContext(Dispatchers.IO) {
        val c = open(url, "bytes=0-0", headers)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("Server answered $code")
            val range = c.getHeaderField("Content-Range")
            val size = range?.substringAfter('/')?.toLongOrNull() ?: c.contentLengthLong.takeIf { code == 200 } ?: -1
            val mime = c.contentType?.substringBefore(';')?.trim()
            val name = fileName(c.url.toString(), c.getHeaderField("Content-Disposition"), mime)
            Probe(c.url.toString(), name, size, code == 206 && range != null, mime, page = isPage(mime, name), etag = c.getHeaderField("ETag"), lastModified = c.getHeaderField("Last-Modified"))
        } finally { c.disconnect() }
    }

    fun add(url: String, name: String, dir: String, connections: Int, probe: Probe?, headers: Map<String, String> = emptyMap()): Long {
        val id = newId()
        val d = Download(
            id, probe?.url ?: url, DriveTasks.freeName(File(dir), DownloadNames.clean(name).ifBlank { "download" }).name, dir,
            total = probe?.size ?: -1, connections = connections.coerceIn(1, 16), resumable = probe?.resumable == true, mime = probe?.mime,
            headers = headers, etag = probe?.etag, lastModified = probe?.lastModified,
        )
        _items.update { listOf(d) + it }
        save()
        schedule()
        return id
    }

    private var lastId = 0L
    /** The time, but never the same twice: several links added at once each need their own. */
    @Synchronized
    private fun newId(): Long = maxOf(System.currentTimeMillis(), lastId + 1, (_items.value.maxOfOrNull { it.id } ?: 0L) + 1).also { lastId = it }

    /** Open connections per download, so Pause / Cancel can cut them at once (a blocked read won't notice a cancel). */
    private val conns = ConcurrentHashMap<Long, MutableSet<HttpURLConnection>>()
    private fun hangUp(id: Long) { conns.remove(id)?.forEach { c -> runCatching { c.disconnect() } } }

    @Synchronized
    fun pause(id: Long) {
        val d = find(id) ?: return
        if (d.state == DlState.QUEUED) { set(id) { it.copy(state = DlState.PAUSED) }; return }
        d.taskId?.let { pausing += id; set(id, persist = false) { it.copy(state = DlState.PAUSED) }; ops.pause(it); scope.launch(Dispatchers.IO) { hangUp(id) } }
    }

    /** Resumed while it's still winding down from the pause: it starts again once that's over (never two at once on one file). */
    @Synchronized
    fun resume(id: Long) {
        if (find(id)?.state == DlState.RUNNING) return
        set(id) { it.copy(state = DlState.QUEUED, error = null) }
        schedule()
    }

    @Synchronized
    fun cancel(id: Long) {
        val d = find(id) ?: return
        // Shown as cancelled right away; the task winds down (and deletes the partial file) off the main thread.
        set(id) { it.copy(state = DlState.CANCELLED, done = 0, segments = emptyList()) }
        if (d.taskId != null) ops.cancel(d.taskId)
        scope.launch(Dispatchers.IO) { hangUp(id); if (d.taskId == null) d.part.delete() }
    }

    /** Removes from the list; [deleteFile] also deletes the downloaded file (or the partial one). */
    @Synchronized
    fun remove(id: Long, deleteFile: Boolean) {
        val d = find(id) ?: return
        if (d.taskId == null) d.part.delete()
        else {
            ops.cancel(d.taskId)
            scope.launch(Dispatchers.IO) {
                hangUp(id)
                // Deleted once nothing writes to it any more, or it would come right back.
                ops.tasks.first { l -> l.none { it.id == d.taskId && it.isActive } }
                delay(300)
                d.part.delete()
            }
        }
        if (deleteFile) d.path?.let { File(it).delete() }
        _items.update { l -> l.filterNot { it.id == id } }
        save()
    }

    fun clearFinished() { _items.update { l -> l.filterNot { it.state == DlState.DONE || it.state == DlState.CANCELLED } }; save() }

    fun redownload(id: Long) {
        val d = find(id) ?: return
        add(d.url, d.name, d.dir, d.connections, Probe(d.url, d.name, d.total, d.resumable, d.mime, etag = d.etag, lastModified = d.lastModified), d.headers)
    }

    // ------------------------------------------------------------------ queue

    @Synchronized
    private fun schedule() {
        val running = _items.value.count { it.state == DlState.RUNNING }
        // One still ending its last run waits for that; its end calls this again.
        _items.value.filter { it.state == DlState.QUEUED && it.taskId == null }.reversed().take((maxParallel - running).coerceAtLeast(0)).forEach { start(it) }
    }

    private fun start(d: Download) {
        set(d.id) { it.copy(state = DlState.RUNNING) }
        val taskId = ops.custom(OpKind.DOWNLOAD, d.name, d.dir, origin = "downloader") {
            pausable { pausing += d.id }
            try {
                run(d.id, this)
            } catch (e: CancellationException) {
                val paused = pausing.remove(d.id)
                set(d.id) { cur ->
                    if (cur.state == DlState.QUEUED) cur.copy(taskId = null)
                    else if (paused) cur.copy(state = DlState.PAUSED, taskId = null)
                    else { cur.part.delete(); cur.copy(state = DlState.CANCELLED, taskId = null, done = 0, segments = emptyList()) }
                }
                scope.launch { schedule() }
                throw e
            } catch (e: Exception) {
                set(d.id) { it.copy(state = DlState.FAILED, error = e.message ?: e.javaClass.simpleName, taskId = null) }
                scope.launch { schedule() }
                throw e
            }
            scope.launch { schedule() }
        }
        // It may already be over (a link that fails at once).
        set(d.id) { if (it.state == DlState.RUNNING) it.copy(taskId = taskId) else it }
    }

    private fun need(id: Long): Download = find(id) ?: throw CancellationException("Removed")

    // ------------------------------------------------------------------ engine

    private suspend fun run(id: Long, task: TaskContext) {
        var d = find(id) ?: return
        // No size yet (added offline, or old entry): ask now.
        if (d.total < 0 && d.done == 0L) runCatching { probe(d.url, d.headers) }.getOrNull()?.let { p ->
            set(id) { it.copy(total = p.size, resumable = p.resumable, mime = p.mime ?: it.mime, etag = p.etag, lastModified = p.lastModified) }
            d = need(id)
        }
        val multi = d.resumable && d.total > 0 && d.connections > 1 && d.total > 2L * 1024 * 1024
        val segments = when {
            d.segments.isNotEmpty() && d.resumable -> d.segments
            multi -> split(d.total, d.connections)
            else -> listOf(Segment(0, if (d.total > 0) d.total - 1 else -1, if (d.resumable) d.done else 0))
        }
        File(d.dir).mkdirs()
        if (!d.resumable && d.done > 0) d.part.delete()
        // A new download that can't fit stops now, with the reason, instead of filling the storage first.
        if (d.total > 0 && !d.part.exists()) {
            val free = File(d.dir).usableSpace
            if (free > 0 && d.total > free - SpaceGuard.RESERVE) throw FsException("Not enough space: this file needs ${Format.size(d.total)} and only ${Format.size(free)} is free. Free some space and try again.")
        }
        RandomAccessFile(d.part, "rw").use { raf -> if (d.total > 0 && raf.length() < d.total && multi) raf.setLength(d.total) }
        task.setTotals(1, d.total.coerceAtLeast(0))
        // Live parts. A connection that finishes its part takes over half of the largest part still running
        // (dynamic segmentation, like IDM / FDM / AB Download Manager), so no connection sits idle while a slow
        // one drags the whole download out.
        val parts = java.util.Collections.synchronizedList(segments.map { Part(it.start, it.end, AtomicLong(it.done)) }.toMutableList())
        fun snapshot() = synchronized(parts) { parts.map { Segment(it.start, it.end, it.got.get()) } }
        fun progressNow() = synchronized(parts) { parts.sumOf { it.got.get() } }
        var reported = progressNow()
        task.progressBytes(reported)
        // Keeps Wi-Fi at full speed while the screen is off (the CPU is already kept awake by the task service).
        val wifi = wifiLock()
        try {
            coroutineScope {
                // Saves progress (for resume) and feeds the task's progress / speed.
                val ticker = launch {
                    var ticks = 0
                    while (isActive) {
                        delay(700)
                        val now = progressNow()
                        if (now > reported) { task.progressBytes(now - reported); reported = now }
                        // The screen updates every tick; the resume file is written every ~5 s.
                        set(id, persist = ++ticks % 7 == 0) { it.copy(done = now, segments = snapshot()) }
                    }
                }
                try {
                    suspend fun worker(first: Part?) {
                        var cur = first
                        while (cur != null) {
                            fetch(need(id), cur)
                            cur = if (multi) steal(parts) else null
                        }
                    }
                    val open = synchronized(parts) { parts.filter { !it.finished } }
                    // After a resume fewer parts may be left than connections: the spare ones start by taking work over.
                    val spare = if (multi) (d.connections - open.size).coerceAtLeast(0) else 0
                    (open.map { p -> async(Dispatchers.IO) { worker(p) } } +
                        (0 until spare).map { async(Dispatchers.IO) { worker(steal(parts)) } }).awaitAll()
                } finally {
                    ticker.cancel()
                    val now = progressNow()
                    if (now > reported) task.progressBytes(now - reported)
                    set(id, persist = true) { it.copy(done = now, segments = snapshot()) }
                }
            }
        } finally {
            runCatching { wifi?.release() }
        }
        // Done: give it its real name.
        d = need(id)
        // Never call it done with bytes missing (the space was reserved up front, so a short download would
        // otherwise look complete with zeros at the end).
        if (d.total > 0 && d.done < d.total) throw IOException("Download incomplete (${d.done} of ${d.total} bytes); resume to finish it")
        if (d.done == 0L) throw IOException("The server sent an empty file. The link probably needs its website (login, countdown or captcha) or has expired: open it in filex's browser")
        if (d.total > 0 && d.part.length() != d.total) RandomAccessFile(d.part, "rw").use { it.setLength(d.total) }
        val target = DriveTasks.freeName(File(d.dir), d.name)
        if (!d.part.renameTo(target)) throw IOException("Couldn't save ${d.name}")
        MediaScannerConnection.scanFile(app, arrayOf(target.path), null, null)
        task.touched(d.dir)
        task.step(target.name)
        set(id, persist = true) { it.copy(state = DlState.DONE, path = target.path, finished = System.currentTimeMillis(), taskId = null, done = it.total.coerceAtLeast(it.done)) }
    }

    /** Downloads one segment, retrying with back-off on network errors. */
    private suspend fun fetch(d: Download, s: Part) {
        val got = s.got
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val before = got.get()
            val from = s.start + got.get()
            if (s.end >= 0 && from > s.end) return
            try {
                val c = open(d.url, if (d.resumable && (from > 0 || s.end >= 0)) "bytes=$from-${if (s.end >= 0) s.end else ""}" else null, d.headers)
                conns.getOrPut(d.id) { ConcurrentHashMap.newKeySet() } += c
                try {
                    val code = c.responseCode
                    // 416 "range not satisfiable" while bytes are still missing means the file changed on the server;
                    // it used to count as finished, leaving a hole of zeros in the file.
                    if (code == 416) throw changed()
                    if (code !in 200..299) throw IOException("Server answered $code")
                    // Asked for a range but got the whole file: only acceptable for a fresh single stream.
                    if (code == 200 && from > 0) throw IOException("The server no longer supports resuming; restart the download")
                    // What's on the disk and what comes now must be parts of the same file, and exactly the part that was asked for.
                    val version = c.getHeaderField("ETag") to c.getHeaderField("Last-Modified")
                    if (!DownloadNames.sameVersion(d.etag, d.lastModified, version.first, version.second)) throw changed()
                    if (d.etag == null && d.lastModified == null && (version.first != null || version.second != null)) {
                        set(d.id, persist = false) { it.copy(etag = version.first, lastModified = version.second) }
                    }
                    val whole = if (code == 206) {
                        val range = DownloadNames.contentRange(c.getHeaderField("Content-Range"))
                        if (range == null) { if (from > 0) throw FsException("The server didn't confirm the resumed range; restart the download") }
                        else if (range.first != from) throw FsException("The server sent another part of the file than asked for; restart the download")
                        range?.second ?: -1L
                    } else c.contentLengthLong
                    if (whole > 0 && d.total > 0 && whole != d.total) throw changed()
                    // A web page instead of the file (login, countdown or an expired link): stop, don't save the page.
                    if (isPage(c.contentType?.substringBefore(';')?.trim(), d.name)) throw NotAFile()
                    RandomAccessFile(d.part, "rw").use { raf ->
                        raf.seek(from)
                        // No size from the server (a live stream, or one that never says): nothing up front could
                        // check the space, so the download stops before the storage fills.
                        val guard = if (s.end < 0) SpaceGuard { File(d.dir).usableSpace } else null
                        c.inputStream.use { input ->
                            // The network hands over small pieces (often 8–16 KB); they're gathered into
                            // 512 KB before each disk write instead of one write per piece.
                            val buf = ByteArray(512 * 1024)
                            var pos = from
                            var filled = 0
                            fun flush() { if (filled > 0) { raf.write(buf, 0, filled); pos += filled; got.addAndGet(filled.toLong()); guard?.wrote(filled.toLong()); filled = 0 } }
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val room = buf.size - filled
                                val left = if (s.end >= 0) s.end - (pos + filled) + 1 else Long.MAX_VALUE
                                if (left <= 0) break
                                val n = input.read(buf, filled, minOf(room.toLong(), left).toInt())
                                if (n < 0) break
                                filled += n
                                // Write when full, and at least every ~64 KB while trickling so progress stays live.
                                if (filled == buf.size || n < 16 * 1024 && filled >= 64 * 1024) flush()
                            }
                            flush()
                        }
                    }
                } finally { c.disconnect(); conns[d.id]?.remove(c) }
                if (s.end < 0 || s.start + got.get() > s.end) return
                throw IOException("Connection closed early")
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // A full storage won't fix itself: stop with the reason instead of retrying it as a network error.
                if (SpaceGuard.isFull(e)) throw FsException("Your storage is full. Free some space and try again.", e)
                // Only failures in a row count: a patchy connection that keeps making progress isn't given up on.
                // (A server that hands out a few bytes and hangs up, over and over, isn't progress.)
                if (got.get() - before >= 64 * 1024) attempt = 0
                if (++attempt > 8) throw IOException("Network error: ${e.message}")
                delay(1000L shl attempt.coerceAtMost(5)) // 2 s … 32 s
            }
        }
    }

    /** Not an IOException: trying again gets the same answer. */
    private fun changed() = FsException("The file changed on the server, so the part already here doesn't fit it any more. Restart the download.")

    /** A byte range being downloaded right now; [end] can shrink when another connection takes over its second half. */
    private class Part(val start: Long, @Volatile var end: Long, val got: AtomicLong) {
        val finished get() = end >= 0 && start + got.get() > end
    }

    /**
     * Splits the largest unfinished part in two and returns the second half for a free connection. The split
     * point is at least 2 MB past where its connection is, beyond anything it has read but not written yet.
     */
    private fun steal(parts: MutableList<Part>): Part? = synchronized(parts) {
        val victim = parts.filter { it.end >= 0 && !it.finished }.maxByOrNull { it.end - (it.start + it.got.get()) } ?: return null
        val cur = victim.start + victim.got.get()
        val remaining = victim.end - cur + 1
        if (remaining < 4L * 1024 * 1024) return null
        val mid = cur + remaining / 2
        val p = Part(mid, victim.end, AtomicLong(0))
        victim.end = mid - 1
        parts.add(p)
        p
    }

    @Suppress("DEPRECATION")
    private fun wifiLock(): android.net.wifi.WifiManager.WifiLock? = runCatching {
        (app.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
            .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "filex:download")
            .apply { setReferenceCounted(false); acquire() }
    }.getOrNull()

    /**
     * Gives a paused or failed download a fresh link (expired links, a new mirror) and keeps what's already
     * downloaded. Refuses a link to a different file. Returns an error message, or null when it worked.
     */
    suspend fun changeLink(id: Long, url: String): String? {
        val d = find(id) ?: return "Download not found"
        if (d.active) return "Pause it first"
        val p = runCatching { probe(url.trim(), emptyMap()) }.getOrElse { return "Couldn't check the link: ${it.message}" }
        if (p.page) return "That link gives a web page, not the file"
        if (d.total > 0 && p.size > 0 && p.size != d.total) return "That's a different file (${p.size} bytes, this one has ${d.total})"
        set(id) { it.copy(url = p.url, headers = emptyMap(), resumable = it.resumable && p.resumable, error = null, total = if (it.total > 0) it.total else p.size, etag = p.etag, lastModified = p.lastModified) }
        return null
    }

    class NotAFile : IllegalStateException(
        "The link gave a web page, not the file. It probably needs its website first (login, countdown or captcha): open it in filex's browser",
    )

    private fun isPage(mime: String?, name: String) = mime != null && (mime.contains("html", true) || mime.contains("xhtml", true)) &&
        !name.endsWith(".htm", true) && !name.endsWith(".html", true) && !name.endsWith(".mhtml", true)

    private fun split(total: Long, n: Int): List<Segment> {
        val size = total / n
        return (0 until n).map { i -> Segment(i * size, if (i == n - 1) total - 1 else (i + 1) * size - 1, 0) }
    }

    /** Opens a connection, following redirects across http/https (HttpURLConnection won't). */
    private fun open(url: String, range: String?, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        var u = URL(url)
        if (u.protocol != "http" && u.protocol != "https") throw IOException("Only http and https links can be downloaded")
        val origin = u
        fun portOf(x: URL) = if (x.port >= 0) x.port else x.defaultPort
        repeat(10) {
            val c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36 filex")
            c.setRequestProperty("Accept", "*/*")
            c.setRequestProperty("Accept-Encoding", "identity")
            range?.let { c.setRequestProperty("Range", it) }
            // Login cookies and passwords only go to the site they belong to, never to a redirect elsewhere.
            val sameSite = u.protocol == origin.protocol && u.host.equals(origin.host, true) && portOf(u) == portOf(origin)
            headers.forEach { (k, v) ->
                if (sameSite || k.lowercase() !in setOf("cookie", "authorization", "proxy-authorization")) c.setRequestProperty(k, v)
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without a target")
                c.disconnect()
                val next = URL(u, loc)
                if (next.protocol != "http" && next.protocol != "https") throw IOException("The link redirected to an address that can't be downloaded")
                // filex's own updates come from GitHub: never over an open connection, wherever it sends us.
                if (next.protocol == "http" && origin.protocol == "https" && (origin.host == "github.com" || origin.host.endsWith(".githubusercontent.com"))) {
                    throw IOException("GitHub's download went to an insecure address, so it was stopped")
                }
                u = next
            } else return c
        }
        throw IOException("Too many redirects")
    }

    private fun fileName(url: String, disposition: String?, mime: String?): String = DownloadNames.guess(url, disposition, mime)

    // ------------------------------------------------------------------ state

    private fun find(id: Long) = _items.value.firstOrNull { it.id == id }

    private fun set(id: Long, persist: Boolean = true, f: (Download) -> Download) {
        _items.update { l -> l.map { if (it.id == id) withoutSecrets(f(it)) else it } }
        if (persist) save()
    }

    private val secretHeaders = setOf("cookie", "authorization", "proxy-authorization")

    /** Login cookies / passwords are only kept while the download is unfinished (resuming needs them). */
    private fun withoutSecrets(d: Download): Download =
        if (d.active || d.state == DlState.PAUSED || d.headers.none { it.key.lowercase() in secretHeaders }) d
        else d.copy(headers = d.headers.filterKeys { it.lowercase() !in secretHeaders })

    /** Browser "Clear browsing data": forgets the saved cookies / passwords of every download. */
    fun clearSavedLogins() {
        _items.update { l -> l.map { d -> if (d.headers.none { it.key.lowercase() in secretHeaders }) d else d.copy(headers = d.headers.filterKeys { it.lowercase() !in secretHeaders }) } }
        save()
    }

    @Synchronized
    private fun save() {
        val arr = JSONArray()
        _items.value.forEach { d ->
            arr.put(
                JSONObject().put("id", d.id).put("url", d.url).put("name", d.name).put("dir", d.dir).put("total", d.total).put("done", d.done)
                    .put("state", d.state.name).put("error", d.error).put("created", d.created).put("finished", d.finished).put("conn", d.connections)
                    .put("res", d.resumable).put("mime", d.mime).put("path", d.path).put("headers", JSONObject(d.headers)).put("etag", d.etag).put("lm", d.lastModified)
                    .put("seg", JSONArray(d.segments.map { JSONArray(listOf(it.start, it.end, it.done)) })),
            )
        }
        runCatching {
            val tmp = File(store.parentFile, "downloads.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(store)
        }
    }

    private fun load(): List<Download> = runCatching {
        val arr = JSONArray(store.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val segs = o.optJSONArray("seg")?.let { a -> List(a.length()) { j -> a.getJSONArray(j).let { Segment(it.getLong(0), it.getLong(1), it.getLong(2)) } } }.orEmpty()
            val st = runCatching { DlState.valueOf(o.getString("state")) }.getOrDefault(DlState.PAUSED)
            if (st == DlState.RUNNING || st == DlState.QUEUED) stoppedEarlier += o.getLong("id")
            Download(
                o.getLong("id"), o.getString("url"), o.getString("name"), o.getString("dir"), o.optLong("total", -1), o.optLong("done"),
                // Unfinished work from a previous run comes back paused.
                if (st == DlState.RUNNING || st == DlState.QUEUED) DlState.PAUSED else st,
                o.optString("error").takeIf { it.isNotBlank() && it != "null" }, o.optLong("created"), o.optLong("finished"), o.optInt("conn", 8),
                o.optBoolean("res"), segs, o.optString("mime").takeIf { it.isNotBlank() && it != "null" }, o.optString("path").takeIf { it.isNotBlank() && it != "null" },
                headers = o.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } }.orEmpty(),
                etag = o.optString("etag").takeIf { it.isNotBlank() && it != "null" }, lastModified = o.optString("lm").takeIf { it.isNotBlank() && it != "null" },
            ).let { withoutSecrets(it) }
        }
    }.getOrDefault(emptyList())
}
