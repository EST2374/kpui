package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** kpui's own WebP reader, which the native desktop and the browser use, against Skia's, which is libwebp. */
class WebpSkiaTest {
    @Test
    fun aPictureIsTheSameToThePixel() {
        for (sample in WEBP_STILL_SAMPLES) {
            val bytes = Base64.decode(sample.base64)
            assertContentEquals(decodeStillPixels(bytes).argb, webpPixels(bytes).argb, sample.name)
        }
    }

    @Test
    fun soIsEveryFrameOfAnAnimation() {
        for (sample in listOf(WebpSamples.bounce, WebpSamples.fade)) {
            val bytes = Base64.decode(sample)
            val skia = AnimatedImage.webp(bytes)
            val own = AnimatedImage.webp(bytes, ::webpPixels)
            for (frame in 0 until skia.frameCount) assertContentEquals(skia.pixels(frame), own.pixels(frame), "frame $frame")
        }
    }
}
