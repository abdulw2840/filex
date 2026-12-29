package com.filex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.TaskContext
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** PDFs made for the tests, and ways to look at what became of them. */
object Samples {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    /** Pictures to look at afterwards; the CI run keeps them. */
    val shots = File(ctx.filesDir, "shots").apply { mkdirs() }

    fun dir(name: String) = File(ctx.cacheDir, "t_$name").apply { deleteRecursively(); mkdirs() }

    class Log : TaskContext {
        val warnings = ArrayList<String>()
        var total = 0; var steps = 0
        override fun setTotals(items: Int, bytes: Long) { total = items }
        override fun progressBytes(n: Long) {}
        override fun step(name: String) { steps++ }
        override fun status(text: String) {}
        override fun warn(message: String) { warnings += message }
        override fun touched(dir: String) {}
    }

    fun PDDocument.write(page: PDPage, text: String, x: Float = 72f, y: Float = 700f, size: Float = 24f) {
        PDPageContentStream(this, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.beginText(); it.setFont(PDType1Font.HELVETICA, size); it.newLineAtOffset(x, y); it.showText(text); it.endText()
        }
    }

    private val lorem = listOf(
        "The quick brown fox jumps over the lazy dog while the", "report explains, line by line, what was agreed on in the", "meeting last week. Payment is due within thirty days.",
        "Account 4711-0815 belongs to Jane Example, Main Street 5.", "Everything else in this document is ordinary text that is", "only here so there is something to read and to mark.",
    )

    /**
     * A small report: a title and text on every page, a form on the last one, bookmarks, and links the way ordinary
     * programs write them.
     */
    fun report(f: File, titles: List<String> = listOf("ALPHA", "BRAVO", "CHARLIE", "DELTA"), form: Boolean = true, size: PDRectangle = PDRectangle.A4): File = f.also {
        PDDocument().use { d ->
            val pages = titles.map { PDPage(size).also(d::addPage) }
            pages.forEachIndexed { i, p ->
                d.write(p, titles[i], y = size.height - 100, size = 34f)
                lorem.forEachIndexed { k, l -> d.write(p, l, y = size.height - 150 - k * 22, size = 14f) }
                PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setNonStrokingColor(0.85f, 0.9f, 1f); cs.addRect(72f, 330f, size.width - 144, 120f); cs.fill()
                }
                d.write(p, "Figure ${i + 1}", x = size.width / 2 - 30, y = 385f, size = 14f)
            }
            for ((i, p) in pages.withIndex()) p.annotations.add(PDAnnotationLink().apply {
                rectangle = PDRectangle(72f, 330f, 100f, 20f); page = p
                destination = PDPageFitDestination().apply { page = pages[(i + 1) % pages.size] }
            })
            pages[0].annotations.add(PDAnnotationLink().apply { rectangle = PDRectangle(200f, 330f, 100f, 20f); page = pages[0]; action = PDActionURI().apply { uri = "https://example.com" } })
            val outline = PDDocumentOutline()
            pages.forEachIndexed { i, p -> outline.addLast(PDOutlineItem().apply { title = "Chapter ${titles[i]}"; setDestination(p) }) }
            d.documentCatalog.documentOutline = outline
            if (form) addForm(d, pages.last())
            d.documentInformation.title = "The report"
            d.save(f)
        }
    }

    /** [n] pages with only their number on them. */
    fun many(f: File, n: Int): File = f.also {
        PDDocument().use { d -> repeat(n) { i -> val p = PDPage(PDRectangle.A4); d.addPage(p); d.write(p, "PAGE ${i + 1}", size = 60f) }; d.save(f) }
    }

    private fun addForm(d: PDDocument, p: PDPage) {
        val form = PDAcroForm(d); d.documentCatalog.acroForm = form
        form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
        form.defaultAppearance = "/Helv 0 Tf 0 g"
        d.write(p, "Name", y = 282f, size = 14f); d.write(p, "City", y = 242f, size = 14f)
        for ((name, y) in listOf("name" to 274f, "city" to 234f)) {
            val field = PDTextField(form).apply { partialName = name; defaultAppearance = "/Helv 14 Tf 0 g" }
            form.fields.add(field)
            val w = field.widgets[0]
            w.rectangle = PDRectangle(130f, y, 250f, 26f); w.page = p; w.isPrinted = true
            p.annotations.add(w)
        }
    }

    /** A highlight made by another app: a comment, not part of the page. */
    fun addHighlight(f: File) {
        PDDocument.load(f).use { d ->
            val p = d.getPage(0)
            val h = p.cropBox.height
            p.annotations.add(PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply {
                rectangle = PDRectangle(72f, h - 156f, 300f, 20f); page = p
                color = com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor(floatArrayOf(1f, 0.9f, 0f), com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE)
                quadPoints = floatArrayOf(72f, h - 136f, 372f, h - 136f, 72f, h - 156f, 372f, h - 156f)
                constructAppearances(d)
            })
            d.save(f)
        }
    }

    fun picture(f: File, w: Int = 640, h: Int = 400): File = f.also {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF80CBC4.toInt())
        c.drawCircle(w / 2f, h / 2f, h / 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF7043.toInt() })
        f.outputStream().use { o -> b.compress(if (f.extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, o) }
    }

    /** A sheet of paper photographed in bad light: yellowish, dark towards one corner, on a dark table. */
    fun dimSheet(f: File, w: Int = 900, h: Int = 1200): File = f.also {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val light = 150f - 55f * x / w - 35f * y / h
            val table = x < w / 20 || x > w * 19 / 20 || y < h / 25 || y > h * 24 / 25
            val ink = !table && x in w / 8..w * 7 / 8 && y in h / 8..h * 7 / 8 && y % 48 < 14 && (x / 9) % 5 != 0
            val v = light * if (table) 0.2f else if (ink) 0.3f else 1f
            Color.rgb(v.toInt(), (v * 0.94f).toInt(), (v * 0.78f).toInt())
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        f.outputStream().use { o -> b.compress(Bitmap.CompressFormat.JPEG, 92, o) }
        b.recycle()
    }

    /** Pages with that photo ([photos] of them share the very same one) and a line of real text each; then one with text only. */
    fun scans(f: File, photo: File, photos: Int = 2): File = f.also {
        PDDocument().use { d ->
            val img = com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromStream(d, photo.inputStream())
            repeat(photos) { i ->
                val p = PDPage(PDRectangle.A4); d.addPage(p)
                PDPageContentStream(d, p).use { it.drawImage(img, 40f, 100f, 515f, 687f) }
                d.write(p, "CAPTION ${i + 1}", y = 40f, size = 20f)
            }
            val p = PDPage(PDRectangle.A4); d.addPage(p); d.write(p, "ONLY WORDS")
            d.save(f)
        }
    }

    /**
     * The cover of a report, made on a computer: coloured writing, a coloured field and a small logo, but no photo. With a
     * highlight from another app that says something.
     */
    fun cover(d: PDDocument): PDPage {
        val p = PDPage(PDRectangle.A4); d.addPage(p)
        val logo = Bitmap.createBitmap(108, 46, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1E88E5.toInt()); Canvas(this).drawCircle(30f, 23f, 14f, Paint().apply { color = 0xFFFFB300.toInt() }) }
        PDPageContentStream(d, p).use { cs ->
            cs.setNonStrokingColor(0.1f, 0.35f, 0.8f); cs.addRect(0f, 742f, 595f, 100f); cs.fill()
            cs.setNonStrokingColor(0.85f, 0.95f, 0.85f); cs.addRect(72f, 200f, 451f, 160f); cs.fill()
            cs.drawImage(com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(d, logo), 72f, 640f, 108f, 46f)
            for ((text, y, c) in listOf(Triple("COVER PAGE", 560f, floatArrayOf(0.8f, 0.1f, 0.1f)), Triple("Second line", 500f, floatArrayOf(0f, 0.5f, 0.2f)))) {
                cs.beginText(); cs.setNonStrokingColor(c[0], c[1], c[2]); cs.setFont(PDType1Font.HELVETICA_BOLD, 34f); cs.newLineAtOffset(72f, y); cs.showText(text); cs.endText()
            }
        }
        p.annotations.add(PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply {
            rectangle = PDRectangle(72f, 495f, 200f, 36f); page = p; contents = "Look at this again"
            color = com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor(floatArrayOf(1f, 0.9f, 0f), com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE)
            quadPoints = floatArrayOf(72f, 531f, 272f, 531f, 72f, 495f, 272f, 495f)
            constructAppearances(d)
        })
        return p
    }

    /** How strong the strongest colour is: 0 when everything is grey, 255 at most. */
    fun color(b: Bitmap): Int {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return px.maxOf { c -> maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c)) }
    }

    /** How bright a part of the picture is on average (fractions), 0 to 255. */
    fun light(b: Bitmap, l: Float, t: Float, r: Float, m: Float): Int {
        val x0 = (l * b.width).toInt(); val y0 = (t * b.height).toInt(); val w = (r * b.width).toInt() - x0; val h = (m * b.height).toInt() - y0
        val px = IntArray(w * h); b.getPixels(px, 0, w, x0, y0, w, h)
        return px.sumOf { c -> (Color.red(c) + Color.green(c) + Color.blue(c)) / 3 } / px.size
    }

    fun texts(f: File, password: String? = null): List<String> = (if (password == null) PDDocument.load(f) else PDDocument.load(f, password)).use { d ->
        (1..d.numberOfPages).map { n -> PDFTextStripper().apply { startPage = n; endPage = n }.getText(d).trim() }
    }

    /** Everything that can be read in the file, in any object, whether a page leads to it or not. */
    fun everything(f: File): String = PDDocument.load(f).use { d ->
        d.document.objects.joinToString("\n") { o ->
            val b = o.`object`
            (if (b is COSStream) runCatching { b.createInputStream().use { String(it.readBytes(), Charsets.ISO_8859_1) } }.getOrDefault("") else "") + " " + b
        }
    }

    fun render(f: File, page: Int, width: Int): Bitmap = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { r -> r.openPage(page).use { p ->
            Bitmap.createBitmap(width, (width * p.height / p.width.coerceAtLeast(1)).coerceIn(1, 8000), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); p.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        } }
    }

    fun pages(f: File) = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }

    /** Dots darker than [below] in a part of the picture (fractions). */
    fun dark(b: Bitmap, l: Float, t: Float, r: Float, m: Float, below: Int = 128): Int {
        val x0 = (l * b.width).toInt(); val y0 = (t * b.height).toInt(); val w = (r * b.width).toInt() - x0; val h = (m * b.height).toInt() - y0
        val px = IntArray(w * h); b.getPixels(px, 0, w, x0, y0, w, h)
        return px.count { c -> (Color.red(c) + Color.green(c) + Color.blue(c)) / 3 < below }
    }

    fun keep(b: Bitmap, name: String) { File(shots, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** Both pictures next to each other, and what's different between them. */
    fun keepBoth(a: Bitmap, b: Bitmap, name: String) {
        val out = Bitmap.createBitmap(a.width + b.width + 20, maxOf(a.height, b.height), Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.DKGRAY); drawBitmap(a, 0f, 0f, null); drawBitmap(b, a.width + 20f, 0f, null) }
        keep(out, name)
    }

    /**
     * How much of [a] looks different in [b]: dots whose surroundings (3 dots each way) don't have the same brightness.
     * Edges may be a dot apart, which is only how the two are smoothed.
     */
    /** [near]: so many dots higher, lower or to the side don't count; pictures made smaller in two ways often end up one apart. */
    fun unlike(a: Bitmap, b: Bitmap, near: Int = 0): Float {
        val w = minOf(a.width, b.width); val h = minOf(a.height, b.height)
        /** Sums of the brightness above and left of each dot: any square is four look-ups. */
        fun sums(x: Bitmap): LongArray {
            val px = IntArray(w * h); x.getPixels(px, 0, w, 0, 0, w, h)
            val s = LongArray((w + 1) * (h + 1))
            for (y in 0 until h) { var row = 0L; for (i in 0 until w) { val c = px[y * w + i]; row += Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11; s[(y + 1) * (w + 1) + i + 1] = s[y * (w + 1) + i + 1] + row } }
            return s
        }
        val p = sums(a); val q = sums(b)
        var bad = 0
        for (y in 0 until h) for (x in 0 until w) {
            val l = maxOf(0, x - 2); val r = minOf(w, x + 3); val t = maxOf(0, y - 2) * (w + 1); val m = minOf(h, y + 3) * (w + 1)
            val n = (r - l) * ((m - t) / (w + 1))
            val d = (p[m + r] - p[t + r] - p[m + l] + p[t + l]) - (q[m + r] - q[t + r] - q[m + l] + q[t + l])
            if (kotlin.math.abs(d) <= 3800L * n) continue
            fun moved(dx: Int, dy: Int): Boolean {
                val o = dy * (w + 1) + dx
                if (l + dx < 0 || r + dx > w || t + dy * (w + 1) < 0 || m + dy * (w + 1) > h * (w + 1)) return false
                return kotlin.math.abs((p[m + r] - p[t + r] - p[m + l] + p[t + l]) - (q[m + r + o] - q[t + r + o] - q[m + l + o] + q[t + l + o])) <= 3800L * n
            }
            if ((-near..near).none { dy -> (-near..near).any { dx -> moved(dx, dy) } }) bad++
        }
        return bad.toFloat() / (w * h)
    }
}
