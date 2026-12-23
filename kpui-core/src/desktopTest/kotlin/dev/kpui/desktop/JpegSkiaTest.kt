package dev.kpui.desktop

import dev.kpui.JPEG_SAMPLES
import dev.kpui.decodeImage
import dev.kpui.imagePixels
import dev.kpui.jpegImage
import dev.kpui.pixelsOfRgbaBytes
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** kpui's JPEG reader, which the native desktop and the browser use, beside Skia's, which the JVM uses. */
class JpegSkiaTest {
    @Test
    fun aPictureIsTheSameAsWithSkia() {
        for (sample in JPEG_SAMPLES) {
            val bytes = Base64.decode(sample.base64)
            val skia = decodeImage(bytes)
            val own = jpegImage(bytes)
            assertEquals(skia.width to skia.height, own.width to own.height, sample.name)
            val pixels = pixelsOfRgbaBytes(own.platformImage as ByteArray, own.width * own.height)
            assertContentEquals(imagePixels(skia), pixels, sample.name)
        }
    }
}
