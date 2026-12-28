package com.filex.app.core.pdf

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** A PDF that's open in Android's renderer. Closing it closes the file as well. */
class OpenPdf internal constructor(private val fd: ParcelFileDescriptor, val pdf: PdfRenderer) : AutoCloseable {
    override fun close() { try { pdf.close() } finally { runCatching { fd.close() } } }
}

/**
 * The one way filex opens a PDF in Android's renderer.
 *
 * Android 8 needs care: its renderer never forgets the first PDF it couldn't open. From then on every PDF fails, even
 * those that are open already, until the app is started again. So there a file is looked at first, and what isn't in
 * order is only shown to it as a copy that is.
 */
object PdfOpen {
    private val forgetful = Build.VERSION.SDK_INT >= 28
    /** It happened after all: said as it is, instead of blaming every file that comes after. */
    @Volatile private var stuck = false
    private const val STUCK = "Android 8 shows no more PDFs after one it couldn't read. Close filex completely and open it again."

    /** What to tell about [e], a PDF that wasn't opened; [otherwise] when there's nothing particular to say. */
    fun reason(e: Throwable, otherwise: String) = if (e.message == STUCK) STUCK else otherwise

    /** Throws a SecurityException for a PDF with a password, another exception for one that can't be read. */
    fun open(file: File): OpenPdf {
        if (!forgetful && stuck) throw IOException(STUCK)
        val copy = if (forgetful || isWhole(file)) null else mended(file)
        // An open file can be read to its end, also when it's been deleted meanwhile: nobody else has to think of the copy.
        val fd = try { ParcelFileDescriptor.open(copy ?: file, ParcelFileDescriptor.MODE_READ_ONLY) } finally { copy?.delete() }
        return try {
            OpenPdf(fd, PdfRenderer(fd))
        } catch (e: Throwable) {
            runCatching { fd.close() }
            // Out of memory says nothing about the PDF, nor about the next one.
            if (!forgetful && e !is OutOfMemoryError) stuck = true
            throw e
        }
    }

    /** What the PDF library makes of [file]: it finds its way through damaged ones, and what it writes is in order. */
    private fun mended(file: File): File {
        val copy = File(System.getProperty("java.io.tmpdir") ?: throw IOException("No temporary folder"), "filex_open_${System.nanoTime()}.pdf")
        try {
            PdfTools.load(file).use { d ->
                if (d.numberOfPages == 0) throw IOException("it has no pages")
                d.isAllSecurityToBeRemoved = true
                d.save(copy)
            }
            return copy
        } catch (e: Throwable) {
            copy.delete()
            throw if (e is PdfTools.WrongPassword) SecurityException("it's protected with a password", e) else e
        }
    }

    /**
     * Whether [file] is a PDF that ends the way it should: its last table is where the file says, leads to a catalogue
     * and mentions no password. Only a few small pieces of it are read. False when in doubt.
     */
    internal fun isWhole(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val size = f.length()
            fun piece(at: Long, n: Int): String {
                val b = ByteArray(minOf(n.toLong(), size - at).coerceAtLeast(0).toInt())
                f.seek(at); f.readFully(b)
                return String(b, Charsets.ISO_8859_1)
            }
            if (!piece(0, 8).startsWith("%PDF-")) return false
            val table = Regex("""startxref\s+(\d{1,18})""").findAll(piece(maxOf(0, size - 2048), 2048)).lastOrNull()?.groupValues?.get(1)?.toLong() ?: return false
            if (table !in 8 until size) return false
            val start = piece(table, 4096)
            val about = if (!start.startsWith("xref")) {
                // The table is an object of its own: "12 0 obj << /Type /XRef … >> stream".
                if (!Regex("""\d+\s+\d+\s+obj\s*<<""").matchesAt(start, 0)) return false
                start.substringBefore("stream", "").takeIf { "/XRef" in it } ?: return false
            } else {
                // Lines of 20 characters in one or more parts, and what they're about after the last of them.
                var at = table + 4
                while (true) {
                    val line = piece(at, 64)
                    val text = line.trimStart()
                    if (text.startsWith("trailer")) break
                    val part = Regex("""(\d{1,10})\s+(\d{1,10})[ \t]*(\r\n|\n|\r)""").matchAt(text, 0) ?: return false
                    at += line.length - text.length + part.value.length + part.groupValues[2].toLong() * 20
                    if (at >= size) return false
                }
                piece(at, 4096).substringBefore("startxref")
            }
            "/Root" in about && "/Encrypt" !in about
        }
    }.getOrDefault(false)
}
