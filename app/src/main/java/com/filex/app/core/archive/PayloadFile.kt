package com.filex.app.core.archive

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * An Android update package (payload.bin, "CrAU"): the partitions of a full OTA, rebuilt as .img files on
 * demand. Layout and operation types follow AOSP's update_metadata.proto (Apache-2.0): a header, a protobuf
 * manifest listing each partition and the operations that build it, then the data blobs.
 *
 * Images are produced as a stream, in order, without temporary files: each partition's pieces are sorted by
 * where they land and the gaps are zeros. The finished image is checked against the checksum in the package.
 * Only full updates work: an incremental one holds differences against the old partitions.
 */
class PayloadFile private constructor(
    private val file: File,
    /** Where the package starts inside [file]: 0 for a plain payload.bin, the entry's position for one stored in a zip. */
    private val base: Long,
    private val blockSize: Int,
    /** Where the data blobs start (operations give their offsets from here). */
    private val dataStart: Long,
    val partitions: List<Partition>,
) {
    class Op(val type: Int, val dataOffset: Long, val dataLength: Long, val extents: List<LongArray>)
    /** A run of one operation's output that lands at byte [dst] of the image. */
    private class Piece(val dst: Long, val len: Long, val op: Op, val opOffset: Long)
    class Partition(val name: String, val size: Long, val sha256: ByteArray?, val ops: List<Op>)

    /** The finished image of [p] as a stream (its length is [Partition.size]). */
    fun openImage(p: Partition): InputStream = ImageStream(p)

    // ------------------------------------------------------------------ reading one operation's data

    private inner class OpReader(val op: Op) : Closeable {
        var pos = 0L
        private var src: FileInputStream? = null
        private var stream: InputStream? = null

        init { open() }

        private fun open() {
            close()
            val fis = FileInputStream(file)
            try {
                fis.channel.position(base + dataStart + op.dataOffset)
                src = fis
                val raw = BufferedInputStream(Bounded(fis, op.dataLength), 256 * 1024)
                stream = when (op.type) {
                    TYPE_REPLACE -> raw
                    TYPE_REPLACE_BZ -> BZip2CompressorInputStream(raw)
                    // A memory limit, so a crafted header can't ask the decoder for gigabytes.
                    TYPE_REPLACE_XZ -> XZCompressorInputStream(raw, false, XZ_MEMORY_LIMIT_KB)
                    else -> throw IOException(UNSUPPORTED)
                }
            } catch (e: Throwable) {
                // Don't leak the file handle when the decoder can't start.
                runCatching { fis.close() }
                src = null; stream = null
                throw e
            }
            pos = 0
        }

        fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = stream!!.read(b, off, len)
            if (n > 0) pos += n
            return n
        }

        /** Moves to [to] bytes into this operation's output (normally already there). */
        fun seek(to: Long) {
            if (to < pos) open()
            val scratch = ByteArray(64 * 1024)
            while (pos < to) {
                val n = read(scratch, 0, minOf(scratch.size.toLong(), to - pos).toInt())
                if (n < 0) break
            }
        }

        override fun close() {
            runCatching { stream?.close() }
            runCatching { src?.close() }
            stream = null; src = null
        }
    }

    // ------------------------------------------------------------------ one partition image

    private inner class ImageStream(private val p: Partition) : InputStream() {
        private val block = blockSize.toLong()
        private val pieces: List<Piece> = run {
            val out = ArrayList<Piece>()
            for (op in p.ops) {
                var off = 0L
                for (e in op.extents) {
                    val len = e[1] * block
                    out += Piece(e[0] * block, len, op, off)
                    off += len
                }
            }
            out.sortBy { it.dst }
            out
        }
        private var idx = 0
        private var cursor = 0L
        // Only a few readers stay open (file handle + buffers + decoder each); the least recently used is closed.
        private val readers = object : LinkedHashMap<Op, OpReader>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Op, OpReader>): Boolean {
                if (size <= MAX_READERS) return false
                eldest.value.close()
                return true
            }
        }
        private val md: MessageDigest? = p.sha256?.takeIf { it.size == 32 }?.let { MessageDigest.getInstance("SHA-256") }
        private var checked = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (cursor >= p.size) { verify(); return -1 }
            val want = minOf(len.toLong(), p.size - cursor).toInt()
            while (idx < pieces.size && pieces[idx].dst + pieces[idx].len <= cursor) idx++
            val piece = pieces.getOrNull(idx)
            val n: Int
            if (piece == null || piece.dst > cursor) {
                // Nothing is written here by the update: zeros up to the next piece.
                val gap = if (piece == null) Long.MAX_VALUE else piece.dst - cursor
                n = minOf(want.toLong(), gap).toInt()
                java.util.Arrays.fill(b, off, off + n, 0)
            } else {
                val inPiece = cursor - piece.dst
                n = fill(piece, inPiece, b, off, minOf(want.toLong(), piece.len - inPiece).toInt())
            }
            md?.update(b, off, n)
            cursor += n
            return n
        }

        private fun fill(piece: Piece, inPiece: Long, b: ByteArray, off: Int, take: Int): Int {
            val type = piece.op.type
            if (type == TYPE_ZERO || type == TYPE_DISCARD) { java.util.Arrays.fill(b, off, off + take, 0); return take }
            if (type != TYPE_REPLACE && type != TYPE_REPLACE_BZ && type != TYPE_REPLACE_XZ) throw IOException(UNSUPPORTED)
            val r = readers.getOrPut(piece.op) { OpReader(piece.op) }
            r.seek(piece.opOffset + inPiece)
            var got = 0
            while (got < take) {
                val n = r.read(b, off + got, take - got)
                if (n < 0) break
                got += n
            }
            // The update pads the last block with zeros: an operation's data may end before its blocks do.
            if (got < take) java.util.Arrays.fill(b, off + got, off + take, 0)
            return take
        }

        private fun verify() {
            if (checked) return
            checked = true
            val want = p.sha256
            if (md != null && want != null && !md.digest().contentEquals(want)) {
                throw IOException("${p.name}.img doesn't match the checksum in the update package: the file is damaged or incomplete")
            }
        }

        override fun close() {
            readers.values.forEach { it.close() }
            readers.clear()
        }
    }

    private class Bounded(private val src: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = src.read()
            if (b >= 0) left--
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
        override fun close() = src.close()
    }

    // ------------------------------------------------------------------ protobuf (just what's needed)

    private class Pb(private val b: ByteArray, var pos: Int, val end: Int) {
        fun more() = pos < end
        fun varint(): Long {
            var r = 0L; var shift = 0
            while (true) {
                if (pos >= end) throw IOException("Damaged update package")
                val x = b[pos++].toInt()
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
                if (shift > 63) throw IOException("Damaged update package")
            }
        }
        fun tag() = varint().toInt()
        /** The next length-delimited field as its own reader. */
        fun sub(): Pb {
            val len = varint()
            if (len < 0 || len > (end - pos).toLong()) throw IOException("Damaged update package")
            val n = len.toInt()
            return Pb(b, pos, pos + n).also { pos += n }
        }
        fun bytes() = sub().let { b.copyOfRange(it.pos, it.end) }
        fun string() = bytes().toString(Charsets.UTF_8)
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> sub()
                5 -> pos += 4
                else -> throw IOException("Damaged update package")
            }
        }
    }

    companion object {
        private const val MAX_READERS = 4
        /** Biggest manifest accepted (real ones are a few MB at most). */
        private const val MAX_MANIFEST = 64L * 1024 * 1024
        /** Largest partition image / extent end accepted (1 TiB): keeps every block calculation far from overflow. */
        private const val MAX_IMAGE = 1L shl 40
        /** Memory the xz decoder may use, in KiB (256 MB). */
        const val XZ_MEMORY_LIMIT_KB = 256 * 1024
        private const val DAMAGED = "Damaged update package"
        private const val TYPE_REPLACE = 0
        private const val TYPE_REPLACE_BZ = 1
        private const val TYPE_ZERO = 6
        private const val TYPE_DISCARD = 7
        private const val TYPE_REPLACE_XZ = 8
        private const val UNSUPPORTED = "This is an incremental update (it only holds the differences from an older version), " +
            "so its partition images can't be rebuilt from it. A full update is needed."

        /** True when the first bytes say "CrAU". */
        fun looksLikePayload(path: String): Boolean = runCatching {
            FileInputStream(path).use { val b = ByteArray(4); it.read(b) == 4 && b[0] == 'C'.code.toByte() && b[1] == 'r'.code.toByte() && b[2] == 'A'.code.toByte() && b[3] == 'U'.code.toByte() }
        }.getOrDefault(false)

        /** [base]: where the package begins in [file] (non-zero when it is stored, uncompressed, inside a zip). */
        fun open(file: File, base: Long = 0): PayloadFile {
            val total = file.length()
            if (base < 0 || base > total) throw IOException("Not an Android update package (payload.bin)")
            val available = total - base
            FileInputStream(file).use { input ->
                input.channel.position(base)
                val head = ByteArray(24)
                var n = 0
                while (n < head.size) { val k = input.read(head, n, head.size - n); if (k < 0) break; n += k }
                if (n < 24 || String(head, 0, 4, Charsets.ISO_8859_1) != "CrAU") throw IOException("Not an Android update package (payload.bin)")
                fun u64(at: Int): Long { var v = 0L; for (i in 0 until 8) v = (v shl 8) or (head[at + i].toLong() and 0xff); return v }
                val version = u64(4)
                if (version != 2L) throw IOException("Unsupported update package version $version")
                val manifestSize = u64(12)
                val sigSize = ((head[20].toLong() and 0xff) shl 24) or ((head[21].toLong() and 0xff) shl 16) or ((head[22].toLong() and 0xff) shl 8) or (head[23].toLong() and 0xff)
                // Checked against the real file length before anything is allocated: a tiny crafted file must not
                // make filex reserve hundreds of MB (OutOfMemoryError).
                if (manifestSize <= 0 || manifestSize > MAX_MANIFEST) throw IOException("$DAMAGED (its table of contents has an impossible size)")
                val dataStart = 24 + manifestSize + sigSize
                if (dataStart > available) throw IOException("The update package is cut short or damaged: its header describes more data than the file holds")
                val manifest = ByteArray(manifestSize.toInt())
                var got = 0
                while (got < manifest.size) { val k = input.read(manifest, got, manifest.size - got); if (k < 0) throw IOException("The update package is cut short"); got += k }
                val (block, parts) = parse(manifest)
                // Every operation's data must lie inside the file.
                val dataAvailable = available - dataStart
                for (p in parts) for (op in p.ops) {
                    if (op.dataOffset < 0 || op.dataLength < 0 || op.dataOffset > dataAvailable || op.dataLength > dataAvailable - op.dataOffset) {
                        throw IOException("The update package is cut short or damaged: ${p.name} points past the end of the file")
                    }
                }
                return PayloadFile(file, base, block, dataStart, parts)
            }
        }

        private fun parse(m: ByteArray): Pair<Int, List<Partition>> {
            var block = 4096
            val parts = ArrayList<Partition>()
            val r = Pb(m, 0, m.size)
            while (r.more()) {
                val t = r.tag(); val f = t ushr 3; val w = t and 7
                when {
                    f == 3 && w == 0 -> {
                        val v = r.varint()
                        if (v < 512 || v > 1024 * 1024) throw IOException("$DAMAGED (block size $v)")
                        block = v.toInt()
                    }
                    f == 13 && w == 2 -> parts += partition(r.sub(), block)
                    else -> r.skip(w)
                }
            }
            if (parts.isEmpty()) throw IOException("This update package has no partitions")
            return block to parts
        }

        private fun partition(r: Pb, block: Int): Partition {
            var name = ""; var size = 0L; var hash: ByteArray? = null
            val ops = ArrayList<Op>()
            while (r.more()) {
                val t = r.tag(); val f = t ushr 3; val w = t and 7
                when {
                    f == 1 && w == 2 -> name = r.string()
                    f == 7 && w == 2 -> {
                        val s = r.sub()
                        while (s.more()) {
                            val st = s.tag(); val sf = st ushr 3; val sw = st and 7
                            when {
                                sf == 1 && sw == 0 -> size = s.varint()
                                sf == 2 && sw == 2 -> hash = s.bytes()
                                else -> s.skip(sw)
                            }
                        }
                    }
                    f == 8 && w == 2 -> ops += op(r.sub())
                    else -> r.skip(w)
                }
            }
            // Sizes and positions are checked so block maths (Long) can't overflow or go negative.
            if (size < 0 || size > MAX_IMAGE) throw IOException("$DAMAGED (partition size)")
            val maxBlocks = MAX_IMAGE / block
            for (o in ops) for (e in o.extents) {
                if (e[0] < 0 || e[1] < 0 || e[0] > maxBlocks || e[1] > maxBlocks) throw IOException("$DAMAGED (block range)")
            }
            // No size given: the end of the last block written.
            if (size == 0L) size = ops.flatMap { it.extents }.maxOfOrNull { (it[0] + it[1]) * block } ?: 0L
            return Partition(safeName(name), size, hash, ops)
        }

        /** A partition name is used in file paths: no separators, no "." / "..", no control characters. */
        private fun safeName(raw: String): String {
            val n = raw.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }.joinToString("").trim()
            return if (n.isEmpty() || n.all { it == '.' }) "partition" else n
        }

        private fun op(r: Pb): Op {
            var type = 0; var off = 0L; var len = 0L
            val ext = ArrayList<LongArray>()
            while (r.more()) {
                val t = r.tag(); val f = t ushr 3; val w = t and 7
                when {
                    f == 1 && w == 0 -> type = r.varint().toInt()
                    f == 2 && w == 0 -> off = r.varint()
                    f == 3 && w == 0 -> len = r.varint()
                    f == 6 && w == 2 -> {
                        val s = r.sub(); var start = 0L; var num = 0L
                        while (s.more()) {
                            val st = s.tag(); val sf = st ushr 3; val sw = st and 7
                            when {
                                sf == 1 && sw == 0 -> start = s.varint()
                                sf == 2 && sw == 0 -> num = s.varint()
                                else -> s.skip(sw)
                            }
                        }
                        ext += longArrayOf(start, num)
                    }
                    else -> r.skip(w)
                }
            }
            return Op(type, off, len, ext)
        }
    }
}
