package com.filex.app.core.pdf

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Takes everything out of a PDF that could still say what was blacked out. A page's text is also in places nobody
 * sees: comments, form fields, bookmarks, links, the reading-order tags, the file's info, attachments, and pictures
 * listed by pages that don't show them. A page is changed in place, so nothing in the file still points to the old one.
 */
internal class PdfScrub(private val doc: PDDocument, private val terms: List<String>) {
    private fun n(s: String) = COSName.getPDFName(s)
    private fun deref(b: COSBase?): COSBase? = if (b is COSObject) b.`object` else b
    private fun COSDictionary.dict(k: String) = getDictionaryObject(n(k)) as? COSDictionary
    private fun COSDictionary.array(k: String) = getDictionaryObject(n(k)) as? COSArray
    private fun identitySet(): MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())

    private fun hit(s: String?) = s != null && terms.any { PdfSearch.hasLoose(s, it) }

    /** One of the words is somewhere in [b]: texts, link addresses, scripts. Doesn't wander off into other pages. */
    private fun saysIt(b: COSBase?, seen: MutableSet<COSBase> = identitySet(), depth: Int = 0): Boolean {
        val v = deref(b) ?: return false
        if (depth > 12 || !seen.add(v)) return false
        return when (v) {
            is COSString -> hit(v.string) || listOf(v.string, v.string.replace("+", "%2B")).any { s -> hit(runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrNull()) }
            is COSName -> hit(v.name)
            is COSArray -> v.any { saysIt(it, seen, depth + 1) }
            is COSDictionary -> {
                if (v is COSStream && (v.getNameAsString(COSName.SUBTYPE) ?: "") !in setOf("Image", "Form") && written(v)) return true
                v.keySet().any { k ->
                    val x = v.getItem(k)
                    // A place in the text by its name, and what an action does next. The rest of these lead to other pages.
                    if (k.name !in links || (k.name == "Next" && v.containsKey(n("S")))) saysIt(x, seen, depth + 1)
                    else (k.name == "Dest" || k.name == "D") && deref(x).let { it is COSString || it is COSName } && saysIt(x, seen, depth + 1)
                }
            }
            else -> false
        }
    }

    /** One of the words is in what's written in [s]. More than can be looked through counts as if it were. */
    private fun written(s: COSStream): Boolean = runCatching {
        val out = java.io.ByteArrayOutputStream()
        val some = ByteArray(16_384)
        s.createInputStream().use { i -> while (true) { val r = i.read(some); if (r < 0) break; out.write(some, 0, r); if (out.size() > MOST) return true } }
        val all = out.toByteArray()
        hit(COSString(all).string) || hit(String(all, Charsets.UTF_8))
        // What can't be unpacked may say it.
    }.getOrDefault(true)

    private companion object { /** Unpacked: a small stream can hold any amount. */ const val MOST = 4 shl 20 }

    private val links = setOf("P", "Parent", "Popup", "IRT", "Next", "Prev", "First", "Last", "Kids", "Dest", "D", "Pg", "Font", "Resources")

    // ------------------------------------------------------------ what's on the page but isn't its text

    /**
     * Comments, notes and form fields on page [p] that say one of the words: their places are returned to be blacked
     * out. Links and invisible ones are just removed.
     */
    fun notes(page: PDPage): List<PdfBox> {
        if (terms.isEmpty()) return emptyList()
        val annots = page.cosObject.array("Annots") ?: return emptyList()
        val found = ArrayList<PdfBox>()
        val keep = COSArray()
        for (i in 0 until annots.size()) {
            val a = annots.getObject(i) as? COSDictionary ?: continue
            // Gone later on, whatever they say, and never seen on the page.
            if (a.getNameAsString(COSName.SUBTYPE) in files) { keep.add(annots.get(i)); continue }
            val owner = a.dict("Parent")?.takeIf { it.containsKey(n("T")) }
            val says = saysIt(a) || shows(a) || generateSequence(owner) { it.dict("Parent") }.take(20).any { f ->
                listOf("V", "DV", "TU", "T", "RV", "Opt").any { saysIt(f.getItem(n(it))) }
            }
            if (!says) { keep.add(annots.get(i)); continue }
            val r = a.array("Rect")?.takeIf { it.size() >= 4 }?.let { PDRectangle(it) }
            if (a.getNameAsString(COSName.SUBTYPE) == "Link" || r == null || r.width < 0.5f || r.height < 0.5f) { lost.add(a); continue }
            val c = page.seen
            found += PdfSearch.shown(page, (r.lowerLeftX - c.lowerLeftX) / c.width, (r.lowerLeftY - c.lowerLeftY) / c.height,
                (r.upperRightX - c.lowerLeftX) / c.width, (r.upperRightY - c.lowerLeftY) / c.height)
            keep.add(annots.get(i))
        }
        page.cosObject.setItem(n("Annots"), keep)
        return found
    }

    /** Comments and links that were taken off a page. */
    private val lost = identitySet()

    /** Nothing that stays may lead to one that went, on whichever page: it would be saved along with it. */
    private fun forgetLost() {
        if (lost.isNotEmpty()) for (page in doc.pages) page.cosObject.array("Annots")?.let { l ->
            for (i in 0 until l.size()) (l.getObject(i) as? COSDictionary)?.let { a ->
                for (k in listOf("IRT", "Popup", "Parent")) if (a.dict(k)?.let { it in lost } == true) a.removeItem(n(k))
                // What it belongs to lists all that belong to it.
                generateSequence(a.dict("Parent")) { it.dict("Parent") }.take(20).forEach { f ->
                    f.array("Kids")?.let { kids -> for (k in kids.size() - 1 downTo 0) if ((kids.getObject(k) as? COSDictionary)?.let { it in lost } == true) kids.remove(k) }
                }
            }
        }
    }

    /**
     * One of the words is on page [page] only for those who copy it or have it read out: next to letters or a picture that
     * show something else.
     */
    fun whispers(page: PDPage): Boolean {
        if (terms.isEmpty()) return false
        val seen = identitySet()
        fun tags(s: COSStream): Boolean {
            val bytes = s.createInputStream().use { it.readBytes() }
            if (String(bytes, Charsets.ISO_8859_1).let { "ActualText" !in it && "/Alt" !in it && "/E" !in it && "#" !in it }) return false
            val p = PDFStreamParser(bytes)
            while (true) { val t = p.parseNextToken() ?: return false; if (t is COSDictionary && saysIt(t)) return true }
        }
        fun lists(res: COSDictionary?): Boolean {
            if (res == null || !seen.add(res)) return false
            res.dict("Properties")?.let { l ->
                if (l.keySet().any { k -> (l.getDictionaryObject(k) as? COSDictionary)?.let { it.getNameAsString(COSName.TYPE) !in setOf("OCG", "OCMD") && saysIt(it) } == true }) return true
            }
            return drawn.any { kind ->
                res.dict(kind)?.let { l ->
                    l.keySet().any { k ->
                        val x = l.getDictionaryObject(k) as? COSStream
                        x != null && x.getNameAsString(COSName.SUBTYPE) != "Image" && seen.add(x) && (tags(x) || lists(x.dict("Resources")))
                    }
                } == true
            }
        }
        // What can't be read may say it.
        return runCatching { page.contentStreams.asSequence().any { tags(it.cosObject) } || lists(page.resources?.cosObject) }.getOrDefault(true)
    }

    /** One of the words is in how comment [a] looks (also when it's touched or pressed): a stamp's text, for example, is nowhere else. */
    private fun shows(a: COSDictionary): Boolean {
        val ap = a.dict("AP") ?: return false
        val looks = listOf("N", "R", "D").flatMap { k ->
            when (val x = ap.getDictionaryObject(n(k))) {
                is COSStream -> listOf(x)
                is COSDictionary -> x.keySet().mapNotNull { x.getDictionaryObject(it) as? COSStream }
                else -> emptyList()
            }
        }
        return looks.any { look ->
            runCatching {
                val page = PDPage()
                page.cosObject.setItem(COSName.RESOURCES, COSDictionary().apply { setItem(COSName.XOBJECT, COSDictionary().apply { setItem(n("Look"), look) }) })
                val body = doc.document.createCOSStream()
                body.createOutputStream().use { it.write("/Look Do".toByteArray()) }
                page.cosObject.setItem(COSName.CONTENTS, body)
                PdfSearch.letters(page).let { t -> terms.any(t::says) } || whispers(page)
                // What can't be read may say it.
            }.getOrDefault(true)
        }
    }

    /** Answers in a form become part of the page, so they're found and removed like any text. False: they couldn't. */
    fun flattenForm(): Boolean {
        val form = runCatching { doc.documentCatalog.acroForm }.getOrNull()
        val ok = form == null || runCatching { form.flatten() }.isSuccess
        doc.documentCatalog.cosObject.removeItem(n("AcroForm"))
        return ok
    }

    fun hasFields(page: PDPage): Boolean = page.cosObject.array("Annots")?.let { l ->
        (0 until l.size()).any { (l.getObject(it) as? COSDictionary)?.getNameAsString(COSName.SUBTYPE) == "Widget" }
    } == true

    // ------------------------------------------------------------ pages

    /** Everything drawable on the pages about to be replaced: other pages may list it without showing it. */
    private val removed = identitySet()

    /** Every page gets its own list of fonts and pictures, instead of one handed down that names everyone's. */
    fun separateResources() {
        for (page in doc.pages) {
            val r = page.resources?.cosObject ?: continue
            page.cosObject.setItem(COSName.RESOURCES, COSDictionary(r))
        }
        val seen = identitySet()
        fun up(d: COSDictionary?) {
            var node = d
            while (node != null && seen.add(node)) { node.removeItem(COSName.RESOURCES); node = node.dict("Parent") }
        }
        for (page in doc.pages) up(page.cosObject.dict("Parent"))
    }

    /** Page [page] as an empty sheet of [width] × [height] points, ready for its picture. Links to it keep working. */
    fun empty(page: PDPage, width: Float, height: Float) {
        note(page.cosObject.dict("Resources"))
        val d = page.cosObject
        for (k in d.keySet().toList()) if (k != COSName.TYPE && k != COSName.PARENT) d.removeItem(k)
        val r = PDRectangle(width, height)
        page.mediaBox = r
        // Set here, not left out: a page takes over these from the tree above it.
        page.cropBox = r
        page.rotation = 0
        page.resources = PDResources()
    }

    /** All of it, however deep: soft masks, and letters that are little drawings, too. */
    private fun note(from: COSDictionary?) {
        val seen = identitySet()
        val todo = ArrayDeque<COSDictionary>()
        fun more(d: COSDictionary?) { if (d != null && seen.add(d)) todo.add(d) }
        more(from)
        while (todo.isNotEmpty()) {
            val res = todo.removeFirst()
            elsewhere(res).forEach(::more)
            for (kind in drawn) res.dict(kind)?.let { l ->
                for (k in l.keySet()) {
                    val x = l.getDictionaryObject(k) as? COSDictionary ?: continue
                    if (!removed.add(x)) continue
                    for (m in listOf("SMask", "Mask")) (x.getDictionaryObject(n(m)) as? COSStream)?.let(removed::add)
                    more(x.dict("Resources"))
                }
            }
        }
    }
    private val drawn = listOf("XObject", "Pattern")

    /** Pages that stay: whatever they list from a replaced page without showing it goes. Throws when that can't be told. */
    fun dropUnused(page: PDPage) {
        val res = page.cosObject.dict("Resources") ?: return
        if (!lists(res, 0, identitySet())) return
        val body = page.contentStreams.asSequence().toList()
        page.cosObject.setItem(COSName.RESOURCES, used(body.map { it.cosObject }, res, 0))
    }

    private fun lists(res: COSDictionary, depth: Int, seen: MutableSet<COSBase>): Boolean {
        // Too deep to tell: as if it did, so the page is looked at closer or becomes a picture.
        if (depth > 12) return true
        if (!seen.add(res)) return false
        return elsewhere(res).any { lists(it, depth + 1, seen) } || drawn.any { kind ->
            res.dict(kind)?.let { l ->
                l.keySet().any { k ->
                    val x = l.getDictionaryObject(k) as? COSDictionary
                    x != null && (x in removed || x.dict("Resources")?.let { lists(it, depth + 1, seen) } == true)
                }
            } == true
        }
    }

    /** Lists of pictures in places other than the usual ones: soft masks, and letters that are little drawings. */
    private fun elsewhere(res: COSDictionary): List<COSDictionary> {
        fun all(kind: String) = res.dict(kind)?.let { l -> l.keySet().mapNotNull { l.getDictionaryObject(it) as? COSDictionary } }.orEmpty()
        return all("ExtGState").mapNotNull { it.dict("SMask")?.dict("G")?.dict("Resources") } +
            all("Font").filter { it.getNameAsString(COSName.SUBTYPE) == "Type3" }.mapNotNull { it.dict("Resources") }
    }

    /** [res] with only the pictures and patterns the drawing commands in [body] really name, and the same inside them. */
    private fun used(body: List<COSStream>, res: COSDictionary, depth: Int): COSDictionary {
        if (depth > 12) throw IllegalStateException("too deep")
        val names = HashSet<String>()
        // One page's parts are one text: a command may be split between them, so each part's names simply add up.
        body.forEach { names += namesIn(it) }
        // A part drawn without a list of its own uses this one.
        val looked = identitySet()
        var more = true
        while (more) {
            more = false
            for (kind in drawn) res.dict(kind)?.let { l ->
                for (k in l.keySet().toList()) {
                    val x = l.getDictionaryObject(k)
                    if (k.name in names && x is COSStream && x.dict("Resources") == null && x.getNameAsString(COSName.SUBTYPE) != "Image" && looked.add(x)) {
                        if (names.addAll(namesIn(x))) more = true
                    }
                }
            }
        }
        res.dict("Font")?.let { fonts ->
            for (k in fonts.keySet()) {
                val f = fonts.getDictionaryObject(k) as? COSDictionary ?: continue
                // Letters that are little drawings can use the page's pictures.
                if (f.getNameAsString(COSName.SUBTYPE) == "Type3" && f.dict("Resources") == null) f.dict("CharProcs")?.let { c ->
                    c.keySet().forEach { g -> (c.getDictionaryObject(g) as? COSStream)?.let { names += namesIn(it) } }
                }
            }
        }
        val out = COSDictionary(res)
        // Soft masks and letters that are little drawings: those that aren't used here go when they lead to a replaced page.
        for (kind in listOf("ExtGState", "Font")) {
            val l = res.dict(kind) ?: continue
            val kept = COSDictionary(l)
            for (k in l.keySet().toList()) {
                val one = COSDictionary().apply { setItem(n(kind), COSDictionary().apply { setItem(k, l.getItem(k)) }) }
                if (elsewhere(one).none { lists(it, 0, identitySet()) }) continue
                if (k.name in names) throw IllegalStateException("can't be told apart")
                kept.removeItem(k)
            }
            out.setItem(n(kind), kept)
        }
        for (kind in drawn) {
            val l = res.dict(kind) ?: continue
            val kept = COSDictionary()
            for (k in l.keySet().toList()) if (k.name in names) {
                val x = l.getDictionaryObject(k)
                val own = (x as? COSStream)?.dict("Resources")
                if (own != null && lists(own, 0, identitySet())) x.setItem(COSName.RESOURCES, used(listOf(x), own, depth + 1))
                kept.setItem(k, l.getItem(k))
            }
            out.setItem(n(kind), kept)
        }
        return out
    }

    private fun namesIn(s: COSStream): Set<String> {
        val bytes = s.createInputStream().use { it.readBytes() }
        val out = HashSet<String>()
        val p = PDFStreamParser(bytes)
        while (true) {
            val t = p.parseNextToken() ?: break
            if (t is COSName) out += t.name
            if (t is Operator) continue
        }
        return out
    }

    // ------------------------------------------------------------ the rest of the file

    private val files = setOf("FileAttachment", "Sound", "Movie", "Screen", "RichMedia", "3D")

    /** Attachments, sounds and videos on pages that stay: nobody can look inside them here, so they go. Returns how many. */
    fun dropAttachments(page: PDPage): Int {
        val annots = page.cosObject.array("Annots") ?: return 0
        val keep = COSArray()
        var gone = 0
        for (i in 0 until annots.size()) {
            val a = annots.getObject(i) as? COSDictionary
            if (a != null && a.getNameAsString(COSName.SUBTYPE) in files) { lost.add(a); gone++; continue }
            a?.removeItem(n("StructParent"))
            a?.removeItem(n("AF"))
            keep.add(annots.get(i))
        }
        page.cosObject.setItem(n("Annots"), keep)
        return gone
    }

    fun rest() {
        forgetLost()
        val root = doc.documentCatalog.cosObject
        val names = root.dict("Names")
        for (k in listOf("StructTreeRoot", "MarkInfo", "Metadata", "PieceInfo", "AF", "Threads", "AA", "Collection", "SpiderInfo", "Legal", "Perms", "Names", "AcroForm")) root.removeItem(n(k))
        // Named places in the text (for links) stay, unless their names give something away.
        names?.getItem(n("Dests"))?.takeIf { !saysIt(tree(names.dict("Dests"))) }?.let { d -> root.setItem(n("Names"), COSDictionary().apply { setItem(n("Dests"), d) }) }
        for (k in listOf("Dests", "PageLabels", "OpenAction", "URI", "ViewerPreferences", "OutputIntents")) if (saysIt(root.getItem(n(k)))) root.removeItem(n(k))
        root.dict("OpenAction")?.takeIf { it.getNameAsString(n("S")) == "JavaScript" }?.let { root.removeItem(n("OpenAction")) }
        root.dict("OCProperties")?.array("OCGs")?.let { l ->
            for (i in 0 until l.size()) (l.getObject(i) as? COSDictionary)?.takeIf { saysIt(it) }?.let { g ->
                g.setString(COSName.NAME, "•••")
                for (k in listOf("Usage", "Intent", "Metadata", "PieceInfo")) if (saysIt(g.getItem(n(k)))) g.removeItem(n(k))
            }
        }
        // Their order and presets can have names of their own.
        root.dict("OCProperties")?.let { oc ->
            oc.dict("D")?.let { d -> if (saysIt(d.getItem(n("Order")))) d.removeItem(n("Order")); if (hit(d.getString("Name"))) d.removeItem(n("Name")); if (hit(d.getString("Creator"))) d.removeItem(n("Creator")) }
            if (saysIt(oc.getItem(n("Configs")))) oc.removeItem(n("Configs"))
        }
        root.dict("Outlines")?.let { bookmarks(it) }
        doc.documentInformation = PDDocumentInformation()
        for (page in doc.pages) for (k in listOf("PieceInfo", "Thumb", "Metadata", "StructParents", "B", "AA", "AF", "PresSteps", "SeparationInfo")) page.cosObject.removeItem(n(k))
    }

    /** The names in a name tree, all levels of it. */
    private fun tree(d: COSDictionary?): COSArray {
        val out = COSArray()
        val seen = identitySet()
        fun walk(x: COSDictionary?) {
            if (x == null || !seen.add(x)) return
            x.array("Names")?.let { l -> for (i in 0 until l.size() step 2) out.add(l.getObject(i)) }
            x.array("Limits")?.let { l -> for (i in 0 until l.size()) out.add(l.getObject(i)) }
            x.array("Kids")?.let { l -> for (i in 0 until l.size()) walk(l.getObject(i) as? COSDictionary) }
        }
        walk(d)
        return out
    }

    private fun bookmarks(root: COSDictionary) {
        val seen = identitySet()
        val todo = ArrayDeque<COSDictionary>()
        root.dict("First")?.let(todo::add)
        while (todo.isNotEmpty()) {
            val b = todo.removeFirst()
            if (!seen.add(b)) continue
            if (hit(b.getString(COSName.TITLE))) b.setString(COSName.TITLE, "•••")
            if (saysIt(b.getItem(n("A")))) b.removeItem(n("A"))
            if (deref(b.getItem(n("Dest"))).let { it is COSString || it is COSName } && saysIt(b.getItem(n("Dest")))) b.removeItem(n("Dest"))
            b.removeItem(n("SE"))
            b.dict("Next")?.let(todo::add)
            b.dict("First")?.let(todo::add)
        }
    }
}
