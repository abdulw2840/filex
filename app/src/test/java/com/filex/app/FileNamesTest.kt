package com.filex.app

import com.filex.app.util.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    @Test fun shortNamesStayTheSame() {
        assertEquals("Invoice 2024.pdf", FileNames.fit("Invoice 2024.pdf"))
        assertEquals("报告.pdf", FileNames.fit("报告.pdf"))
    }

    @Test fun longChineseNameFitsInBytesAndKeepsItsExtension() {
        val name = "年度财务报告".repeat(25) + ".pdf" // 150 characters, 454 bytes
        val fitted = FileNames.fit(name)
        assertTrue("fits: ${bytes(fitted)} bytes", bytes(fitted) <= 200)
        assertTrue("keeps .pdf: $fitted", fitted.endsWith(".pdf"))
        assertTrue("starts like the original", fitted.startsWith("年度财务报告"))
    }

    @Test fun emojiAreNeverCutInHalf() {
        val fitted = FileNames.fit("😀".repeat(80) + ".jpg", maxBytes = 50)
        assertTrue(bytes(fitted) <= 50)
        // Every character survived whole: the text round-trips through UTF-8 unchanged.
        assertEquals(fitted, String(fitted.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        assertTrue(fitted.removeSuffix(".jpg").all { it.isSurrogate() })
        assertEquals(0, fitted.removeSuffix(".jpg").length % 2)
    }

    @Test fun nameWithoutAnExtensionIsCutToo() {
        val fitted = FileNames.fit("ж".repeat(300))
        assertTrue(bytes(fitted) <= 200)
        assertEquals(100, fitted.length)
    }
}
