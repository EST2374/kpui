package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pictures read for a small place, where kpui reads them itself ([decodeImage] with a size on the native desktop and in the browser). */
class SmallImageTest {
    private fun rgba(image: Image) = image.platformImage as ByteArray

    private fun Byte.level() = toInt() and 0xFF

    // The mean of channel [c] over the pixels of [image] from [x] and [y] on, [wide] and [high] as far as it goes.
    private fun mean(image: Image, x: Int, y: Int, wide: Int, high: Int, c: Int): Double {
        var sum = 0.0
        var count = 0
        for (row in y until minOf(y + high, image.height)) for (column in x until minOf(x + wide, image.width)) {
            sum += rgba(image)[4 * (row * image.width + column) + c].level()
            count++
        }
        return sum / count
    }

    private fun light(level: (Int) -> Double) = 0.299 * level(0) + 0.587 * level(1) + 0.114 * level(2)

    @Test
    fun aJpegForASmallPlaceIsReadAtAnEighth() {
        for (sample in JPEG_SAMPLES) {
            val bytes = Base64.decode(sample.base64)
            val whole = jpegImage(bytes)
            val small = JpegReader(bytes, 1, 1).read()
            assertEquals((whole.width + 7) / 8 to (whole.height + 7) / 8, small.width to small.height, sample.name)
            if (sample.name.startsWith("turned")) continue
            // Each pixel is as light as the block it stands for. (Its colour, kept at less than an eighth, is mixed with its neighbours'.)
            for (y in 0 until whole.height / 8) for (x in 0 until whole.width / 8) {
                val wanted = light { mean(whole, 8 * x, 8 * y, 8, 8, it) }
                val made = light { rgba(small)[4 * (y * small.width + x) + it].level().toDouble() }
                assertTrue(abs(wanted - made) < LIGHT, "${sample.name} at $x, $y: $made for $wanted")
            }
        }
    }

    @Test
    fun aTurnedPhotoIsTurnedAtAnEighthToo() {
        for (name in listOf("turned6", "turned7")) {
            val bytes = Base64.decode(JPEG_SAMPLES.first { it.name == name }.base64)
            val turned = JpegReader(bytes, 1, 1).read()
            // The same file without the camera's note: its kind is the entry 0x0112, whose value is eight bytes on.
            val at = bytes.indices.first { bytes[it].toInt() == 0x12 && bytes[it + 1].toInt() == 0x01 || bytes[it].toInt() == 0x01 && bytes[it + 1].toInt() == 0x12 }
            val note = if (bytes[at + 8].toInt() != 0) at + 8 else at + 9
            assertEquals(name.last().digitToInt(), bytes[note].toInt())
            bytes[note] = 1
            val asItIs = JpegReader(bytes, 1, 1).read()
            val wanted = ByteArray(rgba(asItIs).size)
            turnUpright(asItIs.width, asItIs.height, name.last().digitToInt()) { from, to -> for (i in 0 until 4) wanted[4 * to + i] = rgba(asItIs)[4 * from + i] }
            assertEquals(asItIs.height to asItIs.width, turned.width to turned.height)
            assertContentEquals(wanted, rgba(turned), name)
        }
        // The place is the turned picture's: 18 wide and 29 high come at 3 by 4, which covers that and no more.
        val bytes = Base64.decode(JPEG_SAMPLES.first { it.name == "turned6" }.base64)
        assertEquals(3, JpegReader(bytes, 3, 4).read().width)
        assertEquals(18, JpegReader(bytes, 4, 3).read().width)
    }

    @Test
    fun aPlaceThatAnEighthDoesNotCoverGetsThePictureItself() {
        val bytes = Base64.decode(JPEG_SAMPLES.first { it.name == "full" }.base64)
        val whole = jpegImage(bytes)
        val eighth = (whole.width + 7) / 8
        assertEquals(eighth, JpegReader(bytes, eighth, 1).read().width)
        assertContentEquals(rgba(whole), rgba(JpegReader(bytes, eighth + 1, 1).read()))
        assertContentEquals(rgba(whole), rgba(JpegReader(bytes, 1, (whole.height + 7) / 8 + 1).read()))
    }

    @Test
    fun aPixelIsTheMeanOfWhatItCovers() {
        fun row(vararg levels: Int) = ByteArray(4 * levels.size) { levels[it / 4].toByte() }
        assertEquals(listOf(15, 35), scaledDown(row(10, 20, 30, 40), 4, 1, 2, 1).filterIndexed { i, _ -> i % 4 == 0 }.map { it.level() })
        // Three into two: the one in the middle goes half to each side.
        assertEquals(listOf(40, 200), scaledDown(row(0, 120, 240), 3, 1, 2, 1).filterIndexed { i, _ -> i % 4 == 0 }.map { it.level() })
        assertEquals(listOf(40, 200), scaledDown(row(0, 120, 240), 1, 3, 1, 2).filterIndexed { i, _ -> i % 4 == 0 }.map { it.level() })
        // One colour stays what it is, at any size, and the lightest does not run over.
        for (level in listOf(0, 1, 127, 254, 255)) {
            val from = ByteArray(4 * 37 * 23) { level.toByte() }
            for ((w, h) in listOf(36 to 22, 11 to 7, 1 to 1, 37 to 1, 1 to 23)) {
                assertTrue(scaledDown(from, 37, 23, w, h).all { it.level() == level }, "$level at $w × $h")
            }
        }
    }

    @Test
    fun aPictureIsScaledToCoverItsPlace() {
        val noise = Random(5)
        val image = Image(90, 60, ByteArray(4 * 90 * 60) { noise.nextInt().toByte() })
        val small = scaledDown(rgba(image), 90, 60, 45, 20)
        for (y in 0 until 20) for (x in 0 until 45) for (c in 0 until 4) {
            assertTrue(abs(mean(image, 2 * x, 3 * y, 2, 3, c) - small[4 * (45 * y + x) + c].level()) <= 0.51, "$x, $y, $c")
        }
        // A panorama: more columns than sixteen bits count, white to its end.
        val wide = ByteArray(4 * 70_000 * 2) { -1 }
        assertTrue(scaledDown(wide, 70_000, 2, 100, 1).all { it.level() == 255 })
    }

    private companion object {
        // Of 255: what rounding takes, and colours that the whole picture has to cut off.
        const val LIGHT = 5.0
    }
}
