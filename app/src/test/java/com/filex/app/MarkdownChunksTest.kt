package com.filex.app

import com.filex.app.core.text.MarkdownChunks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownChunksTest {
    @Test fun headingsSplit() = assertEquals(2, MarkdownChunks.split("# A\ntext\n# B\nmore\n").size)
    @Test fun codeFenceKeptWhole() {
        val md = "```\n# not a heading\n\nline\n```\n"
        assertEquals(1, MarkdownChunks.split(md, targetLines = 1).size)
    }
    @Test fun nothingLost() {
        val md = (1..500).joinToString("\n") { if (it % 10 == 0) "" else "line $it" }
        val chunks = MarkdownChunks.split(md, 20)
        assertTrue(chunks.size > 5)
        assertEquals(md.trimEnd(), chunks.joinToString("").trimEnd())
    }
}
