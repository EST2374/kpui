package dev.kpui.native

import dev.kpui.AnimatedImage
import dev.kpui.decodeImage
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PngTest {
    @Test
    fun decodeImageReadsPngIntoPremultipliedRgba() {
        installNativeImageDecoder()
        // Opaque red, and blue at half opacity (premultiplied, as the renderers keep it).
        val png = encodePng(Pixels(2, 1, intArrayOf(0xFFFF0000.toInt(), 0x80000080.toInt())))
        val image = decodeImage(png)
        assertEquals(2, image.width)
        assertEquals(1, image.height)
        val rgba = (image.platformImage as ByteArray).map { it.toInt() and 0xFF }
        assertContentEquals(listOf(255, 0, 0, 255, 0, 0, 128, 128), rgba)
    }

    // Nothing to install for it: kpui-core reads JPEG itself.
    @Test
    fun decodeImageReadsJpeg() {
        val red = Base64.decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQ" +
                "ERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQU" +
                "FBQUFBQUFBQUFBQUFBT/wAARCAADAAkDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAA" +
                "AAAAAAAA/8QAFQEBAQAAAAAAAAAAAAAAAAAABwj/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIRAxEAPwCJACpbD//Z",
        )
        val image = decodeImage(red)
        assertEquals(9 to 3, image.width to image.height)
        val last = (image.platformImage as ByteArray).takeLast(4).map { it.toInt() and 0xFF }
        assertEquals(listOf(201, 40, 30, 255), last)
    }

    // Its frames go through the same decoder; a WebP's would not, kpui-core reads those itself.
    @Test
    fun anAnimatedPngPlays() {
        installNativeImageDecoder()
        val moving = AnimatedImage.read(
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAABQAAAAQAgMAAABrdreIAAAACVBMVEUAAADcKCgoWsiRHT6EAAAAAXRSTlMAQObYZgAAAAhhY1RM" +
                    "AAAAAwAAAADO7brAAAAAGmZjVEwAAAAAAAAAFAAAABAAAAAAAAAAAAADADIAANqWJY8AAAAXSURBVHicY2DAAKyhDgwMTGAm8SQu" +
                    "AAAxDQCrzZ+jNgAAABpmY1RMAAAAAQAAAAoAAAAJAAAAAgAAAAMAAwAyAACdTsm7AAAAFmZkQVQAAAACeJxjZFrxjYmBgQEfBgA3" +
                    "tAGyYr5tkAAAABpmY1RMAAAAAwAAAAoAAAAJAAAABQAAAAMAAwAyAABZ4w/RAAAAFmZkQVQAAAAEeJxjZAz5zcTAwIAPAwAtDgFi" +
                    "Nro71wAAAABJRU5ErkJggg==",
            ),
        )
        assertEquals(3, moving.frameCount)
        for (frame in 0 until 3) {
            val pixels = (moving.frame(frame).platformImage as ByteArray).asList().chunked(4) { p -> p.map { it.toInt() and 0xFF } }
            // A rectangle of 7 by 9, red, blue and red again, on nothing.
            val colour = if (frame == 1) listOf(40, 90, 200, 255) else listOf(220, 40, 40, 255)
            assertEquals(mapOf(colour to 63, listOf(0, 0, 0, 0) to 20 * 16 - 63), pixels.groupingBy { it }.eachCount(), "frame $frame")
        }
    }

    @Test
    fun anythingElseIsRefused() {
        installNativeImageDecoder()
        assertFailsWith<IllegalArgumentException> { decodeImage(byteArrayOf(1, 2, 3)) }
    }

    // 20,000 by 20,000 pixels of one bit, says the header; the data has four rows of them.
    @Test
    fun aHeaderThatClaimsMoreThanTheDataHoldsIsRefusedBeforeItsMemoryIsTaken() {
        val lying = "89504e470d0a1a0a0000000d4948445200004e2000004e200100000000cb0b7b940000002049444154789cedc1010d000000c2a0f74f6d0f07140000000000000000007c18271400016ee613b70000000049454e44ae426082".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val error = assertFailsWith<IllegalArgumentException> { decodePng(lying) }
        assertEquals("A PNG image that claims 20000 by 20000 pixels in ${lying.size} bytes", error.message)
        // A picture of one colour is small and no lie: 2,000 by 2,000 pixels in a few kilobytes.
        val plain = decodePng(encodePng(Pixels(2000, 2000, IntArray(4_000_000) { 0xFF336699.toInt() })))
        assertEquals(2000 to 2000, plain.width to plain.height)
    }
}
