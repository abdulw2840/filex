package com.filex.app.core.text

import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.PathUtils
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Loading/saving text through any [FileSystem] backend (local, root). */
object TextFiles {
    const val MAX_BYTES = 10L * 1024 * 1024

    data class Loaded(val text: String, val charset: Charset, val bom: ByteArray?)

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF16LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF16BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    private fun ByteArray.startsWith(p: ByteArray) = size >= p.size && p.indices.all { this[it] == p[it] }

    fun read(fs: FileSystem, path: String): Loaded {
        val st = fs.stat(path) ?: throw FsException("File not found")
        if (st.size > MAX_BYTES) throw FsException("File is too large for the editor (max 10 MB)")
        val bytes = fs.openRead(path).use { it.readBytes() }
        return decode(bytes)
    }

    fun decode(bytes: ByteArray): Loaded {
        for ((bom, cs) in listOf(UTF8_BOM to Charsets.UTF_8, UTF16LE_BOM to Charsets.UTF_16LE, UTF16BE_BOM to Charsets.UTF_16BE)) {
            if (bytes.startsWith(bom)) return Loaded(String(bytes, bom.size, bytes.size - bom.size, cs), cs, bom)
        }
        return try {
            val text = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
            Loaded(text, Charsets.UTF_8, null)
        } catch (e: CharacterCodingException) {
            val cs = Charset.forName("windows-1252")
            Loaded(String(bytes, cs), cs, null)
        }
    }

    /** Cheap sniff for unknown extensions: no NUL bytes in the first 4 KB. */
    fun looksLikeText(fs: FileSystem, path: String): Boolean = runCatching {
        val buf = ByteArray(4096)
        val n = fs.openRead(path).use { it.read(buf) }
        if (n <= 0) return true
        if (buf.startsWith(UTF16LE_BOM) || buf.startsWith(UTF16BE_BOM)) return true
        (0 until n).none { buf[it] == 0.toByte() }
    }.getOrDefault(false)

    /** Writes to a temp file next to [path], then swaps it in, so a failed save never truncates the original. */
    fun write(fs: FileSystem, path: String, text: String, charset: Charset = Charsets.UTF_8, bom: ByteArray? = null) {
        val dir = PathUtils.parent(path) ?: throw FsException("Invalid path")
        val tmp = PathUtils.join(dir, ".${PathUtils.name(path)}.filex-save")
        fs.openWrite(tmp).use { out ->
            bom?.let { out.write(it) }
            out.write(text.toByteArray(charset))
        }
        if (fs.exists(path)) fs.deleteSingle(path)
        if (!fs.rename(tmp, path)) {
            fs.openRead(tmp).use { input -> fs.openWrite(path).use { input.copyTo(it) } }
            runCatching { fs.deleteSingle(tmp) }
        }
    }
}
