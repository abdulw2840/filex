package com.filex.app.core.pdf

import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.filex.app.core.ops.TaskContext
import java.io.File

/** PDF operations on pdfbox-android. All blocking; run inside a task. */
object PdfTools {

    enum class Tool(val title: String, val subtitle: String, val multi: Boolean, val images: Boolean = false) {
        MERGE("Merge", "Join PDFs in order", true),
        EXTRACT("Extract pages", "Copy chosen pages to a new PDF", false),
        SPLIT("Split", "One PDF per N pages", false),
        DELETE("Delete pages", "Remove chosen pages", false),
        ROTATE("Rotate", "Turn pages 90° / 180°", false),
        PROTECT("Protect", "Add a password (AES-256)", false),
        UNLOCK("Unlock", "Remove the password", false),
        IMAGES("Images → PDF", "One image per page", true, images = true),
    }

    class WrongPassword : Exception("Wrong or missing password")

    private fun load(file: File, password: String? = null): PDDocument = try {
        if (password.isNullOrEmpty()) PDDocument.load(file) else PDDocument.load(file, password)
    } catch (e: InvalidPasswordException) {
        throw WrongPassword()
    }

    fun pageCount(file: File, password: String? = null): Int = load(file, password).use { it.numberOfPages }

    /**
     * "1-3, 5, 8-" -> [0,1,2,4,7,8,…] (0-based, in order, de-duplicated). Empty spec = all pages.
     */
    fun parsePages(spec: String, count: Int): List<Int> {
        if (spec.isBlank()) return (0 until count).toList()
        val out = LinkedHashSet<Int>()
        for (raw in spec.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val (a, b) = if ('-' in part) {
                val s = part.substringBefore('-').trim()
                val e = part.substringAfter('-').trim()
                (s.toIntOrNull() ?: 1) to (e.toIntOrNull() ?: count)
            } else {
                val n = part.toIntOrNull() ?: throw IllegalArgumentException("Bad page \"$part\"")
                n to n
            }
            if (a < 1 || b > count || a > b) throw IllegalArgumentException("Pages must be between 1 and $count")
            for (p in a..b) out += p - 1
        }
        if (out.isEmpty()) throw IllegalArgumentException("No pages selected")
        return out.toList()
    }

    fun merge(inputs: List<File>, out: File, task: TaskContext) {
        task.setTotals(inputs.size + 1, 0)
        val merger = PDFMergerUtility()
        inputs.forEach { merger.addSource(it); task.step(it.name) }
        merger.destinationFileName = out.path
        task.status("Writing ${out.name}")
        merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
        task.step(out.name)
    }

    fun extract(input: File, pages: List<Int>, out: File, task: TaskContext, password: String? = null) {
        load(input, password).use { src ->
            src.isAllSecurityToBeRemoved = true
            PDDocument().use { dst ->
                task.setTotals(pages.size, 0)
                pages.forEach { i -> dst.importPage(src.getPage(i)); task.step("Page ${i + 1}") }
                dst.save(out)
            }
        }
    }

    fun delete(input: File, pages: List<Int>, out: File, task: TaskContext, password: String? = null) {
        load(input, password).use { src ->
            val keep = (0 until src.numberOfPages).filter { it !in pages.toSet() }
            if (keep.isEmpty()) throw IllegalArgumentException("Can't delete every page")
            extract(input, keep, out, task, password)
        }
    }

    fun split(input: File, every: Int, outDir: File, task: TaskContext, password: String? = null): List<File> {
        val outs = ArrayList<File>()
        load(input, password).use { src ->
            src.isAllSecurityToBeRemoved = true
            val n = src.numberOfPages
            val chunks = (0 until n).chunked(every.coerceAtLeast(1))
            task.setTotals(chunks.size, 0)
            chunks.forEachIndexed { idx, chunk ->
                val f = unique(outDir, "${input.nameWithoutExtension}_part${idx + 1}.pdf")
                PDDocument().use { dst -> chunk.forEach { dst.importPage(src.getPage(it)) }; dst.save(f) }
                outs += f
                task.step(f.name)
            }
        }
        return outs
    }

    fun rotate(input: File, pages: List<Int>, degrees: Int, out: File, task: TaskContext, password: String? = null) {
        load(input, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            task.setTotals(pages.size, 0)
            pages.forEach { i ->
                val p = doc.getPage(i)
                p.rotation = ((p.rotation + degrees) % 360 + 360) % 360
                task.step("Page ${i + 1}")
            }
            doc.save(out)
        }
    }

    fun protect(input: File, password: String, out: File, task: TaskContext) {
        task.setTotals(1, 0)
        load(input).use { doc ->
            val policy = StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 256 }
            doc.protect(policy)
            doc.save(out)
        }
        task.step(out.name)
    }

    fun unlock(input: File, password: String, out: File, task: TaskContext) {
        task.setTotals(1, 0)
        load(input, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
        }
        task.step(out.name)
    }

    fun imagesToPdf(images: List<File>, out: File, task: TaskContext) {
        task.setTotals(images.size, 0)
        PDDocument().use { doc ->
            for (img in images) {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(img.path, opts)
                // Keep memory sane on huge photos: downsample to <= ~3000 px.
                var sample = 1
                while (opts.outWidth / sample > 3000 || opts.outHeight / sample > 3000) sample *= 2
                val bmp = BitmapFactory.decodeFile(img.path, BitmapFactory.Options().apply { inSampleSize = sample })
                if (bmp == null) { task.warn("${img.name}: not an image"); continue }
                try {
                    val page = PDPage(PDRectangle(bmp.width.toFloat(), bmp.height.toFloat()))
                    doc.addPage(page)
                    val x = JPEGFactory.createFromImage(doc, bmp, 0.9f)
                    PDPageContentStream(doc, page).use { cs -> cs.drawImage(x, 0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()) }
                } finally {
                    bmp.recycle()
                }
                task.step(img.name)
            }
            if (doc.numberOfPages == 0) throw IllegalArgumentException("No readable images")
            doc.save(out)
        }
    }

    fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        while (f.exists()) f = File(dir, "$base (${i++})${if (ext.isNotEmpty()) ".$ext" else ""}")
        return f
    }
}
