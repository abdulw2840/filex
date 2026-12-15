package com.filex.app

import com.filex.app.core.pdf.PdfTools
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfPagesTest {
    @Test fun blankMeansAll() = assertEquals(listOf(0, 1, 2), PdfTools.parsePages("", 3))
    @Test fun rangesAndSingles() = assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), PdfTools.parsePages("1-3, 5, 8-", 10))
    @Test fun duplicatesCollapse() = assertEquals(listOf(1, 2), PdfTools.parsePages("2,3,2-3", 5))
    @Test(expected = IllegalArgumentException::class) fun outOfRange() { PdfTools.parsePages("4", 3) }
    @Test(expected = IllegalArgumentException::class) fun garbage() { PdfTools.parsePages("x", 3) }
}
