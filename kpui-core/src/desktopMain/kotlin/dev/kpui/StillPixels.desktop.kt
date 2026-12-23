package dev.kpui

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun decodeStillPixels(bytes: ByteArray): StillPixels {
    val image = try {
        org.jetbrains.skia.Image.makeFromEncoded(bytes)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Skia cannot decode this image", e)
    }
    val info = ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    val bitmap = Bitmap()
    try {
        require(bitmap.allocPixels(info) && image.readPixels(bitmap, 0, 0)) { "Skia cannot decode this image" }
        val raw = bitmap.readPixels(info, info.minRowBytes, 0, 0) ?: throw IllegalArgumentException("Skia cannot decode this image")
        // Blue first on every desktop.
        val argb = IntArray(image.width * image.height) { i ->
            (raw[i * 4].toInt() and 0xFF) or ((raw[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((raw[i * 4 + 2].toInt() and 0xFF) shl 16) or ((raw[i * 4 + 3].toInt() and 0xFF) shl 24)
        }
        return StillPixels(image.width, image.height, argb)
    } finally {
        bitmap.close()
        image.close()
    }
}
