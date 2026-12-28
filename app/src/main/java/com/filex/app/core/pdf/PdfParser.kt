package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBufferedFileInputStream
import com.tom_roush.pdfbox.io.RandomAccessRead
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException

/**
 * PDFBox's parser, but it can read a number that runs into the next word. Some programs write "20184endobj", and the
 * "e" was taken for a power of ten: such a PDF opened fine and then couldn't be saved.
 */
internal class PdfParser private constructor(from: RandomAccessRead, password: String, memory: ScratchFile) : PDFParser(from, password, null, null, memory) {
    override fun parseDirObject(): COSBase? {
        val at = source.position
        return try { super.parseDirObject() } catch (e: IOException) { number(at) ?: throw e }
    }

    /** The number at [at] when "endobj" or "endstream" follows right behind it. */
    private fun number(at: Long): COSNumber? {
        source.seek(at)
        var c = source.read()
        while (c >= 0 && Character.isWhitespace(c)) c = source.read()
        val digits = StringBuilder()
        while (c >= 0 && c.toChar() in "0123456789+-.") { digits.append(c.toChar()); c = source.read() }
        if (digits.isEmpty() || c != 'e'.code || source.read() != 'n'.code || source.read() != 'd'.code) return null
        source.rewind(3)
        return COSNumber.get(digits.toString())
    }

    companion object {
        /** Opens [file] as PDFBox does, big ones partly in a temporary file. */
        fun load(file: File, password: String): PDDocument {
            val memory = ScratchFile(MemoryUsageSetting.setupMixed(64L shl 20))
            var from: RandomAccessBufferedFileInputStream? = null
            try {
                from = RandomAccessBufferedFileInputStream(file)
                val p = PdfParser(from, password, memory)
                p.parse()
                return p.getPDDocument()
            } catch (e: Throwable) {
                runCatching { from?.close() }
                runCatching { memory.close() }
                throw e
            }
        }
    }
}
