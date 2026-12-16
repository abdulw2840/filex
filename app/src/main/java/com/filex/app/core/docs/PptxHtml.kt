package com.filex.app.core.docs

import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * PPTX → HTML slides. Each slide is an aspect-ratio box; shapes are absolutely positioned in % of the slide,
 * text sizes use container units (cqw) so slides scale with the screen. Master and layout artwork,
 * placeholder positions/sizes, theme colours, groups, pictures and tables are resolved.
 * (Approach after Paperwren's pptx renderer, rewritten for Kotlin/DOM.)
 */
class PptxHtml(private val pkg: OoxmlPackage, private val outDir: File) {
    private var slideW = 12_192_000.0
    private var slideH = 6_858_000.0
    private val theme = HashMap<String, String>()
    private val masters = HashMap<String, MasterInfo>()
    private var majorFont = "Calibri Light"
    private var minorFont = "Calibri"

    private class MasterInfo(val part: String, val root: Element?, val titleSz: Double?, val bodySz: Map<Int, Double>, val otherSz: Double?)

    /** Affine mapping of child coordinates (groups). */
    private data class Tf(val ox: Double = 0.0, val oy: Double = 0.0, val sx: Double = 1.0, val sy: Double = 1.0) {
        fun x(v: Double) = ox + v * sx
        fun y(v: Double) = oy + v * sy
    }

    private class Ctx(val part: String, val layout: Element?, val layoutPart: String?, val master: MasterInfo?)

    fun render(): String {
        val pres = pkg.xml("ppt/presentation.xml") ?: throw IllegalStateException("Not a PowerPoint file (ppt/presentation.xml missing)")
        pres.child("sldSz")?.let { s ->
            s.attr("cx")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { slideW = it }
            s.attr("cy")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { slideH = it }
        }
        val presRels = pkg.rels("ppt/presentation.xml")
        presRels.values.firstOrNull { it.type == "theme" }?.let { loadTheme(it.target) }
        if (theme.isEmpty()) loadTheme("ppt/theme/theme1.xml")
        val slides = pres.child("sldIdLst")?.children("sldId")?.mapNotNull { s -> s.relId()?.let { presRels[it] } }
            ?.filter { it.type == "slide" }?.map { it.target }?.toList().orEmpty()

        val sb = StringBuilder(64 * 1024)
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<style>").append(CSS).append("</style></head><body>")
        sb.append("<div class=\"count\">").append(slides.size).append(if (slides.size == 1) " slide" else " slides").append("</div>")
        slides.forEachIndexed { i, part ->
            val html = runCatching { slide(part) }.getOrElse { "<section class=\"slide err\" style=\"aspect-ratio:${slideW.toLong()}/${slideH.toLong()}\"><p>Couldn't render this slide</p></section>" }
            sb.append("<div class=\"num\">").append(i + 1).append("</div>").append(html)
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    // ------------------------------------------------------------------ theme / masters

    private fun loadTheme(part: String) {
        val root = pkg.xml(part) ?: return
        root.path("themeElements", "fontScheme")?.let { fs ->
            fs.path("majorFont", "latin")?.attr("typeface")?.takeIf { it.isNotBlank() }?.let { majorFont = it }
            fs.path("minorFont", "latin")?.attr("typeface")?.takeIf { it.isNotBlank() }?.let { minorFont = it }
        }
        val scheme = root.path("themeElements", "clrScheme") ?: return
        for (c in scheme.children()) {
            val v = c.child("srgbClr")?.attr("val") ?: c.child("sysClr")?.attr("lastClr") ?: continue
            theme[c.local] = v
        }
    }

    private fun master(part: String): MasterInfo = masters.getOrPut(part) {
        val root = pkg.xml(part)
        val styles = root?.child("txStyles")
        fun sz(e: Element?, lvl: Int) = e?.child("lvl${lvl}pPr")?.child("defRPr")?.attr("sz")?.toDoubleOrNull()?.div(100)
        MasterInfo(
            part, root,
            titleSz = sz(styles?.child("titleStyle"), 1),
            bodySz = (1..9).mapNotNull { l -> sz(styles?.child("bodyStyle"), l)?.let { l to it } }.toMap(),
            otherSz = sz(styles?.child("otherStyle"), 1),
        )
    }

    // ------------------------------------------------------------------ slide

    private fun slide(part: String): String {
        val root = pkg.xml(part) ?: return ""
        val layoutPart = pkg.rels(part).values.firstOrNull { it.type == "slideLayout" }?.target
        val layout = layoutPart?.let { pkg.xml(it) }
        val masterPart = layoutPart?.let { lp -> pkg.rels(lp).values.firstOrNull { it.type == "slideMaster" }?.target }
        val m = masterPart?.let { master(it) }
        val ctx = Ctx(part, layout, layoutPart, m)

        val bg = background(root, part) ?: layout?.let { background(it, layoutPart) } ?: m?.root?.let { background(it, m.part) } ?: "#fff"
        val hidden = root.attr("show") == "0"
        val sb = StringBuilder()
        sb.append("<section class=\"slide").append(if (hidden) " hidden" else "").append("\" style=\"aspect-ratio:")
            .append(slideW.toLong()).append('/').append(slideH.toLong()).append(";background:").append(bg).append("\">")
        // Master and layout artwork (not their placeholders) sit underneath the slide's own shapes.
        val showMaster = root.attr("showMasterSp") != "0" && layout?.attr("showMasterSp") != "0"
        if (showMaster && m?.root != null) m.root.path("cSld", "spTree")?.let { tree(it, Tf(), sb, Ctx(m.part, null, null, m), decorOnly = true) }
        if (root.attr("showMasterSp") != "0" && layout != null) layout.path("cSld", "spTree")?.let { tree(it, Tf(), sb, Ctx(layoutPart!!, null, null, m), decorOnly = true) }
        root.path("cSld", "spTree")?.let { tree(it, Tf(), sb, ctx, decorOnly = false) }
        sb.append("</section>")
        return sb.toString()
    }

    private fun background(root: Element, part: String?): String? {
        val bg = root.path("cSld", "bg") ?: return null
        bg.child("bgPr")?.let { pr -> return fill(pr, part) }
        bg.child("bgRef")?.let { ref -> return color(ref) }
        return null
    }

    private fun tree(tree: Element, tf: Tf, sb: StringBuilder, ctx: Ctx, decorOnly: Boolean) {
        for (e in tree.children()) {
            if (decorOnly && e.descendants("ph").any() && e.local == "sp") continue
            when (e.local) {
                "sp", "cxnSp" -> shape(e, tf, sb, ctx)
                "pic" -> picture(e, tf, sb, ctx)
                "grpSp" -> group(e, tf, sb, ctx, decorOnly)
                "graphicFrame" -> frame(e, tf, sb, ctx)
                "AlternateContent" -> (e.child("Choice") ?: e.child("Fallback"))?.let { tree(it, tf, sb, ctx, decorOnly) }
            }
        }
    }

    private fun group(g: Element, tf: Tf, sb: StringBuilder, ctx: Ctx, decorOnly: Boolean) {
        val x = g.path("grpSpPr", "xfrm")
        if (x == null) { tree(g, tf, sb, ctx, decorOnly); return }
        val off = x.child("off"); val ext = x.child("ext"); val chOff = x.child("chOff"); val chExt = x.child("chExt")
        val ox = off?.attr("x")?.toDoubleOrNull() ?: 0.0; val oy = off?.attr("y")?.toDoubleOrNull() ?: 0.0
        val cx = ext?.attr("cx")?.toDoubleOrNull() ?: 0.0; val cy = ext?.attr("cy")?.toDoubleOrNull() ?: 0.0
        val chx = chOff?.attr("x")?.toDoubleOrNull() ?: ox; val chy = chOff?.attr("y")?.toDoubleOrNull() ?: oy
        val chcx = chExt?.attr("cx")?.toDoubleOrNull()?.takeIf { it > 0 } ?: cx.takeIf { it > 0 } ?: 1.0
        val chcy = chExt?.attr("cy")?.toDoubleOrNull()?.takeIf { it > 0 } ?: cy.takeIf { it > 0 } ?: 1.0
        val sx = if (cx > 0) cx / chcx else 1.0; val sy = if (cy > 0) cy / chcy else 1.0
        // child → group space → parent space
        val inner = Tf(ox - chx * sx, oy - chy * sy, sx, sy)
        val combined = Tf(tf.x(inner.ox), tf.y(inner.oy), tf.sx * inner.sx, tf.sy * inner.sy)
        tree(g, combined, sb, ctx, decorOnly)
    }

    // ------------------------------------------------------------------ placeholders

    private class Ph(val type: String, val idx: String?)

    private fun ph(e: Element): Ph? {
        val p = e.children().firstOrNull { it.local.startsWith("nv") }?.child("nvPr")?.child("ph") ?: return null
        return Ph(p.attr("type") ?: "body", p.attr("idx"))
    }

    private fun findPh(root: Element?, ph: Ph): Element? {
        root ?: return null
        val all = root.path("cSld", "spTree")?.descendants("sp")?.toList().orEmpty()
        fun norm(t: String) = when (t) { "ctrTitle" -> "title"; "subTitle", "obj" -> "body"; else -> t }
        return ph.idx?.let { idx -> all.firstOrNull { s -> ph(s)?.idx == idx } }
            ?: all.firstOrNull { s -> ph(s)?.type == ph.type }
            ?: all.firstOrNull { s -> ph(s)?.type?.let(::norm) == norm(ph.type) }
    }

    /** Position (EMU) of a shape, from its own xfrm or its placeholder in the layout / master. */
    private fun box(e: Element, xfrmParent: String, ctx: Ctx): DoubleArray? {
        fun read(el: Element?): DoubleArray? {
            val x = el?.child(xfrmParent)?.child("xfrm") ?: el?.child("xfrm") ?: return null
            val off = x.child("off") ?: return null; val ext = x.child("ext") ?: return null
            return doubleArrayOf(
                off.attr("x")?.toDoubleOrNull() ?: 0.0, off.attr("y")?.toDoubleOrNull() ?: 0.0,
                ext.attr("cx")?.toDoubleOrNull() ?: 0.0, ext.attr("cy")?.toDoubleOrNull() ?: 0.0,
                (x.attr("rot")?.toDoubleOrNull() ?: 0.0) / 60000.0,
                if (x.attr("flipH") == "1") 1.0 else 0.0,
            )
        }
        read(e)?.let { return it }
        val p = ph(e) ?: return null
        val lay = findPh(ctx.layout, p)
        read(lay)?.let { return it }
        return read(findPh(ctx.master?.root, p))
    }

    // ------------------------------------------------------------------ shapes

    private fun open(sb: StringBuilder, b: DoubleArray, tf: Tf, extra: String) {
        val x = tf.x(b[0]); val y = tf.y(b[1]); val w = b[2] * tf.sx; val h = b[3] * tf.sy
        sb.append("<div class=\"sp\" style=\"left:").append(pct(x / slideW)).append(";top:").append(pct(y / slideH))
            .append(";width:").append(pct(w / slideW)).append(";height:").append(pct(h / slideH)).append(';')
        val rot = b[4]; val flip = b[5] > 0
        if (rot != 0.0 || flip) {
            sb.append("transform:")
            if (rot != 0.0) sb.append("rotate(").append(fmt(rot)).append("deg) ")
            if (flip) sb.append("scaleX(-1)")
            sb.append(';')
        }
        sb.append(extra).append("\">")
    }

    private fun shape(e: Element, tf: Tf, sb: StringBuilder, ctx: Ctx) {
        val b = box(e, "spPr", ctx) ?: return
        val spPr = e.child("spPr")
        val style = e.child("style")
        val css = StringBuilder()
        val geom = spPr?.child("prstGeom")?.attr("prst")
        val fillCss = spPr?.let { fill(it, ctx.part) } ?: style?.child("fillRef")?.takeIf { (it.attr("idx") ?: "0") != "0" }?.let { color(it) }
        fillCss?.let { if (it != "transparent") css.append("background:").append(it).append(';') }
        val ln = spPr?.child("ln")
        val lineColor = when {
            ln?.child("noFill") != null -> null
            ln?.child("solidFill") != null -> color(ln.child("solidFill"))
            ln == null || ln.children().none() -> style?.child("lnRef")?.takeIf { (it.attr("idx") ?: "0") != "0" }?.let { color(it) }
            else -> null
        }
        val lineW = ((ln?.attr("w")?.toDoubleOrNull() ?: 12700.0) / slideW * 100).coerceAtLeast(0.08)
        val isLine = geom == "line" || geom?.startsWith("straightConnector") == true || e.local == "cxnSp"
        if (lineColor != null) {
            if (isLine) css.append("border-top:").append(fmt(lineW)).append("cqw solid ").append(lineColor).append(';')
            else css.append("border:").append(fmt(lineW)).append("cqw solid ").append(lineColor).append(';')
        }
        when (geom) {
            "ellipse", "circle", "donut" -> css.append("border-radius:50%;")
            "roundRect", "round2SameRect", "snipRoundRect", "flowChartAlternateProcess" -> css.append("border-radius:12%/18%;")
        }
        open(sb, b, tf, css.toString())
        e.child("txBody")?.let { text(it, e, sb, ctx, style) }
        sb.append("</div>")
    }

    private fun picture(e: Element, tf: Tf, sb: StringBuilder, ctx: Ctx) {
        val b = box(e, "spPr", ctx) ?: return
        val src = image(e.child("blipFill")?.child("blip"), ctx.part) ?: return
        val geom = e.path("spPr", "prstGeom")?.attr("prst")
        open(sb, b, tf, if (geom == "ellipse") "border-radius:50%;overflow:hidden;" else "")
        sb.append("<img loading=\"lazy\" src=\"").append(esc(src)).append("\" alt=\"\">")
        sb.append("</div>")
    }

    private fun image(blip: Element?, part: String): String? {
        val id = blip?.attr("embed") ?: return null
        val rel = pkg.rels(part)[id]?.takeIf { !it.external } ?: return null
        val name = "media/" + safeMediaName(rel.target)
        return name.takeIf { runCatching { pkg.extract(rel.target, File(outDir, name)) }.getOrDefault(false) }
    }

    private fun frame(e: Element, tf: Tf, sb: StringBuilder, ctx: Ctx) {
        val b = box(e, "", ctx) ?: return
        val data = e.path("graphic", "graphicData") ?: return
        val tbl = data.child("tbl")
        if (tbl == null) {
            val uri = data.attr("uri") ?: ""
            val label = when { "chart" in uri -> "Chart"; "diagram" in uri -> "SmartArt"; else -> "Object" }
            open(sb, b, tf, "")
            sb.append("<div class=\"obj\">").append(label).append("</div></div>")
            return
        }
        open(sb, b, tf, "")
        lineReduce = 0.0
        val grid = tbl.child("tblGrid")?.children("gridCol")?.map { it.attr("w")?.toDoubleOrNull() ?: 0.0 }?.toList().orEmpty()
        val total = grid.sum()
        sb.append("<table class=\"tbl\">")
        if (total > 0) {
            sb.append("<colgroup>")
            grid.forEach { sb.append("<col style=\"width:").append(pct(it / total)).append("\">") }
            sb.append("</colgroup>")
        }
        for (tr in tbl.children("tr")) {
            val h = tr.attr("h")?.toDoubleOrNull()?.takeIf { it > 0 }
            if (h != null) sb.append("<tr style=\"height:").append(fmt(h * tf.sy / slideW * 100)).append("cqw\">") else sb.append("<tr>")
            for (tc in tr.children("tc")) {
                if (tc.attr("hMerge") == "1" || tc.attr("vMerge") == "1") continue
                sb.append("<td")
                tc.attr("gridSpan")?.toIntOrNull()?.takeIf { it > 1 }?.let { sb.append(" colspan=\"").append(it).append('"') }
                tc.attr("rowSpan")?.toIntOrNull()?.takeIf { it > 1 }?.let { sb.append(" rowspan=\"").append(it).append('"') }
                val tcPr = tc.child("tcPr")
                val cellCss = StringBuilder()
                tcPr?.let { fill(it, ctx.part) }?.takeIf { it != "transparent" }?.let { cellCss.append("background:").append(it).append(';') }
                when (tcPr?.attr("anchor")) { "ctr" -> cellCss.append("vertical-align:middle;"); "b" -> cellCss.append("vertical-align:bottom;") }
                fontCss("+mn-lt")?.let { cellCss.append("font-family:").append(it.replace('"', '\'')).append(';') }
                if (cellCss.isNotEmpty()) sb.append(" style=\"").append(cellCss).append('"')
                sb.append('>')
                tc.child("txBody")?.let { paragraphs(it, sb, defaultSz = 18.0, scale = 1.0, defaultColor = null, bodyPh = false) }
                sb.append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table></div>")
    }

    // ------------------------------------------------------------------ text

    private fun text(body: Element, shape: Element, sb: StringBuilder, ctx: Ctx, style: Element?) {
        val pr = body.child("bodyPr")
        val p = ph(shape)
        val anchor = pr?.attr("anchor") ?: p?.let {
            val lay = findPh(ctx.layout, it) ?: findPh(ctx.master?.root, it)
            lay?.path("txBody", "bodyPr")?.attr("anchor")
        } ?: if (p?.type == "title" || p?.type == "ctrTitle") "ctr" else "t"
        val autofit = pr?.child("normAutofit")
        val scale = (autofit?.attr("fontScale")?.toDoubleOrNull() ?: 100_000.0) / 100_000.0
        lineReduce = (autofit?.attr("lnSpcReduction")?.toDoubleOrNull() ?: 0.0) / 100_000.0
        val defaultSz = defaultSize(p, ctx)
        val color = style?.child("fontRef")?.let { color(it) }
        fun inset(name: String, def: Double) = (pr?.attr(name)?.toDoubleOrNull() ?: def) / slideW * 100
        sb.append("<div class=\"tx\" style=\"justify-content:").append(
            when (anchor) { "ctr" -> "center"; "b" -> "flex-end"; else -> "flex-start" },
        ).append(";padding:").append(fmt(inset("tIns", 45720.0))).append("cqw ").append(fmt(inset("rIns", 91440.0))).append("cqw ")
            .append(fmt(inset("bIns", 45720.0))).append("cqw ").append(fmt(inset("lIns", 91440.0))).append("cqw;")
        if (pr?.attr("wrap") == "none") sb.append("white-space:nowrap;")
        val isTitle = p?.type == "title" || p?.type == "ctrTitle"
        fontCss(if (isTitle) "+mj-lt" else "+mn-lt")?.let { sb.append("font-family:").append(it.replace('"', '\'')).append(';') }
        sb.append("\">")
        paragraphs(body, sb, defaultSz, scale, color, bodyPh = p != null && p.type in setOf("body", "obj") )
        sb.append("</div>")
    }

    private var lineReduce = 0.0

    private fun defaultSize(p: Ph?, ctx: Ctx): Double {
        val m = ctx.master
        if (p != null) {
            for (src in listOf(findPh(ctx.layout, p), findPh(m?.root, p))) {
                src?.path("txBody", "lstStyle", "lvl1pPr", "defRPr")?.attr("sz")?.toDoubleOrNull()?.let { return it / 100 }
            }
            return when (p.type) {
                "title", "ctrTitle" -> m?.titleSz ?: 40.0
                "body", "subTitle", "obj" -> m?.bodySz?.get(1) ?: 24.0
                "dt", "ftr", "sldNum" -> 12.0
                else -> m?.otherSz ?: 18.0
            }
        }
        return m?.otherSz ?: 18.0
    }

    private fun paragraphs(body: Element, sb: StringBuilder, defaultSz: Double, scale: Double, defaultColor: String?, bodyPh: Boolean) {
        var autoNum = 0
        for (para in body.children("p")) {
            val pPr = para.child("pPr")
            val lvl = pPr?.attr("lvl")?.toIntOrNull() ?: 0
            val runs = para.children().filter { it.local == "r" || it.local == "br" || it.local == "fld" }.toList()
            val firstSz = runs.firstNotNullOfOrNull { it.child("rPr")?.attr("sz")?.toDoubleOrNull() }
                ?: para.child("endParaRPr")?.attr("sz")?.toDoubleOrNull()
            val sz = (firstSz?.div(100) ?: defaultSz) * scale
            sb.append("<p style=\"font-size:").append(cqw(sz)).append(';')
            when (pPr?.attr("algn")) { "ctr" -> sb.append("text-align:center;"); "r" -> sb.append("text-align:right;"); "just" -> sb.append("text-align:justify;") }
            if (lvl > 0) sb.append("margin-left:").append(fmt(lvl * 2.5)).append("cqw;")
            val lh = (pPr?.path("lnSpc", "spcPct")?.attr("val")?.toDoubleOrNull()?.div(100_000.0) ?: 1.0) * (1 - lineReduce)
            sb.append("line-height:").append(fmt((lh * 1.2).coerceIn(0.6, 3.6))).append(';')
            pPr?.path("spcBef", "spcPts")?.attr("val")?.toDoubleOrNull()?.let { sb.append("margin-top:").append(cqw(it / 100 * scale)).append(';') }
            pPr?.path("spcAft", "spcPts")?.attr("val")?.toDoubleOrNull()?.let { sb.append("margin-bottom:").append(cqw(it / 100 * scale)).append(';') }
            defaultColor?.let { sb.append("color:").append(it).append(';') }
            sb.append("\">")
            val hasText = runs.any { r -> !(r.child("t")?.textContent.isNullOrEmpty()) }
            if (hasText && pPr?.child("buNone") == null) {
                val ch = pPr?.child("buChar")?.attr("char")
                when {
                    pPr?.child("buAutoNum") != null -> { autoNum++; sb.append("<span class=\"bu\">").append(autoNum).append(".</span>") }
                    ch != null -> sb.append("<span class=\"bu\">").append(esc(ch.take(2).let { if (it == "§" || it == "Ø" || it == "q" || it == "ü" || it == "n" || it == "l") "•" else it })).append("</span>")
                    bodyPh -> sb.append("<span class=\"bu\">•</span>")
                }
            }
            if (!hasText) sb.append("&nbsp;")
            for (r in runs) {
                if (r.local == "br") { sb.append("<br>"); continue }
                val t = r.child("t")?.textContent ?: continue
                val rPr = r.child("rPr")
                val css = StringBuilder()
                rPr?.attr("sz")?.toDoubleOrNull()?.let { if (it / 100 * scale != sz) css.append("font-size:").append(cqw(it / 100 * scale)).append(';') }
                if (rPr?.attr("b") == "1") css.append("font-weight:bold;")
                if (rPr?.attr("i") == "1") css.append("font-style:italic;")
                val deco = buildList {
                    if (rPr?.attr("u")?.let { it != "none" } == true) add("underline")
                    if (rPr?.attr("strike")?.let { it != "noStrike" } == true) add("line-through")
                }
                if (deco.isNotEmpty()) css.append("text-decoration:").append(deco.joinToString(" ")).append(';')
                rPr?.child("solidFill")?.let { color(it) }?.let { css.append("color:").append(it).append(';') }
                rPr?.child("highlight")?.let { color(it) }?.let { css.append("background:").append(it).append(';') }
                fontCss(rPr?.child("latin")?.attr("typeface"))?.let { css.append("font-family:").append(it).append(';') }
                val baseline = rPr?.attr("baseline")?.toIntOrNull() ?: 0
                if (baseline > 0) sb.append("<sup>") else if (baseline < 0) sb.append("<sub>")
                if (css.isNotEmpty()) sb.append("<span style=\"").append(css).append("\">") else sb.append("<span>")
                sb.append(esc(t))
                sb.append("</span>")
                if (baseline > 0) sb.append("</sup>") else if (baseline < 0) sb.append("</sub>")
            }
            sb.append("</p>")
        }
    }

    // ------------------------------------------------------------------ colour / fill

    /** CSS background for an element holding a fill (spPr, bgPr, tcPr). Null = not specified. */
    private fun fill(pr: Element, part: String?): String? {
        if (pr.child("noFill") != null) return "transparent"
        pr.child("solidFill")?.let { return color(it) }
        pr.child("gradFill")?.let { g ->
            val stops = g.child("gsLst")?.children("gs")?.mapNotNull { s ->
                color(s)?.let { c -> "$c ${fmt((s.attr("pos")?.toDoubleOrNull() ?: 0.0) / 1000)}%" }
            }?.toList().orEmpty()
            if (stops.size >= 2) {
                val ang = ((g.child("lin")?.attr("ang")?.toDoubleOrNull() ?: 0.0) / 60000.0 + 90) % 360
                return "linear-gradient(${fmt(ang)}deg,${stops.joinToString(",")})"
            }
            return stops.firstOrNull()?.substringBefore(' ')
        }
        pr.child("blipFill")?.let { bf ->
            val src = part?.let { image(bf.child("blip"), it) } ?: return null
            return "url('${esc(src)}') center/cover no-repeat"
        }
        return null
    }

    /** Colour of the first colour child of [holder] (srgbClr / schemeClr / sysClr / prstClr), with lumMod/lumOff/tint/shade/alpha. */
    private fun color(holder: Element?): String? {
        holder ?: return null
        val c = holder.children().firstOrNull { it.local in setOf("srgbClr", "schemeClr", "sysClr", "prstClr", "scrgbClr", "hslClr") } ?: return null
        var hex = when (c.local) {
            "srgbClr" -> c.attr("val")
            "sysClr" -> c.attr("lastClr") ?: if (c.attr("val") == "window") "FFFFFF" else "000000"
            "schemeClr" -> theme[when (val v = c.attr("val")) { "tx1" -> "dk1"; "bg1" -> "lt1"; "tx2" -> "dk2"; "bg2" -> "lt2"; "phClr" -> "accent1"; else -> v }]
            "prstClr" -> PRESET[c.attr("val")]
            else -> null
        } ?: return null
        if (hex.length != 6) return null
        var r = hex.substring(0, 2).toInt(16) / 255.0
        var g = hex.substring(2, 4).toInt(16) / 255.0
        var b = hex.substring(4, 6).toInt(16) / 255.0
        var alpha = 1.0
        for (m in c.children()) {
            val v = (m.attr("val")?.toDoubleOrNull() ?: continue) / 100_000.0
            when (m.local) {
                "lumMod", "lumOff" -> {
                    val hsl = rgbToHsl(r, g, b)
                    hsl[2] = (if (m.local == "lumMod") hsl[2] * v else hsl[2] + v).coerceIn(0.0, 1.0)
                    hslToRgb(hsl).let { r = it[0]; g = it[1]; b = it[2] }
                }
                "shade" -> { r *= v; g *= v; b *= v }
                "tint" -> { r += (1 - r) * (1 - v); g += (1 - g) * (1 - v); b += (1 - b) * (1 - v) }
                "alpha" -> alpha = v
            }
        }
        fun ch(x: Double) = (x.coerceIn(0.0, 1.0) * 255).roundToInt()
        return if (alpha < 0.999) "rgba(${ch(r)},${ch(g)},${ch(b)},${fmt(alpha)})"
        else "#%02x%02x%02x".format(ch(r), ch(g), ch(b))
    }

    private fun rgbToHsl(r: Double, g: Double, b: Double): DoubleArray {
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val l = (max + min) / 2
        if (max == min) return doubleArrayOf(0.0, 0.0, l)
        val d = max - min
        val s = if (l > 0.5) d / (2 - max - min) else d / (max + min)
        val h = when (max) { r -> (g - b) / d + (if (g < b) 6 else 0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } / 6
        return doubleArrayOf(h, s, l)
    }

    private fun hslToRgb(hsl: DoubleArray): DoubleArray {
        val (h, s, l) = Triple(hsl[0], hsl[1], hsl[2])
        if (s == 0.0) return doubleArrayOf(l, l, l)
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        fun hue(t0: Double): Double {
            var t = t0; if (t < 0) t += 1.0; if (t > 1) t -= 1.0
            return when { t < 1.0 / 6 -> p + (q - p) * 6 * t; t < 0.5 -> q; t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6; else -> p }
        }
        return doubleArrayOf(hue(h + 1.0 / 3), hue(h), hue(h - 1.0 / 3))
    }

    /** CSS family list for an Office typeface ("+mj-lt"/"+mn-lt" = theme fonts). Calibri-like fonts fall back to a
     *  condensed sans, which matches their width far better than the default (wider) sans, so text wraps like PowerPoint. */
    private fun fontCss(face: String?): String? {
        val f = when (face) { null, "" -> return null; "+mj-lt" -> majorFont; "+mn-lt" -> minorFont; else -> if (face.startsWith("+")) minorFont else face }
        val clean = f.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim().ifEmpty { return null }
        val narrow = clean.lowercase().let { it.startsWith("calibri") || it.contains("narrow") || it.contains("condensed") || it.startsWith("segoe") || it.startsWith("aptos") }
        return if (narrow) "'$clean','Carlito',sans-serif-condensed" else "'$clean',sans-serif"
    }

    private fun pct(v: Double) = fmt(v * 100) + "%"
    private fun cqw(pt: Double) = fmt(pt * 12700.0 / slideW * 100) + "cqw"
    private fun fmt(v: Double) = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

    companion object {
        private val PRESET = mapOf("black" to "000000", "white" to "FFFFFF", "red" to "FF0000", "green" to "008000", "blue" to "0000FF", "yellow" to "FFFF00", "gray" to "808080", "orange" to "FFA500")
        private const val CSS = """
html{background:#1e1f22}
body{margin:0;padding:10px 10px 24px;font-family:'Carlito','Calibri',sans-serif;color:#000;-webkit-text-size-adjust:100%}
.count{color:#bbb;font:13px sans-serif;margin:2px 2px 8px}
.num{color:#9a9a9a;font:12px sans-serif;margin:14px 2px 4px}
.slide{position:relative;width:100%;overflow:hidden;container-type:inline-size;box-shadow:0 2px 8px rgba(0,0,0,.5);border-radius:3px}
.slide.hidden{opacity:.45}
.slide.err{background:#fff;display:flex;align-items:center;justify-content:center}
.sp{position:absolute;box-sizing:border-box}
.sp>img{width:100%;height:100%;object-fit:fill;display:block}
.tx{position:absolute;inset:0;display:flex;flex-direction:column;box-sizing:border-box;overflow:visible;line-height:1.15;overflow-wrap:break-word}
.tx p{margin:0}
.bu{display:inline-block;min-width:1.1em;margin-right:.25em}
.tbl{width:100%;border-collapse:collapse;table-layout:fixed}
.tbl td{border:.1cqw solid #8c8c8c;padding:.4cqw .8cqw;vertical-align:top;overflow:hidden}
.tbl p{margin:0}
.obj{width:100%;height:100%;display:flex;align-items:center;justify-content:center;border:1px dashed #999;color:#777;font:2cqw sans-serif}
"""

        fun convert(pptx: File, outDir: File): File {
            outDir.mkdirs()
            val html = OoxmlPackage(pptx).use { PptxHtml(it, outDir).render() }
            return File(outDir, "index.html").also { it.writeText(html) }
        }
    }
}
