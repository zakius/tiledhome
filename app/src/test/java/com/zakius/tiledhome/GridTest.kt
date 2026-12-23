package com.zakius.tiledhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GridTest {
    private fun tile(x: Int, y: Int, w: Int = 1, h: Int = 1) = Tile(x, y, w, h)

    @Test fun tilesMayTouchButNotOverlap() {
        val tiles = listOf(tile(0, 0, 2, 2))
        assertTrue(Grid.fits(tiles, tile(2, 0), 4))
        assertTrue(Grid.fits(tiles, tile(0, 2), 4))
        assertFalse(Grid.fits(tiles, tile(1, 1), 4))
        assertFalse(Grid.fits(tiles, tile(3, 0, 2), 4))
        assertFalse(Grid.fits(tiles, tile(-1, 5), 4))
    }

    @Test fun placeTakesTheFirstGapThatIsLargeEnough() {
        val tiles = listOf(tile(0, 0), tile(2, 0, 2), tile(0, 1, 4))
        assertEquals(tile(1, 0), Grid.place(tiles, tile(9, 9), 4))
        assertEquals(tile(0, 2, 2), Grid.place(tiles, tile(9, 9, 2), 4))
    }

    @Test fun placeNarrowsATileWiderThanTheGrid() {
        assertEquals(tile(0, 0, 3, 2), Grid.place(emptyList(), tile(0, 0, 4, 2), 3))
    }

    @Test fun reflowMovesOnlyWhatNoLongerFits() {
        val stays = listOf(tile(0, 0), tile(1, 3))
        val new = Grid.reflow(stays + tile(5, 0), 3)
        assertEquals(stays + tile(1, 0), new)
        assertEquals(stays, Grid.reflow(stays, 8))
    }
}
