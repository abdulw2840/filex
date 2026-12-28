package com.filex.app.core.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Moves, copies and removes pages without losing or leaking anything. A page in a PDF hangs on to the rest of its file
 * in ways nobody sees: fonts and sizes it takes over from the list of pages above it, and links, form fields, bookmarks
 * and reading-order tags that lead from page to page. Lifted out carelessly, a page comes up blank, or it drags the
 * whole old file along, "deleted" pages included.
 */
internal object PdfPages {
    private fun n(s: String): COSName = COSName.getPDFName(s)
    private fun deref(b: COSBase?): COSBase? = if (b is COSObject) b.`object` else b
    private fun COSDictionary.dict(k: String) = getDictionaryObject(n(k)) as? COSDictionary
    private fun COSDictionary.array(k: String) = getDictionaryObject(n(k)) as? COSArray
    private fun <T> identitySet(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

    private val inherited = listOf(COSName.RESOURCES, COSName.MEDIA_BOX, COSName.CROP_BOX, COSName.ROTATE)

    /** What page [d] takes over from the list above it is written into the page itself, so it can be moved. */
    fun settle(d: COSDictionary) {
        for (k in inherited) if (!d.containsKey(k)) PDPageTree.getInheritableAttribute(d, k)?.let { d.setItem(k, it) }
    }

    /** The page a link or bookmark of [doc] leads to, or null (another file, a web page, nowhere). */
    private fun target(doc: PDDocument, dest: COSBase?): COSDictionary? = runCatching {
        val found: PDPageDestination? = when (val d = PDDestination.create(deref(dest))) {
            is PDNamedDestination -> doc.documentCatalog.findNamedDestinationPage(d)
            is PDPageDestination -> d
            else -> null
        }
        val at = found ?: return@runCatching null
        at.page?.cosObject ?: at.pageNumber.takeIf { it in 0 until doc.numberOfPages }?.let { doc.getPage(it).cosObject }
    }.getOrNull()

    /** Where a link or bookmark goes within its file: its /Dest, or that of its "go to" action. */
    private fun place(d: COSDictionary): COSBase? =
        d.getItem(n("Dest")) ?: d.dict("A")?.takeIf { it.getNameAsString(n("S")) == "GoTo" }?.getItem(n("D"))

    // ------------------------------------------------------------------------------------------ within one file

    /**
     * Makes [pages] the whole of [doc], in that order: its own pages, or new ones. Everything else about the file stays
     * (form, bookmarks, info). Pages left out are emptied, so nothing of them is saved whatever still points at them,
     * and links, bookmarks and form fields that belong to them go.
     */
    fun arrange(doc: PDDocument, pages: List<PDPage>) {
        require(pages.isNotEmpty()) { "At least one page must remain" }
        val catalog = doc.documentCatalog.cosObject
        val before = doc.pages.map { it.cosObject }
        before.forEach(::settle)
        val kept = identitySet<COSDictionary>().apply { pages.forEach { add(it.cosObject) } }
        val gone = before.filter { it !in kept }
        val reordered = before.size != pages.size || before.indices.any { before[it] !== pages[it].cosObject }
        val lost = identitySet<COSDictionary>().apply { addAll(gone) }
        val scrub = PdfScrub(doc, emptyList())
        if (gone.isNotEmpty()) {
            // Read while the old order still stands: some files name pages by number.
            pruneBookmarks(doc, lost)
            for (p in pages) pruneLinks(doc, p.cosObject, lost)
            pruneFields(doc, gone)
            // What the file opens with: a place, or an action that goes to one.
            val open = catalog.dict("OpenAction")?.getItem(n("D")) ?: catalog.array("OpenAction")
            if (open != null && target(doc, open) in lost) catalog.removeItem(n("OpenAction"))
            // The reading-order tags may repeat a page's text; threads run through pages that aren't there any more.
            for (k in listOf("StructTreeRoot", "MarkInfo", "Threads")) catalog.removeItem(n(k))
            scrub.separateResources()
            for (d in gone) scrub.empty(PDPage(d), 1f, 1f)
        }
        if (reordered) catalog.removeItem(n("PageLabels"))

        val root = COSDictionary()
        val kids = COSArray()
        for (p in pages) { p.cosObject.setItem(COSName.PARENT, root); kids.add(p.cosObject) }
        root.setItem(COSName.TYPE, COSName.PAGES)
        root.setItem(COSName.KIDS, kids)
        root.setInt(COSName.COUNT, pages.size)
        catalog.setItem(COSName.PAGES, root)
        for (d in gone) d.removeItem(COSName.PARENT)
        // Pages that stay may still list pictures of the ones that went.
        if (gone.isNotEmpty()) for (p in pages) runCatching { scrub.dropUnused(p) }
    }

    /** Another copy of [page] in the same file (at its end, until [arrange] puts it in place). */
    fun twin(doc: PDDocument, page: PDPage): PDPage = PdfShow.twin(doc, page) { copy(doc, page) }

    private fun copy(doc: PDDocument, page: PDPage): PDPage {
        settle(page.cosObject)
        val copy = doc.importPage(page)
        own(copy)
        copy.cosObject.removeItem(n("StructParents"))
        val notes = COSArray()
        copy.cosObject.array("Annots")?.let { l ->
            for (i in 0 until l.size()) {
                val a = l.getObject(i) as? COSDictionary ?: continue
                if (a.getNameAsString(COSName.SUBTYPE) == "Popup") continue
                notes.add(COSDictionary(a).apply {
                    for (k in listOf("Popup", "IRT", "StructParent", "Parent")) removeItem(n(k))
                    setItem(COSName.P, copy.cosObject)
                })
            }
        }
        if (notes.size() > 0) copy.cosObject.setItem(n("Annots"), notes) else copy.cosObject.removeItem(n("Annots"))
        return copy
    }

    /**
     * [page] gets lists of fonts, pictures and parts of its own: what's added to it from now on isn't added to every
     * page that shared them. The things in the lists are still in the file once.
     */
    fun own(page: PDPage) {
        val d = page.cosObject
        settle(d)
        (d.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.let { r ->
            val mine = COSDictionary(r)
            for (k in r.keySet()) (r.getDictionaryObject(k) as? COSDictionary)?.let { mine.setItem(k, COSDictionary(it)) }
            // Told to the page itself, which remembers its list: written into the file only, it would go on using the old one.
            page.resources = PDResources(mine)
        }
        (d.getDictionaryObject(COSName.CONTENTS) as? COSArray)?.let { l -> d.setItem(COSName.CONTENTS, COSArray().apply { for (i in 0 until l.size()) add(l.get(i)) }) }
    }

    // ------------------------------------------------------------------------------------------ from another file

    /**
     * Copies of pages [which] of [src], added at the end of [dst] in that order. Links among them work in the new file;
     * nothing of the pages that weren't asked for comes along. [src] has to stay open until [dst] is saved.
     */
    fun bring(dst: PDDocument, src: PDDocument, which: List<Int>, each: (Int) -> Unit = {}): List<PDPage> {
        val all = src.pages.toList()
        val map = IdentityHashMap<COSDictionary, COSDictionary>()
        val made = which.map { i ->
            val from = all.getOrNull(i) ?: throw IllegalArgumentException("Page ${i + 1} can't be read")
            settle(from.cosObject)
            val copy = dst.importPage(from)
            own(copy)
            // Ways back into the old file that mean nothing in the new one.
            for (k in listOf("B", "AA", "PieceInfo", "StructParents", "DPart", "PresSteps", "SeparationInfo")) copy.cosObject.removeItem(n(k))
            if (!map.containsKey(from.cosObject)) map[from.cosObject] = copy.cosObject
            each(i)
            copy
        }
        val seen = identitySet<COSBase>()
        for (p in made) bringNotes(p, src, map, seen)
        bringLayers(dst, src, made)
        return made
    }

    /**
     * The layers [pages] use. A page only names them: the list of layers, and which ones are hidden, belongs to the file.
     * Without it everything on them shows, also what nobody was meant to see.
     */
    private fun bringLayers(dst: PDDocument, src: PDDocument, pages: List<PDPage>) {
        val all = src.documentCatalog.cosObject.dict("OCProperties") ?: return
        val layers = dicts(all.array("OCGs"))
        if (layers.isEmpty()) return
        val used = reached(pages).let { r -> layers.filter { it in r } }
        if (used.isEmpty()) return
        // The settings Android goes by: the first set meant for viewing, else the usual one.
        val was = dicts(all.array("Configs")).firstOrNull { c ->
            val i = c.getDictionaryObject(n("Intent"))
            (if (i is COSArray) List(i.size()) { k -> i.getObject(k) } else listOf(i)).any { it is COSName && it.name in setOf("View", "All") }
        } ?: all.dict("D") ?: COSDictionary()
        fun on(c: COSDictionary) = c.getNameAsString(n("BaseState")) != "OFF"
        val shown = identitySet<COSDictionary>().apply { if (on(was)) addAll(used); addAll(dicts(was.array("ON"))); removeAll(dicts(was.array("OFF")).toSet()) }

        fun COSDictionary.list(k: String) = array(k) ?: COSArray().also { setItem(n(k), it) }
        fun COSDictionary.sub(k: String) = dict(k) ?: COSDictionary().also { setItem(n(k), it) }
        val to = dst.documentCatalog.cosObject.sub("OCProperties")
        val main = to.sub("D")
        val new = identitySet<COSDictionary>().apply { addAll(used); removeAll(dicts(to.array("OCGs")).toSet()) }
        if (new.isEmpty()) return
        for (l in used) if (l in new) {
            to.list("OCGs").add(l)
            for (c in listOf(main) + dicts(to.array("Configs"))) if ((l in shown) != on(c)) c.list(if (l in shown) "ON" else "OFF").add(l)
        }
        // How viewers list them, which exclude each other, and what's only for paper or only for the screen.
        for (k in listOf("Order", "RBGroups", "Locked")) only(was.array(k), new).takeIf { it.size() > 0 }?.let { main.list(k).addAll(it) }
        for (r in dicts(was.array("AS"))) only(r.array("OCGs"), new).takeIf { it.size() > 0 }?.let { l -> main.list("AS").add(COSDictionary(r).apply { setItem(n("OCGs"), l) }) }
        if (dst.version < 1.5f) dst.version = 1.5f
    }

    private fun dicts(l: COSArray?): List<COSDictionary> = if (l == null) emptyList() else (0 until l.size()).mapNotNull { l.getObject(it) as? COSDictionary }

    /** The list [l] with the [wanted] layers only. Groups that end up empty go, along with their names. */
    private fun only(l: COSArray?, wanted: Set<COSDictionary>, depth: Int = 0): COSArray {
        val out = COSArray()
        if (l != null && depth < 40) for (i in 0 until l.size()) when (val x = l.getObject(i)) {
            is COSDictionary -> if (x in wanted) out.add(x)
            is COSArray -> only(x, wanted, depth + 1).let { if (it.size() > 0) out.add(it) }
            is COSString -> out.add(x)
        }
        return if ((0 until out.size()).all { out.getObject(it) is COSString }) COSArray() else out
    }

    /** Everything [pages] are made of, without the pages around them. */
    private fun reached(pages: List<PDPage>): Set<COSBase> {
        val mine = identitySet<COSBase>().apply { pages.forEach { add(it.cosObject) } }
        val seen = identitySet<COSBase>()
        val next = ArrayDeque<COSBase>(mine)
        while (next.isNotEmpty()) {
            val x = next.removeLast()
            if (isPage(x) && x !in mine || !seen.add(x)) continue
            fun follow(b: COSBase?) { deref(b)?.let { if (it is COSArray || it is COSDictionary) next.add(it) } }
            when (x) {
                is COSArray -> for (i in 0 until x.size()) follow(x.get(i))
                is COSDictionary -> for ((k, v) in x.entrySet()) if (k != COSName.PARENT) follow(v)
            }
        }
        return seen
    }

    /** Page [p]'s comments and links, as its own copies that lead nowhere but to pages that came along. */
    private fun bringNotes(p: PDPage, src: PDDocument, map: Map<COSDictionary, COSDictionary>, seen: MutableSet<COSBase>) {
        val from = p.cosObject.array("Annots") ?: return
        val keep = COSArray()
        for (i in 0 until from.size()) {
            val a = from.getObject(i) as? COSDictionary ?: continue
            val kind = a.getNameAsString(COSName.SUBTYPE)
            if (kind == "Popup") continue
            val c = COSDictionary(a)
            for (k in listOf("Parent", "Popup", "IRT", "StructParent", "AA", "AF", "P")) c.removeItem(n(k))
            if (kind == "Link") {
                val to = place(a)
                if (to != null) {
                    val page = target(src, to)?.let { map[it] } ?: continue
                    c.removeItem(n("A"))
                    c.setItem(n("Dest"), at(page, src, to))
                } else c.dict("A")?.let { act -> c.setItem(n("A"), COSDictionary(act).apply { removeItem(n("Next")) }) }
            }
            cut(c, map, seen, 0)
            c.setItem(COSName.P, p.cosObject)
            keep.add(c)
        }
        if (keep.size() > 0) p.cosObject.setItem(n("Annots"), keep) else p.cosObject.removeItem(n("Annots"))
    }

    /** The destination [to] of [src], on [page] instead; which part of the page it shows stays the same. */
    private fun at(page: COSDictionary, src: PDDocument, to: COSBase): COSArray {
        val old = runCatching {
            when (val d = PDDestination.create(deref(to))) {
                is PDNamedDestination -> src.documentCatalog.findNamedDestinationPage(d)?.cosObject
                is PDPageDestination -> d.cosObject
                else -> null
            }
        }.getOrNull()
        val out = COSArray()
        out.add(page)
        if (old != null && old.size() > 1) for (i in 1 until old.size()) out.add(old.get(i)) else out.add(n("Fit"))
        return out
    }

    /** A page, a list of pages or the root of a file: where everything else hangs on. */
    private fun isPage(x: COSBase?) = x is COSDictionary && x.getNameAsString(COSName.TYPE) in setOf("Page", "Pages", "Catalog")

    /** Cuts whatever still leads from [b] to a page or the list of pages of the old file. */
    private fun cut(b: COSBase?, map: Map<COSDictionary, COSDictionary>, seen: MutableSet<COSBase>, depth: Int) {
        val v = deref(b)
        if (v == null || depth > 60 || (v !is COSArray && v !is COSDictionary) || isPage(v) || !seen.add(v)) return
        fun outside(x: COSBase?) = isPage(x) && map.values.none { it === x }
        when (v) {
            is COSArray -> for (i in 0 until v.size()) {
                val x = v.getObject(i)
                if (outside(x)) v.set(i, (map[x as COSDictionary] ?: COSNull.NULL) as COSBase) else cut(x, map, seen, depth + 1)
            }
            is COSDictionary -> for (k in v.keySet().toList()) {
                val x = v.getDictionaryObject(k)
                if (outside(x)) { val to = map[x as COSDictionary]; if (to != null) v.setItem(k, to) else v.removeItem(k) } else cut(x, map, seen, depth + 1)
            }
        }
    }

    // ------------------------------------------------------------------------------------------ what led to pages that go

    private fun pruneLinks(doc: PDDocument, page: COSDictionary, lost: Set<COSDictionary>) {
        val l = page.array("Annots") ?: return
        val keep = COSArray()
        var changed = false
        for (i in 0 until l.size()) {
            val a = l.getObject(i) as? COSDictionary
            val dead = a != null && a.getNameAsString(COSName.SUBTYPE) == "Link" && place(a)?.let { target(doc, it) } in lost
            if (dead) changed = true else keep.add(l.get(i))
        }
        if (changed) page.setItem(n("Annots"), keep)
    }

    /** Form fields that were only on the pages that go. */
    private fun pruneFields(doc: PDDocument, gone: List<COSDictionary>) {
        val boxes = identitySet<COSDictionary>()
        for (p in gone) p.array("Annots")?.let { l ->
            for (i in 0 until l.size()) (l.getObject(i) as? COSDictionary)?.takeIf { it.getNameAsString(COSName.SUBTYPE) == "Widget" }?.let(boxes::add)
        }
        dropFields(doc, boxes)
    }

    /** The places to answer in [boxes] aren't there any more. A field that had no others goes from the form as well. */
    fun dropFields(doc: PDDocument, boxes: Set<COSDictionary>) {
        val catalog = doc.documentCatalog.cosObject
        val form = catalog.dict("AcroForm") ?: return
        if (boxes.isEmpty()) return
        val dead = identitySet<COSDictionary>().apply { addAll(boxes) }
        fun filter(l: COSArray, depth: Int): COSArray {
            val out = COSArray()
            for (i in 0 until l.size()) {
                val d = l.getObject(i) as? COSDictionary ?: continue
                val kids = d.array("Kids")
                if (kids == null || kids.size() == 0 || depth > 40) { if (d !in dead) out.add(l.get(i)); continue }
                val left = filter(kids, depth + 1)
                if (left.size() == 0) { dead.add(d); continue }
                if (left.size() != kids.size()) d.setItem(COSName.KIDS, left)
                out.add(l.get(i))
            }
            return out
        }
        val fields = form.array("Fields") ?: return
        val left = filter(fields, 0)
        if (left.size() == 0) catalog.removeItem(n("AcroForm")) else form.setItem(n("Fields"), left)
        // The order for calculations names fields too.
        form.array("CO")?.let { co -> form.setItem(n("CO"), filter(co, 41)) }
    }

    private class Entry(val item: COSDictionary, val under: List<Entry>)

    /** Bookmarks to [lost] pages go; the ones under them move up into their place. */
    private fun pruneBookmarks(doc: PDDocument, lost: Set<COSDictionary>) {
        val catalog = doc.documentCatalog.cosObject
        val top = catalog.dict("Outlines") ?: return
        val seen = identitySet<COSDictionary>()
        var any = false
        fun read(parent: COSDictionary, depth: Int): List<Entry> {
            val out = ArrayList<Entry>()
            var x = parent.dict("First")
            while (x != null && depth < 50 && seen.add(x)) {
                val under = read(x, depth + 1)
                val to = place(x)?.let { target(doc, it) }
                if (to != null && to in lost) { any = true; out += under } else out += Entry(x, under)
                x = x.dict("Next")
            }
            return out
        }
        val left = read(top, 0)
        if (!any) return
        if (left.isEmpty()) { catalog.removeItem(n("Outlines")); return }
        /** Links [items] to each other and to [parent]; returns how many show when it's open. */
        fun join(parent: COSDictionary, items: List<Entry>): Int {
            for (k in listOf("First", "Last")) parent.removeItem(n(k))
            var shown = 0
            items.forEachIndexed { i, e ->
                val d = e.item
                d.setItem(COSName.PARENT, parent)
                if (i > 0) d.setItem(n("Prev"), items[i - 1].item) else d.removeItem(n("Prev"))
                if (i < items.size - 1) d.setItem(n("Next"), items[i + 1].item) else d.removeItem(n("Next"))
                val open = d.getInt(COSName.COUNT, 0) > 0
                val below = join(d, e.under)
                if (below == 0) d.removeItem(COSName.COUNT) else d.setInt(COSName.COUNT, if (open) below else -below)
                shown += 1 + if (open) below else 0
            }
            if (items.isNotEmpty()) { parent.setItem(n("First"), items.first().item); parent.setItem(n("Last"), items.last().item) }
            return shown
        }
        top.setInt(COSName.COUNT, join(top, left))
    }
}

private val PDRectangle.hasSize: Boolean get() = width > 0f && height > 0f

/** The page's whole sheet. One that says it has no size counts as Letter, as in Android's own renderer. */
internal val PDPage.sheet: PDRectangle get() = mediaBox?.takeIf { it.hasSize } ?: PDRectangle.LETTER

/** The part of the sheet that's shown. A crop that leaves nothing doesn't count. */
internal val PDPage.seen: PDRectangle get() = cropBox?.takeIf { it.hasSize } ?: sheet
