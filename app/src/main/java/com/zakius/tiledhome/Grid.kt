package com.zakius.tiledhome

/** Where tiles can go. Tiles stay where they are put: nothing here moves one to make room for another. */
object Grid {
    fun overlap(a: Tile, b: Tile) = a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h

    fun fits(tiles: List<Tile>, tile: Tile, columns: Int) =
        tile.x >= 0 && tile.y >= 0 && tile.x + tile.w <= columns && tiles.none { overlap(it, tile) }

    /** [tile] at the first free spot, reading left to right from the top. */
    fun place(tiles: List<Tile>, tile: Tile, columns: Int): Tile {
        val narrow = tile.copy(w = tile.w.coerceAtMost(columns))
        // The row below every tile is always free, so this ends.
        for (y in 0..rows(tiles)) {
            for (x in 0..columns - narrow.w) {
                val placed = narrow.copy(x = x, y = y)
                if (fits(tiles, placed, columns)) return placed
            }
        }
        error("no free row")
    }

    /** The number of rows [tiles] reach down to. */
    fun rows(tiles: List<Tile>) = tiles.maxOfOrNull { it.y + it.h } ?: 0

    /** [tiles] on a grid of [columns]. Only tiles that no longer fit move, each to the first free spot. */
    fun reflow(tiles: List<Tile>, columns: Int): List<Tile> {
        val kept = tiles.filter { it.x + it.w <= columns }.toMutableList()
        for (tile in tiles) {
            if (tile.x + tile.w > columns) kept += place(kept, tile, columns)
        }
        return kept
    }
}
