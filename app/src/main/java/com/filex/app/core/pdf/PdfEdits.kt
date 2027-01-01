package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import com.filex.app.core.ops.TaskContext
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PageMode
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDPushButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- jobs

/** Margins as fractions (0..1) of the page as shown. */
data class Margins(val top: Float, val bottom: Float, val left: Float, val right: Float)

data class BookmarkEntry(val title: String, val page: Int, val level: Int)

/** A mark drawn on a page, in fractions (0..1) of the page as shown, top-left origin. */
sealed interface PdfMark
/** A pen or highlighter stroke; [width] is a fraction of the page width. */
data class InkMark(val xs: List<Float>, val ys: List<Float>, val color: Int, val width: Float, val highlighter: Boolean) : PdfMark
/** Text whose first line's top-left corner is at [x], [y]; [size] is a fraction of the page width. */
data class NoteMark(val text: String, val x: Float, val y: Float, val color: Int, val size: Float) : PdfMark

enum class FieldKind { TEXT, CHECK, RADIO, CHOICE }
data class FormField(val name: String, val label: String, val kind: FieldKind, val value: String, val options: List<String>, val multiline: Boolean)

/** [before] = index the new pages go in front of (page count = at the end). */
data class InsertPagesJob(val input: File, val before: Int, val blank: Int, val from: File?, val fromPassword: String?, val out: File, override val password: String?) : PdfJob
/** Either [crop] the margins off every page, or [fit] every page onto a paper size ("A4", "Letter", "A5"). */
data class PageSizeJob(val input: File, val crop: Margins?, val fit: String?, val out: File, override val password: String?) : PdfJob
/** [headerAlign]/[footerAlign]: 0 left, 1 centre, 2 right. {n}, {total}, {date} and {file} are filled in. */
data class HeaderFooterJob(
    val input: File, val header: String, val headerAlign: Int, val footer: String, val footerAlign: Int,
    val fontSize: Float, val skipFirst: Boolean, val out: File, override val password: String?,
) : PdfJob
data class TextToPdfJob(val input: File, val paper: String, val fontSize: Float, val out: File, override val password: String? = null) : PdfJob
data class CompareJob(val a: File, val b: File, val out: File, override val password: String?, val passwordB: String? = null) : PdfJob
data class BookmarksJob(val input: File, val items: List<BookmarkEntry>, val out: File, override val password: String?) : PdfJob
data class FillFormJob(val input: File, val values: Map<String, String>, val flatten: Boolean, val out: File, override val password: String?) : PdfJob
/** [mustFind]: an error when there's nothing to black out. [colors]: areas covered in another colour than black. */
data class RedactJob(
    val input: File, val terms: List<String>, val boxes: Map<Int, List<PdfBox>>, val out: File, override val password: String?,
    val mustFind: Boolean = true, val colors: Map<PdfBox, Int> = emptyMap(),
) : PdfJob
data class AnnotateJob(val input: File, val marks: Map<Int, List<PdfMark>>, val out: File, override val password: String?) : PdfJob

/** The editing tools beyond the basic set: run through [PdfTools.run], so outputs get the same temp-then-swap safety. */
internal object PdfEdits {
    fun handles(job: PdfJob) = job is InsertPagesJob || job is PageSizeJob || job is HeaderFooterJob || job is TextToPdfJob ||
        job is CompareJob || job is BookmarksJob || job is FillFormJob || job is RedactJob || job is AnnotateJob

    fun outputOf(job: PdfJob): File? = when (job) {
        is InsertPagesJob -> job.out; is PageSizeJob -> job.out; is HeaderFooterJob -> job.out; is TextToPdfJob -> job.out
        is CompareJob -> job.out; is BookmarksJob -> job.out; is FillFormJob -> job.out; is RedactJob -> job.out; is AnnotateJob -> job.out
        is LiveJob -> job.out
        else -> null
    }

    /** The PDF [job] works on; null when what it makes isn't a copy of one. */
    fun inputOf(job: PdfJob): File? = when (job) {
        is InsertPagesJob -> job.input; is PageSizeJob -> job.input; is HeaderFooterJob -> job.input; is BookmarksJob -> job.input
        is FillFormJob -> job.input; is RedactJob -> job.input; is AnnotateJob -> job.input
        is LiveJob -> job.original
        else -> null
    }

    fun withOut(job: PdfJob, out: File): PdfJob = when (job) {
        is InsertPagesJob -> job.copy(out = out); is PageSizeJob -> job.copy(out = out); is HeaderFooterJob -> job.copy(out = out)
        is TextToPdfJob -> job.copy(out = out); is CompareJob -> job.copy(out = out); is BookmarksJob -> job.copy(out = out)
        is FillFormJob -> job.copy(out = out); is RedactJob -> job.copy(out = out); is AnnotateJob -> job.copy(out = out)
        is LiveJob -> job.copy(out = out)
        else -> job
    }

    /** A protected PDF can only be saved again without its protection (the runner then says so); saving would fail otherwise. */
    private fun edit(f: File, password: String?): PDDocument = PdfTools.load(f, password).also { it.isAllSecurityToBeRemoved = true }

    fun run(job: PdfJob, task: TaskContext): List<File> = listOf(
        when (job) {
            is InsertPagesJob -> insertPages(job, task)
            is PageSizeJob -> pageSize(job, task)
            is HeaderFooterJob -> headerFooter(job, task)
            is TextToPdfJob -> textToPdf(job, task)
            is CompareJob -> compare(job, task)
            is BookmarksJob -> bookmarks(job, task)
            is FillFormJob -> fillForm(job, task)
            is RedactJob -> redact(job, task)
            is AnnotateJob -> annotate(job, task)
            else -> throw IllegalArgumentException("Not an editing job")
        },
    )

    private fun TaskContext.tick(name: String) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        step(name)
    }

    // ------------------------------------------------------------ insert pages

    private fun insertPages(j: InsertPagesJob, task: TaskContext): File = edit(j.input, j.password).use { doc ->
        if (j.blank <= 0 && j.from == null) throw IllegalArgumentException("Add blank pages or choose a PDF to insert")
        val n = doc.numberOfPages
        val at = j.before.coerceIn(0, n)
        val other = j.from?.let { f ->
            try {
                PdfTools.load(f, j.fromPassword)
            } catch (e: PdfTools.WrongPassword) {
                throw IllegalArgumentException("${f.name} is password-protected: unlock it first with the Unlock tool")
            }
        }
        try {
            val ref = if (n > 0) doc.getPage((at - 1).coerceAtLeast(0)) else null
            val pages = ArrayList<PDPage>()
            repeat(j.blank.coerceAtMost(500)) {
                pages += PDPage(ref?.seen?.let { PDRectangle(it.lowerLeftX, it.lowerLeftY, it.width, it.height) } ?: PDRectangle.A4)
                    .also { p -> ref?.let { p.rotation = it.rotation } }
            }
            // Imported pages arrive at the end; they're taken out and put in place with the blank ones.
            val imported = other?.let { o -> PdfShow.bake(o, answersOnly = true); PdfPages.bring(doc, o, (0 until o.numberOfPages).toList()) }.orEmpty()
            imported.forEach { doc.pages.remove(it) }
            pages += imported
            task.setTotals(pages.size, 0)
            val next = if (at < n) doc.getPage(at) else null
            pages.forEachIndexed { k, p ->
                if (next != null) doc.pages.insertBefore(p, next) else doc.addPage(p)
                task.tick("Page ${k + 1}")
            }
            // The other PDF has to stay open until the result is written: its pages are read while saving.
            doc.save(j.out)
        } finally {
            runCatching { other?.close() }
        }
        j.out
    }

    // ------------------------------------------------------------ page size

    private fun pageSize(j: PageSizeJob, task: TaskContext): File = edit(j.input, j.password).use { src ->
        val n = src.numberOfPages
        task.setTotals(n, 0)
        val m = j.crop
        if (m != null) {
            if (m.top + m.bottom >= 0.9f || m.left + m.right >= 0.9f) throw IllegalArgumentException("Those margins would leave almost nothing of the page")
            src.pages.forEachIndexed { i, page -> crop(page, m); task.tick("Page ${i + 1}") }
            src.save(j.out)
            return@use j.out
        }
        val paper = when (j.fit) { "Letter" -> PDRectangle.LETTER; "A5" -> PDRectangle.A5; "A3" -> PDRectangle.A3; else -> PDRectangle.A4 }
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst ->
            val layers = LayerUtility(dst)
            for (i in 0 until n) {
                val form = layers.importPageAsForm(src, i)
                val (fw, fh) = formSize(form)
                // Landscape pages go on landscape paper.
                val sheet = if (fw > fh) PDRectangle(paper.height, paper.width) else PDRectangle(paper.width, paper.height)
                val page = PDPage(sheet).also { dst.addPage(it) }
                PDPageContentStream(dst, page).use { cs -> place(cs, form, 0f, 0f, sheet.width, sheet.height, 1f) }
                task.tick("Page ${i + 1}")
            }
            dst.save(j.out)
        }
        j.out
    }

    /** Hides margins [m] (of the page as shown) of [page]. */
    fun crop(page: PDPage, m: Margins) {
        val box = page.seen
        // A sheet that says it has no size would leave nothing of any crop.
        page.sheet.let { if (it !== page.mediaBox) page.mediaBox = it }
        // Of the page as stored: its /Rotate turns it clockwise.
        val r = m.beforeTurn(page.rotation)
        page.cropBox = PDRectangle(
            box.lowerLeftX + r.left * box.width, box.lowerLeftY + r.bottom * box.height,
            box.width * (1f - r.left - r.right), box.height * (1f - r.top - r.bottom),
        )
    }

    /** The area a page imported as a form covers once its own matrix (rotation, crop offset) is applied. */
    private fun formArea(form: PDFormXObject): FloatArray {
        val mx = form.matrix
        val bb = form.bBox
        val xs = FloatArray(4); val ys = FloatArray(4)
        listOf(bb.lowerLeftX to bb.lowerLeftY, bb.upperRightX to bb.lowerLeftY, bb.lowerLeftX to bb.upperRightY, bb.upperRightX to bb.upperRightY)
            .forEachIndexed { k, (x, y) ->
                xs[k] = mx.scaleX * x + mx.shearX * y + mx.translateX
                ys[k] = mx.shearY * x + mx.scaleY * y + mx.translateY
            }
        return floatArrayOf(xs.min(), ys.min(), xs.max(), ys.max())
    }

    private fun formSize(form: PDFormXObject): Pair<Float, Float> = formArea(form).let { (it[2] - it[0]).coerceAtLeast(1f) to (it[3] - it[1]).coerceAtLeast(1f) }

    /** Draws [form] scaled to fit the box (x, y, w, h), centred; [fill] < 1 leaves a margin. */
    private fun place(cs: PDPageContentStream, form: PDFormXObject, x: Float, y: Float, w: Float, h: Float, fill: Float) {
        val a = formArea(form)
        val fw = (a[2] - a[0]).coerceAtLeast(1f); val fh = (a[3] - a[1]).coerceAtLeast(1f)
        val s = minOf(w / fw, h / fh) * fill
        val ox = x + (w - fw * s) / 2; val oy = y + (h - fh * s) / 2
        cs.saveGraphicsState()
        cs.transform(Matrix(s, 0f, 0f, s, ox - a[0] * s, oy - a[1] * s))
        cs.drawForm(form)
        cs.restoreGraphicsState()
    }

    // ------------------------------------------------------------ headers & footers

    private fun headerFooter(j: HeaderFooterJob, task: TaskContext): File = edit(j.input, j.password).use { doc ->
        if (j.header.isBlank() && j.footer.isBlank()) throw IllegalArgumentException("Type a header or a footer")
        val font = PdfFont(doc)
        val n = doc.numberOfPages
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        task.setTotals(n, 0)
        doc.pages.forEachIndexed { i, page ->
            if (j.skipFirst && i == 0) { task.tick("Page 1"); return@forEachIndexed }
            fun fill(t: String) = t.replace("{n}", "${i + 1}").replace("{total}", "$n").replace("{date}", date).replace("{file}", j.input.nameWithoutExtension)
            val g = PageGeometry(page)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                if (j.header.isNotBlank()) line(cs, font, g, fill(j.header), j.headerAlign, top = true, j.fontSize)
                if (j.footer.isNotBlank()) line(cs, font, g, fill(j.footer), j.footerAlign, top = false, j.fontSize)
            }
            task.tick("Page ${i + 1}")
        }
        font.tell(task)
        doc.save(j.out)
        j.out
    }

    /** What {n}, {total}, {date} and {file} in a header or footer stand for. */
    fun fillIn(t: String, page: Int, pages: Int, file: String): String = t.replace("{n}", "${page + 1}").replace("{total}", "$pages")
        .replace("{date}", SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())).replace("{file}", file)

    private fun line(cs: PDPageContentStream, font: PdfFont, g: PageGeometry, text: String, align: Int, top: Boolean, wanted: Float) {
        val t = font.safe(text)
        val margin = 36f
        // A line that's too long gets smaller letters instead of running off the page.
        val size = LiveLayers.fit(wanted, font.width(t, 100f) / 100f, g.shownW - 2 * margin)
        val tw = font.width(t, size)
        val dx = when (align) { 0 -> margin; 1 -> (g.shownW - tw) / 2; else -> g.shownW - margin - tw }.coerceAtLeast(4f)
        val dy = if (top) 24f + size else g.shownH - 24f
        cs.beginText()
        cs.setFont(font.font, size)
        cs.setNonStrokingColor(0.3f, 0.3f, 0.3f)
        cs.setTextMatrix(g.textAt(dx / g.shownW, dy / g.shownH))
        cs.showText(t)
        cs.endText()
    }

    // ------------------------------------------------------------ text → PDF

    private fun textToPdf(j: TextToPdfJob, task: TaskContext): File {
        if (j.input.length() > 8L * 1024 * 1024) throw IllegalArgumentException("${j.input.name} is too long to turn into a PDF here (over 8 MB of text)")
        val markdown = j.input.extension.lowercase() in setOf("md", "markdown")
        val lines = j.input.readText().replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").split('\n')
        val paper = when (j.paper) { "Letter" -> PDRectangle.LETTER; "A5" -> PDRectangle.A5; else -> PDRectangle.A4 }
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val font = PdfFont(doc)
            val margin = 56f
            val width = paper.width - 2 * margin
            var page: PDPage? = null
            var cs: PDPageContentStream? = null
            var y = 0f
            fun newPage() {
                cs?.close()
                page = PDPage(PDRectangle(paper.width, paper.height)).also { doc.addPage(it) }
                cs = PDPageContentStream(doc, page)
                y = paper.height - margin
            }
            fun write(text: String, size: Float, indent: Float, gray: Float) {
                val wrapped = wrap(font, font.safe(text), size, width - indent)
                for (w in wrapped) {
                    if (cs == null || y - size < margin) newPage()
                    y -= size * 1.25f
                    val c = cs!!
                    c.beginText(); c.setFont(font.font, size); c.setNonStrokingColor(gray, gray, gray)
                    c.newLineAtOffset(margin + indent, y); c.showText(w); c.endText()
                    y -= size * 0.2f
                }
            }
            task.setTotals(lines.size, 0)
            var code = false
            try {
                lines.forEachIndexed { k, raw ->
                    when {
                        markdown && raw.trimStart().startsWith("```") -> { code = !code; y -= j.fontSize * 0.4f }
                        raw.isBlank() -> y -= j.fontSize * 0.8f
                        markdown && !code && Regex("^#{1,6}\\s").containsMatchIn(raw) -> {
                            val level = raw.takeWhile { it == '#' }.length
                            y -= j.fontSize * 0.6f
                            write(inline(raw.drop(level).trim()), j.fontSize * (when (level) { 1 -> 2f; 2 -> 1.6f; 3 -> 1.35f; else -> 1.15f }), 0f, 0.08f)
                        }
                        markdown && !code && Regex("^\\s*[-*+]\\s+").containsMatchIn(raw) ->
                            write("•  " + inline(raw.replaceFirst(Regex("^\\s*[-*+]\\s+"), "")), j.fontSize, 14f + raw.takeWhile { it == ' ' }.length * 3f, 0.1f)
                        markdown && !code && raw.trimStart().startsWith(">") -> write(inline(raw.trimStart().removePrefix(">").trim()), j.fontSize, 18f, 0.35f)
                        else -> write(if (markdown && !code) inline(raw) else raw, j.fontSize, if (code) 12f else 0f, if (code) 0.25f else 0.1f)
                    }
                    if (k % 50 == 0) task.tick("Line ${k + 1}")
                }
                if (cs == null) newPage()
            } finally {
                runCatching { cs?.close() }
            }
            font.tell(task)
            doc.save(j.out)
        }
        return j.out
    }

    /** Markdown's inline marks taken out: **bold**, _italic_, `code`, [text](link) → text (link). */
    private fun inline(s: String) = s
        .replace(Regex("!?\\[([^\\]]*)]\\(([^)]*)\\)")) { m -> if (m.value.startsWith("!")) m.groupValues[1] else "${m.groupValues[1]} (${m.groupValues[2]})" }
        .replace(Regex("(\\*\\*|__)(.+?)\\1"), "$2")
        .replace(Regex("(?<![\\w*])[*_](\\S.*?)[*_](?![\\w*])"), "$1")
        .replace("`", "")

    private fun wrap(font: PdfFont, text: String, size: Float, width: Float): List<String> {
        val out = ArrayList<String>()
        var cur = StringBuilder()
        for (word in text.split(' ')) {
            val trial = if (cur.isEmpty()) word else "$cur $word"
            if (font.width(trial, size) <= width) { cur = StringBuilder(trial); continue }
            if (cur.isNotEmpty()) out += cur.toString()
            // A word longer than the line is cut where it no longer fits.
            var w = word
            while (font.width(w, size) > width && w.length > 1) {
                var k = w.length
                while (k > 1 && font.width(w.substring(0, k), size) > width) k--
                out += w.substring(0, k); w = w.substring(k)
            }
            cur = StringBuilder(w)
        }
        out += cur.toString()
        return out
    }

    // ------------------------------------------------------------ compare

    private fun compare(j: CompareJob, task: TaskContext): File {
        val a = PdfTools.load(j.a, j.password)
        val b = try {
            runCatching { PdfTools.load(j.b, j.passwordB ?: j.password) }.getOrElse { PdfTools.load(j.b, null) }
        } catch (e: Throwable) {
            a.close(); throw IllegalArgumentException("Can't read ${j.b.name}: ${e.message}")
        }
        val report = StringBuilder()
        a.use { da ->
            b.use { db ->
                val na = da.numberOfPages; val nb = db.numberOfPages
                val pages = maxOf(na, nb)
                task.setTotals(pages, 0)
                report.append("Comparing the text of\n  A: ${j.a.name} ($na page${if (na == 1) "" else "s"})\n  B: ${j.b.name} ($nb page${if (nb == 1) "" else "s"})\n")
                report.append("Only the text is compared, not pictures or layout.  − = only in A   + = only in B\n\n")
                val same = ArrayList<Int>()
                val unread = ArrayList<Int>()
                for (p in 0 until pages) {
                    val la = if (p < na) pageLines(da, p) else emptyList()
                    val lb = if (p < nb) pageLines(db, p) else emptyList()
                    if (la == null || lb == null) {
                        unread += p + 1
                        report.append("Page ${p + 1}\n  The text in ${if (la == null && lb == null) "both PDFs" else if (la == null) "A" else "B"} couldn't be read, so it wasn't compared.\n\n")
                        task.warn("Page ${p + 1}: its text couldn't be read")
                        task.tick("Page ${p + 1}")
                        continue
                    }
                    if (la.isEmpty() && lb.isEmpty() && p < na && p < nb && (hasPictures(da.getPage(p)) || hasPictures(db.getPage(p)))) {
                        unread += p + 1
                        report.append("Page ${p + 1}\n  Only pictures, no text to compare.\n\n")
                        task.tick("Page ${p + 1}")
                        continue
                    }
                    val diff = diff(la, lb)
                    if (diff.isEmpty()) same += p + 1
                    else {
                        report.append("Page ${p + 1}").append(if (p >= na) " (only in B)" else if (p >= nb) " (only in A)" else "").append('\n')
                        diff.forEach { report.append("  ").append(it).append('\n') }
                        report.append('\n')
                    }
                    task.tick("Page ${p + 1}")
                }
                report.append(when {
                    same.size == pages -> "The text is the same on every page."
                    same.size + unread.size == pages && same.isNotEmpty() -> "The text is the same on pages ${ranges(same)}. Not compared: ${ranges(unread)}."
                    same.isEmpty() && unread.size == pages -> "No page had text that could be compared."
                    same.isEmpty() && unread.isEmpty() -> "Every page differs."
                    else -> "Same text on pages: ${if (same.isEmpty()) "none" else ranges(same)}" + if (unread.isEmpty()) "" else ". Not compared: ${ranges(unread)}"
                })
                report.append('\n')
            }
        }
        j.out.writeText(report.toString())
        return j.out
    }

    /** Null when the page's text can't be read: that isn't the same as a page without text. */
    private fun pageLines(doc: PDDocument, p: Int): List<String>? {
        for (sorted in listOf(true, false)) runCatching {
            return PdfPageReader().apply { sortByPosition = sorted }.read(doc.getPage(p))
                .split('\n').map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        }
        return null
    }

    /** Lines only in [a] (−) and only in [b] (+), in order (longest common subsequence). */
    private fun diff(a: List<String>, b: List<String>): List<String> {
        if (a == b) return emptyList()
        if (a.size.toLong() * b.size > 4_000_000) {
            // Too long to line up: counted instead, so a line that's there twice in one and once in the other still shows.
            fun extra(from: List<String>, other: List<String>): List<String> {
                val left = HashMap<String, Int>()
                other.forEach { left.merge(it, 1) { x, y -> x + y } }
                return from.filter { l -> val k = left[l] ?: 0; if (k > 0) left[l] = k - 1; k == 0 }
            }
            return extra(a, b).map { "− $it" } + extra(b, a).map { "+ $it" }
        }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (k in b.indices.reversed()) {
            dp[i][k] = if (a[i] == b[k]) dp[i + 1][k + 1] + 1 else maxOf(dp[i + 1][k], dp[i][k + 1])
        }
        val out = ArrayList<String>()
        var i = 0; var k = 0
        while (i < a.size && k < b.size) {
            when {
                a[i] == b[k] -> { i++; k++ }
                dp[i + 1][k] >= dp[i][k + 1] -> out += "− ${a[i++]}"
                else -> out += "+ ${b[k++]}"
            }
        }
        while (i < a.size) out += "− ${a[i++]}"
        while (k < b.size) out += "+ ${b[k++]}"
        return out
    }

    private fun ranges(pages: List<Int>): String {
        val parts = ArrayList<String>()
        var s = pages.first(); var e = s
        for (p in pages.drop(1)) { if (p == e + 1) e = p else { parts += if (s == e) "$s" else "$s–$e"; s = p; e = p } }
        parts += if (s == e) "$s" else "$s–$e"
        return parts.joinToString(", ")
    }

    // ------------------------------------------------------------ bookmarks

    /** The PDF's current bookmarks, top to bottom, with their nesting level. */
    fun readBookmarks(file: File, password: String?): List<BookmarkEntry> = PdfTools.load(file, password).use(::bookmarksOf)

    fun bookmarksOf(doc: PDDocument): List<BookmarkEntry> {
        val out = ArrayList<BookmarkEntry>()
        fun walk(node: PDOutlineNode, level: Int) {
            if (level > 12 || out.size > 20_000) return
            for (item in node.children()) {
                val page = runCatching { item.findDestinationPage(doc)?.let { doc.pages.indexOf(it) } }.getOrNull()?.takeIf { it >= 0 } ?: 0
                out += BookmarkEntry(item.title ?: "", page, level)
                walk(item, level + 1)
            }
        }
        doc.documentCatalog.documentOutline?.let { walk(it, 0) }
        return out
    }

    private fun bookmarks(j: BookmarksJob, task: TaskContext): File = edit(j.input, j.password).use { doc ->
        task.setTotals(j.items.size.coerceAtLeast(1), 0)
        writeBookmarks(doc, j.items) { task.tick(it) }
        doc.save(j.out)
        j.out
    }

    fun writeBookmarks(doc: PDDocument, items: List<BookmarkEntry>, each: (String) -> Unit = {}) {
        val n = doc.numberOfPages
        if (items.isEmpty()) {
            doc.documentCatalog.documentOutline = null
        } else {
            val outline = PDDocumentOutline()
            val chain = arrayListOf<PDOutlineNode>(outline)
            items.forEach { e ->
                val item = PDOutlineItem()
                item.title = e.title.ifBlank { "Page ${e.page + 1}" }
                item.setDestination(doc.getPage(e.page.coerceIn(0, n - 1)))
                val lvl = e.level.coerceIn(0, chain.size - 1)
                chain[lvl].addLast(item)
                while (chain.size > lvl + 1) chain.removeAt(chain.lastIndex)
                chain += item
                each(item.title)
            }
            outline.openNode()
            doc.documentCatalog.documentOutline = outline
            doc.documentCatalog.pageMode = PageMode.USE_OUTLINES
        }
    }

    // ------------------------------------------------------------ forms

    /** The form's fields filex can fill (not buttons or signature fields). */
    fun readForm(file: File, password: String?): List<FormField> = PdfTools.load(file, password).use { doc -> readFields(doc).values.toList() }

    /** The fields filex can fill, by their full name. */
    private fun readFields(doc: PDDocument): Map<String, FormField> {
        val form = doc.documentCatalog.acroForm ?: return emptyMap()
        val out = LinkedHashMap<String, FormField>()
        for (f in form.fieldTree) {
            if (f !is PDTerminalField || f is PDPushButton || f is PDSignatureField || f.isReadOnly) continue
            val name = f.fullyQualifiedName ?: continue
            val label = f.alternateFieldName?.takeIf { it.isNotBlank() } ?: f.partialName ?: name
            out[name] = when (f) {
                is PDCheckBox -> FormField(name, label, FieldKind.CHECK, if (f.isChecked) "true" else "false", emptyList(), false)
                is PDRadioButton -> FormField(name, label, FieldKind.RADIO, f.valueAsString ?: "", f.onValues.toList(), false)
                is PDChoice -> FormField(name, label, FieldKind.CHOICE, f.value.firstOrNull() ?: "", f.options, false)
                is PDTextField -> FormField(name, label, FieldKind.TEXT, f.value ?: "", emptyList(), f.isMultiline)
                else -> continue
            }
        }
        return out
    }

    private fun fillForm(j: FillFormJob, task: TaskContext): File = edit(j.input, j.password).use { doc ->
        val form = doc.documentCatalog.acroForm ?: throw IllegalArgumentException("This PDF has no form to fill")
        task.setTotals(j.values.size.coerceAtLeast(1), 0)
        var failed = 0
        fill(doc, j.values) { name, problem ->
            if (problem != null) { failed++; task.warn("$name: $problem") }
            task.tick(name)
        }
        if (j.flatten) runCatching { form.flatten() }.onFailure { task.warn("The answers were saved, but couldn't be locked in: ${it.message}") }
        doc.save(j.out)
        if (failed > 0 && failed == j.values.size) throw IllegalStateException("None of the fields could be filled")
        j.out
    }

    /** Writes [values] into the form of [doc]; [each] is told every field, with what went wrong if something did. */
    fun fill(doc: PDDocument, values: Map<String, String>, each: (String, String?) -> Unit) {
        val form = doc.documentCatalog.acroForm ?: return
        for ((name, v) in values) {
            val f = form.getField(name) ?: continue
            val ok = runCatching {
                when (f) {
                    is PDCheckBox -> if (v == "true") f.check() else f.unCheck()
                    is PDRadioButton -> f.setValue(v.ifEmpty { "Off" })
                    is PDChoice -> if (v.isNotEmpty()) f.setValue(v) else f.setValue(emptyList<String>())
                    is PDTextField -> f.setValue(v)
                    else -> Unit
                }
            }
            each(name, ok.exceptionOrNull()?.let { it.message ?: "couldn't be filled" })
        }
    }

    /** A place to answer on a page: the field's box, in fractions of the page as shown. [on]: what a tick box or button stands for. */
    data class Spot(val page: Int, val box: PdfBox, val field: FormField, val on: String?)

    /** Every place in the form of [file] that can be filled in. */
    fun readSpots(file: File): List<Spot> = PdfTools.load(file, null).use(::spotsOf)

    fun spotsOf(doc: PDDocument): List<Spot> {
        val fields = readFields(doc)
        if (fields.isEmpty()) return emptyList()
        val form = doc.documentCatalog.acroForm ?: return emptyList()
        val owner = java.util.IdentityHashMap<Any, FormField>()
        for (f in form.fieldTree) { val known = fields[f.fullyQualifiedName ?: continue] ?: continue; f.widgets.forEach { owner[it.cosObject] = known } }
        val out = ArrayList<Spot>()
        doc.pages.forEachIndexed { p, page ->
            for (w in runCatching { page.annotations }.getOrDefault(emptyList())) {
                val field = owner[w.cosObject] ?: continue
                if (w.isHidden || w.isNoView) continue
                val r = w.rectangle ?: continue
                val c = page.seen
                val box = PdfSearch.shown(page, (r.lowerLeftX - c.lowerLeftX) / c.width, (r.lowerLeftY - c.lowerLeftY) / c.height,
                    (r.upperRightX - c.lowerLeftX) / c.width, (r.upperRightY - c.lowerLeftY) / c.height)
                val on = if (field.kind == FieldKind.CHECK || field.kind == FieldKind.RADIO) runCatching {
                    w.appearance?.normalAppearance?.takeIf { it.isSubDictionary }?.subDictionary?.keys?.map { it.name }?.firstOrNull { it != "Off" }
                }.getOrNull() else null
                out += Spot(p, box, field, on)
            }
        }
        return out
    }

    // ------------------------------------------------------------ redact

    /**
     * Every page with something to hide is re-drawn as a picture with black boxes over it, so the hidden text is
     * really gone (not just covered). Then the rest of the file is cleaned of it ([PdfScrub]), and the saved file is
     * searched once more: if a word is still there, nothing is kept.
     */
    fun redact(j: RedactJob, task: TaskContext): File {
        val terms = j.terms.map { it.trim() }.filter { PdfSearch.squash(it).length >= 2 }
        if (terms.isEmpty() && j.terms.any { it.isNotBlank() }) throw IllegalArgumentException("Each word to black out needs at least 2 letters")
        j.terms.map { it.trim() }.filter { it.isNotEmpty() && PdfSearch.squash(it).length < 2 }.takeIf { it.isNotEmpty() }?.let { task.warn("Too short to look for: ${it.joinToString(", ")}. Mark them by hand.") }
        val unread = ArrayList<Int>()
        val plain = PdfTools.decryptedCopy(j.input, j.password)
        // What the pictures are made from: with the comments and answers that Android's renderer leaves out.
        val look = PdfShow.copy(plain)
        try {
            PdfTools.load(plain, null).use { doc ->
                val n = doc.numberOfPages
                val scrub = PdfScrub(doc, terms)
                val boxes = HashMap<Int, MutableList<PdfBox>>()
                j.boxes.forEach { (p, l) -> if (l.isNotEmpty() && p in 0 until n) boxes.getOrPut(p) { ArrayList() } += l }
                task.setTotals(n, 0)
                task.status("Looking for the words…")
                // Fields and comments are looked at while they still are fields and comments.
                for (p in 0 until n) scrub.notes(doc.getPage(p)).takeIf { it.isNotEmpty() }?.let { boxes.getOrPut(p) { ArrayList() } += it }
                val withFields = (0 until n).filter { scrub.hasFields(doc.getPage(it)) }
                // A form that can't be made part of the page: its pages are saved as pictures too.
                if (!scrub.flattenForm()) withFields.forEach { boxes.getOrPut(it) { ArrayList() } }
                if (terms.isNotEmpty()) for (p in 0 until n) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val page = doc.getPage(p)
                    val text = pageText(page)
                    if (text == null || !text.readable && !(text.none && blank(page))) unread += p
                    val found = text?.let { t -> terms.flatMap { t.find(it) } }.orEmpty()
                    if (found.isNotEmpty()) boxes.getOrPut(p) { ArrayList() } += found
                    // Said only where nobody sees it: as a picture the page has no such place.
                    else if (scrub.whispers(page)) boxes.getOrPut(p) { ArrayList() }
                }
                val unreadText = if (unread.isEmpty()) null else "Page${if (unread.size == 1) "" else "s"} ${ranges(unread.map { it + 1 })}: " +
                    "a picture or unreadable text, so the words can't be looked for there. Check ${if (unread.size == 1) "it" else "them"} and mark areas by hand."
                if (boxes.isEmpty() && j.mustFind) throw IllegalArgumentException("Nothing to black out: none of the words were found. " + unreadText.orEmpty())
                unreadText?.let(task::warn)

                scrub.separateResources()
                task.status("Blacking out…")
                PdfOpen.open(look ?: plain).use { open ->
                    val r = open.pdf
                    for (i in boxes.keys.sorted()) {
                        r.openPage(i).use { p -> blackOut(doc, scrub, doc.getPage(i), p, boxes.getValue(i), j.colors) }
                        task.tick("Page ${i + 1}")
                    }
                    // Pages that stay may list pictures of the replaced ones. When it can't be told which, they become pictures too.
                    val left = (0 until n).filterTo(LinkedHashSet()) { it !in boxes }
                    var again = left.isNotEmpty()
                    while (again) {
                        again = false
                        for (i in left.toList()) if (runCatching { scrub.dropUnused(doc.getPage(i)) }.isFailure) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            r.openPage(i).use { p -> blackOut(doc, scrub, doc.getPage(i), p, emptyList(), emptyMap()) }
                            left -= i
                            // The pages before it may list something of this one, too.
                            again = true
                        }
                    }
                    for (i in 0 until n) if (i !in boxes) task.tick("Page ${i + 1}")
                }
                val files = (0 until n).sumOf { scrub.dropAttachments(doc.getPage(it)) }
                if (files > 0) task.warn("$files attachment${if (files == 1) "" else "s"} removed: filex can't look inside them for the words")
                scrub.rest()
                doc.isAllSecurityToBeRemoved = true
                task.status("Saving…")
                doc.save(j.out)
            }
            task.status("Checking the result…")
            PdfTools.load(j.out, null).use { doc ->
                val again = PdfScrub(doc, terms)
                val left = if (terms.isEmpty()) emptyList<Int>() else (0 until doc.numberOfPages).filter { p ->
                    val t = pageText(doc.getPage(p))
                    if (t == null && p !in unread) throw IllegalStateException("Page ${p + 1} couldn't be checked afterwards, so nothing was saved")
                    t != null && terms.any(t::says) || again.whispers(doc.getPage(p)) || again.notes(doc.getPage(p)).isNotEmpty()
                }
                if (left.isNotEmpty()) throw IllegalStateException("A word was still readable on page ${ranges(left.map { it + 1 })} afterwards, so nothing was saved. Mark it by hand and try again.")
            }
        } finally {
            look?.delete()
            if (plain != j.input) plain.delete()
        }
        return j.out
    }

    /** Null: unreadable. */
    private fun pageText(page: PDPage): PdfSearch.PageText? = runCatching { PdfSearch.letters(page) }.getOrNull()

    /** Nothing a word could be in: no pictures and next to no drawing (words can be drawn as shapes, too). */
    private fun blank(page: PDPage): Boolean = !hasPictures(page) && runCatching {
        val some = ByteArray(400)
        var n = 0
        page.contents?.use { s -> while (n < some.size) { val r = s.read(some, n, some.size - n); if (r < 0) break; n += r } }
        n < some.size
    }.getOrDefault(false)

    private fun hasPictures(page: PDPage): Boolean = runCatching { page.resources?.xObjectNames?.any() == true }.getOrDefault(true)

    private fun blackOut(doc: PDDocument, scrub: PdfScrub, target: PDPage, p: PdfRenderer.Page, marks: List<PdfBox>, colors: Map<PdfBox, Int>) {
        // The renderer only knows whole points: on a page the size of a stamp that's off by a lot.
        val g = PageGeometry(target)
        val exact = kotlin.math.abs(g.shownW - p.width) < 1.5f && kotlin.math.abs(g.shownH - p.height) < 1.5f
        val w = if (exact) g.shownW else p.width.toFloat()
        val h = if (exact) g.shownH else p.height.toFloat()
        // 200 dots per inch. A small page gets more, as it's still looked at as big as the screen.
        val long = maxOf(w, h).coerceAtLeast(1f)
        val scale = maxOf(200f / 72f, 1200f / long).coerceAtMost(3000f / long)
        val bmp = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(android.graphics.Color.WHITE)
            // As shown on the screen: a comment that only appears in print would come up unseen, and uncovered.
            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val c = android.graphics.Canvas(bmp)
            val paint = android.graphics.Paint()
            for (b in marks) {
                paint.color = (colors[b] ?: 0) or 0xFF000000.toInt()
                c.drawRect(b.left * bmp.width - 2, b.top * bmp.height - 2, b.right * bmp.width + 2, b.bottom * bmp.height + 2, paint)
            }
            val img = JPEGFactory.createFromImage(doc, bmp, 0.9f)
            scrub.empty(target, w, h)
            PDPageContentStream(doc, target).use { it.drawImage(img, 0f, 0f, w, h) }
        } finally {
            bmp.recycle()
        }
    }

    // ------------------------------------------------------------ annotate

    private fun annotate(j: AnnotateJob, task: TaskContext): File = edit(j.input, j.password).use { doc ->
        val marks = j.marks.filterValues { it.isNotEmpty() }
        if (marks.isEmpty()) throw IllegalArgumentException("Draw or write something on a page first")
        val font = PdfFont(doc)
        task.setTotals(marks.size, 0)
        for ((p, list) in marks) {
            if (p !in 0 until doc.numberOfPages) continue
            val page = doc.getPage(p)
            val g = PageGeometry(page)
            PdfShow.bakeUnder(doc, page) { b -> list.any { m ->
                when (m) {
                    is InkMark -> !m.highlighter && Trail(FloatArray(m.xs.size * 2) { k -> if (k % 2 == 0) m.xs[k / 2] else m.ys[k / 2] }).crosses(b, 0f)
                    is NoteMark -> {
                        val size = (m.size * g.shownW).coerceIn(4f, 200f)
                        val l = m.text.split('\n')
                        m.x < b.right && m.x + l.maxOf { font.width(font.safe(it), size) } / g.shownW > b.left && m.y < b.bottom && m.y + l.size * 1.25f * size / g.shownH > b.top
                    }
                }
            } }
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                for (m in list) when (m) {
                    is InkMark -> if (m.xs.isNotEmpty()) {
                        cs.saveGraphicsState()
                        if (m.highlighter) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { strokingAlphaConstant = 0.35f })
                        cs.setStrokingColor(red(m.color), green(m.color), blue(m.color))
                        cs.setLineWidth((m.width * g.shownW).coerceAtLeast(0.5f))
                        cs.setLineCapStyle(1); cs.setLineJoinStyle(1)
                        val (x0, y0) = g.toPdf(m.xs[0], m.ys[0])
                        cs.moveTo(x0, y0)
                        if (m.xs.size == 1) cs.lineTo(x0 + 0.1f, y0 + 0.1f)
                        for (k in 1 until m.xs.size) { val (x, y) = g.toPdf(m.xs[k], m.ys[k]); cs.lineTo(x, y) }
                        cs.stroke()
                        cs.restoreGraphicsState()
                    }
                    is NoteMark -> {
                        val size = (m.size * g.shownW).coerceIn(4f, 200f)
                        m.text.split('\n').forEachIndexed { k, l ->
                            cs.beginText()
                            cs.setFont(font.font, size)
                            cs.setNonStrokingColor(red(m.color), green(m.color), blue(m.color))
                            cs.setTextMatrix(g.textAt(m.x, m.y + (size * (1f + k * 1.25f)) / g.shownH))
                            cs.showText(font.safe(l))
                            cs.endText()
                        }
                    }
                }
            }
            task.tick("Page ${p + 1}")
        }
        font.tell(task)
        doc.save(j.out)
        j.out
    }

    private fun red(c: Int) = ((c shr 16) and 0xFF) / 255f
    private fun green(c: Int) = ((c shr 8) and 0xFF) / 255f
    private fun blue(c: Int) = (c and 0xFF) / 255f
}

/** Maps fractions of the page as shown (top-left origin, rotation applied) to the PDF's own coordinates. */
internal class PageGeometry(page: PDPage) {
    private val box = page.seen
    private val rot = ((page.rotation % 360) + 360) % 360
    val shownW = if (rot % 180 != 0) box.height else box.width
    val shownH = if (rot % 180 != 0) box.width else box.height

    fun toPdf(a: Float, b: Float): Pair<Float, Float> {
        val (u, v) = when (rot) { 90 -> b to a; 180 -> (1f - a) to b; 270 -> (1f - b) to (1f - a); else -> a to (1f - b) }
        return (box.lowerLeftX + u * box.width) to (box.lowerLeftY + v * box.height)
    }

    /** From the page as shown (origin bottom left, sizes [shownW] × [shownH]) to the PDF's own coordinates: draw with this set. */
    fun upright(): Matrix = when (rot) {
        90 -> Matrix(0f, 1f, -1f, 0f, box.lowerLeftX + shownH, box.lowerLeftY)
        180 -> Matrix(-1f, 0f, 0f, -1f, box.lowerLeftX + shownW, box.lowerLeftY + shownH)
        270 -> Matrix(0f, -1f, 1f, 0f, box.lowerLeftX, box.lowerLeftY + shownW)
        else -> Matrix(1f, 0f, 0f, 1f, box.lowerLeftX, box.lowerLeftY)
    }

    /** A text matrix that writes upright (as the page is shown) with its baseline starting at (a, b). */
    fun textAt(a: Float, b: Float): Matrix {
        val (x, y) = toPdf(a, b)
        return Matrix.getRotateInstance(Math.toRadians(rot.toDouble()), x, y)
    }
}

/**
 * A font for text filex writes into PDFs: the phone's own Roboto/Noto when it can be embedded (most scripts),
 * else Helvetica. Characters the font can't show become "?" instead of failing the whole job.
 */
internal class PdfFont(doc: PDDocument, files: List<File> = Face.SANS.files.map { File("/system/fonts", it) }) {
    val font: PDFont = files
        .asSequence().filter { it.isFile }
        .mapNotNull { f -> runCatching { PDType0Font.load(doc, f) }.getOrNull() }
        .firstOrNull() ?: PDType1Font.HELVETICA
    private val ok = HashMap<Int, Boolean>()

    /** Every letter of [s] can be written with this font, and stands alone: joined scripts have to be drawn instead. */
    fun has(s: String): Boolean {
        if (s.any { Character.getDirectionality(it).let { d -> d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC } }) return false
        return s.codePoints().allMatch { cp -> cp >= 0x20 && ok.getOrPut(cp) { runCatching { font.encode(String(Character.toChars(cp))); true }.getOrDefault(false) } }
    }
    private val missing = LinkedHashSet<String>()

    /** Letters the font doesn't have (Arabic, Hindi, Chinese, emoji…) came out as "?": said, not left to be found later. */
    fun tell(task: TaskContext) {
        if (missing.isNotEmpty()) task.warn("The PDF font has no ${missing.take(12).joinToString(" ")}${if (missing.size > 12) " …" else ""}: shown as \"?\"")
    }

    fun safe(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            i += ch.length
            if (cp < 0x20) continue
            val has = ok.getOrPut(cp) { runCatching { font.encode(ch); true }.getOrDefault(false) }
            if (!has) missing += ch
            sb.append(if (has) ch else "?")
        }
        return sb.toString()
    }

    fun width(s: String, size: Float): Float = runCatching { font.getStringWidth(s) / 1000f * size }.getOrDefault(s.length * size * 0.5f)
}
