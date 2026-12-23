package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JpegTest {
    private fun file(name: String): ByteArray = Base64.decode(JPEG_SAMPLES.first { it.name == name }.base64)

    private fun pixels(image: Image): List<Int> =
        pixelsOfRgbaBytes(image.platformImage as ByteArray, image.width * image.height)!!.toList()

    @Test
    fun everyKindIsReadAsLibjpegDoes() {
        val wrong = JPEG_SAMPLES.mapNotNull { sample ->
            val image = jpegImage(Base64.decode(sample.base64))
            val sum = pixels(image).fold(0) { h, argb -> h * 31 + argb }
            sample.name.takeIf { image.width != sample.width || image.height != sample.height || sum != sample.sum }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aFileThatEndsEarlyShowsWhatWasThere() {
        val whole = pixels(jpegImage(file("full")))
        val bytes = file("full")
        val part = pixels(jpegImage(bytes.copyOf(bytes.size * 3 / 4)))
        assertEquals(whole.take(45 * 8), part.take(45 * 8), "the first blocks are complete")
        assertEquals(0xFF808080.toInt(), part.last(), "the last one never came")
    }

    @Test
    fun aLostPieceEndsAtTheNextRestartMark() {
        val bytes = file("restarts")
        val second = (0 until bytes.size - 1).filter { bytes[it] == 0xFF.toByte() && bytes[it + 1] in 0xD0.toByte()..0xD7.toByte() }[1]
        val whole = pixels(jpegImage(bytes))
        for (i in second - 12 until second - 2) bytes[i] = 0x55
        val harmed = pixels(jpegImage(bytes))
        // The row above these takes a quarter of its colour from the group before it.
        assertEquals(whole.takeLast(45 * 2), harmed.takeLast(45 * 2))
        assertTrue(whole != harmed)
    }

    // On the web and natively a slip here is a crash, not an exception.
    @Test
    fun aDamagedFileGivesAPictureOrSaysSo() {
        val random = kotlin.random.Random(7)
        var read = 0
        for (sample in JPEG_SAMPLES) {
            val good = Base64.decode(sample.base64)
            repeat(150) { round ->
                val bytes = if (round % 5 == 0) good.copyOf(random.nextInt(4, good.size)) else good.copyOf()
                repeat(1 + round % 4) { bytes[random.nextInt(3, bytes.size)] = random.nextInt().toByte() }
                try {
                    jpegImage(bytes)
                    read++
                } catch (_: IllegalArgumentException) {
                }
            }
        }
        assertTrue(read > 500, "$read read")
    }

    @Test
    fun whatIsNoJpegIsRefused() {
        assertFailsWith<IllegalArgumentException> { jpegImage(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { jpegImage(byteArrayOf(1, 2, 3, 4, 5)) }
        val bytes = file("tiny")
        val frame = (0 until bytes.size - 1).first { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xC0.toByte() }
        for (i in 5..8) bytes[frame + i] = 0x7F
        val message = assertFailsWith<IllegalArgumentException> { jpegImage(bytes) }.message
        assertTrue("32639" in message.orEmpty(), message)
    }
}
