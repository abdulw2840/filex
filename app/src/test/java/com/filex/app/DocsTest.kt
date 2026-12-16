package com.filex.app

import com.filex.app.core.docs.EpubBook
import com.filex.app.core.docs.OoxmlPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(name: String, parts: Map<String, String>): File {
        val f = tmp.newFile(name)
        ZipOutputStream(f.outputStream()).use { z ->
            parts.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() }
        }
        return f
    }

    @Test fun resolvesRelativeTargets() {
        assertEquals("ppt/media/a.png", OoxmlPackage.resolve("ppt/slides", "../media/a.png"))
        assertEquals("word/media/b c.png", OoxmlPackage.resolve("word", "media/b%20c.png"))
        assertEquals("xl/x.xml", OoxmlPackage.resolve("ppt", "/xl/x.xml"))
    }

    @Test fun epubSpineAndToc() {
        val opf = """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Book</dc:title><dc:creator>Ann</dc:creator></metadata>
            <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="text/c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="text/c%202.xhtml" media-type="application/xhtml+xml"/></manifest>
            <spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>"""
        val nav = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>
            <li><a href="text/c1.xhtml">One</a></li><li><a href="text/c%202.xhtml#s2">Two</a><ol><li><a href="text/c%202.xhtml#s3">Two.1</a></li></ol></li></ol></nav></body></html>"""
        val chapter = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>c</title></head><body><p>x</p></body></html>"""
        val f = zip("b.epub", mapOf(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            "OEBPS/content.opf" to opf, "OEBPS/nav.xhtml" to nav, "OEBPS/text/c1.xhtml" to chapter, "OEBPS/text/c 2.xhtml" to chapter,
            "../evil.txt" to "zip slip",
        ))
        val out = tmp.newFolder("ep")
        val b = EpubBook.open(f, out)
        assertEquals("Book", b.title); assertEquals("Ann", b.author)
        assertEquals(listOf("c1.xhtml", "c 2.xhtml"), b.chapters.map { it.name })
        assertEquals(listOf("One" to 0, "Two" to 1, "Two.1" to 1), b.toc.map { it.title to it.chapter })
        assertEquals("s3", b.toc[2].fragment); assertEquals(1, b.toc[2].depth)
        assertFalse("zip-slip entry must not be written", File(out.parentFile, "evil.txt").exists())
    }
}
