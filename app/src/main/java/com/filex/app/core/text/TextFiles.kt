package com.filex.app.core.text

import com.filex.app.core.fs.wholeOrNothing
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.PathUtils
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Loading/saving text through any [FileSystem] backend (local, root). */
object TextFiles {
    data class Loaded(val text: String, val charset: Charset, val bom: ByteArray?, val guessed: Boolean = false)

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF16LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF16BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    private fun ByteArray.startsWith(p: ByteArray) = size >= p.size && p.indices.all { this[it] == p[it] }

    fun read(fs: FileSystem, path: String): Loaded {
        val st = fs.stat(path) ?: throw FsException("File not found")
        // No fixed size limit: only refuse what can't fit in memory (bytes + UTF-16 text + editor copy ≈ 5× size).
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        if (st.size * 5 > free) {
            throw FsException("This file (${com.filex.app.util.Format.size(st.size)}) is larger than the memory available to open it as text (~${com.filex.app.util.Format.size(free / 5)})")
        }
        return try {
            decode(fs.openRead(path).use { it.readBytes() })
        } catch (e: OutOfMemoryError) {
            throw FsException("This file is too big to open here (not enough memory)")
        }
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
            // windows-1252 has five bytes without a letter. A file that uses one is really in another encoding (Chinese,
            // Japanese, Cyrillic…): read byte for byte, so saving gives back exactly what wasn't touched. Those bytes used
            // to be replaced for good.
            val cs = Charset.forName("windows-1252")
            val text = String(bytes, cs)
            if ('\uFFFD' !in text && text.toByteArray(cs).contentEquals(bytes)) Loaded(text, cs, null, guessed = true)
            else Loaded(String(bytes, Charsets.ISO_8859_1), Charsets.ISO_8859_1, null, guessed = true)
        }
    }

    /** Cheap sniff for unknown extensions: no NUL bytes in the first 4 KB. */
    fun looksLikeText(fs: FileSystem, path: String): Boolean = runCatching {
        val buf = ByteArray(4096)
        val n = fs.openRead(path).use { it.read(buf) }
        if (n <= 0) return true
        if (buf.startsWith(UTF16LE_BOM) || buf.startsWith(UTF16BE_BOM)) return true
        // Binary files (PDFs, images, executables…) have NULs or lots of control bytes early on.
        var control = 0
        for (i in 0 until n) {
            val c = buf[i].toInt() and 0xFF
            if (c == 0) return false
            if (c < 0x20 && c != 9 && c != 10 && c != 13 && c != 12 && c != 27) control++
        }
        if (control * 100 > n) return false
        // Must decode mostly cleanly as UTF-8 (or be plain ASCII / Latin-1 text with few high bytes).
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        val cut = (n downTo maxOf(0, n - 4)).firstOrNull { it == n || (buf[it].toInt() and 0xC0) != 0x80 } ?: n
        if (runCatching { decoder.decode(java.nio.ByteBuffer.wrap(buf, 0, cut)) }.isSuccess) return true
        (0 until n).count { (buf[it].toInt() and 0x80) != 0 } * 20 < n
    }.getOrDefault(false)

    /**
     * Writes to a temp file next to [path], then swaps it in, so a failed save never truncates the original. Returns what
     * didn't quite work (its owner or permissions), or null.
     */
    fun write(fs: FileSystem, path: String, text: String, charset: Charset = Charsets.UTF_8, bom: ByteArray? = null): String? {
        // Saving through a link edits the file it points to (swapping would turn the link into a plain file).
        val target = if (fs.stat(path)?.isSymlink == true) {
            val real = runCatching { java.io.File(path).canonicalPath }.getOrDefault(path)
            // Can't be resolved here (a root-only link): replacing it would turn the link into a plain file.
            if (real == path) throw FsException("This file is a link filex can't follow here, so it wasn't saved. Open the file it points to instead.")
            real
        } else path
        // Settings of the running system, not files: they take what's written to them, and nothing can be made beside them.
        if (listOf("/sys/", "/proc/", "/dev/", "/config/").any { target.startsWith(it) }) {
            fs.openWrite(target).use { out -> out.wholeOrNothing { out.write(text.toByteArray(charset)) } }
            return null
        }
        val dir = PathUtils.parent(target) ?: throw FsException("Invalid path")
        val tmp = PathUtils.join(dir, com.filex.app.util.FileNames.temp(PathUtils.name(target), "filex-save"))
        var written = false
        try {
            fs.openWrite(tmp).use { out -> out.wholeOrNothing {
                bom?.let { out.write(it) }
                out.write(text.toByteArray(charset))
                out.flush()
                // On the disk before the swap: otherwise a crash right after saving can leave an empty file.
                (out as? java.io.FileOutputStream)?.let { runCatching { it.fd.sync() } }
            } }
            written = true
        } catch (e: OutOfMemoryError) {
            throw FsException("Not enough memory to save this file")
        } finally {
            // A failed write leaves no half-written ".filex-save" file behind.
            if (!written) runCatching { fs.deleteSingle(tmp) }
        }
        // The original used to be deleted first: a crash or failed rename in between lost the file.
        var warning: String? = null
        val replaced = try {
            com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
            fs.replace(tmp, target)
        } finally {
            com.filex.app.core.fs.RootFileSystem.replaceWarning.get()?.let { w ->
                warning = w
                com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
            }
        }
        if (!replaced) {
            // Last resort: write over the original. The complete new text stays in tmp if this fails.
            fs.openRead(tmp).use { input -> fs.openWrite(target).use { out -> out.wholeOrNothing { input.copyTo(out) } } }
            runCatching { fs.deleteSingle(tmp) }
        }
        return warning
    }
}
