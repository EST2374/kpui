package dev.kpui.native

import dev.kpui.decodeImage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PngTest {
    @Test
    fun decodeImageReadsPngIntoPremultipliedRgba() {
        installNativeImageDecoder()
        // Opaque red, and blue at half opacity (premultiplied, as the renderers keep it).
        val png = encodePng(Pixels(2, 1, intArrayOf(0xFFFF0000.toInt(), 0x80000080.toInt())))
        val image = decodeImage(png)
        assertEquals(2, image.width)
        assertEquals(1, image.height)
        val rgba = (image.platformImage as ByteArray).map { it.toInt() and 0xFF }
        assertContentEquals(listOf(255, 0, 0, 255, 0, 0, 128, 128), rgba)
    }

    @Test
    fun anythingElseIsRefused() {
        installNativeImageDecoder()
        assertFailsWith<IllegalArgumentException> { decodeImage(byteArrayOf(1, 2, 3)) }
    }
}
