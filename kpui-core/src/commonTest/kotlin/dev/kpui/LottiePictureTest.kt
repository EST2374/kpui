package dev.kpui

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What a Lottie's effects make of an image, in numbers; how it looks is compared in `LottieSkottieTest`. */
class LottiePictureTest {
    private fun image(width: Int, height: Int, pixel: (Int, Int) -> Int) =
        LottieImage(width.toFloat(), height.toFloat()) { imageOfPixels(width, height, IntArray(width * height) { pixel(it % width, it / width) }) }

    private fun LottieImage.made(sigma: Float, scale: Float = 1f, vararg tones: LottieEffect.Tone): LottiePicture =
        changed(tones.toList(), sigma, scale) { true }!!

    /** How much of [this] there is, where its middle lies and how far it is spread, all along x. */
    private fun LottiePicture.spread(): Triple<Float, Float, Float> {
        val pixels = imagePixels(image)!!
        val wide = width / image.width
        val high = height / image.height
        var sum = 0.0
        var middle = 0.0
        for ((i, argb) in pixels.withIndex()) {
            val a = (argb ushr 24) / 255.0 * wide * high
            sum += a
            middle += a * (left + (i % image.width + 0.5) * wide)
        }
        middle /= sum
        var off = 0.0
        for ((i, argb) in pixels.withIndex()) {
            val x = left + (i % image.width + 0.5) * wide - middle
            // The pixel is not a point but `wide` across.
            off += (argb ushr 24) / 255.0 * wide * high * (x * x + wide * wide / 12.0)
        }
        return Triple(sum.toFloat(), middle.toFloat(), sqrt(off / sum).toFloat())
    }

    @Test
    fun aBlurSpreadsAnImageAsFarAsItSaysAndLosesNothing() {
        val image = image(60, 41) { _, _ -> 0xFF3366CC.toInt() }
        for ((sigma, scale) in listOf(0.4f to 1f, 0.4f to 3f, 1.5f to 1f, 3f to 2f, 7f to 1f, 25f to 1f)) {
            val picture = image.made(sigma, scale)
            val (sum, middle, spread) = picture.spread()
            assertTrue(abs(sum - 60f * 41f) < 60f * 41f * 0.02f, "sigma $sigma at $scale: $sum of ${60 * 41} left")
            assertTrue(abs(middle - 30f) < 0.2f, "sigma $sigma at $scale: the middle is at $middle")
            // Not in the copy: what drawing it larger adds, and the faintest ends, which 8 bits round away.
            val wanted = sqrt(60f * 60f / 12f + sigma * sigma)
            assertTrue(abs(spread - wanted) < wanted * 0.03f + 0.1f, "sigma $sigma at $scale: spread $spread, not $wanted")
        }
    }

    @Test
    fun aBlurredCopyIsAsSmallAsItMayBe() {
        val image = image(400, 300) { x, y -> 0xFF000000.toInt() or (x / 2 shl 8) or y / 2 }
        assertTrue(image.made(20f).image.let { it.width < 100 && it.height < 100 }, "a wide blur has a small copy")
        // Drawn four times as large with little blur, the copy is finer than the image, but never huge.
        assertTrue(image(40, 30) { _, _ -> -1 }.made(0.5f, 4f).image.width >= 160)
        assertTrue(image.made(0.5f, 4f).image.let { it.width in 800..1000 && it.width * it.height < 1_100_000 })
        // A blur wider than the image leaves next to nothing of it.
        assertTrue(image.made(5000f).image.width < 50)
    }

    @Test
    fun coloursDoNotBleedOutOfWhatIsClear() {
        // Red on the left; on the right the green that some tools leave in pixels that are clear.
        val image = image(20, 20) { x, _ -> if (x < 10) 0xFFFF0000.toInt() else 0x0000FF00 }
        for (sigma in listOf(0.5f, 2f, 9f)) {
            for (argb in imagePixels(image.made(sigma).image)!!) assertEquals(0, argb shr 8 and 0xFF, "sigma $sigma")
        }
    }

    @Test
    fun aShadowIsTheImagesShapeInOneColour() {
        val shadow = LottieEffect.Tone(LottieEffect.Kind.Fill, floatArrayOf(0f, 0f, 1f), 0.5f)
        val image = image(8, 8) { x, y -> if (x < 4) 0 else 0xFF000000.toInt() or (x * 30 shl 16) or y * 30 }
        val sharp = image.made(0f, 1f, shadow)
        assertEquals(listOf(0f, 0f, 8f, 8f), listOf(sharp.left, sharp.top, sharp.width, sharp.height))
        val pixels = imagePixels(sharp.image)!!
        assertEquals(0, pixels[0] ushr 24)
        assertEquals(0x800000FF.toInt(), pixels[7])
        val soft = imagePixels(image.made(2f, 1f, shadow).image)!!
        assertTrue(soft.all { it ushr 24 < 8 || it and 0xFFFFFF == 0xFF }, "blurred, it is still blue only")
    }

    @Test
    fun aCopyIsMadeOnceAndOnlyIfItIsPaidFor() {
        val image = image(100, 100) { _, _ -> -1 }
        var paid = 0
        fun made(sigma: Float, pays: Boolean = true) = image.changed(emptyList(), sigma, 1f) { paid++; pays }
        assertNull(made(3f, pays = false))
        val first = made(3f)
        assertEquals(2, paid)
        assertSame(first, made(3f))
        assertSame(first, made(3.0001f), "the last bits of a float make no new one")
        assertEquals(2, paid)
        // What moves makes a copy a frame: the old ones go.
        for (i in 1..20) made(3f + i)
        assertNotSame(first, made(3f))
        assertNull(LottieImage(4f, 4f) { error("broken") }.changed(emptyList(), 1f, 1f) { true })
    }
}
