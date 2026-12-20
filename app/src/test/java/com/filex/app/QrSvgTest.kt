package com.filex.app

import com.filex.app.core.qr.ModuleShape
import com.filex.app.core.qr.QrRenderer
import com.filex.app.core.qr.QrStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

/** The SVG a QR code is exported as must be real XML, with the modules, the corner eyes and the right colours. */
class QrSvgTest {
    private fun parse(svg: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream())

    @Test fun svgIsValidAndHasContent() {
        for (shape in ModuleShape.entries) {
            val svg = QrRenderer.svg("https://example.com/some/long/link?x=1", QrStyle(module = shape))
            val doc = parse(svg)
            val root = doc.documentElement
            assertEquals("svg", root.tagName)
            assertTrue("has a viewBox", root.getAttribute("viewBox").split(" ").size == 4)
            val shapes = doc.getElementsByTagName("rect").length + doc.getElementsByTagName("circle").length + doc.getElementsByTagName("path").length
            assertTrue("${shape.name}: draws many modules ($shapes)", shapes > 150)
            assertTrue("dark colour present", svg.contains("#111111"))
            assertTrue("background present", svg.contains("#FFFFFF"))
        }
    }

    @Test fun captionAndTransparentBackground() {
        val svg = QrRenderer.svg("hello", QrStyle(caption = "Scan me & win <3", transparentBg = true))
        val doc = parse(svg)
        assertEquals("one caption", 1, doc.getElementsByTagName("text").length)
        assertEquals("Scan me & win <3", doc.getElementsByTagName("text").item(0).textContent)
        // Transparent: no full-size background rectangle.
        val first = doc.getElementsByTagName("rect").item(0)
        assertTrue("first rect is a module, not a background", first.attributes.getNamedItem("fill") == null || first.attributes.getNamedItem("fill").nodeValue != "#FFFFFF" || false)
    }
}
