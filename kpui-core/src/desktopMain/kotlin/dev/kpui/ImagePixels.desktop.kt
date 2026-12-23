package dev.kpui

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun imagePixels(image: Image): IntArray? {
    val picture = image.platformImage as? org.jetbrains.skia.Image ?: return null
    // Skia converts while it copies: whatever the file was, these are BGRA bytes with alpha apart.
    val info = ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    val bitmap = Bitmap()
    try {
        if (!bitmap.allocPixels(info) || !picture.readPixels(bitmap)) return null
        val bytes = bitmap.readPixels(info, image.width * 4, 0, 0) ?: return null
        return IntArray(image.width * image.height) { i ->
            ((bytes[i * 4 + 3].toInt() and 0xFF) shl 24) or ((bytes[i * 4 + 2].toInt() and 0xFF) shl 16) or
                ((bytes[i * 4 + 1].toInt() and 0xFF) shl 8) or (bytes[i * 4].toInt() and 0xFF)
        }
    } finally {
        bitmap.close()
    }
}
