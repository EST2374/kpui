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
        changed(tones.toList(), sigma, sigma, scale, scale) { true }!!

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
            // An edge within a pixel of a coarse copy lies in that pixel's middle.
            assertTrue(abs(middle - 30f) < 0.2f + sigma * 0.02f, "sigma $sigma at $scale: the middle is at $middle")
            // Not in the copy: what drawing it larger adds, and the faintest ends, which 8 bits round away.
            val wanted = sqrt(60f * 60f / 12f + sigma * sigma)
            assertTrue(abs(spread - wanted) < wanted * 0.03f + 0.1f, "sigma $sigma at $scale: spread $spread, not $wanted")
        }
    }

    @Test
    fun whatAnImageCoversGrowsToAllSides() {
        // Two dots, so that both find their own way to what is near them.
        val image = image(30, 20) { x, y -> if (x == 5 && y == 10 || x == 24 && y == 4) 0xFF3366CC.toInt() else 0 }
        for ((scaleX, scaleY) in listOf(1f to 1f, 2f to 1f, 1f to 3f)) {
            val picture = image.changed(emptyList(), 0f, 0f, scaleX, scaleY, grows = 6f) { true }!!
            val pixels = imagePixels(picture.image)!!
            for (y in 0 until picture.image.height) for (x in 0 until picture.image.width) {
                val px = picture.left + x
                val py = picture.top + y
                fun far(dotX: Int, dotY: Int) = sqrt((px - dotX) * (px - dotX) * scaleX * scaleX + (py - dotY) * (py - dotY) * scaleY * scaleY)
                val far = minOf(far(5, 10), far(24, 4))
                val alpha = pixels[y * picture.image.width + x] ushr 24
                if (far <= 6f) assertEquals(255, alpha, "$px, $py at $scaleX, $scaleY")
                if (far >= 6f + scaleX) assertEquals(0, alpha, "$px, $py at $scaleX, $scaleY")
            }
            // Nothing is cut off at the picture's edge.
            assertTrue(picture.left <= 5f - 6f / scaleX && picture.top <= 4f - 6f / scaleY, "${picture.left}, ${picture.top}")
        }
    }

    @Test
    fun aBlurInOneDirectionLeavesTheOtherAsItIs() {
        val image = image(60, 40) { x, y -> if (x < 30 || y < 20) 0xFF3366CC.toInt() else 0 }
        fun rows(picture: LottiePicture) = (0 until picture.image.height).map { y ->
            (0 until picture.image.width).sumOf { x -> imagePixels(picture.image)!![y * picture.image.width + x] ushr 24 } * picture.width / picture.image.width
        }
        for (sigma in listOf(0.7f, 5f, 30f)) {
            val level = image.changed(emptyList(), sigma, 0f, 1f, 1f) { true }!!
            assertEquals(listOf(0f, 40f, 40f), listOf(level.top, level.height, level.image.height.toFloat()))
            val sums = rows(level)
            for (y in 0 until 40) assertTrue(abs(sums[y] / 255f - if (y < 20) 60f else 30f) < 1f, "sigma $sigma, row $y: ${sums[y] / 255f}")
            val upright = image.changed(emptyList(), 0f, sigma, 1f, 1f) { true }!!
            assertEquals(listOf(0f, 60f, 60f), listOf(upright.left, upright.width, upright.image.width.toFloat()))
            assertTrue(upright.top < -2f * sigma && upright.height > 40f + 4f * sigma)
        }
    }

    @Test
    fun aLightBlurOfALargeImageIsAsWideAsItSays() {
        val image = image(600, 600) { _, _ -> 0xFF3366CC.toInt() }
        for (sigma in listOf(0.9f, 1f, 1.2f, 1.5f, 2f, 3f, 6f)) {
            val picture = image.made(sigma)
            // Not in the copy: what drawing it larger adds.
            val grain = picture.width / picture.image.width
            val drawn = if (grain > 1.5f) grain * grain / 6f else 0f
            val row = imagePixels(picture.image)!!.let { p -> List(picture.image.width / 2) { p[picture.image.height / 2 * picture.image.width + it] ushr 24 } }
            // The spread of the edge is that of its slope.
            val slope = row.zipWithNext { a, b -> (b - a) / 255f }
            val middle = slope.withIndex().sumOf { (i, v) -> (i * v).toDouble() }
            val spread = slope.withIndex().sumOf { (i, v) -> (v * (i - middle) * (i - middle)) }
            val wide = sqrt(spread * grain * grain + drawn).toFloat()
            assertTrue(abs(wide - sigma) < 0.1f + 0.03f * sigma, "sigma $sigma: $wide at a grain of $grain")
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
        fun made(sigma: Float, pays: Boolean = true) = image.changed(emptyList(), sigma, sigma, 1f, 1f) { paid++; pays }
        assertNull(made(3f, pays = false))
        val first = made(3f)
        assertEquals(2, paid)
        assertSame(first, made(3f))
        assertSame(first, made(3.0001f), "the last bits of a float make no new one")
        assertEquals(2, paid)
        assertNull(LottieImage(4f, 4f) { error("broken") }.changed(emptyList(), 1f, 1f, 1f, 1f) { true })
    }

    @Test
    fun aBlurThatMovesInALoopIsWorkedOutOnlyTheFirstTime() {
        val image = image(300, 300) { x, y -> 0xFF000000.toInt() or (x / 2 shl 8) or y / 2 }
        var paid = 0
        fun loop() = List(60) { (8f + 6f * it / 60f).let { sigma -> image.changed(emptyList(), sigma, sigma, 1f, 1f) { paid++; true }!! } }
        val first = loop()
        assertTrue(paid < 30, "nobody sees a blur that is a hundredth wider, but there were $paid copies")
        val before = paid
        for ((then, now) in first.zip(loop())) assertSame(then, now)
        assertEquals(before, paid)
    }

    @Test
    fun copiesOfALargeImageDoNotPileUp() {
        val image = image(700, 700) { _, _ -> -1 }
        val first = image.made(1f)
        for (sigma in listOf(1.2f, 1.4f, 1.6f)) image.made(sigma)
        assertNotSame(first, image.made(1f))
        // A layer and its shadow both stay, however large they are.
        val shadow = LottieEffect.Tone(LottieEffect.Kind.Fill, floatArrayOf(0f, 0f, 0f), 0.5f)
        val own = image.made(1f)
        val under = image.made(1f, 1f, shadow)
        assertSame(own, image.made(1f))
        assertSame(under, image.made(1f, 1f, shadow))
    }

    @Test
    fun aTritoneIsTheSameWhicheverSizeWasMadeBefore() {
        fun tritone(share: Float) = LottieEffect.Tone(LottieEffect.Kind.Tritone, floatArrayOf(1f, 1f, 1f, 1f, 0f, 0f, 0f, 0f, 0f), share)
        fun fresh() = image(64, 64) { x, _ -> 0xFF000000.toInt() or (x * 4) * 0x010101 }
        val used = fresh()
        used.made(9f)
        used.made(9f, 1f, tritone(0.3f))
        assertTrue(imagePixels(fresh().made(9f, 1f, tritone(1f)).image)!!.contentEquals(imagePixels(used.made(9f, 1f, tritone(1f)).image)!!))
        assertTrue(imagePixels(fresh().made(9f).image)!!.contentEquals(imagePixels(used.also { it.made(4f) }.made(9f).image)!!))
    }
}
