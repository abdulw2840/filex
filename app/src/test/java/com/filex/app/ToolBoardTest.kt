package com.filex.app

import com.filex.app.ui.browser.ToolTile
import com.filex.app.ui.browser.placeTiles
import com.filex.app.ui.browser.readTiles
import com.filex.app.ui.browser.saveTiles
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the tool tiles land, and how an arrangement is saved. */
class ToolBoardTest {
    private val sizes = listOf(1 to 1, 2 to 1, 2 to 2)

    @Test
    fun twelveToolsWithOneBigTileFillAnEvenBlock() {
        val tiles = listOf(ToolTile("big", 2, 2)) + (1..11).map { ToolTile("t$it") }
        val at = placeTiles(tiles, 3, fill = true)
        assertEquals(listOf(0 to 0, 2 to 0, 2 to 1, 0 to 2), at.take(4))
        assertEquals(2 to 4, at.last())
        val cells = tiles.indices.flatMap { i -> (0 until tiles[i].h).flatMap { y -> (0 until tiles[i].w).map { x -> at[i].first + x to at[i].second + y } } }
        assertEquals(15, cells.toSet().size)
    }

    @Test
    fun aWideTileThatDoesNotFitStartsTheNextRow() {
        val tiles = listOf(ToolTile("a"), ToolTile("b"), ToolTile("c"), ToolTile("wide", 2), ToolTile("d"))
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 0, 0 to 1, 2 to 1), placeTiles(tiles, 4, fill = false))
        // Filling: the small one after it goes into the gap.
        assertEquals(3 to 0, placeTiles(tiles, 4, fill = true).last())
    }

    @Test
    fun anArrangementIsReadBackAsItWas() {
        val tiles = listOf(ToolTile("b", 2, 2), ToolTile("a"), ToolTile("c", 2))
        assertEquals(tiles, readTiles(saveTiles(tiles), listOf(ToolTile("a"), ToolTile("b"), ToolTile("c")), sizes))
    }

    @Test
    fun goneToolsAreDroppedNewOnesAddedAndOddSizesMadeSmall() {
        val default = listOf(ToolTile("a", 2), ToolTile("b"), ToolTile("new", 2))
        assertEquals(listOf(ToolTile("b"), ToolTile("a"), ToolTile("new", 2)), readTiles("gone:2x1,b:9x9,a,b:2x1", default, sizes))
        assertEquals(default, readTiles("", default, sizes))
    }
}
