package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import com.filex.app.core.ops.TaskContext
import com.filex.app.util.Format
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Everything it takes to write a PDF that was edited live. [files]: each opened file the way filex can read it (without
 * its password). [original]: the file it started from; [name] is what {file} in a header stands for.
 */
data class LiveJob(
    val doc: LiveDoc, val files: Map<Int, File>, val output: LiveOutput, val name: String, val original: File?, val out: File,
) : PdfJob { override val password: String? get() = null }

private fun Affine.pdf() = Matrix(a, b, c, d, e, f)

/**
 * Writes a live-edited PDF. The first opened file is changed in place, so its form, bookmarks and info stay; pages from
 * other files are brought in. Then, in this order: what's on the pages, turning and cropping, blacking out, what goes on
 * every page, and finally size and password. [PdfTools.run] writes to a temporary file and swaps it in when it's done.
 */
internal object LiveExport {
    /** The steps report pages; how many steps there are is known here. */
    private class Steps(private val task: TaskContext) : TaskContext by task {
        override fun setTotals(items: Int, bytes: Long) {}
    }

    private fun tick(task: TaskContext, page: Int) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        task.step("Page ${page + 1}")
    }

    fun run(j: LiveJob, outer: TaskContext): File {
        val pages = j.doc.pages
        if (pages.isEmpty()) throw IllegalArgumentException("A PDF needs at least one page")
        val task = Steps(outer)
        val picture = j.output.flatten
        // As pictures, the pages lose their colours on the way.
        val gray = j.output.gray && !picture
        val every = j.doc.watermark != null || j.doc.numbers != null || j.doc.lines?.empty == false
        val enhanced = pages.any { it.tone != null && it.from is PageFrom.Pdf }
        val steps = 1 + listOf(enhanced, j.doc.hides, every, picture, gray, j.output.shrink != null && !picture).count { it }
        outer.setTotals(pages.size * steps, 0)

        val temps = ArrayList<File>()
        val open = ArrayList<PDDocument>()
        fun temp() = File(System.getProperty("java.io.tmpdir") ?: throw java.io.IOException("No temporary folder"), "filex_live_${System.nanoTime()}.pdf").also { temps += it }
        fun load(f: File) = PdfTools.load(f, null).also { it.isAllSecurityToBeRemoved = true; open += it }
        /** Saves [d], closes everything that's open and goes on with what was saved. */
        fun reload(d: PDDocument): File { val f = temp(); d.save(f); open.forEach { runCatching { it.close() } }; open.clear(); return f }
        try {
            outer.status("Putting the pages together…")
            val sources = pages.mapNotNull { (it.from as? PageFrom.Pdf)?.source }.toSortedSet().associateWith { id ->
                load(j.files[id]?.takeIf { it.isFile } ?: throw java.io.FileNotFoundException("One of the opened files is gone (moved or deleted?)"))
            }
            val first = sources.keys.firstOrNull()
            var doc = first?.let { sources.getValue(it) } ?: PDDocument(MemoryUsageSetting.setupMixed(64L shl 20)).also { open += it }
            if (runCatching { doc.signatureDictionaries.isNotEmpty() }.getOrDefault(false)) {
                outer.warn("The original has a digital signature. It doesn't count for a changed copy; the original keeps it.")
            }
            val made = collect(j, doc, first, sources, task)

            // Before anything is put on the pages: only what they came with. Several at a time, each page in its turn.
            if (enhanced) {
                outer.status("Enhancing the pages…")
                val tones = PdfTone(doc)
                val colorless = PdfGray(doc)
                fun tone(i: Int) = pages[i].tone?.takeIf { it.strength > 0f && pages[i].from is PageFrom.Pdf }
                Hands.inOrder(
                    pages.indices, bytes = { i -> if (tone(i) != null) PdfPhotos.weight(made[i]) else 0L },
                    start = { i ->
                        val t = tone(i)
                        val p = t?.let { tones.begin(made[i], it) }
                        // Black and white is for the whole page, with what others marked on it.
                        if (t?.kind == Tone.INK) PdfShow.bakeComments(doc, made[i]);
                        { p?.work(wide = false); p }
                    },
                    take = { i, p ->
                        val t = tone(i)
                        if (p != null && p.finish().failed > 0) outer.warn("Page ${i + 1}: a photo couldn't be enhanced" + if (t?.kind == Tone.INK) " and is only grey" else " and stays as it was")
                        if (t?.kind == Tone.INK) colorless.cover(made[i], t.strength)
                        tick(task, i)
                    },
                )
                outer.status("Putting the pages together…")
            }

            // Marks under a blacked-out area have to be on the page before it's covered; the ones over it come afterwards.
            val writer = LiveWriter(doc)
            val boxes = HashMap<Int, List<PdfBox>>()
            // By area, not by where it is: the same place on two pages can have two colours.
            val colors = IdentityHashMap<PdfBox, Int>()
            val later = HashMap<Int, Pair<List<LiveMark>, SheetMap>>()
            val words = j.doc.words.filter { PdfSearch.squash(it).length >= 2 }
            fun says(text: String) = words.any { PdfSearch.hasLoose(text, it) }
            fun says(m: LiveMark) = m is LiveText && says(m.text)
            pages.forEachIndexed { i, lp ->
                val p = made[i]
                val g = PageGeometry(p)
                val map = SheetMap(g.shownW, g.shownH, lp.turn, lp.crop)
                // Areas on a part that's cropped off hide nothing.
                val areas = lp.marks.filterIsInstance<LiveHide>().mapNotNull { h -> map.shownBox(h.box)?.also { colors[it] = h.color } }
                val last = if (areas.isEmpty()) -1 else lp.marks.indexOfLast { it is LiveHide }
                if (lp.from is PageFrom.Pdf && lp.marks.isNotEmpty()) PdfShow.bakeUnder(doc, p) { b -> b.inWidths(g.shownH / g.shownW).let { on -> lp.marks.any { covers(it, on, LiveFonts.size) } } }
                val hide = ArrayList(areas)
                // A word that's to go has to be there when it's looked for, also in a text that lies over a blacked-out area.
                val (now, over) = lp.marks.withIndex().filter { it.value !is LiveHide }.partition { (k, m) -> last < 0 || k < last || says(m) }
                val under = now.map { it.value }.filter { m ->
                    if (m !is LiveText || !says(m) || !writer.asPicture(m)) return@filter true
                    // Added as a picture, nobody can find the word in it: all of the text goes.
                    val b = boxAround(m, LiveFonts.size); val more = m.size * 0.4f
                    map.shownBox(PdfBox(b.left - more, b.top - more, b.right + more, b.bottom + more))?.let { hide += it } != null
                }
                writer.draw(p, under, g.upright(), g.shownW, g.shownH)
                if (hide.isNotEmpty()) boxes[i] = hide
                if (over.isNotEmpty()) later[i] = over.map { it.value } to map
                lp.crop?.let { PdfEdits.crop(p, it) }
                if (lp.turn != 0) p.rotation = quarter(p.rotation + lp.turn)
                tick(task, i)
            }
            PdfPages.arrange(doc, made)
            j.doc.bookmarks?.let { l ->
                val at = pages.withIndex().associate { (i, p) -> p.id to i }
                PdfEdits.writeBookmarks(doc, l.mapNotNull { b -> at[b.page]?.let { BookmarkEntry(b.title, it, b.level) } })
            }
            writer.tell(outer)

            if (j.doc.hides) {
                val before = reload(doc)
                val after = temp()
                outer.status("Blacking out…")
                PdfEdits.redact(RedactJob(before, j.doc.words, boxes, after, null, mustFind = false, colors = colors), task)
                doc = load(after)
                if (later.isNotEmpty()) {
                    val over = LiveWriter(doc)
                    for ((i, l) in later) {
                        // The page is a new sheet now: upright, and already turned and cropped.
                        val (marks, map) = l
                        val p = doc.getPage(i)
                        val fit = Affine.scale(p.mediaBox.width / map.width, p.mediaBox.height / map.height)
                        over.draw(p, marks, map.fromPointsUp().then(fit).pdf(), map.baseW, map.baseH)
                    }
                    over.tell(outer)
                }
            }
            if (every) {
                outer.status("Adding what goes on every page…")
                val stamps = LiveWriter(doc)
                val ratios = HashMap<String, Float?>()
                val told = HashSet<String>()
                doc.pages.forEachIndexed { i, p ->
                    val g = PageGeometry(p)
                    val marks = LiveLayers.of(j.doc, i, g.shownW, g.shownH, j.name) { path -> ratios.getOrPut(path) { ratioOf(path) } }
                    // What's blacked out doesn't come back with them.
                    words.filter { w -> w !in told && marks.any { it is LiveText && PdfSearch.hasLoose(it.text, w) } }.takeIf { it.isNotEmpty() }?.let {
                        told += it
                        outer.warn("A watermark, header, footer or page number says ${it.joinToString(", ") { w -> "\"$w\"" }}, which you blacked out, so it was left out")
                    }
                    stamps.draw(p, marks.filterNot(::says), g.upright(), g.shownW, g.shownH)
                    tick(task, i)
                }
                stamps.tell(outer)
            }
            val info = j.doc.info ?: doc.documentInformation.let { LiveInfo(it.title.orEmpty(), it.author.orEmpty(), it.subject.orEmpty(), it.keywords.orEmpty()) }
            if (listOf(info.title, info.author, info.subject, info.keywords).any(::says)) outer.warn("The document info says a word you blacked out, so that part of it was left out")
            var shrunk = 0
            if (picture) {
                outer.status(if (j.output.gray) "Making it smaller, in black and white…" else "Making it smaller…")
                val before = reload(doc)
                val after = temp()
                // The pages become new ones: the bookmarks to them are put back.
                val marks = runCatching { PdfEdits.readBookmarks(before, null) }.getOrDefault(emptyList())
                PdfTools.rasterize(PdfJob.Rasterize(before, j.output.shrink ?: CompressPreset.HIGH, j.output.gray, after, null), task)
                if (j.output.shrink != null && after.length() >= before.length()) {
                    outer.warn("As pictures, these pages take more room than with their text (${Format.size(before.length())} → ${Format.size(after.length())}). \"As it is\" gives the smaller file.")
                }
                doc = load(after)
                if (marks.isNotEmpty()) PdfEdits.writeBookmarks(doc, marks)
            } else {
                j.output.shrink?.let { s ->
                    outer.status("Making it smaller…")
                    shrunk = PdfTools.shrinkPictures(doc, s) { tick(task, it) }
                    if (shrunk == 0) outer.warn("There are no pictures inside that could get smaller, so the size stays about the same.")
                }
                if (gray) {
                    outer.status("Making it black and white…")
                    PdfShow.bake(doc, remarks = true)
                    val colorless = PdfGray(doc)
                    doc.pages.forEachIndexed { i, p -> colorless.cover(p); tick(task, i) }
                }
            }
            if (picture || j.doc.info != null) doc.documentInformation = doc.documentInformation.apply {
                fun fit(s: String) = s.takeIf { it.isNotBlank() && !says(it) }
                title = fit(info.title); author = fit(info.author); subject = fit(info.subject); keywords = fit(info.keywords)
            }
            // The same facts are kept there a second time, and many apps show those.
            if (j.doc.info != null) doc.documentCatalog.cosObject.removeItem(COSName.METADATA)
            j.output.lock?.let { PdfTools.lock(doc, it) }
            outer.status("Saving…")
            doc.save(j.out)
            open.forEach { runCatching { it.close() } }; open.clear()
            val before = sources.keys.sumOf { j.files[it]?.length() ?: 0L }
            if (shrunk > 0 && before > 0 && j.out.length() >= before) outer.warn("It didn't get smaller (${Format.size(before)} → ${Format.size(j.out.length())}): what was added takes more room than was saved.")

            outer.status("Checking the result…")
            val there = PdfTools.load(j.out, j.output.lock?.password).use { it.numberOfPages }
            if (there != pages.size) throw IllegalStateException("The saved PDF came out with $there instead of ${pages.size} pages, so it wasn't kept")
            return j.out
        } finally {
            open.forEach { runCatching { it.close() } }
            temps.forEach { it.delete() }
        }
    }

    /** The PDF pages behind the pages of [j], in their order; not yet arranged. */
    private fun collect(j: LiveJob, doc: PDDocument, first: Int?, sources: Map<Int, PDDocument>, task: TaskContext): List<PDPage> {
        val pages = j.doc.pages
        for ((id, d) in sources) {
            val answers = j.doc.form.filterKeys { it.source == id }.mapKeys { it.key.name }
            if (answers.isNotEmpty()) PdfEdits.fill(d, answers) { name, problem -> if (problem != null) task.warn("$name: $problem") }
            // Only one form fits in a PDF: the answers in an added file become part of its pages.
            if (d !== doc) PdfShow.bake(d, answersOnly = true)
        }
        val made = arrayOfNulls<PDPage>(pages.size)
        val own = doc.pages.toList()
        // All pages of one file together, so links among them still work.
        for ((id, d) in sources) if (d !== doc) {
            val at = pages.indices.filter { (pages[it].from as? PageFrom.Pdf)?.source == id }
            PdfPages.bring(doc, d, at.map { (pages[it].from as PageFrom.Pdf).index }).forEachIndexed { k, p -> made[at[k]] = p }
        }
        // Photos that are pages themselves: read and packed side by side.
        Hands.inOrder(
            pages.indices.filter { pages[it].from is PageFrom.Picture }, bytes = { 40L shl 20 },
            start = { i -> val f = pages[i].from as PageFrom.Picture; { packed(f, pages[i].tone) } },
            take = { i, jpeg -> made[i] = picturePage(doc, pages[i].from as PageFrom.Picture, jpeg) },
        )
        val used = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
        pages.forEachIndexed { i, lp ->
            when (val f = lp.from) {
                is PageFrom.Pdf -> if (f.source == first) {
                    val p = own.getOrNull(f.index) ?: throw IllegalArgumentException("Page ${f.index + 1} can't be read")
                    made[i] = if (used.add(p.cosObject)) p else PdfPages.twin(doc, p)
                }
                is PageFrom.Blank -> made[i] = PDPage(PDRectangle(f.width, f.height))
                is PageFrom.Picture -> Unit
            }
        }
        return made.map { it ?: throw IllegalStateException("A page is missing") }
    }

    /** How high a picture is for its width, the right way up. */
    private fun ratioOf(path: String): Float? = PdfTools.decodeSampled(File(path), 200)?.let { b -> (b.height.toFloat() / b.width).also { b.recycle() } }

    /** The photo of a page as it goes into the PDF; needs nothing of it. */
    private fun packed(f: PageFrom.Picture, tone: LiveTone?): Jpeg {
        val read = PdfTools.decodeSampled(File(f.path), 3000) ?: throw IllegalArgumentException("One of the pictures can't be read any more")
        // Whatever is see-through shows the paper.
        val flat = if (solid(read)) read else Bitmap.createBitmap(read.width, read.height, Bitmap.Config.ARGB_8888).also { o ->
            Canvas(o).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(read, 0f, 0f, null) }
            o.setHasAlpha(false)
            read.recycle()
        }
        // The photo is all of the page: changed the way the screen shows it.
        return Jpeg.of(if (tone == null) flat else PageLight.of(flat, listOf(PageLight.WHOLE)).change(flat, tone, wide = false), 92)
    }

    private fun picturePage(doc: PDDocument, f: PageFrom.Picture, jpeg: Jpeg): PDPage {
        val page = PDPage(PDRectangle(f.width, f.height))
        val img = jpeg.into(doc)
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { it.drawImage(img, 0f, 0f, f.width, f.height) }
        return page
    }
}

/** Nothing in [b] is see-through. Then it's marked so: a PDF would keep a second picture just to say it. */
private fun solid(b: Bitmap): Boolean {
    if (!b.hasAlpha()) return true
    val row = IntArray(b.width)
    for (y in 0 until b.height) { b.getPixels(row, 0, b.width, 0, y, b.width, 1); if (row.any { it ushr 24 != 255 }) return false }
    b.setHasAlpha(false)
    return true
}

/** Puts marks into the pages of [doc]: letters as real text, drawings as lines, sharp at any size. */
internal class LiveWriter(private val doc: PDDocument) {
    private val fonts = HashMap<Face, PdfFont>()
    /** A stamp that's on every page is in the file once. */
    private val pictures = HashMap<String, PDImageXObject>()
    private val states = HashMap<Pair<Float, Boolean>, PDExtendedGraphicsState>()
    private val painter = LivePainter { null }
    private var drawn = false

    private fun font(face: Face) = fonts.getOrPut(face) { PdfFont(doc, listOfNotNull(LiveFonts.file(face)) + Face.SANS.files.map { File("/system/fonts", it) }) }

    /** [t] has letters the PDF font doesn't, so it goes in as a picture. */
    fun asPicture(t: LiveText): Boolean = LiveFonts.block(t).lines.any { !font(t.face).has(it) }

    fun tell(task: TaskContext) { if (drawn) task.warn("Text the PDF font has no letters for was added as a picture: it looks right, but can't be selected.") }

    /** [toPage]: from points on the page as it was shown while editing (origin bottom left, [w] × [h]) to the page's own. */
    fun draw(page: PDPage, marks: List<LiveMark>, toPage: Matrix, w: Float, h: Float) {
        if (marks.isEmpty()) return
        PdfPages.own(page)
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.transform(toPage)
            for (m in marks) {
                cs.saveGraphicsState()
                when (m) {
                    is LiveInk -> {
                        if (m.marker) cs.setGraphicsStateParameters(state(1f, true))
                        stroke(cs, m.color, m.width * w)
                        LiveShapes.trail(m.trail, Pen(cs, w, 0f, h))
                        cs.stroke()
                    }
                    is LiveBand -> for (b in m.boxes) band(cs, b, m, w, h)
                    is LiveHide -> Unit
                    is LiveThing -> {
                        cs.transform(Affine.turn(-m.turn).then(Affine.move(m.cx * w, h - m.cy * w)).pdf())
                        when (m) {
                            is LiveText -> if (m.alpha < 0.995f) group(cs, m, w) else text(cs, m, w)
                            is LivePicture -> picture(cs, m, w)
                            is LiveSign -> {
                                val k = m.width * w
                                stroke(cs, m.color, m.pen * k)
                                for (t in m.lines) { LiveShapes.trail(t, Pen(cs, k, -k / 2, k * m.ratio / 2)); cs.stroke() }
                            }
                            is LiveShape -> shape(cs, m, w)
                        }
                    }
                }
                cs.restoreGraphicsState()
            }
        }
    }

    /** From y down, in page widths, to y up, in points. */
    private class Pen(val cs: PDPageContentStream, val k: Float, val left: Float, val top: Float) : LivePen {
        override fun move(x: Float, y: Float) = cs.moveTo(left + x * k, top - y * k)
        override fun line(x: Float, y: Float) = cs.lineTo(left + x * k, top - y * k)
        override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) =
            cs.curveTo(left + x1 * k, top - y1 * k, left + x2 * k, top - y2 * k, left + x * k, top - y * k)
        override fun close() = cs.closePath()
    }

    private fun state(alpha: Float, soak: Boolean) = states.getOrPut(alpha to soak) {
        PDExtendedGraphicsState().apply {
            nonStrokingAlphaConstant = alpha; strokingAlphaConstant = alpha
            if (soak) blendMode = BlendMode.MULTIPLY
        }
    }

    private fun stroke(cs: PDPageContentStream, color: Int, width: Float) {
        cs.setStrokingColor(red(color), green(color), blue(color))
        cs.setLineWidth(width.coerceAtLeast(0.2f))
        cs.setLineCapStyle(1); cs.setLineJoinStyle(1)
    }

    private fun fill(cs: PDPageContentStream, color: Int) = cs.setNonStrokingColor(red(color), green(color), blue(color))

    private fun band(cs: PDPageContentStream, b: PdfBox, m: LiveBand, w: Float, h: Float) {
        val tall = b.bottom - b.top
        val r = when (m.style) { BandStyle.MARK -> b; BandStyle.UNDER -> LiveBands.under(b, tall); BandStyle.STRIKE -> LiveBands.strike(b, tall) }
        if (m.style == BandStyle.MARK) cs.setGraphicsStateParameters(state(1f, true))
        fill(cs, m.color)
        cs.addRect(r.left * w, h - r.bottom * w, (r.right - r.left) * w, (r.bottom - r.top) * w)
        cs.fill()
    }

    private fun shape(cs: PDPageContentStream, s: LiveShape, w: Float) {
        val inside = s.fill?.takeIf { s.kind == ShapeKind.BOX || s.kind == ShapeKind.CIRCLE }
        stroke(cs, s.color, s.line * w)
        inside?.let { fill(cs, it) }
        LiveShapes.shape(s.kind, s.width, s.height, s.line, Pen(cs, w, 0f, 0f))
        if (inside != null) cs.fillAndStroke() else cs.stroke()
    }

    /** See-through as a whole: letters, their outline and their background don't shine through each other. */
    private fun group(cs: PDPageContentStream, t: LiveText, w: Float) {
        val b = LiveFonts.block(t)
        val x = (b.width / 2 + t.size) * w; val y = (b.height / 2 + t.size) * w
        val form = PDFormXObject(doc)
        form.bBox = PDRectangle(-x, -y, 2 * x, 2 * y)
        form.resources = PDResources()
        form.cosObject.setItem(COSName.GROUP, COSDictionary().apply { setItem(COSName.TYPE, COSName.GROUP); setItem(COSName.S, COSName.TRANSPARENCY) })
        form.cosObject.createOutputStream(COSName.FLATE_DECODE).use { o -> PDPageContentStream(doc, form, o).use { text(it, t, w) } }
        cs.setGraphicsStateParameters(state(t.alpha.coerceIn(0.02f, 1f), false))
        cs.drawForm(form)
    }

    private fun text(cs: PDPageContentStream, t: LiveText, w: Float) {
        val b = LiveFonts.block(t)
        val left = -b.width / 2; val top = -b.height / 2
        t.back?.let {
            fill(cs, it)
            val p = LiveTexts.PAD * t.size
            cs.addRect((left - p) * w, (top - p / 2) * w, (b.width + 2 * p) * w, (b.height + p) * w)
            cs.fill()
        }
        val f = font(t.face)
        if (b.lines.any { !f.has(it) }) {
            // Emoji and joined scripts: drawn by Android, exactly as they were on the screen.
            drawn = true
            val d = painter.textPicture(t, w * 300f / 72f)
            val img = try { LosslessFactory.createFromImage(doc, d.bitmap) } finally { d.bitmap.recycle() }
            cs.drawImage(img, -d.width / 2 * w, -d.height / 2 * w, d.width * w, d.height * w)
            return
        }
        val size = t.size * w
        fill(cs, t.color)
        if (t.bold) { cs.setStrokingColor(red(t.color), green(t.color), blue(t.color)); cs.setLineWidth(size * LiveTexts.BOLD); cs.setLineJoinStyle(1) }
        b.lines.forEachIndexed { i, l ->
            if (l.isEmpty()) return@forEachIndexed
            cs.beginText()
            cs.setFont(f.font, size)
            if (t.bold) cs.setRenderingMode(RenderingMode.FILL_STROKE)
            cs.newLineAtOffset((left + LiveTexts.start(t, b, i)) * w, -(top + (i * LiveTexts.LINE + LiveTexts.BASE) * t.size) * w)
            cs.showText(l)
            cs.endText()
        }
    }

    private fun picture(cs: PDPageContentStream, p: LivePicture, w: Float) {
        val img = pictures.getOrPut(p.path) {
            val bmp = PdfTools.decodeSampled(File(p.path), 2400) ?: throw IllegalArgumentException("One of the pictures can't be read any more")
            try {
                // Drawings, logos and cut-out signatures stay exact; photos would only make the file huge that way.
                if (!solid(bmp) && bmp.width.toLong() * bmp.height <= 2_500_000) LosslessFactory.createFromImage(doc, bmp) else JPEGFactory.createFromImage(doc, bmp, 0.92f)
            } finally {
                bmp.recycle()
            }
        }
        if (p.alpha < 0.995f) cs.setGraphicsStateParameters(state(p.alpha.coerceIn(0.02f, 1f), false))
        val x = p.width * w; val y = x * p.ratio
        cs.drawImage(img, -x / 2, -y / 2, x, y)
    }

    private fun red(c: Int) = ((c shr 16) and 0xFF) / 255f
    private fun green(c: Int) = ((c shr 8) and 0xFF) / 255f
    private fun blue(c: Int) = (c and 0xFF) / 255f
}
