package dev.kpui

import java.io.ByteArrayInputStream
import java.util.zip.InflaterInputStream
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Animated PNGs with a real codec (K17): files from Pillow's encoder
 * (`kpui-core/scripts/apng_samples.py`), each frame decoded by Skia and held against what
 * the format's rules make of it, pixel by pixel.
 */
class AnimatedPngSkiaTest {
    private fun assertFrames(name: String, sample: String, packed: String, width: Int, height: Int, within: Int = 0): AnimatedImage {
        val animation = AnimatedImage.read(Base64.decode(sample))
        assertEquals(width, animation.width, "$name: width")
        assertEquals(height, animation.height, "$name: height")
        val wanted = InflaterInputStream(ByteArrayInputStream(Base64.decode(packed))).readBytes()
        assertEquals(wanted.size / (width * height * 4), animation.frameCount, "$name: frames")
        var at = 0
        for (frame in 0 until animation.frameCount) for ((i, got) in animation.pixels(frame).withIndex()) {
            for (c in 0 until 4) {
                val want = wanted[at++].toInt() and 0xFF
                val shown = (got ushr (24 - 8 * c)) and 0xFF
                assertTrue(abs(shown - want) <= within, "$name: frame $frame, (${i % width}, ${i / width}), channel $c: $shown, not $want")
            }
        }
        return animation
    }

    @Test
    fun framesCutDownToWhatChangedAreLaidOverTheLast() {
        val ball = assertFrames("ball", ApngSamples.ball, ApngSamples.ballFrames, 40, 30)
        assertEquals(0, ball.loops, "for ever")
        assertEquals(listOf(80, 80, 80, 80, 80, 400), (0 until 6).map { ball.frameMillis(it) })
        // Each frame can be had as a picture to draw.
        assertEquals(40, ball.frame(5).width)
    }

    @Test
    fun softEdgesAreBlendedClearedAwayAndTakenBack() {
        // Every blending rounds, which the wanted pixels were worked out without.
        val soft = assertFrames("soft", ApngSamples.soft, ApngSamples.softFrames, 24, 24, within = 2)
        assertEquals(3, soft.loops)
        assertEquals(listOf(50, 120, 100, 250), (0 until 4).map { soft.frameMillis(it) })
    }

    @Test
    fun thePictureForViewersWithoutAnimationIsLeftOut() {
        assertFrames("poster", ApngSamples.poster, ApngSamples.posterFrames, 24, 24, within = 1)
    }

    @Test
    fun aPaletteWithAClearColourHoldsForEveryFrame() {
        assertFrames("palette", ApngSamples.palette, ApngSamples.paletteFrames, 20, 16)
    }
}
