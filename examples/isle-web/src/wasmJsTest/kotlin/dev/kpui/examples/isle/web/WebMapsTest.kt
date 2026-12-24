package dev.kpui.examples.isle.web

import dev.kpui.Image
import dev.kpui.rgb
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.TileId
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileShape
import dev.kpui.examples.apps.maps.TileText
import dev.kpui.examples.apps.maps.VectorTiles
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebMapsTest {
    private val ground = rgb(0xF0F0F0)
    private val water = rgb(0x3060C0)
    private val road = rgb(0xC03020)

    private fun Image.at(x: Int, y: Int): Int {
        val bytes = platformImage as ByteArray
        fun byte(n: Int) = bytes[4 * (y * width + x) + n].toInt() and 0xff
        return (byte(0) shl 16) or (byte(1) shl 8) or byte(2)
    }

    private fun square(from: Float, to: Float) = floatArrayOf(from, from, to, from, to, to, from, to)

    /** Outlines, holes, lines and dashes come out where they are said to be, in their order. */
    @Test
    fun aTileIsDrawnAsItIsListed() {
        // A square with a hole, whose ring turns the other way.
        val hole = floatArrayOf(20f, 20f, 20f, 40f, 40f, 40f, 40f, 20f)
        val shapes = listOf(
            TileShape(water, null, 0f, 0f, closed = true, coords = square(10f, 50f) + hole, ends = intArrayOf(4, 8)),
            TileShape(null, road, 4f, 0f, closed = false, coords = floatArrayOf(0f, 60f, 64f, 60f), ends = intArrayOf(2)),
            TileShape(null, road, 4f, 8f, closed = false, coords = floatArrayOf(0f, 5f, 64f, 5f), ends = intArrayOf(2)),
        )
        val image = drawTile(TilePicture(64, ground, shapes, emptyList()))
        assertEquals(64 to 64, image.width to image.height)
        assertEquals(0xF0F0F0, image.at(5, 30), "ground")
        assertEquals(0x3060C0, image.at(15, 30), "water")
        assertEquals(0xF0F0F0, image.at(30, 30), "the hole in it")
        assertEquals(0xC03020, image.at(30, 60), "a road")
        assertEquals(listOf(0xC03020, 0xF0F0F0, 0xC03020), listOf(4, 12, 20).map { image.at(it, 5) }, "dashes")
    }

    @Test
    fun aStreetsNameIsWrittenOverItsMiddle() {
        val image = drawTile(TilePicture(64, ground, emptyList(), listOf(TileText("HHHH", 32f, 32f, 90f, 12f, rgb(0x000000), ground))))
        val inked = (0 until 64 * 64).filter { image.at(it % 64, it / 64) != 0xF0F0F0 }
        assertTrue(inked.isNotEmpty())
        // Turned by a quarter it is higher than wide, around the point.
        val xs = inked.map { it % 64 }
        val ys = inked.map { it / 64 }
        assertTrue(ys.max() - ys.min() > 2 * (xs.max() - xs.min()), "${xs.min()}..${xs.max()}, ${ys.min()}..${ys.max()}")
        assertTrue((ys.max() + ys.min()) / 2 in 30..34 && (xs.max() + xs.min()) / 2 in 29..35)
    }

    /** From the made-up server's bytes to a picture, as the app does it. */
    @Test
    fun theSampleMapIsDrawn() = runTest {
        val tiles = VectorTiles("https://maps.example/planet", SampleMapServer().apply { gzips = false }, null, ::drawTile, language = "en")
        val picture = assertNotNull(tiles.picture(TileId(15, 1 shl 14, 1 shl 14)).load(256, 256), tiles.trouble)
        val colours = (0 until 256 * 256 step 97).map { picture.at(it % 256, it / 256) }.toSet()
        assertTrue(colours.size > 5, "$colours")
    }
}
