package com.filex.app

import com.filex.app.ui.browser.inOrder
import com.filex.app.ui.browser.reordered
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order of the tools in the side menu, as it's saved. */
class ToolOrderTest {
    @Test
    fun savedOrderComesFirstAndNewToolsAfterIt() {
        assertEquals(listOf("c", "a", "b"), inOrder(listOf("a", "b", "c"), listOf("c", "a")))
        assertEquals(listOf("a", "b"), inOrder(listOf("a", "b"), emptyList()))
        // One that's gone (the recycle bin), or saved twice.
        assertEquals(listOf("b", "a"), inOrder(listOf("a", "b"), listOf("bin", "b", "b", "a")))
    }

    @Test
    fun movingWithinAGroupLeavesTheOthersWhereTheyAre() {
        assertEquals(listOf("pdf", "qr", "vault", "media"), reordered(listOf("pdf", "media", "vault", "qr"), listOf("pdf", "qr", "media")))
        assertEquals(listOf("a", "b"), reordered(listOf("a", "b"), emptyList()))
    }
}
