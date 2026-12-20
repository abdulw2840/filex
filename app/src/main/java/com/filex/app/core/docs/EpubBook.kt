package com.filex.app.core.docs

import org.w3c.dom.Element
import java.io.File
import java.util.zip.ZipFile

/**
 * EPUB 2/3: container.xml → OPF (metadata, manifest, spine) → table of contents (EPUB3 nav or EPUB2 NCX).
 * The book is unpacked (zip-slip safe) so the WebView can load chapters with their own images and CSS.
 */
class EpubBook private constructor(
    val root: File,
    val title: String,
    val author: String?,
    /** Spine chapters as files inside [root]. */
    val chapters: List<File>,
    val toc: List<TocEntry>,
) {
    data class TocEntry(val title: String, val chapter: Int, val fragment: String?, val depth: Int)

    fun chapterOf(file: File): Int = chapters.indexOfFirst { it.canonicalPath == file.canonicalPath }

    companion object {
        fun open(epub: File, outDir: File): EpubBook {
            unpack(epub, outDir)
            val container = File(outDir, "META-INF/container.xml").takeIf { it.isFile }?.inputStream()?.let { Xml.parse(it) }
            val opfPath = container?.descendants("rootfile")?.firstOrNull()?.attr("full-path")
                ?: outDir.walkTopDown().firstOrNull { it.extension.equals("opf", true) }?.relativeTo(outDir)?.path
                ?: throw IllegalStateException("Not an EPUB (no package document)")
            val opfFile = inside(outDir, opfPath) ?: throw IllegalStateException("Broken EPUB")
            val opf = Xml.parse(opfFile.inputStream())
            val base = opfFile.parentFile!!

            val meta = opf.child("metadata")
            val title = meta?.descendants("title")?.firstOrNull()?.textContent?.trim()?.ifEmpty { null } ?: epub.nameWithoutExtension
            val author = meta?.descendants("creator")?.firstOrNull()?.textContent?.trim()?.ifEmpty { null }

            data class Item(val href: String, val type: String, val props: String)
            val manifest = opf.child("manifest")?.children("item")?.associate { i ->
                (i.attr("id") ?: "") to Item(i.attr("href") ?: "", i.attr("media-type") ?: "", i.attr("properties") ?: "")
            }.orEmpty()
            val spine = opf.child("spine")
            val chapters = spine?.children("itemref")?.mapNotNull { r ->
                val item = manifest[r.attr("idref")] ?: return@mapNotNull null
                if (!(item.type.contains("html") || item.type.contains("xml"))) return@mapNotNull null
                inside(base, decode(item.href))
            }?.filter { it.isFile }?.toList().orEmpty()
            if (chapters.isEmpty()) throw IllegalStateException("This EPUB has no readable chapters")

            val canon = chapters.map { it.canonicalPath }
            fun target(dir: File, href: String): Pair<Int, String?>? {
                val path = decode(href.substringBefore('#'))
                val frag = href.substringAfter('#', "").ifEmpty { null }
                val f = if (path.isEmpty()) return null else inside(dir, path) ?: return null
                val idx = canon.indexOf(f.canonicalPath)
                return if (idx >= 0) idx to frag else null
            }

            val toc = ArrayList<TocEntry>()
            // EPUB 3 navigation document.
            manifest.values.firstOrNull { "nav" in it.props.split(' ') }?.let { nav ->
                val navFile = inside(base, decode(nav.href)) ?: return@let
                runCatching {
                    val doc = Xml.parse(navFile.inputStream())
                    val tocNav = doc.descendants("nav").firstOrNull { (it.attr("type") ?: "").contains("toc") } ?: doc.descendants("nav").firstOrNull()
                    fun walk(ol: Element, depth: Int) {
                        if (depth > MAX_TOC_DEPTH) return
                        for (li in ol.children("li")) {
                            val a = li.children().firstOrNull { it.local == "a" || it.local == "span" }
                            val label = a?.textContent?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
                            val t = a?.attr("href")?.let { target(navFile.parentFile!!, it) }
                            if (label.isNotEmpty() && t != null) toc.add(TocEntry(label, t.first, t.second, depth))
                            li.child("ol")?.let { walk(it, depth + 1) }
                        }
                    }
                    tocNav?.child("ol")?.let { walk(it, 0) }
                }
            }
            // EPUB 2 NCX.
            if (toc.isEmpty()) {
                val ncxId = spine?.attr("toc")
                val ncx = (manifest[ncxId] ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" })
                    ?.let { inside(base, decode(it.href)) }
                if (ncx != null && ncx.isFile) runCatching {
                    val doc = Xml.parse(ncx.inputStream())
                    fun walk(e: Element, depth: Int) {
                        if (depth > MAX_TOC_DEPTH) return
                        for (np in e.children("navPoint")) {
                            val label = np.path("navLabel", "text")?.textContent?.trim().orEmpty()
                            val t = np.child("content")?.attr("src")?.let { target(ncx.parentFile!!, it) }
                            if (label.isNotEmpty() && t != null) toc.add(TocEntry(label, t.first, t.second, depth))
                            walk(np, depth + 1)
                        }
                    }
                    doc.child("navMap")?.let { walk(it, 0) }
                }
            }
            if (toc.isEmpty()) chapters.forEachIndexed { i, f -> toc.add(TocEntry("Chapter ${i + 1} · ${f.nameWithoutExtension}", i, null, 0)) }
            return EpubBook(outDir, title, author, chapters, toc)
        }

        private const val MAX_UNPACKED = 1L shl 30
        private const val MAX_TOC_DEPTH = 64

        private fun decode(href: String) = runCatching { java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)

        /** [rel] resolved under [dir], or null if it escapes it. */
        private fun inside(dir: File, rel: String): File? {
            val f = File(dir, rel).canonicalFile
            val rootPath = dir.canonicalPath
            return f.takeIf { it.path.startsWith(rootPath + File.separator) }
        }

        private fun unpack(epub: File, outDir: File) {
            val stamp = File(outDir, ".filex_unpacked")
            if (stamp.isFile) return
            outDir.mkdirs()
            val root = outDir.canonicalPath + File.separator
            // A real book is a few MB; a booby-trapped zip ("zip bomb") could fill the phone's storage.
            var total = 0L
            var count = 0
            val buf = ByteArray(128 * 1024)
            try {
            ZipFile(epub).use { z ->
                for (e in z.entries()) {
                    if (++count > 20_000) throw IllegalStateException("This EPUB has too many files to be a book")
                    val dest = File(outDir, e.name).canonicalFile
                    if (!dest.path.startsWith(root)) continue // zip-slip
                    if (e.isDirectory) { dest.mkdirs(); continue }
                    dest.parentFile?.mkdirs()
                    z.getInputStream(e).use { i ->
                        dest.outputStream().use { o ->
                            while (true) {
                                val n = i.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_UNPACKED) throw IllegalStateException("This EPUB unpacks to more than 1 GB; it can't be opened")
                                o.write(buf, 0, n)
                            }
                        }
                    }
                }
            }
            } catch (e: Throwable) {
                // Don't leave a half-unpacked (possibly huge) folder behind.
                runCatching { outDir.deleteRecursively() }
                throw e
            }
            stamp.writeText("ok")
        }
    }
}
