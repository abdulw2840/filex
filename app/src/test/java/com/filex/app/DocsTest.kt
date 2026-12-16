package com.filex.app

import com.filex.app.core.docs.DocxHtml
import com.filex.app.core.docs.EpubBook
import com.filex.app.core.docs.OoxmlPackage
import com.filex.app.core.docs.PptxHtml
import com.filex.app.core.docs.XlsxReader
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

    private val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""

    @Test fun resolvesRelativeTargets() {
        assertEquals("ppt/media/a.png", OoxmlPackage.resolve("ppt/slides", "../media/a.png"))
        assertEquals("word/media/b c.png", OoxmlPackage.resolve("word", "media/b%20c.png"))
        assertEquals("xl/x.xml", OoxmlPackage.resolve("ppt", "/xl/x.xml"))
    }

    @Test fun docxHeadingsListsTablesAndEscaping() {
        val doc = """<?xml version="1.0"?><w:document $W><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Intro</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Bold</w:t></w:r><w:r><w:t xml:space="preserve"> &lt;script&gt;</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>one</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>two</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:t>wide</w:t></w:r></w:p></w:tc></w:tr>
            <w:tr><w:tc><w:p><w:r><w:t>a</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>b</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            <w:p><w:hyperlink r:id="rId9"><w:r><w:t>link</w:t></w:r></w:hyperlink></w:p>
            </w:body></w:document>"""
        val styles = """<w:styles $W><w:style w:styleId="Heading1"><w:name w:val="heading 1"/></w:style></w:styles>"""
        val numbering = """<w:numbering $W><w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num></w:numbering>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId9" Type="http://x/hyperlink" Target="https://example.com/?a=1&amp;b=2" TargetMode="External"/></Relationships>"""
        val f = zip("t.docx", mapOf("word/document.xml" to doc, "word/styles.xml" to styles, "word/numbering.xml" to numbering, "word/_rels/document.xml.rels" to rels))
        val html = DocxHtml.convert(f, tmp.newFolder("out")).readText()
        assertTrue(html, html.contains("<h1>Intro</h1>"))
        assertTrue(html.contains("font-weight:bold;\">Bold"))
        assertTrue("text must be escaped", html.contains("&lt;script&gt;"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("<ol><li>one</li><li>two</li></ol>"))
        assertTrue(html.contains("colspan=\"2\""))
        assertTrue(html.contains("href=\"https://example.com/?a=1&amp;b=2\""))
    }

    @Test fun pptxSlidesInOrderWithText() {
        val P = "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
        val pres = """<p:presentation $P><p:sldIdLst><p:sldId id="257" r:id="rId3"/><p:sldId id="256" r:id="rId2"/></p:sldIdLst><p:sldSz cx="9144000" cy="6858000"/></p:presentation>"""
        val presRels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId2" Type="http://x/slide" Target="slides/slide1.xml"/><Relationship Id="rId3" Type="http://x/slide" Target="slides/slide2.xml"/></Relationships>"""
        fun slide(text: String) = """<p:sld $P><p:cSld><p:spTree><p:sp><p:nvSpPr><p:cNvPr id="2" name="t"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
            <p:spPr><a:xfrm><a:off x="914400" y="685800"/><a:ext cx="4572000" cy="1371600"/></a:xfrm><a:solidFill><a:srgbClr val="FF0000"/></a:solidFill></p:spPr>
            <p:txBody><a:bodyPr/><a:p><a:r><a:rPr sz="2400" b="1"/><a:t>$text</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
        val f = zip("t.pptx", mapOf(
            "ppt/presentation.xml" to pres, "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slide("First"), "ppt/slides/slide2.xml" to slide("Second &amp; more"),
        ))
        val html = PptxHtml.convert(f, tmp.newFolder("pp")).readText()
        assertTrue(html, html.indexOf("Second &amp; more") in 0 until html.indexOf("First"))
        assertTrue(html.contains("left:10%;top:10%;width:50%;height:20%"))
        assertTrue(html.contains("background:#ff0000"))
        assertTrue(html.contains("2 slides"))
    }

    @Test fun xlsxValuesAndFormats() {
        val S = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
        val wb = """<workbook $S><sheets><sheet name="Data" sheetId="1" r:id="rId1"/><sheet name="Secret" sheetId="2" state="hidden" r:id="rId2"/></sheets></workbook>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://x/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://x/worksheet" Target="/xl/worksheets/sheet2.xml"/></Relationships>"""
        val shared = """<sst $S><si><t>Name</t></si><si><r><t>Ri</t></r><r><t>ch</t></r></si></sst>"""
        val styles = """<styleSheet $S><numFmts><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="164"/><xf numFmtId="10"/></cellXfs></styleSheet>"""
        val sheet = """<worksheet $S><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
            <row r="4"><c r="A4"><v>0.30000000000000004</v></c><c r="B4" s="1"><v>45292</v></c><c r="C4" s="2"><v>0.125</v></c><c r="D4" t="b"><v>1</v></c><c r="E4" t="inlineStr"><is><t>inline</t></is></c></row>
            </sheetData></worksheet>"""
        val f = zip("t.xlsx", mapOf(
            "xl/workbook.xml" to wb, "xl/_rels/workbook.xml.rels" to rels, "xl/sharedStrings.xml" to shared,
            "xl/styles.xml" to styles, "xl/worksheets/sheet1.xml" to sheet, "xl/worksheets/sheet2.xml" to "<worksheet $S><sheetData/></worksheet>",
        ))
        XlsxReader(f).use { x ->
            assertEquals(listOf("Data", "Secret"), x.sheets.map { it.name })
            assertTrue(x.sheets[1].hidden)
            assertEquals("xl/worksheets/sheet2.xml", x.sheets[1].part)
            val s = x.read(x.sheets[0])
            assertEquals(listOf("Name", "", "Rich"), s.rows[0].toList())
            assertEquals(listOf("0.3", "2024-01-01", "12.5%", "TRUE", "inline"), s.rows[1].toList())
            assertEquals(4, s.rowNumbers[1])
            assertEquals(5, s.columns)
            assertEquals(0, x.read(x.sheets[1]).rows.size)
        }
        assertEquals(27, XlsxReader.columnIndex("AB12"))
        assertEquals("AB", XlsxReader.columnName(27))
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
