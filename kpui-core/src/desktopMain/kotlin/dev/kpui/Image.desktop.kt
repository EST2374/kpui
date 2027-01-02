package dev.kpui

import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Image as SkiaImage

actual fun decodeImage(bytes: ByteArray): Image {
    val image = SkiaImage.makeFromEncoded(bytes)
    return Image(image.width, image.height, image)
}

actual fun decodeImage(bytes: ByteArray, width: Int, height: Int): Image {
    val decoded = SkiaImage.makeFromEncoded(bytes)
    val scale = maxOf(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
    if (scale >= 1f) return Image(decoded.width, decoded.height, decoded)
    val w = maxOf(1, (decoded.width * scale + 0.5f).toInt())
    val h = maxOf(1, (decoded.height * scale + 0.5f).toInt())
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.drawImageRect(
        decoded,
        Rect.makeWH(decoded.width.toFloat(), decoded.height.toFloat()),
        Rect.makeWH(w.toFloat(), h.toFloat()),
        FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
        null,
        true,
    )
    decoded.close()
    val scaled = surface.makeImageSnapshot()
    surface.close()
    return Image(w, h, scaled)
}
