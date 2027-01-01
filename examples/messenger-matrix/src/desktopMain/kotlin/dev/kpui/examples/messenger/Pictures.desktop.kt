package dev.kpui.examples.messenger

import dev.kpui.Image
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.math.max
import kotlin.math.roundToInt
import org.jetbrains.skia.Image as SkImage

internal actual suspend fun readPicture(bytes: ByteArray, width: Int, height: Int): Image? = try {
    Codec.makeFromData(Data.makeFromBytes(bytes)).use { codec ->
        if (codec.width.toLong() * codec.height > MOST_PIXELS) return null
    }
    val whole = SkImage.makeFromEncoded(bytes)
    val part = max(width.toFloat() / whole.width, height.toFloat() / whole.height)
    // Drawn also at its own size: Skia decodes only then, and not again in the UI's thread.
    val image = if (part < 1f) whole.at((whole.width * part).roundToInt(), (whole.height * part).roundToInt()) else whole.at(whole.width, whole.height)
    Image(image.width, image.height, image)
} catch (_: IllegalArgumentException) {
    null
}

internal actual suspend fun writePicture(image: Image, side: Int, exact: Boolean): Encoded {
    val whole = image.platformImage as SkImage
    val part = side.toFloat() / max(whole.width, whole.height)
    val small = if (part < 1f) whole.at(max(1, (whole.width * part).roundToInt()), max(1, (whole.height * part).roundToInt())) else whole
    val png = exact || whole.imageInfo.colorAlphaType != ColorAlphaType.OPAQUE
    val data = small.encodeToData(if (png) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, QUALITY) ?: error("Skia can't write this picture")
    return Encoded(data.bytes, if (png) "image/png" else "image/jpeg", small.width, small.height)
}

private const val QUALITY = 86

private fun SkImage.at(width: Int, height: Int): SkImage {
    val opaque = imageInfo.colorAlphaType == ColorAlphaType.OPAQUE
    val surface = if (opaque) Surface.makeRaster(org.jetbrains.skia.ImageInfo.makeN32(width, height, ColorAlphaType.OPAQUE)) else Surface.makeRasterN32Premul(width, height)
    return surface.use {
        it.canvas.drawImageRect(
            this, Rect.makeWH(this.width.toFloat(), this.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true,
        )
        it.makeImageSnapshot()
    }
}
