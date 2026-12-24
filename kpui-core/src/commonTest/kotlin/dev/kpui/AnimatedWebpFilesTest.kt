package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Animated WebPs as the tools write them (K17): files from libwebp's animation encoder
 * (`kpui-core/scripts/webp_samples.py`), each frame decoded as the platform does it (Skia on the
 * JVM, kpui's own reader natively and in the browser) and held against what ImageMagick shows
 * for it, cell by cell.
 */
class AnimatedWebpFilesTest {
    // The averages webp_samples.py forms of a frame: per cell of a 4 by 4 grid, A, R, G, B.
    private fun grid(argb: IntArray, width: Int, height: Int): IntArray {
        val out = IntArray(64)
        for (cy in 0 until 4) for (cx in 0 until 4) {
            val x0 = cx * width / 4
            val x1 = (cx + 1) * width / 4
            val y0 = cy * height / 4
            val y1 = (cy + 1) * height / 4
            val sums = LongArray(4)
            for (y in y0 until y1) for (x in x0 until x1) {
                val p = argb[y * width + x]
                sums[0] += (p ushr 24).toLong()
                sums[1] += ((p shr 16) and 0xFF).toLong()
                sums[2] += ((p shr 8) and 0xFF).toLong()
                sums[3] += (p and 0xFF).toLong()
            }
            val n = (x1 - x0) * (y1 - y0)
            for (c in 0 until 4) out[(cy * 4 + cx) * 4 + c] = ((sums[c] + n / 2) / n).toInt()
        }
        return out
    }

    private fun assertFrames(name: String, sample: String, width: Int, height: Int, frames: List<IntArray>, within: Int): AnimatedImage {
        val animation = AnimatedImage.webp(Base64.decode(sample))
        assertEquals(width, animation.width, "$name: width")
        assertEquals(height, animation.height, "$name: height")
        assertEquals(frames.size, animation.frameCount, "$name: frames")
        for (frame in frames.indices) {
            val got = grid(animation.pixels(frame), width, height)
            for (i in got.indices) {
                assertTrue(abs(got[i] - frames[frame][i]) <= within, "$name: frame $frame, cell ${i / 4}, channel ${i % 4}: ${got[i]}, not ${frames[frame][i]}")
            }
        }
        return animation
    }

    @Test
    fun losslessFramesCutDownToWhatChangedAreLaidOverTheLast() {
        val bounce = assertFrames("bounce", WebpSamples.bounce, WebpSamples.bounceWidth, WebpSamples.bounceHeight, WebpSamples.bounceFrames, within = 1)
        assertEquals(0, bounce.loops, "for ever")
        assertEquals(80, bounce.frameMillis(3))
        // Each frame can be had as a picture to draw.
        assertEquals(WebpSamples.bounceWidth, bounce.frame(5).width)
    }

    @Test
    fun lossyFramesWithSoftEdgesKeepTheirAlpha() {
        val fade = assertFrames("fade", WebpSamples.fade, WebpSamples.fadeWidth, WebpSamples.fadeHeight, WebpSamples.fadeFrames, within = 4)
        assertEquals(3, fade.loops)
        assertEquals(120, fade.frameMillis(0))
        assertTrue(fade.pixels(0).any { (it ushr 24) in 20..230 }, "a soft edge, neither clear nor opaque")
    }

    @Test
    fun aStillLossyFileWithAlphaIsOneFrame() {
        val still = assertFrames("still", WebpSamples.still, WebpSamples.stillWidth, WebpSamples.stillHeight, WebpSamples.stillFrames, within = 4)
        assertEquals(1, still.frameCount)
        assertEquals(still.frameCount, AnimatedImage.read(Base64.decode(WebpSamples.still)).frameCount)
    }
}
