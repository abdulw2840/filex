package com.filex.app.core.localsend

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** A request that makes no sense, or isn't meant well: it's answered with "400 Bad Request". */
internal class BadRequest(message: String) : IOException(message)

/**
 * One HTTP request from another device. Every length and every line comes from somebody else's device, so each has a
 * limit, and a connection that ends too early is an error, never a complete file.
 */
internal class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    private val headers: Map<String, String>,
    private val input: InputStream,
) {
    /** The sender streams the body in pieces (the official app does this for files) instead of giving its length. */
    val chunked: Boolean get() = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true

    /** The announced length of the body, or null when there's none. */
    val length: Long?
        get() {
            val t = headers["content-length"] ?: return null
            if (t.isEmpty() || t.length > 18 || !t.all { it in '0'..'9' }) throw BadRequest("Bad Content-Length")
            return t.toLong()
        }

    /** The body without its framing. With a length it's the caller's job to stop there. */
    fun stream(): InputStream = if (chunked) ChunkedInput(input) else input

    /** A small body as text: at most [max] bytes, all of it within [within] milliseconds. */
    fun text(max: Int = 4 * 1024 * 1024, within: Long = 30_000): String {
        val end = Deadline(within)
        val announced = if (chunked) Long.MAX_VALUE else length ?: 0L
        if (!chunked && announced > max) throw BadRequest("Too big")
        val src = stream()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var left = announced
        while (left > 0) {
            end.check()
            val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) { if (chunked) break else throw EOFException("Connection lost") }
            out.write(buf, 0, n)
            left -= n
            if (out.size() > max) throw BadRequest("Too big")
        }
        return out.toString("UTF-8")
    }

    companion object {
        private const val MAX_LINE = 8192
        private const val MAX_HEADERS = 100

        /** Reads the request line and headers; null when the other side hung up without saying anything. */
        fun read(input: InputStream, within: Long = 15_000): HttpRequest? {
            // For all of it together: a byte every few seconds can't hold a connection open for hours.
            val end = Deadline(within)
            val first = line(input, end) ?: return null
            val parts = first.split(' ')
            if (parts.size < 2) throw BadRequest("Not HTTP")
            val headers = HashMap<String, String>()
            var count = 0
            while (true) {
                val h = line(input, end) ?: throw EOFException("Connection lost")
                if (h.isEmpty()) break
                if (++count > MAX_HEADERS) throw BadRequest("Too many headers")
                val i = h.indexOf(':')
                if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
            }
            val target = parts[1]
            val query = target.substringAfter('?', "").split('&').filter { '=' in it }
                .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=')) }
            return HttpRequest(parts[0], target.substringBefore('?'), query, headers, input)
        }

        private fun decode(s: String) = try {
            java.net.URLDecoder.decode(s, "UTF-8")
        } catch (e: IllegalArgumentException) {
            throw BadRequest("Bad address")
        }

        /** One line without its end; null when the connection ended before it began. */
        internal fun line(input: InputStream, end: Deadline? = null): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) { if (sb.isEmpty()) return null else throw EOFException("Connection lost") }
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
                if (sb.length > MAX_LINE) throw BadRequest("Line too long")
                end?.check()
            }
        }
    }
}

/** A limit on how long something may take altogether, however often a little more arrives. */
internal class Deadline(within: Long) {
    private val end = System.nanoTime() + within * 1_000_000
    fun check() { if (System.nanoTime() - end > 0) throw BadRequest("Too slow") }
}

/**
 * Decodes a "Transfer-Encoding: chunked" body: a length in hex, that many bytes, an empty line … until a length of 0.
 * Only that 0 ends it properly. A connection that drops before it throws, so half a file is never taken for a whole one.
 */
internal class ChunkedInput(private val src: InputStream) : InputStream() {
    private var left = 0L
    private var started = false
    private var ended = false

    // A length that arrives a letter at a time doesn't hold the connection open.
    private fun line() = HttpRequest.line(src, Deadline(15_000)) ?: throw EOFException("Connection lost")

    private fun ready(): Boolean {
        if (ended) return false
        if (left > 0) return true
        if (started && line().isNotEmpty()) throw BadRequest("Bad chunk")
        started = true
        val size = line().substringBefore(';').trim()
        if (size.isEmpty() || size.length > 15 || !size.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw BadRequest("Bad chunk")
        left = size.toLong(16)
        if (left > 0) return true
        // Extra headers after the last piece: read past, but not without end.
        for (i in 0..50) {
            if (line().isEmpty()) { ended = true; return false }
        }
        throw BadRequest("Too many trailers")
    }

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!ready()) return -1
        val n = src.read(b, off, minOf(len.toLong(), left).toInt())
        if (n < 0) throw EOFException("Connection lost")
        left -= n
        return n
    }
}
