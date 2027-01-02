package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebpTest {
    private fun file(name: String): ByteArray = Base64.decode(WEBP_STILL_SAMPLES.first { it.name == name }.base64)

    @Test
    fun everyKindIsReadAsLibwebpDoes() {
        val wrong = WEBP_STILL_SAMPLES.mapNotNull { sample ->
            val picture = webpPixels(Base64.decode(sample.base64))
            val sum = picture.argb.fold(0) { h, argb -> h * 31 + argb }
            sample.name.takeIf { picture.width != sample.width || picture.height != sample.height || sum != sample.sum }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aWebpIsAnImageLikeAnyOther() {
        // With Skia or without it: decodeImage takes the file, and the colours are the same.
        for (name in listOf("lossy", "lossless", "turned6")) {
            val image = decodeImage(file(name))
            val picture = webpPixels(file(name))
            assertEquals(picture.width to picture.height, image.width to image.height, name)
            assertContentEquals(picture.argb, imagePixels(image), name)
        }
    }

    @Test
    fun ofAnAnimatedFileTheFirstFrameIsThePicture() {
        val bytes = Base64.decode(WebpSamples.fade)
        val picture = webpImage(bytes)
        assertEquals(WebpSamples.fadeWidth to WebpSamples.fadeHeight, picture.width to picture.height)
        assertContentEquals(AnimatedImage.webp(bytes, ::webpPixels).pixels(0), webpPixels(bytes).argb)
    }

    // On the web and natively a slip here is a crash, not an exception.
    @Test
    fun aDamagedFileGivesAPictureOrSaysSo() {
        val random = Random(7)
        var read = 0
        for (sample in WEBP_STILL_SAMPLES) {
            val good = Base64.decode(sample.base64)
            repeat(150) { round ->
                val bytes = if (round % 5 == 0) good.copyOf(random.nextInt(12, good.size)) else good.copyOf()
                // The first bytes hold the sizes and the ways of packing, where most can go wrong.
                val until = if (round % 2 == 0) minOf(60, bytes.size) else bytes.size
                if (until > 12) repeat(1 + round % 4) { bytes[random.nextInt(12, until)] = random.nextInt().toByte() }
                try {
                    webpPixels(bytes)
                    read++
                } catch (_: IllegalArgumentException) {
                }
            }
        }
        assertTrue(read > 500, "$read read")
    }

    @Test
    fun whatIsNoWebpIsRefused() {
        assertFailsWith<IllegalArgumentException> { webpImage(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { webpImage("RIFF____WEBP".encodeToByteArray()) }
        val cut = file("lossless")
        assertFailsWith<IllegalArgumentException> { webpImage(cut.copyOf(cut.size / 2)) }
        // A picture of 16384 pixels a side, in a file of forty bytes.
        val huge = file("onePixel")
        for (i in 21..24) huge[i] = (if (i == 24) 0x0F else 0xFF).toByte()
        val message = assertFailsWith<IllegalArgumentException> { webpImage(huge) }.message
        assertTrue("16384 × 16384" in message.orEmpty(), message)
    }

    @Test
    fun aPictureLargerThanAnAppCanHoldIsRefusedHoweverLargeItsFileIs() {
        // Lossless and lossy, 8200 pixels a side, in files that could be as many pixels.
        val lossless = ByteArray(40_000)
        val lossy = ByteArray(40_000)
        for ((bytes, tag) in listOf(lossless to "VP8L", lossy to "VP8 ")) {
            "RIFF".encodeToByteArray().copyInto(bytes)
            "WEBP$tag".encodeToByteArray().copyInto(bytes, 8)
            val size = bytes.size - 20
            for (i in 0 until 4) bytes[16 + i] = (size shr (8 * i)).toByte()
        }
        val sides = 8199 or (8199 shl 14)
        lossless[20] = 0x2F
        for (i in 0 until 4) lossless[21 + i] = (sides shr (8 * i)).toByte()
        // A frame that is shown, its mark, and its sides.
        val head = intArrayOf(0x10, 0, 0, 0x9D, 0x01, 0x2A, 8200 and 0xFF, 8200 shr 8, 8200 and 0xFF, 8200 shr 8)
        for (i in head.indices) lossy[20 + i] = head[i].toByte()
        for (bytes in listOf(lossless, lossy)) {
            val message = assertFailsWith<IllegalArgumentException> { webpImage(bytes) }.message
            assertTrue("8200 × 8200 pixels is too large" in message.orEmpty(), message)
        }
    }
}
