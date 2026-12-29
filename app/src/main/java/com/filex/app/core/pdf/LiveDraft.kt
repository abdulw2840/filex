package com.filex.app.core.pdf

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

/**
 * What a file looked like, to tell later whether it's still the same one: its size, its date and a few pieces of it.
 * Another date alone doesn't make it another file: Android's shared storage corrects the date shortly after something was
 * written, and programs that copy or sync change it as well.
 */
data class FileLook(val size: Long, val time: Long, val pieces: Long) {
    /** The same file in another place, or a new copy of it. */
    fun same(other: FileLook) = size == other.size && pieces == other.pieces
    fun fits(file: File) = file.isFile && file.length() == size && (file.lastModified() == time || runCatching { pieces(file) }.getOrNull() == pieces)

    companion object {
        fun of(file: File) = FileLook(file.length(), file.lastModified(), pieces(file))

        /** Its start, its end and two places in between, as one number. */
        private fun pieces(file: File): Long = RandomAccessFile(file, "r").use { f ->
            val sum = CRC32()
            val b = ByteArray(16 shl 10)
            for (i in 0..3) {
                f.seek((f.length() - b.size).coerceAtLeast(0) * i / 3)
                var n = 0
                while (n < b.size) { val r = f.read(b, n, b.size - n); if (r < 0) break; n += r }
                sum.update(b, 0, n)
            }
            sum.value
        }
    }
}

/** A file the pages come from, and how it looked then. */
data class LiveFile(val id: Int, val path: String, val look: FileLook)

/** Unsaved work, written down so it survives the app being closed. */
class LiveDraft(val doc: LiveDoc, val files: List<LiveFile>, val name: String, val saved: Long)

/**
 * Live editing as text and back. Only what the user made is in it: the PDFs stay where they are, passwords are never
 * written down. Anything that can't be read again makes the whole draft unusable, instead of losing a part unnoticed.
 */
object LiveJson {
    private const val VERSION = 1

    fun write(d: LiveDraft): String = JSONObject().apply {
        put("v", VERSION); put("name", d.name); put("saved", d.saved)
        put("files", JSONArray().apply { d.files.forEach { f -> put(JSONObject().put("id", f.id).put("path", f.path).put("size", f.look.size).put("time", f.look.time).put("pieces", f.look.pieces)) } })
        val doc = d.doc
        put("pages", JSONArray().apply { doc.pages.forEach { put(page(it)) } })
        put("words", JSONArray(doc.words))
        doc.watermark?.let { w ->
            put("watermark", JSONObject().put("text", w.text).put("image", w.image?.path ?: "").put("x", w.nx).put("y", w.ny).put("scale", w.scale)
                .put("turn", w.rotation).put("alpha", w.opacity).put("color", w.color).put("tiled", w.tiled).put("pages", w.pages))
        }
        doc.numbers?.let { n -> put("numbers", JSONObject().put("format", n.format).put("anchor", n.anchor.name).put("size", n.size).put("skip", n.skipFirst).apply { n.at?.let { put("x", it.x).put("y", it.y) } }) }
        doc.lines?.let { l ->
            put("lines", JSONObject().put("header", l.header).put("headerAlign", l.headerAlign).put("footer", l.footer).put("footerAlign", l.footerAlign)
                .put("size", l.size).put("skip", l.skipFirst))
        }
        put("form", JSONArray().apply { doc.form.forEach { (k, v) -> put(JSONObject().put("file", k.source).put("name", k.name).put("value", v)) } })
        doc.bookmarks?.let { l -> put("bookmarks", JSONArray().apply { l.forEach { put(JSONObject().put("title", it.title).put("page", it.page).put("level", it.level)) } }) }
        doc.info?.let { i -> put("info", JSONObject().put("title", i.title).put("author", i.author).put("subject", i.subject).put("keywords", i.keywords)) }
    }.toString()

    /** Null when it isn't a draft this version of filex can read completely. */
    fun read(s: String): LiveDraft? = runCatching {
        val o = JSONObject(s)
        if (o.getInt("v") != VERSION) return null
        val doc = LiveDoc(
            pages = o.getJSONArray("pages").objects().map(::readPage),
            words = o.getJSONArray("words").let { a -> List(a.length()) { a.getString(it) } },
            watermark = o.optJSONObject("watermark")?.let { w ->
                WatermarkSpec(w.getString("text"), w.getString("image").ifEmpty { null }?.let(::File), w.f("x"), w.f("y"), w.f("scale"), w.f("turn"), w.f("alpha"),
                    w.getInt("color"), w.getBoolean("tiled"), w.getString("pages"))
            },
            numbers = o.optJSONObject("numbers")?.let { n -> LiveNumbers(n.getString("format"), Anchor.valueOf(n.getString("anchor")), n.f("size"), n.getBoolean("skip"), if (n.has("x")) NumberAt(n.f("x"), n.f("y")) else null) },
            lines = o.optJSONObject("lines")?.let { l ->
                LiveLines(l.getString("header"), l.getInt("headerAlign"), l.getString("footer"), l.getInt("footerAlign"), l.f("size"), l.getBoolean("skip"))
            },
            form = o.getJSONArray("form").objects().associate { FieldKey(it.getInt("file"), it.getString("name")) to it.getString("value") },
            bookmarks = o.optJSONArray("bookmarks")?.objects()?.map { LiveBookmark(it.getString("title"), it.getLong("page"), it.getInt("level")) },
            info = o.optJSONObject("info")?.let { LiveInfo(it.getString("title"), it.getString("author"), it.getString("subject"), it.getString("keywords")) },
        )
        if (doc.pages.isEmpty()) return null
        val files = o.getJSONArray("files").objects().map { LiveFile(it.getInt("id"), it.getString("path"), FileLook(it.getLong("size"), it.getLong("time"), it.getLong("pieces"))) }
        LiveDraft(doc, files, o.getString("name"), o.getLong("saved"))
    }.getOrNull()

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
    private fun JSONObject.f(k: String): Float = getDouble(k).toFloat()

    private fun page(p: LivePage) = JSONObject().apply {
        put("id", p.id); put("turn", p.turn)
        when (val f = p.from) {
            is PageFrom.Pdf -> { put("kind", "pdf"); put("file", f.source); put("page", f.index) }
            is PageFrom.Blank -> { put("kind", "blank"); put("w", f.width); put("h", f.height) }
            is PageFrom.Picture -> { put("kind", "picture"); put("path", f.path); put("w", f.width); put("h", f.height) }
        }
        p.numberAt?.let { put("numberX", it.x); put("numberY", it.y) }
        p.tone?.let { t -> put("tone", t.kind.name); put("strength", t.strength) }
        p.crop?.let { c -> put("crop", numbers(floatArrayOf(c.top, c.bottom, c.left, c.right))) }
        put("marks", JSONArray().apply { p.marks.forEach { put(mark(it)) } })
    }

    private fun readPage(o: JSONObject) = LivePage(
        o.getLong("id"),
        when (o.getString("kind")) {
            "pdf" -> PageFrom.Pdf(o.getInt("file"), o.getInt("page"))
            "blank" -> PageFrom.Blank(o.f("w"), o.f("h"))
            "picture" -> PageFrom.Picture(o.getString("path"), o.f("w"), o.f("h"))
            else -> throw IllegalArgumentException("page")
        },
        o.getInt("turn"),
        o.optJSONArray("crop")?.let { c -> Margins(c.getDouble(0).toFloat(), c.getDouble(1).toFloat(), c.getDouble(2).toFloat(), c.getDouble(3).toFloat()) },
        o.getJSONArray("marks").objects().map(::readMark),
        if (o.has("tone")) LiveTone(Tone.valueOf(o.getString("tone")), o.f("strength")) else null,
        if (o.has("numberX")) NumberAt(o.f("numberX"), o.f("numberY")) else null,
    )

    private fun numbers(a: FloatArray) = JSONArray().apply { for (x in a) put(x) }
    private fun trail(a: JSONArray) = Trail(FloatArray(a.length()) { a.getDouble(it).toFloat() })
    private fun box(b: PdfBox) = numbers(floatArrayOf(b.left, b.top, b.right, b.bottom))
    private fun readBox(a: JSONArray) = PdfBox(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())

    private fun mark(m: LiveMark) = JSONObject().apply {
        put("id", m.id)
        if (m is LiveThing) { put("x", m.cx); put("y", m.cy); put("turn", m.turn) }
        when (m) {
            is LiveText -> {
                put("kind", "text"); put("text", m.text); put("size", m.size); put("color", m.color); put("face", m.face.name); put("bold", m.bold)
                put("align", m.align); m.back?.let { put("back", it) }; put("wrap", m.wrap); put("alpha", m.alpha)
            }
            is LivePicture -> {
                put("kind", "picture"); put("path", m.path); put("w", m.width); put("ratio", m.ratio); put("alpha", m.alpha)
                m.tone?.let { put("tone", it.name) }; m.plain?.let { put("plain", it) }
            }
            is LiveSign -> {
                put("kind", "sign"); put("lines", JSONArray().apply { m.lines.forEach { put(numbers(it.xy)) } }); put("ratio", m.ratio); put("w", m.width)
                put("color", m.color); put("pen", m.pen)
            }
            is LiveShape -> {
                put("kind", "shape"); put("shape", m.kind.name); put("w", m.width); put("h", m.height); put("color", m.color); put("line", m.line)
                m.fill?.let { put("fill", it) }
            }
            is LiveInk -> { put("kind", "ink"); put("line", numbers(m.trail.xy)); put("color", m.color); put("w", m.width); put("marker", m.marker) }
            is LiveBand -> { put("kind", "band"); put("boxes", JSONArray().apply { m.boxes.forEach { put(box(it)) } }); put("color", m.color); put("style", m.style.name) }
            is LiveHide -> { put("kind", "hide"); put("box", box(m.box)); put("color", m.color) }
        }
    }

    private fun readMark(o: JSONObject): LiveMark {
        val id = o.getLong("id")
        val x = o.optDouble("x", 0.0).toFloat(); val y = o.optDouble("y", 0.0).toFloat(); val turn = o.optDouble("turn", 0.0).toFloat()
        return when (o.getString("kind")) {
            "text" -> LiveText(id, x, y, turn, o.getString("text"), o.f("size"), o.getInt("color"), Face.valueOf(o.getString("face")), o.getBoolean("bold"),
                o.getInt("align"), if (o.has("back")) o.getInt("back") else null, o.f("wrap"), o.f("alpha"))
            "picture" -> LivePicture(id, x, y, turn, o.getString("path"), o.f("w"), o.f("ratio"), o.f("alpha"),
                if (o.has("tone")) Tone.valueOf(o.getString("tone")) else null, if (o.has("plain")) o.getString("plain") else null)
            "sign" -> LiveSign(id, x, y, turn, o.getJSONArray("lines").let { a -> List(a.length()) { trail(a.getJSONArray(it)) } }, o.f("ratio"), o.f("w"), o.getInt("color"), o.f("pen"))
            "shape" -> LiveShape(id, x, y, turn, ShapeKind.valueOf(o.getString("shape")), o.f("w"), o.f("h"), o.getInt("color"), o.f("line"), if (o.has("fill")) o.getInt("fill") else null)
            "ink" -> LiveInk(id, trail(o.getJSONArray("line")), o.getInt("color"), o.f("w"), o.getBoolean("marker"))
            "band" -> LiveBand(id, o.getJSONArray("boxes").let { a -> List(a.length()) { readBox(a.getJSONArray(it)) } }, o.getInt("color"), BandStyle.valueOf(o.getString("style")))
            "hide" -> LiveHide(id, readBox(o.getJSONArray("box")), o.getInt("color"))
            else -> throw IllegalArgumentException("mark")
        }
    }
}
