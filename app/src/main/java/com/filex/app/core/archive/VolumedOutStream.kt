package com.filex.app.core.archive

import net.sf.sevenzipjbinding.IOutStream
import net.sf.sevenzipjbinding.SevenZipException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Writes one logical stream as numbered files of [volumeBytes] each: base.001, base.002 …
 * 7-Zip may seek back (to patch the header), so position is tracked across all volumes.
 */
class VolumedOutStream(private val base: String, private val dir: File, private val volumeBytes: Long) : IOutStream {
    companion object { const val MAX_VOLUMES = 999 }

    private var pos = 0L
    private var length = 0L
    private var openIndex = -1
    private var raf: RandomAccessFile? = null
    private val created = sortedSetOf<Int>()

    fun volumeFile(i: Int) = File(dir, "$base.${(i + 1).toString().padStart(3, '0')}")
    fun volumes(): List<File> = created.map { volumeFile(it) }

    private fun open(i: Int): RandomAccessFile {
        if (i >= MAX_VOLUMES) throw SevenZipException("More than $MAX_VOLUMES parts: choose a bigger part size")
        if (i == openIndex) return raf!!
        raf?.close(); raf = null; openIndex = -1
        val f = volumeFile(i)
        val r = try { RandomAccessFile(f, "rw") } catch (e: IOException) { throw SevenZipException("Couldn't write ${f.name}: ${e.message}") }
        created += i
        raf = r; openIndex = i
        return r
    }

    override fun write(data: ByteArray): Int {
        var off = 0
        try {
            while (off < data.size) {
                val vi = (pos / volumeBytes).toInt()
                val inVol = pos % volumeBytes
                val n = minOf((data.size - off).toLong(), volumeBytes - inVol).toInt()
                val r = open(vi)
                r.seek(inVol)
                r.write(data, off, n)
                off += n; pos += n
                if (pos > length) length = pos
            }
        } catch (e: IOException) {
            throw SevenZipException("Couldn't write the archive (disk full?): ${e.message}")
        }
        return data.size
    }

    override fun seek(offset: Long, origin: Int): Long {
        val p = when (origin) {
            0 -> offset
            1 -> pos + offset
            2 -> length + offset
            else -> throw SevenZipException("Bad seek origin $origin")
        }
        if (p < 0) throw SevenZipException("Seek before the start")
        pos = p
        return pos
    }

    override fun setSize(newSize: Long) {
        try {
            length = newSize
            val lastIdx = if (newSize == 0L) -1 else ((newSize - 1) / volumeBytes).toInt()
            for (i in created.filter { it > lastIdx }) {
                if (i == openIndex) { raf?.close(); raf = null; openIndex = -1 }
                volumeFile(i).delete(); created.remove(i)
            }
            if (lastIdx >= 0) {
                val r = open(lastIdx)
                val want = newSize - lastIdx * volumeBytes
                if (r.length() > want) r.setLength(want)
            }
        } catch (e: IOException) {
            throw SevenZipException("Couldn't resize the archive: ${e.message}")
        }
    }

    fun close() { raf?.close(); raf = null; openIndex = -1 }

    fun deleteAll() { close(); created.toList().forEach { volumeFile(it).delete() }; created.clear() }
}
