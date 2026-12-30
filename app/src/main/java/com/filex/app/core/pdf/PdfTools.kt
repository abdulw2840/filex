package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import com.filex.app.core.ops.TaskContext
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The tool catalogue (same set as the old app's PDF workshop). */
enum class PdfTool(val title: String, val subtitle: String, val suffix: String, val category: String) {
    MERGE("Merge PDFs", "Combine several PDFs in order", "merged", "Edit"),
    SPLIT("Split PDF", "Pick page ranges or split every N pages", "split", "Edit"),
    ORGANIZE("Organize pages", "Reorder, rotate and delete pages", "edited", "Edit"),
    SIGN("Sign PDF", "Draw a signature and stamp it on a page", "signed", "Edit"),
    WATERMARK("Watermark", "Text or image stamp with live preview", "watermarked", "Edit"),
    PAGE_NUMBERS("Page numbers", "Add a page counter to every page", "numbered", "Edit"),
    COMPRESS("Compress PDF", "Smaller files, text kept", "compressed", "Optimize"),
    GRAYSCALE("Grayscale", "Convert pages to black & white", "grayscale", "Optimize"),
    PROTECT("Protect", "Encrypt with a password (AES-256)", "protected", "Secure"),
    UNLOCK("Unlock", "Remove the password", "unlocked", "Secure"),
    METADATA("Metadata & repair", "Edit title / author or re-save to repair", "repaired", "Secure"),
    PDF_TO_IMAGES("PDF → images", "Export pages as PNG or JPG (folder or ZIP)", "pages", "Convert"),
    IMAGES_TO_PDF("Images → PDF", "One image per page", "images", "Convert"),
    PDF_TO_TEXT("PDF → text", "Extract all text to a .txt", "text", "Convert"),
    EXTRACT_IMAGES("Extract images", "Save every picture inside as a file", "images", "Convert"),
    PAGES_PER_SHEET("Pages per sheet", "Put 2 or 4 pages on one sheet", "per_sheet", "Edit"),
    INSERT_PAGES("Insert pages", "Blank pages or pages from another PDF", "inserted", "Edit"),
    PAGE_SIZE("Page size & margins", "Crop margins or fit to A4 / Letter", "resized", "Edit"),
    HEADER_FOOTER("Headers & footers", "Text at the top and bottom of pages", "headers", "Edit"),
    ANNOTATE("Annotate", "Draw, highlight and write on pages", "annotated", "Edit"),
    FILL_FORM("Fill form", "Type into a PDF form's fields", "filled", "Edit"),
    BOOKMARKS("Bookmarks", "Add, rename or remove the contents list", "bookmarked", "Edit"),
    REDACT("Redact", "Black out words or areas for good", "redacted", "Secure"),
    COMPARE("Compare", "Find text differences between two PDFs", "compared", "Convert"),
    TEXT_TO_PDF("Text → PDF", "A text or Markdown file as a PDF", "", "Convert"),
    ;
    val multiInput get() = this == MERGE || this == IMAGES_TO_PDF || this == COMPARE
    val imageInput get() = this == IMAGES_TO_PDF
    /** Takes a text or Markdown file instead of a PDF. */
    val textInput get() = this == TEXT_TO_PDF
    val pdfInput get() = !imageInput && !textInput
    /** Writes several files into a folder instead of one named file. */
    val folderOutput get() = this == PDF_TO_IMAGES || this == EXTRACT_IMAGES
    val outputExt get() = when (this) { PDF_TO_TEXT, COMPARE -> "txt"; PDF_TO_IMAGES, EXTRACT_IMAGES -> ""; else -> "pdf" }
}

enum class CompressPreset(val label: String, val dpi: Float, val quality: Int) {
    HIGH("High quality · 150 dpi", 150f, 82),
    BALANCED("Balanced · 110 dpi", 110f, 65),
    SMALL("Smallest · 72 dpi", 72f, 45),
}

enum class Anchor(val label: String, val nx: Float, val ny: Float) {
    BOTTOM_RIGHT("Bottom right", 0.8f, 0.92f), BOTTOM_CENTER("Bottom centre", 0.5f, 0.92f), BOTTOM_LEFT("Bottom left", 0.2f, 0.92f),
    TOP_RIGHT("Top right", 0.8f, 0.06f), TOP_CENTER("Top centre", 0.5f, 0.06f), TOP_LEFT("Top left", 0.2f, 0.06f), CENTER("Centre", 0.5f, 0.5f),
}

data class WatermarkSpec(
    val text: String = "CONFIDENTIAL",
    val image: File? = null,
    /** Position of the stamp centre, 0..1 from the top-left of the page. */
    val nx: Float = 0.5f, val ny: Float = 0.5f,
    val scale: Float = 1f, val rotation: Float = -45f, val opacity: Float = 0.3f,
    val color: Int = 0xFF000000.toInt(), val tiled: Boolean = false, val pages: String = "",
)

/** Everything a single run needs. The UI builds one of these; [PdfTools.run] executes it. */
sealed interface PdfJob {
    /** Password of the (first) input if it's encrypted. */
    val password: String?

    data class Merge(val inputs: List<File>, val out: File, override val password: String? = null) : PdfJob
    data class Extract(val input: File, val pages: String, val out: File, override val password: String?) : PdfJob
    data class SplitEvery(val input: File, val every: Int, val outDir: File, val baseName: String, override val password: String?) : PdfJob
    /** [order] 0-based original indices in their new order; [rotations] extra degrees per original index. */
    data class Organize(val input: File, val order: List<Int>, val rotations: Map<Int, Int>, val out: File, override val password: String?) : PdfJob
    data class Sign(val input: File, val signature: Bitmap, val page: Int, val anchor: Anchor, val scale: Float, val out: File, override val password: String?) : PdfJob
    data class Watermark(val input: File, val spec: WatermarkSpec, val out: File, override val password: String?) : PdfJob
    data class PageNumbers(val input: File, val format: String, val anchor: Anchor, val fontSize: Float, val skipFirst: Boolean, val out: File, override val password: String?) : PdfJob
    /** Every picture inside, saved as files in a new folder (JPEG pictures exactly as stored, others as PNG). */
    data class ExtractImages(val input: File, val outDir: File, val baseName: String, override val password: String?) : PdfJob
    /** [perSheet] (2 or 4) pages shrunk onto each sheet, in reading order. */
    data class PagesPerSheet(val input: File, val perSheet: Int, val out: File, override val password: String?) : PdfJob
    /** Compress that keeps the text: only the pictures inside are made smaller. */
    data class SmartCompress(val input: File, val preset: CompressPreset, val out: File, override val password: String?) : PdfJob
    data class Rasterize(val input: File, val preset: CompressPreset, val grayscale: Boolean, val out: File, override val password: String?) : PdfJob
    data class Protect(val input: File, val newPassword: String, val ownerPassword: String, val allowPrint: Boolean, val allowCopy: Boolean, val allowEdit: Boolean, val out: File, override val password: String?) : PdfJob
    data class Unlock(val input: File, val out: File, override val password: String?) : PdfJob
    data class Metadata(val input: File, val title: String, val author: String, val subject: String, val keywords: String, val out: File, override val password: String?) : PdfJob
    data class ToImages(val input: File, val dpi: Int, val jpeg: Boolean, val zip: Boolean, val pages: String, val outDir: File, val baseName: String, override val password: String?) : PdfJob
    data class FromImages(val images: List<File>, val pageSize: String, val margin: Int, val out: File, override val password: String? = null) : PdfJob
    data class ToText(val input: File, val out: File, override val password: String?) : PdfJob
}

data class PdfInfo(val pages: Int, val encrypted: Boolean, val title: String, val author: String, val subject: String, val keywords: String)

/** PDF engine on pdfbox-android + the platform PdfRenderer. All functions block; run them inside a task. */
object PdfTools {

    class WrongPassword : Exception("This PDF is password-protected: enter the correct password")

    fun load(file: File, password: String? = null): PDDocument = try {
        PdfParser.load(file, password.orEmpty())
    } catch (e: InvalidPasswordException) {
        throw WrongPassword()
    } catch (e: java.io.IOException) {
        // The library hands on the inner workings of the encryption, word for word.
        throw if (e.cause is java.security.GeneralSecurityException) java.io.IOException("The protection of this PDF is damaged, or of a kind filex can't read", e) else e
    }

    fun inspect(file: File, password: String? = null): PdfInfo = load(file, password).use { d ->
        if (d.numberOfPages == 0) throw IllegalArgumentException("This PDF has no pages")
        val i = d.documentInformation
        PdfInfo(d.numberOfPages, d.isEncrypted, i.title.orEmpty(), i.author.orEmpty(), i.subject.orEmpty(), i.keywords.orEmpty())
    }

    /** "1-3, 5, 8-" -> [0,1,2,4,7,8,…] (0-based, in order, de-duplicated). Empty spec = all pages. */
    fun parsePages(spec: String, count: Int): List<Int> {
        if (spec.isBlank()) return (0 until count).toList()
        val out = LinkedHashSet<Int>()
        for (raw in spec.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val (a, b) = if ('-' in part) {
                val s = part.substringBefore('-').trim()
                val e = part.substringAfter('-').trim()
                val a = if (s.isEmpty()) 1 else s.toIntOrNull() ?: throw IllegalArgumentException("Bad page \"$part\"")
                val b = if (e.isEmpty()) count else e.toIntOrNull() ?: throw IllegalArgumentException("Bad page \"$part\"")
                a to b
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

    /** Runs [job]; returns the files it created. */
    /**
     * Runs a job. Cancel works mid-job (the caller runs this interruptibly and every page checks), and a job
     * that fails or is cancelled leaves no half-written output file behind.
     */
    fun run(job: PdfJob, task: TaskContext): List<File> {
        val existing = splitOutputs(job)
        // Single-file outputs are written beside the target and swapped in only on success, so an existing
        // file survives a failed or cancelled run.
        val finalOut = outputOf(job)
        val tmp = finalOut?.let { File(it.absoluteFile.parentFile, com.filex.app.util.FileNames.temp(it.name, "filex_tmp")) }
        val effective = if (finalOut != null && tmp != null) withOut(job, tmp) else job
        // These come out about as big as all that goes in: said now, not after minutes of work.
        val much = when (job) { is LiveJob -> if (job.output.shrink == null) job.files.values.sumOf { it.length() } else 0L; is PdfJob.Merge -> job.inputs.sumOf { it.length() }; else -> 0L }
        val free = finalOut?.absoluteFile?.parentFile?.usableSpace ?: 0L
        if (much > 0 && free > 0 && much > free - com.filex.app.core.fs.SpaceGuard.RESERVE) {
            throw com.filex.app.core.fs.FsException("Not enough space: this needs about ${com.filex.app.util.Format.size(much)} and only ${com.filex.app.util.Format.size(free)} is free. Free some space and try again.")
        }
        return try {
            val res = runJob(effective, task)
            if (res.isEmpty()) throw IllegalStateException("Nothing was made from this PDF")
            sayUnprotected(job, res, task)
            if (finalOut != null && tmp != null) {
                swapIn(tmp, finalOut)
                res.map { if (it == tmp) finalOut else it }
            } else res
        } catch (e: Throwable) {
            tmp?.delete()
            // Folder outputs: remove only the files this run created.
            splitOutputs(job)?.let { now -> (now - (existing ?: emptySet())).forEach { it.deleteRecursively() } }
            throw inWords(e)
        }
    }

    /** What the PDF library says about a damaged file means nothing to most people: the plain reason goes first. */
    private fun inWords(e: Throwable): Throwable {
        val from = e.stackTrace.firstOrNull()?.className.orEmpty()
        return if (e is java.io.IOException && from.startsWith("com.tom_roush.") && !from.startsWith("com.tom_roush.pdfbox.io.")) java.io.IOException("The PDF is damaged inside and can't be read to the end (${e.message})", e) else e
    }

    /** Working on a protected PDF makes one anybody can open: said, since nothing else shows it. */
    private fun sayUnprotected(job: PdfJob, made: List<File>, task: TaskContext) {
        if (job is PdfJob.Unlock || job is PdfJob.Protect) return
        val input = inputOf(job) ?: return
        val pdf = made.firstOrNull { it.isFile && !it.name.endsWith(".txt") && !it.name.endsWith(".zip") } ?: return
        if (isProtected(input) && !isProtected(pdf)) task.warn("The original is password-protected, this copy isn't. Use Protect to lock it.")
    }

    private fun inputOf(job: PdfJob): File? = when (job) {
        is PdfJob.Merge -> job.inputs.firstOrNull(); is PdfJob.Extract -> job.input; is PdfJob.SplitEvery -> job.input
        is PdfJob.Organize -> job.input; is PdfJob.Sign -> job.input; is PdfJob.Watermark -> job.input; is PdfJob.PageNumbers -> job.input
        is PdfJob.Rasterize -> job.input; is PdfJob.SmartCompress -> job.input; is PdfJob.PagesPerSheet -> job.input
        else -> PdfEdits.inputOf(job)
    }

    /** Has an /Encrypt entry. Read from the raw file, so no password is needed. */
    private fun isProtected(f: File): Boolean = runCatching {
        val key = "/Encrypt".toByteArray()
        f.inputStream().buffered(1 shl 16).use { i ->
            var at = 0
            while (true) {
                val b = i.read()
                if (b < 0) return false
                if (at == key.size) {
                    // Not "/EncryptMetadata".
                    if (!(b.toChar().isLetterOrDigit())) return true
                    at = 0
                }
                at = if (b == key[at].toInt()) at + 1 else if (b == key[0].toInt()) 1 else 0
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }.getOrDefault(false)

    private fun withOut(job: PdfJob, out: File): PdfJob = when (job) {
        is PdfJob.Merge -> job.copy(out = out); is PdfJob.Extract -> job.copy(out = out); is PdfJob.Organize -> job.copy(out = out)
        is PdfJob.Sign -> job.copy(out = out); is PdfJob.Watermark -> job.copy(out = out); is PdfJob.PageNumbers -> job.copy(out = out)
        is PdfJob.Rasterize -> job.copy(out = out); is PdfJob.Protect -> job.copy(out = out); is PdfJob.Unlock -> job.copy(out = out)
        is PdfJob.SmartCompress -> job.copy(out = out)
        is PdfJob.PagesPerSheet -> job.copy(out = out)
        is PdfJob.Metadata -> job.copy(out = out); is PdfJob.FromImages -> job.copy(out = out); is PdfJob.ToText -> job.copy(out = out)
        else -> PdfEdits.withOut(job, out)
    }

    private fun swapIn(tmp: File, dest: File) {
        try {
            java.nio.file.Files.move(tmp.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            if (!tmp.renameTo(dest)) {
                // Last resort: copy over the target (it already exists, so it is never left missing).
                tmp.inputStream().use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                tmp.delete()
            }
        }
    }

    private fun outputOf(job: PdfJob): File? = when (job) {
        is PdfJob.Merge -> job.out; is PdfJob.Extract -> job.out; is PdfJob.Organize -> job.out; is PdfJob.Sign -> job.out
        is PdfJob.Watermark -> job.out; is PdfJob.PageNumbers -> job.out; is PdfJob.Rasterize -> job.out; is PdfJob.Protect -> job.out
        is PdfJob.Unlock -> job.out; is PdfJob.Metadata -> job.out; is PdfJob.FromImages -> job.out; is PdfJob.ToText -> job.out
        is PdfJob.SmartCompress -> job.out
        is PdfJob.PagesPerSheet -> job.out
        else -> PdfEdits.outputOf(job)
    }

    private fun splitOutputs(job: PdfJob): Set<File>? = when (job) {
        is PdfJob.SplitEvery -> job.outDir.listFiles()?.toSet()
        is PdfJob.ToImages -> job.outDir.listFiles()?.toSet()
        is PdfJob.ExtractImages -> job.outDir.listFiles()?.toSet()
        else -> null
    }

    /** A page done: also where a cancel takes effect. */
    private fun TaskContext.tick(name: String) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        step(name)
    }

    private fun runJob(job: PdfJob, task: TaskContext): List<File> = when (job) {
        is PdfJob.Merge -> listOf(merge(job, task))
        is PdfJob.Extract -> listOf(extract(job, task))
        is PdfJob.SplitEvery -> splitEvery(job, task)
        is PdfJob.Organize -> listOf(organize(job, task))
        is PdfJob.Sign -> listOf(sign(job, task))
        is PdfJob.Watermark -> listOf(watermark(job, task))
        is PdfJob.PageNumbers -> listOf(pageNumbers(job, task))
        is PdfJob.Rasterize -> listOf(rasterize(job, task)).also {
            val before = job.input.length(); val after = job.out.length()
            if (!job.grayscale && after >= before) task.warn("Result isn't smaller than the original (${com.filex.app.util.Format.size(before)} → ${com.filex.app.util.Format.size(after)}); try a smaller preset")
        }
        is PdfJob.SmartCompress -> listOf(smartCompress(job, task))
        is PdfJob.ExtractImages -> extractImages(job, task)
        is PdfJob.PagesPerSheet -> listOf(pagesPerSheet(job, task))
        is InsertPagesJob, is PageSizeJob, is HeaderFooterJob, is TextToPdfJob, is CompareJob, is BookmarksJob,
        is FillFormJob, is RedactJob, is AnnotateJob -> PdfEdits.run(job, task)
        is LiveJob -> listOf(LiveExport.run(job, task))
        is PdfJob.Protect -> listOf(protect(job, task))
        is PdfJob.Unlock -> listOf(simpleResave(job.input, job.password, job.out, task) { it.isAllSecurityToBeRemoved = true })
        is PdfJob.Metadata -> listOf(simpleResave(job.input, job.password, job.out, task) { d ->
            // Saving would silently drop the password protection: refuse instead.
            if (d.isEncrypted) throw IllegalArgumentException("This PDF is password-protected. Unlock it first, then edit its info")
            val i = d.documentInformation
            i.title = job.title.ifBlank { null }; i.author = job.author.ifBlank { null }
            i.subject = job.subject.ifBlank { null }; i.keywords = job.keywords.ifBlank { null }
            d.documentInformation = i
        })
        is PdfJob.ToImages -> toImages(job, task)
        is PdfJob.FromImages -> listOf(fromImages(job, task))
        is PdfJob.ToText -> listOf(toText(job, task))
    }

    // ---------------------------------------------------------------- edit

    private fun merge(j: PdfJob.Merge, task: TaskContext): File {
        if (j.inputs.size < 2) throw IllegalArgumentException("Choose at least 2 PDFs")
        task.setTotals(j.inputs.size + 1, 0)
        val merger = PDFMergerUtility()
        val temps = ArrayList<File>()
        try {
            j.inputs.forEachIndexed { i, f ->
                // The password given belongs to the first input: work from a decrypted copy of it.
                val src = if (i == 0 && !j.password.isNullOrEmpty()) decryptedCopySlow(f, j.password).also { if (it != f) temps += it } else f
                merger.addSource(src); task.tick(f.name)
            }
            merger.destinationFileName = j.out.path
            task.status("Writing ${j.out.name}")
            try {
                merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            } catch (e: InvalidPasswordException) {
                throw IllegalArgumentException("A PDF in the list is password-protected: unlock it first, then merge")
            }
        } finally {
            temps.forEach { it.delete() }
        }
        task.tick(j.out.name)
        return j.out
    }

    private fun extract(j: PdfJob.Extract, task: TaskContext): File = load(j.input, j.password).use { src ->
        src.isAllSecurityToBeRemoved = true
        val pages = parsePages(j.pages, src.numberOfPages)
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst ->
            task.setTotals(pages.size, 0)
            PdfShow.bake(src, answersOnly = true)
            PdfPages.bring(dst, src, pages) { i -> task.tick("Page ${i + 1}") }
            dst.save(j.out)
        }
        j.out
    }

    private fun splitEvery(j: PdfJob.SplitEvery, task: TaskContext): List<File> {
        val outs = ArrayList<File>()
        j.outDir.mkdirs()
        load(j.input, j.password).use { src ->
            src.isAllSecurityToBeRemoved = true
            PdfShow.bake(src, answersOnly = true)
            val chunks = (0 until src.numberOfPages).chunked(j.every.coerceAtLeast(1))
            task.setTotals(chunks.size, 0)
            chunks.forEachIndexed { idx, chunk ->
                val f = unique(j.outDir, "${j.baseName}_part${idx + 1}.pdf")
                PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst -> PdfPages.bring(dst, src, chunk); dst.save(f) }
                outs += f
                task.tick(f.name)
            }
        }
        return outs
    }

    /** In the file itself: its bookmarks, form and info stay, and pages taken out are really gone from it. */
    private fun organize(j: PdfJob.Organize, task: TaskContext): File = load(j.input, j.password).use { doc ->
        if (j.order.isEmpty()) throw IllegalArgumentException("At least one page must remain")
        doc.isAllSecurityToBeRemoved = true
        task.setTotals(j.order.size, 0)
        val all = doc.pages.toList()
        val pages = j.order.map { i ->
            val page = all.getOrNull(i) ?: throw IllegalArgumentException("Page ${i + 1} can't be read")
            val extra = j.rotations[i] ?: 0
            if (extra != 0) page.rotation = ((page.rotation + extra) % 360 + 360) % 360
            task.tick("Page ${i + 1}")
            page
        }
        PdfPages.arrange(doc, pages)
        doc.save(j.out)
        j.out
    }

    private fun sign(j: PdfJob.Sign, task: TaskContext): File = load(j.input, j.password).use { doc ->
        task.setTotals(1, 0)
        doc.isAllSecurityToBeRemoved = true
        val page = doc.getPage(j.page.coerceIn(0, (doc.numberOfPages - 1).coerceAtLeast(0)))
        // Placed on the page as it's shown, also when the page is turned.
        val g = PageGeometry(page)
        val box = PDRectangle(g.shownW, g.shownH)
        val img = LosslessFactory.createFromImage(doc, j.signature)
        val maxW = (box.width - 24f).coerceAtLeast(1f)
        val maxH = (box.height - 24f).coerceAtLeast(1f)
        var w = (box.width * 0.3f * j.scale).coerceAtLeast(60f).coerceAtMost(box.width * 0.9f).coerceAtMost(maxW)
        var h = w * j.signature.height / j.signature.width.coerceAtLeast(1)
        if (h > maxH) { w = w * maxH / h; h = maxH }
        val cx = box.lowerLeftX + box.width * j.anchor.nx
        val cy = box.lowerLeftY + box.height * (1f - j.anchor.ny)
        val x = clampIn(cx - w / 2, box.lowerLeftX + 12f, box.upperRightX - w - 12f)
        val y = clampIn(cy - h / 2, box.lowerLeftY + 12f, box.upperRightY - h - 12f)
        PdfShow.bakeUnder(doc, page) { b -> b.left * box.width < x + w && b.right * box.width > x && (1f - b.bottom) * box.height < y + h && (1f - b.top) * box.height > y }
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { it.transform(g.upright()); it.drawImage(img, x, y, w, h) }
        doc.save(j.out)
        task.tick(j.out.name)
        j.out
    }

    private fun watermark(j: PdfJob.Watermark, task: TaskContext): File = load(j.input, j.password).use { doc ->
        val s = j.spec
        if (s.image == null && s.text.isBlank()) throw IllegalArgumentException("Enter watermark text or pick an image")
        doc.isAllSecurityToBeRemoved = true
        val targets = parsePages(s.pages, doc.numberOfPages)
        task.setTotals(targets.size, 0)
        val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = s.opacity.coerceIn(0.05f, 1f) }
        val stamp: PDImageXObject? = s.image?.let { f ->
            val bmp = decodeSampled(f, 1600) ?: throw IllegalArgumentException("Can't read ${f.name}")
            LosslessFactory.createFromImage(doc, bmp).also { bmp.recycle() }
        }
        val textStamp: PDImageXObject? = if (stamp == null && !canEncode(s.text)) {
            val tb = textBitmap(s.text, s.color, 96f)
            LosslessFactory.createFromImage(doc, tb).also { tb.recycle() }
        } else null
        val font = PDType1Font.HELVETICA_BOLD
        for (idx in targets) {
            val page = doc.getPage(idx)
            val g = PageGeometry(page)
            val box = PDRectangle(g.shownW, g.shownH)
            val anchors = if (s.tiled) listOf(0.2f, 0.5f, 0.8f).flatMap { x -> listOf(0.2f, 0.5f, 0.8f).map { y -> x to y } } else listOf(s.nx to s.ny)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.transform(g.upright())
                cs.setGraphicsStateParameters(gs)
                for ((ax, ay) in anchors) {
                    val px = box.lowerLeftX + box.width * ax
                    val py = box.lowerLeftY + box.height * (1f - ay)
                    val img = stamp ?: textStamp
                    if (img != null) {
                        val base = if (stamp != null) minOf(box.width, box.height) * 0.3f else minOf(box.width, box.height) * 0.06f * s.text.length.coerceAtMost(30) / 2f
                        val w = (base * s.scale * if (s.tiled) 0.55f else 1f).coerceAtLeast(24f)
                        val h = w * img.height / img.width.coerceAtLeast(1)
                        cs.saveGraphicsState()
                        cs.transform(Matrix().apply { translate(px, py); rotate(Math.toRadians(s.rotation.toDouble())); translate(-w / 2, -h / 2) })
                        cs.drawImage(img, 0f, 0f, w, h)
                        cs.restoreGraphicsState()
                    } else {
                        val size = (minOf(box.width, box.height) / 14f * s.scale * if (s.tiled) 0.65f else 1f).coerceIn(8f, 120f)
                        val tw = font.getStringWidth(s.text) / 1000f * size
                        cs.setNonStrokingColor(android.graphics.Color.red(s.color), android.graphics.Color.green(s.color), android.graphics.Color.blue(s.color))
                        cs.beginText()
                        cs.setFont(font, size)
                        cs.setTextMatrix(Matrix().apply { translate(px, py); rotate(Math.toRadians(s.rotation.toDouble())); translate(-tw / 2, -size / 3) })
                        cs.showText(s.text)
                        cs.endText()
                    }
                }
            }
            task.tick("Page ${idx + 1}")
        }
        doc.save(j.out)
        j.out
    }

    private fun pageNumbers(j: PdfJob.PageNumbers, task: TaskContext): File = load(j.input, j.password).use { doc ->
        doc.isAllSecurityToBeRemoved = true
        val font = PDType1Font.HELVETICA
        val total = doc.numberOfPages
        task.setTotals(total, 0)
        doc.pages.forEachIndexed { idx, page ->
            if (j.skipFirst && idx == 0) { task.tick("Page 1"); return@forEachIndexed }
            val label = j.format.replace("{n}", "${idx + 1}").replace("{total}", "$total")
            val safe = label.filter { canEncode(it.toString()) }
            val g = PageGeometry(page)
            val box = PDRectangle(g.shownW, g.shownH)
            val wide = font.getStringWidth(safe) / 1000f
            val size = LiveLayers.fit(j.fontSize, wide, box.width - 36f)
            val tw = wide * size
            val cx = box.lowerLeftX + box.width * j.anchor.nx
            val baseY = box.lowerLeftY + box.height * (1f - j.anchor.ny)
            val x = clampIn(cx - tw / 2, box.lowerLeftX + 18f, box.upperRightX - tw - 18f)
            val y = clampIn(baseY, box.lowerLeftY + 18f, box.upperRightY - size - 12f)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.transform(g.upright())
                cs.beginText(); cs.setFont(font, size); cs.setNonStrokingColor(70, 70, 70)
                cs.newLineAtOffset(x, y); cs.showText(safe); cs.endText()
            }
            task.tick("Page ${idx + 1}")
        }
        doc.save(j.out)
        j.out
    }

    // ---------------------------------------------------------------- optimize

    /** Compress / grayscale: re-renders every page with PdfRenderer and rebuilds the PDF from JPEGs. */
    internal fun rasterize(j: PdfJob.Rasterize, task: TaskContext): File {
        val plain = decryptedCopy(j.input, j.password)
        // With the comments and form answers on it: Android's renderer leaves them out.
        val look = PdfShow.copy(plain)
        try {
            // Pages go to a temp file as they're made, not RAM: a 500-page scan no longer runs out of memory.
            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst ->
                PdfOpen.open(look ?: plain).use { open ->
                    val r = open.pdf
                    task.setTotals(r.pageCount, 0)
                    val scale = j.preset.dpi / 72f
                    // Android draws one page at a time; packing them runs beside that.
                    Hands.inOrder(
                        0 until r.pageCount, bytes = { 48L shl 20 },
                        start = { i ->
                            r.openPage(i).use { p ->
                                // A page the size of a stamp is still looked at as big as the screen.
                                val bmp = pageBitmap(p.width, p.height, maxOf(scale, 600f / maxOf(p.width, p.height, 1)))
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val rect = PDRectangle(p.width.toFloat(), p.height.toFloat());
                                {
                                    val fin = if (j.grayscale) grayscale(bmp).also { bmp.recycle() } else bmp
                                    fin.setHasAlpha(false)
                                    Jpeg.of(fin, j.preset.quality) to rect
                                }
                            }
                        },
                        take = { i, (jpeg, rect) ->
                            val page = PDPage(rect)
                            dst.addPage(page)
                            PDPageContentStream(dst, page).use { it.drawImage(jpeg.into(dst), 0f, 0f, rect.width, rect.height) }
                            task.tick("Page ${i + 1}")
                        },
                    )
                }
                dst.save(j.out)
            }
        } finally {
            look?.delete()
            if (plain != j.input) plain.delete()
        }
        return j.out
    }

    /**
     * Compress that keeps the PDF a real PDF: text stays selectable and searchable, only the pictures inside are
     * scaled down to the preset's resolution (for the page they sit on) and saved again as JPEG. A picture is
     * left alone when it wouldn't get clearly smaller, or when re-saving could change how it looks (transparency,
     * masks, black-and-white scans, CMYK colour, formats Android can't read).
     */
    private fun smartCompress(j: PdfJob.SmartCompress, task: TaskContext): File {
        val shrunk = load(j.input, j.password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            task.setTotals(doc.numberOfPages, 0)
            shrinkPictures(doc, j.preset) { task.tick("Page ${it + 1}") }.also { doc.save(j.out) }
        }
        val before = j.input.length(); val after = j.out.length()
        if (after >= before) {
            // A bigger "compressed" PDF helps nobody: the result is the original again.
            if (!isProtected(j.input)) j.input.inputStream().use { i -> j.out.outputStream().use { i.copyTo(it) } }
            task.warn("This PDF is already as small as it gets this way, so " + (if (isProtected(j.input)) "the copy without its password isn't smaller (${com.filex.app.util.Format.size(before)} → ${com.filex.app.util.Format.size(after)}). " else "the copy is the same size (${com.filex.app.util.Format.size(before)}). ") +
                "\"Flatten pages\" can shrink it further, but its text stops being selectable.")
        } else if (shrunk == 0) task.warn(
            "This PDF has no pictures that could be made smaller; only repacking helped (${com.filex.app.util.Format.size(before)} → ${com.filex.app.util.Format.size(after)})."
        )
        return j.out
    }

    /** Makes the pictures in [doc] smaller where that's worth it; returns how many. */
    internal fun shrinkPictures(doc: PDDocument, preset: CompressPreset, each: (Int) -> Unit): Int {
        class Place(val res: com.tom_roush.pdfbox.pdmodel.PDResources, val name: com.tom_roush.pdfbox.cos.COSName)
        /** A picture and everywhere it's shown (one used on many pages is shrunk once and shared again), or the end of page [page]. */
        class Item(val img: PDImageXObject?, val box: PDRectangle?, val page: Int) { val places = ArrayList<Place>() }
        val items = ArrayList<Item>()
        val seen = java.util.IdentityHashMap<Any, Item>()
        // Groups can contain each other: each is looked into once, or a few of them could take hours.
        val groups = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        fun walk(res: com.tom_roush.pdfbox.pdmodel.PDResources?, box: PDRectangle, page: Int, depth: Int) {
            if (res == null || depth > 8) return
            for (name in res.xObjectNames.toList()) {
                when (val x = runCatching { res.getXObject(name) }.getOrNull()) {
                    is com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject -> if (groups.add(x.cosObject)) walk(x.resources, box, page, depth + 1)
                    is PDImageXObject -> seen.getOrPut(x.cosObject) { Item(x, box, page).also { items += it } }.places += Place(res, name)
                }
            }
        }
        doc.pages.forEachIndexed { i, page -> walk(page.resources, page.sheet, i, 0); items += Item(null, null, i) }
        var shrunk = 0
        Hands.inOrder(
            items, bytes = { it.img?.let { x -> minOf(x.width.toLong() * x.height, 40_000_000L) * 4 } ?: 0L },
            start = { it.img?.let { x -> smaller(x, it.box!!, preset) } ?: { null } },
            take = { x, jpeg ->
                if (x.img == null) each(x.page)
                else if (jpeg != null) {
                    val new = jpeg.into(doc)
                    PdfPictures.profile(x.img)?.let { c -> new.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.COLORSPACE, c) }
                    // The layer it's on: a hidden one stays hidden.
                    x.img.cosObject.getItem(com.tom_roush.pdfbox.cos.COSName.OC)?.let { c -> new.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.OC, c) }
                    for (p in x.places) { p.res.put(p.name, new); shrunk++ }
                }
            },
        )
        return shrunk
    }

    /** What makes [img] smaller, to be run on any thread (null comes of it when it isn't worth it); null: it stays as it is. */
    private fun smaller(img: PDImageXObject, box: PDRectangle, preset: CompressPreset): (() -> Jpeg?)? = runCatching {
        val cos = img.cosObject
        val n = com.tom_roush.pdfbox.cos.COSName.getPDFName("SMask"); val m = com.tom_roush.pdfbox.cos.COSName.getPDFName("Mask")
        if (img.isStencil || img.bitsPerComponent == 1 || cos.getDictionaryObject(n) != null || cos.getDictionaryObject(m) != null) return null
        if (img.suffix in setOf("jpx", "jb2", "tiff")) return null
        val w = img.width; val h = img.height
        if (w <= 0 || h <= 0 || w.toLong() * h < 128 * 128) return null
        // Never more pixels than the whole page needs at the preset's resolution.
        val maxSide = (maxOf(box.width, box.height) / 72f * preset.dpi).toInt().coerceAtLeast(400)
        if (maxOf(w, h) <= maxSide && img.suffix == "jpg" && preset.quality >= 80) return null
        // Null: a kind of picture that can't be read for sure (printing colours, say). It stays as it is.
        val read = PdfPictures.prepare(img, maxSide) ?: return null
        val before = cos.length
        return {
            // Not even memory for it: the picture stays as it is.
            try { read()?.let { pack(it, maxSide, preset.quality) }?.takeIf { it.bytes.size < before * 0.9 } }
            catch (e: InterruptedException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        }
    }.getOrNull()

    /** [raw], its longer side at most [maxSide], as a JPEG. */
    private fun pack(raw: Bitmap, maxSide: Int, quality: Int): Jpeg {
        val scale = minOf(1f, maxSide / maxOf(raw.width, raw.height).toFloat())
        val sized = if (scale < 0.98f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true)
            .also { if (it !== raw) raw.recycle() } else raw
        // JPEG has no transparency: anything see-through is laid on white, as a viewer shows it.
        val flat = if (sized.hasAlpha()) Bitmap.createBitmap(sized.width, sized.height, Bitmap.Config.ARGB_8888).also { o ->
            Canvas(o).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(sized, 0f, 0f, null) }; sized.recycle()
        } else sized
        return Jpeg.of(flat, quality)
    }

    /**
     * Saves every picture inside the PDF once (a logo on every page is one file). Plain JPEG pictures are copied byte
     * for byte, so nothing is lost; others become PNG. Pictures nothing on this phone can read are counted and named.
     */
    private fun extractImages(j: PdfJob.ExtractImages, task: TaskContext): List<File> = load(j.input, j.password).use { doc ->
        val folder = unique(j.outDir, j.baseName)
        folder.mkdirs()
        task.setTotals(doc.numberOfPages, 0)
        val seen = java.util.IdentityHashMap<Any, Boolean>()
        var saved = 0
        var skipped = 0
        var raw = 0
        fun save(img: PDImageXObject, page: Int) {
            val name = "${j.baseName}_p${(page + 1).toString().padStart(3, '0')}_${(saved + 1).toString().padStart(3, '0')}"
            val room = com.filex.app.core.fs.SpaceGuard { folder.usableSpace }
            room.wrote(com.filex.app.core.fs.SpaceGuard.STEP)
            fun asIs() = img.createInputStream(listOf(com.tom_roush.pdfbox.cos.COSName.DCT_DECODE.name)).use { i -> File(folder, "$name.jpg").outputStream().use { i.copyTo(it) } }
            val ok = runCatching {
                if (PdfPictures.plainJpeg(img)) asIs()
                else {
                    // About 160 MB unpacked: more than filex may use at once on many phones.
                    val big = img.width.toLong() * img.height > 40_000_000
                    val bmp = if (big) null else PdfPictures.whole(img) ?: PdfPictures.drawn(img)
                    if (bmp != null) try { File(folder, "$name.png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bmp.recycle() }
                    else if (img.suffix == "jpg") { asIs(); raw++ }
                    else error(if (big) "too big" else "unreadable")
                }
            }.onFailure { if (it is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException() }.isSuccess
            if (ok) saved++ else { skipped++; File(folder, "$name.jpg").delete(); File(folder, "$name.png").delete() }
        }
        val groups = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        fun walk(res: com.tom_roush.pdfbox.pdmodel.PDResources?, page: Int, depth: Int) {
            if (res == null || depth > 8) return
            for (name in res.xObjectNames.toList()) {
                when (val x = runCatching { res.getXObject(name) }.getOrNull()) {
                    is com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject -> if (groups.add(x.cosObject)) walk(x.resources, page, depth + 1)
                    is PDImageXObject -> if (seen.put(x.cosObject, true) == null) save(x, page)
                    else -> Unit
                }
            }
        }
        doc.pages.forEachIndexed { i, p -> walk(p.resources, i, 0); task.tick("Page ${i + 1}") }
        if (saved == 0) {
            folder.deleteRecursively()
            throw IllegalStateException(if (skipped > 0) "The pictures in this PDF are in a format this phone can't read" else "This PDF has no pictures inside")
        }
        if (raw > 0) task.warn("$raw picture${if (raw == 1) " was" else "s were"} saved just as stored: colours or see-through parts may look different from the PDF")
        if (skipped > 0) task.warn("$skipped picture${if (skipped == 1) "" else "s"} couldn't be read (or ${if (skipped == 1) "is" else "are"} too big) and ${if (skipped == 1) "was" else "were"} left out")
        listOf(folder)
    }

    /**
     * 2 pages side by side on a turned sheet, or 4 in a grid on a sheet the size of the first page. The pages are
     * placed as they are (vector, text kept), each scaled to fit its cell with a small margin.
     */
    private fun pagesPerSheet(j: PdfJob.PagesPerSheet, task: TaskContext): File = load(j.input, j.password).use { src ->
        if (j.perSheet != 2 && j.perSheet != 4) throw IllegalArgumentException("Choose 2 or 4 pages per sheet")
        val n = src.numberOfPages
        if (n == 0) throw IllegalArgumentException("This PDF has no pages")
        task.setTotals(n, 0)
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst ->
            val layers = com.tom_roush.pdfbox.multipdf.LayerUtility(dst)
            val firstPage = src.getPage(0)
            val turned = firstPage.rotation % 180 != 0
            val pw = if (turned) firstPage.seen.height else firstPage.seen.width
            val ph = if (turned) firstPage.seen.width else firstPage.seen.height
            // Two pages: the sheet turns (portrait pages sit side by side, landscape ones one above the other).
            val sheetW = if (j.perSheet == 2) ph else pw
            val sheetH = if (j.perSheet == 2) pw else ph
            val cols = if (j.perSheet == 4) 2 else if (ph >= pw) 2 else 1
            val rows = j.perSheet / cols
            val cellW = sheetW / cols
            val cellH = sheetH / rows
            var sheet: PDPage? = null
            var cs: PDPageContentStream? = null
            try {
                for (i in 0 until n) {
                    val slot = i % j.perSheet
                    if (slot == 0) {
                        cs?.close()
                        sheet = PDPage(PDRectangle(sheetW, sheetH)).also { dst.addPage(it) }
                        cs = PDPageContentStream(dst, sheet)
                    }
                    val form = layers.importPageAsForm(src, i)
                    // The page's area once its own matrix (rotation, crop offset) is applied.
                    val m = form.matrix
                    val bb = form.bBox
                    val xs = FloatArray(4); val ys = FloatArray(4)
                    listOf(bb.lowerLeftX to bb.lowerLeftY, bb.upperRightX to bb.lowerLeftY, bb.lowerLeftX to bb.upperRightY, bb.upperRightX to bb.upperRightY)
                        .forEachIndexed { k, (x, y) ->
                            xs[k] = m.scaleX * x + m.shearX * y + m.translateX
                            ys[k] = m.shearY * x + m.scaleY * y + m.translateY
                        }
                    val minX = xs.min(); val minY = ys.min()
                    val fw = (xs.max() - minX).coerceAtLeast(1f); val fh = (ys.max() - minY).coerceAtLeast(1f)
                    val scale = minOf(cellW / fw, cellH / fh) * 0.95f
                    val col = slot % cols
                    val row = slot / cols
                    val x = col * cellW + (cellW - fw * scale) / 2
                    val y = sheetH - (row + 1) * cellH + (cellH - fh * scale) / 2
                    cs!!.saveGraphicsState()
                    cs.transform(Matrix(scale, 0f, 0f, scale, x - minX * scale, y - minY * scale))
                    cs.drawForm(form)
                    cs.restoreGraphicsState()
                    task.tick("Page ${i + 1}")
                }
            } finally {
                runCatching { cs?.close() }
            }
            dst.save(j.out)
        }
        j.out
    }

    // ---------------------------------------------------------------- secure

    private fun protect(j: PdfJob.Protect, task: TaskContext): File = load(j.input, j.password).use { doc ->
        if (j.newPassword.isEmpty()) throw IllegalArgumentException("Enter a password")
        task.setTotals(1, 0)
        lock(doc, LiveLock(j.newPassword, j.allowPrint, j.allowCopy, j.allowEdit), j.ownerPassword)
        doc.save(j.out)
        task.tick(j.out.name)
        j.out
    }

    /** [doc] is encrypted (AES-256) when it's saved next. */
    internal fun lock(doc: PDDocument, l: LiveLock, owner: String = "") {
        // Whoever has the owner password may do everything. The same one for both would make the limits count for nothing.
        val limits = !(l.print && l.copy && l.edit)
        val top = owner.ifEmpty { if (limits) java.math.BigInteger(130, java.security.SecureRandom()).toString(32) else l.password }
        doc.isAllSecurityToBeRemoved = true
        val perms = AccessPermission().apply {
            setCanPrint(l.print); setCanPrintFaithful(l.print)
            setCanExtractContent(l.copy)
            setCanModify(l.edit); setCanModifyAnnotations(l.edit); setCanFillInForm(l.edit); setCanAssembleDocument(l.edit)
        }
        doc.protect(StandardProtectionPolicy(top, l.password, perms).apply { encryptionKeyLength = 256 })
    }

    private fun simpleResave(input: File, password: String?, out: File, task: TaskContext, edit: (PDDocument) -> Unit): File =
        load(input, password).use { d -> task.setTotals(1, 0); edit(d); d.save(out); task.tick(out.name); out }

    // ---------------------------------------------------------------- convert

    private fun toImages(j: PdfJob.ToImages, task: TaskContext): List<File> {
        val plain = decryptedCopy(j.input, j.password)
        val look = PdfShow.copy(plain)
        val ext = if (j.jpeg) "jpg" else "png"
        val outs = ArrayList<File>()
        val folder = if (j.zip) File(j.outDir, ".${j.baseName}_tmp${System.nanoTime()}") else unique(j.outDir, j.baseName)
        folder.mkdirs()
        try {
            PdfOpen.open(look ?: plain).use { open ->
                val r = open.pdf
                val pages = parsePages(j.pages, r.pageCount)
                task.setTotals(pages.size + if (j.zip) 1 else 0, 0)
                val scale = j.dpi / 72f
                for (i in pages) {
                    r.openPage(i).use { p ->
                        val bmp = pageBitmap(p.width, p.height, scale)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val f = File(folder, "${j.baseName}_page_${(i + 1).toString().padStart(3, '0')}.$ext")
                        f.outputStream().use { bmp.compress(if (j.jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 92, it) }
                        bmp.recycle()
                        outs += f
                    }
                    task.tick("Page ${i + 1}")
                }
            }
            if (!j.zip) return listOf(folder)
            val zip = unique(j.outDir, "${j.baseName}.zip")
            task.status("Writing ${zip.name}")
            ZipOutputStream(zip.outputStream().buffered()).use { z ->
                outs.forEach { f -> z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            }
            task.tick(zip.name)
            return listOf(zip)
        } finally {
            if (j.zip) folder.deleteRecursively()
            look?.delete()
            if (plain != j.input) plain.delete()
        }
    }

    private fun fromImages(j: PdfJob.FromImages, task: TaskContext): File {
        if (j.images.isEmpty()) throw IllegalArgumentException("Choose at least one image")
        task.setTotals(j.images.size, 0)
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            for (f in j.images) {
                val bmp = decodeSampled(f, 3000)
                if (bmp == null) { task.warn("${f.name}: not a readable image"); continue }
                try {
                    val iw = bmp.width.toFloat(); val ih = bmp.height.toFloat()
                    val rect = when (j.pageSize) {
                        "A4" -> if (iw > ih) PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width) else PDRectangle.A4
                        "Letter" -> if (iw > ih) PDRectangle(PDRectangle.LETTER.height, PDRectangle.LETTER.width) else PDRectangle.LETTER
                        else -> PDRectangle(iw + 2 * j.margin, ih + 2 * j.margin)
                    }
                    val page = PDPage(rect)
                    doc.addPage(page)
                    // A JPEG has nothing see-through: that would come out black instead of white like the paper.
                    val solid = if (!bmp.hasAlpha()) bmp else Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { o -> Canvas(o).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) } }
                    val img = try { JPEGFactory.createFromImage(doc, solid, 0.9f) } finally { if (solid !== bmp) solid.recycle() }
                    val m = j.margin.toFloat()
                    val fit = minOf((rect.width - 2 * m) / iw, (rect.height - 2 * m) / ih)
                    val w = iw * fit; val h = ih * fit
                    PDPageContentStream(doc, page).use { it.drawImage(img, (rect.width - w) / 2, (rect.height - h) / 2, w, h) }
                } finally {
                    bmp.recycle()
                }
                task.tick(f.name)
            }
            if (doc.numberOfPages == 0) throw IllegalArgumentException("None of the images could be read")
            doc.save(j.out)
        }
        return j.out
    }

    private fun toText(j: PdfJob.ToText, task: TaskContext): File = load(j.input, j.password).use { d ->
        // Page by page straight into the file: progress shows, cancel works, and a 1000-page book never
        // sits in memory as one huge string.
        val n = d.numberOfPages
        task.setTotals(n, 0)
        val reader = PdfPageReader()
        var any = false
        j.out.bufferedWriter().use { w ->
            for (p in 1..n) {
                val t = reader.read(d.getPage(p - 1))
                if (t.isNotBlank()) any = true
                w.write(t)
                task.tick("Page $p")
            }
        }
        // Image-only PDF: say so, and don't leave an empty .txt behind (run() removes the output on failure).
        if (!any) throw IllegalStateException("No text in this PDF: its pages are pictures (a scan), so there's nothing to copy out")
        j.out
    }

    // ---------------------------------------------------------------- helpers

    /** PdfRenderer can't open encrypted files: write a decrypted temp copy when needed. */
    fun decryptedCopy(input: File, password: String?): File {
        // Unlocked PDF: Android's renderer opens it straight away, no need to parse the whole file first.
        if (password.isNullOrEmpty() && runCatching { PdfOpen.open(input).close() }.isSuccess) return input
        return decryptedCopySlow(input, password)
    }

    private fun decryptedCopySlow(input: File, password: String?): File = load(input, password).use { d ->
        if (!d.isEncrypted) input
        else File(placeFor(input), "filex_dec_${System.nanoTime()}.pdf").also {
            d.isAllSecurityToBeRemoved = true
            try { d.save(it) } catch (e: Throwable) { it.delete(); throw e }
        }
    }

    /** Where a readable copy of [file] may lie while it's looked at. What's from the vault stays in the folder that's wiped when the vault locks. */
    internal fun placeFor(file: File): File {
        val cache = File(System.getProperty("java.io.tmpdir") ?: throw java.io.IOException("No temporary folder"))
        val vault = file.parentFile?.takeIf { it.startsWith(File(cache, com.filex.app.core.vault.Vault.VIEW)) } ?: return cache
        // Locked meanwhile: then there's no place for it at all.
        if (!vault.isDirectory) throw java.io.IOException("The vault was locked")
        return vault
    }

    /** A page bitmap at [scale], capped at about 24 megapixels so huge pages (posters, plans) can't run out of memory. */
    private fun pageBitmap(w: Int, h: Int, scale: Float): Bitmap {
        val cap = 24_000_000f
        val s = minOf(scale, kotlin.math.sqrt(cap / (w.toFloat() * h).coerceAtLeast(1f)))
        return Bitmap.createBitmap((w * s).toInt().coerceAtLeast(50), (h * s).toInt().coerceAtLeast(50), Bitmap.Config.ARGB_8888)
    }

    private fun grayscale(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
        return out
    }

    /** coerceIn that never throws when the box is too small (hi < lo): sticks to the lower edge. */
    private fun clampIn(v: Float, lo: Float, hi: Float): Float = if (hi < lo) lo else v.coerceIn(lo, hi)

    fun decodeSampled(f: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / s > maxSide || o.outHeight / s > maxSide) s *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s; inMutable = true }) ?: return null
        val orientation = runCatching {
            androidx.exifinterface.media.ExifInterface(f.path).getAttributeInt(
                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(1)
        val m = android.graphics.Matrix()
        when (orientation) {
            2 -> m.postScale(-1f, 1f)
            3 -> m.postRotate(180f)
            4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.postRotate(90f)
            7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            8 -> m.postRotate(270f)
            else -> return bmp
        }
        val fixed = runCatching { Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true) }.getOrNull() ?: return bmp
        if (fixed !== bmp) bmp.recycle()
        return fixed
    }

    private fun canEncode(s: String) = runCatching { PDType1Font.HELVETICA_BOLD.encode(s); true }.getOrDefault(false)

    /** Unicode text (emoji, Arabic, Urdu…) the built-in PDF fonts can't encode is drawn as an image instead. */
    private fun textBitmap(text: String, color: Int, size: Float): Bitmap {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size; typeface = Typeface.DEFAULT_BOLD }
        val full = p.measureText(text)
        // A very long text gets smaller letters, not a picture too wide to make.
        if (full > 6000f) p.textSize = size * 6000f / full
        val w = p.measureText(text).toInt().coerceAtLeast(16) + 8
        val h = (p.fontMetrics.descent - p.fontMetrics.ascent).toInt() + 8
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).drawText(text, 4f, -p.fontMetrics.ascent + 4, p) }
    }

    fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val base = if ('.' in name) name.substringBeforeLast('.') else name
        val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
        while (f.exists()) f = File(dir, "$base (${i++})$ext")
        return f
    }
}
