package com.filex.app.core.net.share

import com.filex.app.core.fs.SpaceGuard
import com.filex.app.util.Format
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/**
 * What another device writes onto this phone, FTP and SFTP alike: it stops while there's still room for the phone and
 * its other apps, instead of filling the storage to the last byte.
 */
internal object Roomy {
    /** Throws when [bytes] more don't fit where [free] is measured (0 = unknown, never in the way). */
    fun need(bytes: Long, free: () -> Long) {
        val left = runCatching(free).getOrDefault(0L)
        if (left > 0 && bytes > left - SpaceGuard.RESERVE) throw full(left)
    }

    private fun full(left: Long) = IOException("Not enough space on the phone: only ${Format.size(left)} free")

    fun stream(out: OutputStream, free: () -> Long): OutputStream = object : OutputStream() {
        private val guard = SpaceGuard(free)
        override fun write(b: Int) { counted(1); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { counted(len); out.write(b, off, len) }
        override fun flush() = out.flush()
        override fun close() = out.close()
        // As an I/O error: that's what the server answers with "couldn't store it"; anything else would cut the connection.
        private fun counted(n: Int) = try { guard.wrote(n.toLong()) } catch (e: SpaceGuard.OutOfSpace) { throw IOException(e.message, e) }
    }

    /**
     * The same for a file that can be written anywhere. A write far behind the end makes everything in between too (for
     * real on an SD card, which can't have holes), so what counts is how much the file grows.
     */
    class Channel(val file: SeekableByteChannel, private val free: () -> Long) : SeekableByteChannel by file {
        private var grown = 0L
        private var known = file.size()
        private val began = known
        /** What there was at the start. A file full of holes takes no room yet, but does as soon as they're filled. */
        private val room = runCatching(free).getOrDefault(0L)

        override fun write(src: ByteBuffer): Int {
            val end = file.position() + src.remaining()
            if (end > known) {
                if (room > 0 && end - began > room - SpaceGuard.RESERVE) throw full(room)
                grown += end - known
                if (grown >= SpaceGuard.STEP) {
                    // What's free now doesn't have this write in it yet.
                    need(end - known, free)
                    grown = 0
                }
                known = end
            }
            return file.write(src)
        }

        override fun truncate(size: Long): SeekableByteChannel { file.truncate(size); known = minOf(known, size); return this }
    }
}
