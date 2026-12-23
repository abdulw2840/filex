package com.filex.app

import com.filex.app.core.search.NameMatcher
import com.filex.app.ui.browser.FUZZY_EXAMPLES
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatcherTest {
    private fun fuzzy(q: String) = NameMatcher.compile(q, fuzzy = true)
    private fun exact(q: String) = NameMatcher.compile(q, fuzzy = false)

    @Test fun exactSearchIsUnchanged() {
        val m = exact("Inv")
        assertFalse(m.ranked)
        assertEquals(0, m.score("my_invoice.pdf"))
        assertEquals(-1, m.score("report.pdf"))
        assertArrayEquals(intArrayOf(3, 4, 5), m.positions("my_invoice.pdf"))
        // Exact means exact: spaces are part of the text, accents count.
        assertEquals(-1, exact("inv 2024").score("Invoice_2024.pdf"))
        assertEquals(0, exact("inv 2024").score("INV 2024.txt"))
        assertEquals(-1, exact("cafe").score("Café.pdf"))
    }

    @Test fun wildcardsWorkInBothModes() {
        for (m in listOf(exact("*.pdf"), fuzzy("*.pdf"))) {
            assertFalse(m.ranked)
            assertTrue(m.score("a.PDF") >= 0)
            assertEquals(-1, m.score("a.pdfx"))
            assertNull(m.positions("a.pdf"))
        }
        assertTrue(fuzzy("IMG_202?").score("img_2024") >= 0)
    }

    @Test fun skippedLetters() {
        val m = fuzzy("inv24")
        assertTrue(m.ranked)
        assertTrue(m.score("Invoice_2024.pdf") in 300..999)
        assertArrayEquals(intArrayOf(0, 1, 2, 10, 11), m.positions("Invoice_2024.pdf"))
        assertTrue(fuzzy("scrnsht").score("Screenshot_20241201.png") > 0)
        assertTrue(fuzzy("jpg").score("holiday.jpeg") > 0)
    }

    @Test fun numbersStayWhole() {
        assertEquals(-1, fuzzy("2024").score("IMG_20230401.jpg"))
        assertTrue(fuzzy("2024").score("IMG_20240101.jpg") >= 1000)
        // No typo tolerance for numbers either.
        assertEquals(-1, fuzzy("202402").score("20240115.jpg"))
    }

    @Test fun smallTypos() {
        val m = fuzzy("reciept")
        assertTrue(m.score("Receipt_March.pdf") in 100..299)
        assertArrayEquals(IntArray(7) { it }, m.positions("Receipt_March.pdf"))
        assertTrue(fuzzy("documnet").score("final document.docx") > 0)
        // Short words get no typo tolerance, and the first letter has to be right.
        assertEquals(-1, fuzzy("test").score("best.txt"))
        assertEquals(-1, fuzzy("teceipt").score("receipt.pdf"))
        assertEquals(-1, fuzzy("photograph").score("photos.zip"))
    }

    @Test fun firstLetters() {
        val m = fuzzy("bp")
        assertTrue(m.score("Boarding pass.pdf") in 300..999)
        assertArrayEquals(intArrayOf(0, 9), m.positions("Boarding pass.pdf"))
        assertTrue(fuzzy("pa").score("PhotoAlbum.zip") > 0)
    }

    @Test fun looseSpreadsAreRefused() {
        assertEquals(-1, fuzzy("abc").score("a_long_name_with_b_and_c.txt"))
        // Jumping into the middle of another word.
        assertEquals(-1, fuzzy("test").score("contractDesigndraft.mp3"))
        assertEquals(-1, fuzzy("inv").score("meetingScanvideoticket.txt"))
        // Letters picked from four words.
        assertEquals(-1, fuzzy("reciept").score("record boarding Invoice Photo.docx"))
        // Initials of neighbouring words are fine, however far apart the letters are.
        assertTrue(fuzzy("xyz").score("x__________y______z") > 0)
    }

    @Test fun closestMatchesRankFirst() {
        val m = fuzzy("photo")
        val names = listOf("photo.jpg", "photos_2024.jpg", "my_photo.jpg", "telephoto.jpg", "p_h_o_t_o.jpg")
        val scores = names.map { m.score(it) }
        assertTrue(scores.all { it > 0 })
        assertEquals(names, names.sortedByDescending { m.score(it) })
    }

    @Test fun everyWordMustMatch() {
        assertTrue(fuzzy("inv 2024").score("Invoice_2024.pdf") > 0)
        assertEquals(-1, fuzzy("inv 2025").score("Invoice_2024.pdf"))
        assertTrue(fuzzy("2024 inv").score("Invoice_2024.pdf") > 0)
    }

    @Test fun caseAndAccents() {
        assertArrayEquals(intArrayOf(0, 1, 2, 3), fuzzy("cafe").positions("Café Menu.pdf"))
        assertTrue(fuzzy("CAFÉ").score("cafe.txt") >= 1000)
        assertEquals('e', NameMatcher.fold('É'))
        assertEquals('α', NameMatcher.fold('Ά'))
        // Letters of other scripts stay what they are.
        assertEquals('й', NameMatcher.fold('Й'))
    }

    @Test fun wordStarts() {
        assertTrue(NameMatcher.isWordStart("PhotoAlbum", 5))
        assertTrue(NameMatcher.isWordStart("IMG_2024", 4))
        assertTrue(NameMatcher.isWordStart("img2024", 3))
        assertFalse(NameMatcher.isWordStart("photo", 2))
        assertFalse(NameMatcher.isWordStart("a_b", 1))
    }

    @Test fun oddNamesDoNotBreakIt() {
        val m = fuzzy("ab")
        for (n in listOf("", ".", "a", "ab", "😀ab", "a\u0000b", "x".repeat(5000))) m.score(n)
        assertNull(fuzzy("zz").positions("abc"))
        assertNotNull(fuzzy("a").positions("cba"))
    }

    @Test fun theQuestionsExamplesAreReal() {
        for ((typed, file) in FUZZY_EXAMPLES) {
            assertTrue("$typed should find $file", fuzzy(typed).score(file) > 0)
            assertEquals("$typed isn't a plain part of $file", -1, exact(typed).score(file))
            assertNotNull(fuzzy(typed).positions(file))
        }
    }
}
