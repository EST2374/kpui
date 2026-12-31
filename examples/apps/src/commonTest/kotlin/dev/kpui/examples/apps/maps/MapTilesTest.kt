package dev.kpui.examples.apps.maps

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the map's tiles did with Java's classes before, on every system. */
class MapTilesTest {
    @Test
    fun readsTheDatesOfServers() {
        assertEquals(784_111_777_000L, WebTiles.httpDate("Sun, 06 Nov 1994 08:49:37 GMT"))
        assertEquals(0L, WebTiles.httpDate("Thu, 01 Jan 1970 00:00:00 GMT"))
        assertEquals(1_835_438_400_000L, WebTiles.httpDate("Tue, 29 Feb 2028 12:00:00 GMT"))
        for (other in listOf("", "0", "soon", "Sun, 06 Foo 1994 08:49:37 GMT", "Sun, 06 Nov 1994 25:49:37 GMT", "Sunday, 06-Nov-94 08:49:37 GMT")) {
            assertNull(WebTiles.httpDate(other), other)
        }
    }

    @Test
    fun theSameServerHasTheSameFolderEverywhere() {
        // Java's hash of the address: a program without Java finds the tiles that one with it has kept.
        assertEquals("79f2c303", WebTiles.folderOf(MapDefaults.VECTOR_TILES))
    }

    @Test
    fun writesNumbersWithAPoint() {
        assertEquals("47.07080", decimals(47.0708, 5))
        assertEquals("-0.500", decimals(-0.5, 3))
        assertEquals("0.00", decimals(-0.001, 2))
        assertEquals("180.000000", decimals(179.9999999, 6))
    }

    @Test
    fun aTurnOfTheWorldIsTheSameTileAgain() {
        val placed = MapCamera(0.0, 0.5, 2f).tiles(600f, 200f, 19)
        assertEquals(setOf(2, 3, 0, 1), placed.map { it.tile.x }.toSet())
        assertEquals(placed.size, placed.map { it.key }.toSet().size)
        // Tiles meet without a line between them.
        val row = placed.filter { it.tile.y == placed[0].tile.y }
        for (i in 1 until row.size) assertEquals(row[i - 1].left + row[i - 1].width, row[i].left)
    }
}
