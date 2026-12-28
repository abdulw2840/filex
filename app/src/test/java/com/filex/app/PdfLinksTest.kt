package com.filex.app

import com.filex.app.core.pdf.PdfRender
import com.filex.app.core.pdf.webLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLinksTest {
    @Test fun followsWebMailAndPhoneLinks() {
        for (l in listOf("https://a.b/c?d#e", "http://a.b", "mailto:me@a.b", "tel:1234567890", "tel:+49123")) assertEquals(l, webLink(l))
        assertEquals("https://example.com/page", webLink(" example.com/page "))
        assertEquals("https://example.com:8080/x", webLink("example.com:8080/x"))
        assertEquals("https://www.a.b", webLink("//www.a.b"))
        assertEquals("Android only knows them in small letters", "https://A.B/C", webLink("HTTPS://A.B/C"))
        assertEquals("mailto:me@a.b", webLink("me@a.b"))
    }

    @Test fun refusesEverythingElse() {
        for (l in listOf("javascript:alert(1)", "javascript:1", "JavaScript:1//a.b", "java\nscript:alert(1)", "intent://x#Intent;end", "file:///etc/passwd",
            "content:1", "content://com.x/y", "sms:12345", "data:text/html,x", "vbscript:1", "", "   ", "page two", "/local/path", "about:blank", "http://", "https:a.b", "mailto:")) assertNull(l, webLink(l))
    }

    @Test fun longPagesFitInMemory() {
        for ((w, h) in listOf(595 to 842, 595 to 200_000, 14_400 to 14_400, 1 to 14_400, 14_400 to 1, 0 to 0)) {
            val (x, y) = PdfRender.fit(w, h, 2400)
            assertTrue("$w x $h -> $x x $y", x in 1..2400 && y in 1..8000 && x.toLong() * y <= 16_500_000)
        }
        assertEquals(1000 to 1415, PdfRender.fit(595, 842, 1000))
    }
}
