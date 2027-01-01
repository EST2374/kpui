package dev.kpui.examples.messenger

import dev.kpui.Image
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PicturesWebTest {
    /** [width] by [height] pixels, red to the left and blue to the right, [alpha] over all of it. */
    private fun picture(width: Int, height: Int, alpha: Int = 255): Image {
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) for (x in 0 until width) {
            val at = (y * width + x) * 4
            val left = x < width / 2
            pixels[at] = (if (left) alpha else 0).toByte()
            pixels[at + 2] = (if (left) 0 else alpha).toByte()
            pixels[at + 3] = alpha.toByte()
        }
        return Image(width, height, pixels)
    }

    private fun Image.pixel(x: Int, y: Int): List<Int> {
        val pixels = platformImage as ByteArray
        return (0 until 4).map { pixels[(y * width + x) * 4 + it].toInt() and 0xFF }
    }

    private fun assertNear(expected: List<Int>, actual: List<Int>, by: Int = 12) =
        assertTrue(expected.indices.all { abs(expected[it] - actual[it]) <= by }, "$actual is not $expected")

    @Test
    fun aPhotoIsWrittenSmallerAndReadAgain() = runTest {
        val written = writePicture(picture(400, 200), side = 100, exact = false)
        assertEquals("image/jpeg", written.type)
        assertEquals(100 to 50, written.width to written.height)
        assertEquals("image/jpeg", pictureType(written.bytes))
        assertEquals(100 to 50, pictureSize(written.bytes))

        val read = assertNotNull(readPicture(written.bytes, 100, 100))
        assertEquals(100 to 50, read.width to read.height)
        assertNear(listOf(255, 0, 0, 255), read.pixel(10, 25), by = 30)
        assertNear(listOf(0, 0, 255, 255), read.pixel(90, 25), by = 30)
        // No larger than what covers the place it is for: a chat's list holds many.
        val small = assertNotNull(readPicture(written.bytes, 40, 40))
        assertEquals(80 to 40, small.width to small.height)
    }

    /** What shows through stays a PNG, and its colours come back as the page draws them: with their alpha in them. */
    @Test
    fun aPictureThatShowsThroughKeepsThat() = runTest {
        val written = writePicture(picture(64, 32, alpha = 128), side = 64, exact = false)
        assertEquals("image/png", written.type)
        assertEquals(64 to 32, pictureSize(written.bytes))
        val read = assertNotNull(readPicture(written.bytes, 64, 64))
        assertNear(listOf(128, 0, 0, 128), read.pixel(5, 5), by = 3)
        assertNear(listOf(0, 0, 128, 128), read.pixel(60, 5), by = 3)
        assertEquals("image/png", writePicture(picture(8, 8), side = 8, exact = true).type)
    }

    @Test
    fun whatIsNoPictureOrSaysItIsHugeIsNotRead() = runTest {
        assertNull(readPicture("<svg xmlns='http://www.w3.org/2000/svg'/>".encodeToByteArray(), 100, 100))
        assertNull(readPicture(ByteArray(64), 100, 100))
        // A GIF of a few bytes that says it is 60,000 pixels each way.
        val gif = "GIF89a".encodeToByteArray() + byteArrayOf(0x60, 0xEA.toByte(), 0x60, 0xEA.toByte(), 0, 0, 0)
        assertEquals(60_000 to 60_000, pictureSize(gif))
        assertNull(readPicture(gif, 100, 100))
        // It begins as a PNG does and is none: the browser says no, and the chat shows a file instead.
        // (Of one that is cut off in the middle, Firefox shows the lines it has, and Chrome nothing.)
        val begun = writePicture(picture(20, 20), side = 20, exact = true).bytes.copyOf(8) + ByteArray(200) { (it * 31).toByte() }
        assertEquals("image/png", pictureType(begun))
        assertNull(readPicture(begun, 100, 100))
    }

    @Test
    fun theSizeIsReadFromAWebPsFirstBytes() {
        fun webp(kind: String, vararg rest: Int) = "RIFF".encodeToByteArray() + ByteArray(4) + "WEBP".encodeToByteArray() + kind.encodeToByteArray() + rest.map { it.toByte() }.toByteArray()
        // VP8X: four bytes of length, flags, three reserved, then width - 1 and height - 1 in three bytes each.
        assertEquals(800 to 600, pictureSize(webp("VP8X", 10, 0, 0, 0, 0, 0, 0, 0, 0x1F, 0x03, 0, 0x57, 0x02, 0)))
        // VP8L: length, the signature 0x2F, then 14 bits each for width - 1 and height - 1.
        val bits = (800 - 1) or ((600 - 1) shl 14)
        assertEquals(800 to 600, pictureSize(webp("VP8L", 0, 0, 0, 0, 0x2F, bits and 0xFF, (bits shr 8) and 0xFF, (bits shr 16) and 0xFF, (bits shr 24) and 0xFF)))
    }
}
