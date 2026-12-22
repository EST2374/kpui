package dev.kpui

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image {
    // Skia's own order on every desktop: blue first. Clear pixels are all zero and the others
    // opaque, so the colours are premultiplied as they are.
    val bytes = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val c = argb[i]
        bytes[i * 4] = c.toByte()
        bytes[i * 4 + 1] = (c shr 8).toByte()
        bytes[i * 4 + 2] = (c shr 16).toByte()
        bytes[i * 4 + 3] = (c ushr 24).toByte()
    }
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    return Image(width, height, org.jetbrains.skia.Image.makeRaster(info, bytes, width * 4))
}
