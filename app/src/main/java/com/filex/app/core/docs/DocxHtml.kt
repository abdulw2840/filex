package com.filex.app.core.docs

import org.w3c.dom.Element
import java.io.File

/**
 * DOCX → self-contained HTML (same idea as docx-preview, which Paperwren uses): walk word/document.xml
 * and emit semantic HTML — headings, lists, tables (with col/row spans), runs with their formatting,
 * hyperlinks, images (extracted next to the HTML), footnotes. All text is escaped; no scripts.
 */
class DocxHtml(private val pkg: OoxmlPackage, private val outDir: File) {
    private val docPart = "word/document.xml"
    private val rels = pkg.rels(docPart)
    private val styles = HashMap<String, StyleInfo>()
    private val numFormats = HashMap<String, HashMap<Int, Boolean>>() // numId -> (ilvl -> ordered)
    private val footnotes = ArrayList<String>()
    private val footnoteBodies = HashMap<String, Element>()
    private val out = StringBuilder(64 * 1024)
    private val listStack = ArrayList<Boolean>() // ordered?

    private data class StyleInfo(val heading: Int, val title: Boolean, val basedOn: String?, val quote: Boolean, val code: Boolean)

    fun render(): String {
        loadStyles(); loadNumbering(); loadFootnotes()
        val body = pkg.xml(docPart)?.child("body") ?: throw IllegalStateException("Not a Word document (word/document.xml missing)")
        out.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        out.append("<style>").append(CSS).append("</style></head><body><article class=\"page\">")
        blocks(body)
        closeLists()
        if (footnotes.isNotEmpty()) {
            out.append("<hr class=\"fn\"><ol class=\"footnotes\">")
            footnotes.forEach { out.append("<li>").append(it).append("</li>") }
            out.append("</ol>")
        }
        out.append("</article></body></html>")
        return out.toString()
    }

    // ------------------------------------------------------------------ parts

    private fun loadStyles() {
        val root = pkg.xml("word/styles.xml") ?: return
        for (s in root.children("style")) {
            val id = s.attr("styleId") ?: continue
            val name = s.child("name")?.attr("val")?.lowercase() ?: ""
            val outline = s.path("pPr", "outlineLvl")?.attr("val")?.toIntOrNull()
            val heading = Regex("""heading (\d)""").find(name)?.groupValues?.get(1)?.toIntOrNull()
                ?: outline?.plus(1)?.takeIf { it in 1..6 } ?: 0
            styles[id] = StyleInfo(
                heading = heading.coerceAtMost(6),
                title = name == "title" || name == "subtitle",
                basedOn = s.child("basedOn")?.attr("val"),
                quote = "quote" in name,
                code = "code" in name || "html preformatted" in name,
            )
        }
    }

    private fun style(id: String?): StyleInfo? {
        var cur = id; var depth = 0
        var found: StyleInfo? = null
        while (cur != null && depth++ < 10) {
            val s = styles[cur] ?: break
            if (found == null) found = s
            if (s.heading > 0 || s.title) return s
            cur = s.basedOn
        }
        return found
    }

    private fun loadNumbering() {
        val root = pkg.xml("word/numbering.xml") ?: return
        val abstract = HashMap<String, HashMap<Int, Boolean>>()
        for (a in root.children("abstractNum")) {
            val levels = HashMap<Int, Boolean>()
            for (l in a.children("lvl")) {
                val fmt = l.child("numFmt")?.attr("val") ?: "decimal"
                levels[l.attr("ilvl")?.toIntOrNull() ?: 0] = fmt != "bullet" && fmt != "none"
            }
            abstract[a.attr("abstractNumId") ?: continue] = levels
        }
        for (n in root.children("num")) {
            val id = n.attr("numId") ?: continue
            val abs = n.child("abstractNumId")?.attr("val") ?: continue
            numFormats[id] = abstract[abs] ?: continue
        }
    }

    private fun loadFootnotes() {
        val root = pkg.xml("word/footnotes.xml") ?: return
        for (f in root.children("footnote")) f.attr("id")?.let { footnoteBodies[it] = f }
    }

    // ------------------------------------------------------------------ blocks

    private fun blocks(container: Element) {
        for (e in container.children()) when (e.local) {
            "p" -> paragraph(e)
            "tbl" -> { closeLists(); table(e) }
            "sdt" -> e.child("sdtContent")?.let { blocks(it) }
            "customXml", "smartTag" -> blocks(e)
            "altChunk" -> Unit
        }
    }

    private fun paragraph(p: Element) {
        val pPr = p.child("pPr")
        val styleId = pPr?.child("pStyle")?.attr("val")
        val st = style(styleId)
        val numPr = pPr?.child("numPr")
        val numId = numPr?.child("numId")?.attr("val")
        val ilvl = numPr?.child("ilvl")?.attr("val")?.toIntOrNull() ?: 0
        val isList = numId != null && numId != "0" && (st?.heading ?: 0) == 0 && st?.title != true

        val inner = StringBuilder()
        inline(p, inner)
        val pageBreakBefore = pPr?.child("pageBreakBefore").flag()
        if (pageBreakBefore) out.append("<hr class=\"pb\">")

        val align = when (pPr?.child("jc")?.attr("val")) {
            "center" -> "center"; "right", "end" -> "right"; "both", "distribute" -> "justify"; else -> null
        }
        val indent = pPr?.child("ind")?.let { (it.attr("left") ?: it.attr("start"))?.toIntOrNull() }?.takeIf { it > 0 && !isList }
        val css = buildString {
            align?.let { append("text-align:$it;") }
            indent?.let { append("margin-left:${(it / 20.0 * 1.333).toInt().coerceAtMost(400)}px;") }
        }
        val styleAttr = if (css.isEmpty()) "" else " style=\"$css\""

        if (isList) {
            val ordered = numFormats[numId]?.get(ilvl) ?: false
            while (listStack.size > ilvl + 1) closeList()
            while (listStack.size < ilvl + 1) { listStack.add(ordered); out.append(if (ordered) "<ol>" else "<ul>") }
            if (listStack.last() != ordered) { closeList(); listStack.add(ordered); out.append(if (ordered) "<ol>" else "<ul>") }
            out.append("<li$styleAttr>").append(inner.ifEmpty { "&nbsp;" }).append("</li>")
            return
        }
        closeLists()
        val text = inner.ifEmpty { "&nbsp;" }
        when {
            st?.title == true -> out.append("<h1 class=\"title\"$styleAttr>").append(text).append("</h1>")
            (st?.heading ?: 0) > 0 -> { val h = st!!.heading; out.append("<h$h$styleAttr>").append(text).append("</h$h>") }
            st?.quote == true -> out.append("<blockquote$styleAttr>").append(text).append("</blockquote>")
            st?.code == true -> out.append("<pre$styleAttr>").append(text).append("</pre>")
            else -> out.append("<p$styleAttr>").append(text).append("</p>")
        }
    }

    private fun closeList() { val o = listStack.removeAt(listStack.lastIndex); out.append(if (o) "</ol>" else "</ul>") }
    private fun closeLists() { while (listStack.isNotEmpty()) closeList() }

    // ------------------------------------------------------------------ inline

    private fun inline(container: Element, sb: StringBuilder) {
        for (e in container.children()) when (e.local) {
            "r" -> run(e, sb)
            "hyperlink" -> {
                val href = e.relId()?.let { rels[it] }?.takeIf { it.external }?.target
                    ?: e.attr("anchor")?.let { "#$it" }
                val safe = href?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") || it.startsWith("#") }
                if (safe != null) sb.append("<a href=\"").append(esc(safe)).append("\">")
                inline(e, sb)
                if (safe != null) sb.append("</a>")
            }
            "ins", "smartTag", "customXml", "fldSimple", "dir", "bdo" -> inline(e, sb)
            "sdt" -> e.child("sdtContent")?.let { inline(it, sb) }
            "bookmarkStart" -> e.attr("name")?.takeIf { !it.startsWith("_") }?.let { sb.append("<a id=\"").append(esc(it)).append("\"></a>") }
            "oMath", "oMathPara" -> sb.append("<i>").append(esc(e.textContent ?: "")).append("</i>")
        }
    }

    private fun run(r: Element, sb: StringBuilder) {
        val rPr = r.child("rPr")
        val content = StringBuilder()
        for (c in r.children()) when (c.local) {
            "t" -> content.append(esc(c.textContent ?: ""))
            "tab", "ptab" -> content.append("&emsp;")
            "br" -> content.append(if (c.attr("type") == "page") "<hr class=\"pb\">" else "<br>")
            "cr" -> content.append("<br>")
            "noBreakHyphen" -> content.append("&#8209;")
            "softHyphen" -> content.append("&shy;")
            "sym" -> content.append("&#x").append(c.attr("char")?.takeLast(4)?.takeIf { s -> s.all { it.isLetterOrDigit() } } ?: "25A1").append(";")
            "drawing", "pict", "object" -> image(c, content)
            "footnoteReference" -> c.attr("id")?.let { id ->
                val body = footnoteBodies[id]
                if (body != null) {
                    val fn = StringBuilder()
                    body.children("p").forEach { inline(it, fn); fn.append(' ') }
                    footnotes.add(fn.toString())
                    content.append("<sup class=\"fnref\">").append(footnotes.size).append("</sup>")
                }
            }
        }
        if (content.isEmpty()) return
        if (rPr == null) { sb.append(content); return }

        val css = StringBuilder()
        if (rPr.child("b").flag()) css.append("font-weight:bold;")
        if (rPr.child("i").flag()) css.append("font-style:italic;")
        val deco = buildList {
            rPr.child("u")?.takeIf { it.attr("val") != "none" }?.let { add("underline") }
            if (rPr.child("strike").flag() || rPr.child("dstrike").flag()) add("line-through")
        }
        if (deco.isNotEmpty()) css.append("text-decoration:").append(deco.joinToString(" ")).append(';')
        cssColor(rPr.child("color")?.attr("val"))?.let { css.append("color:").append(it).append(';') }
        rPr.child("sz")?.attr("val")?.toIntOrNull()?.let { hp ->
            val pt = hp / 2.0
            if (pt in 4.0..96.0 && pt != 11.0) css.append("font-size:").append("%.1f".format(java.util.Locale.US, pt / 11.0)).append("em;")
        }
        rPr.child("highlight")?.attr("val")?.let { HIGHLIGHT[it] }?.let { css.append("background:").append(it).append(';') }
        cssColor(rPr.child("shd")?.attr("fill"))?.let { css.append("background:").append(it).append(';') }
        if (rPr.child("caps").flag()) css.append("text-transform:uppercase;")
        if (rPr.child("smallCaps").flag()) css.append("font-variant:small-caps;")
        if (rPr.child("vanish").flag()) return
        val va = rPr.child("vertAlign")?.attr("val")
        val font = rPr.child("rFonts")?.attr("ascii")
        if (font != null && MONO.any { font.contains(it, true) }) css.append("font-family:monospace;")

        if (va == "superscript") sb.append("<sup>") else if (va == "subscript") sb.append("<sub>")
        if (css.isNotEmpty()) sb.append("<span style=\"").append(css).append("\">").append(content).append("</span>") else sb.append(content)
        if (va == "superscript") sb.append("</sup>") else if (va == "subscript") sb.append("</sub>")
    }

    private fun image(e: Element, sb: StringBuilder) {
        val blip = e.descendants("blip").firstOrNull()
        val id = blip?.let { it.attr("embed") ?: it.attr("link") } ?: e.descendants("imagedata").firstOrNull()?.relId() ?: return
        val rel = rels[id]?.takeIf { !it.external } ?: return
        val name = "media/" + safeMediaName(rel.target)
        if (!runCatching { pkg.extract(rel.target, File(outDir, name)) }.getOrDefault(false)) return
        val ext = e.descendants("extent").firstOrNull()
        val w = ext?.attr("cx")?.toLongOrNull()?.let { (it / 9525).toInt() }
        sb.append("<img loading=\"lazy\" src=\"").append(esc(name)).append('"')
        if (w != null && w in 8..4000) sb.append(" style=\"width:${w}px\"")
        sb.append(" alt=\"\">")
    }

    // ------------------------------------------------------------------ tables

    private class Cell(val el: Element, val col: Int, val span: Int, val vMerge: String?) { var rowSpan = 1 }

    private fun table(t: Element) {
        val rows = t.children("tr").map { tr ->
            var col = 0
            tr.children().flatMap { c -> if (c.local == "sdt") c.child("sdtContent")?.children("tc") ?: emptySequence() else if (c.local == "tc") sequenceOf(c) else emptySequence() }
                .map { tc ->
                    val pr = tc.child("tcPr")
                    val span = pr?.child("gridSpan")?.attr("val")?.toIntOrNull()?.coerceIn(1, 64) ?: 1
                    val vm = pr?.child("vMerge")?.let { it.attr("val") ?: "continue" }
                    Cell(tc, col, span, vm).also { col += span }
                }.toList()
        }.toList()
        // Row spans: a "restart" cell absorbs the "continue" cells below it in the same column.
        rows.forEachIndexed { ri, row ->
            row.filter { it.vMerge == "restart" }.forEach { c ->
                var r = ri + 1
                while (r < rows.size && rows[r].any { it.col == c.col && it.vMerge == "continue" }) { c.rowSpan++; r++ }
            }
        }
        val bordered = t.path("tblPr", "tblBorders") != null || t.path("tblPr", "tblStyle") != null
        out.append(if (bordered) "<table class=\"b\">" else "<table>")
        for (row in rows) {
            out.append("<tr>")
            for (c in row) {
                if (c.vMerge == "continue") continue
                out.append("<td")
                if (c.span > 1) out.append(" colspan=\"").append(c.span).append('"')
                if (c.rowSpan > 1) out.append(" rowspan=\"").append(c.rowSpan).append('"')
                cssColor(c.el.path("tcPr", "shd")?.attr("fill"))?.let { out.append(" style=\"background:").append(it).append('"') }
                out.append('>')
                blocks(c.el)
                closeLists()
                out.append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</table>")
    }

    companion object {
        private val MONO = listOf("Consolas", "Courier", "Mono", "Menlo")
        private val HIGHLIGHT = mapOf(
            "yellow" to "#fff200", "green" to "#00ff00", "cyan" to "#00ffff", "magenta" to "#ff00ff", "blue" to "#0000ff",
            "red" to "#ff0000", "darkBlue" to "#000080", "darkCyan" to "#008080", "darkGreen" to "#008000",
            "darkMagenta" to "#800080", "darkRed" to "#800000", "darkYellow" to "#808000", "darkGray" to "#808080",
            "lightGray" to "#c0c0c0", "black" to "#000000",
        )
        private const val CSS = """
html{background:#e8e8ec}
body{margin:0;padding:12px 8px;font-family:'Carlito','Calibri',sans-serif;color:#111;-webkit-text-size-adjust:100%}
.page{background:#fff;max-width:816px;margin:0 auto;padding:40px 36px;box-shadow:0 1px 4px rgba(0,0,0,.18);border-radius:2px;line-height:1.45;font-size:15px;overflow-wrap:break-word}
p{margin:0 0 .55em}
h1,h2,h3,h4,h5,h6{margin:.9em 0 .4em;line-height:1.25;color:#1f3864}
h1.title{font-size:2em;color:#111}
img{max-width:100%;height:auto}
table{border-collapse:collapse;margin:.6em 0;max-width:100%;display:block;overflow-x:auto}
td{vertical-align:top;padding:4px 6px}
table.b td{border:1px solid #9a9a9a}
td p{margin:0}
blockquote{margin:.6em 1.2em;color:#444;font-style:italic}
pre{white-space:pre-wrap;font-family:monospace;background:#f4f4f4;padding:6px}
hr.pb{border:0;border-top:1px dashed #bbb;margin:1.6em -36px}
hr.fn{margin-top:2em}
.footnotes{font-size:.85em;color:#333}
ul,ol{margin:.2em 0 .6em;padding-left:1.6em}
a{color:#0563c1}
@media (max-width:600px){.page{padding:22px 16px}hr.pb{margin:1.4em -16px}}
"""

        /** Renders [docx] into [outDir]/index.html (+ media/). */
        fun convert(docx: File, outDir: File): File {
            outDir.mkdirs()
            val html = OoxmlPackage(docx).use { DocxHtml(it, outDir).render() }
            return File(outDir, "index.html").also { it.writeText(html) }
        }
    }
}
