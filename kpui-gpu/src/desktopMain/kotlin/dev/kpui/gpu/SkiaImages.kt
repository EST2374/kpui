package dev.kpui.gpu

import dev.kpui.Image
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Image as SkiaImage

/** An [ImageStore] for the images of the desktop, which hold Skia images. */
fun skiaImageStore(): ImageStore = ImageStore(pixels = ::skiaImagePixels)

/** The pixels of a desktop [image] as RGBA, premultiplied; `null` if it holds no Skia image. */
fun skiaImagePixels(image: Image): ByteArray? {
    val skia = image.platformImage as? SkiaImage ?: return null
    val bitmap = Bitmap()
    try {
        bitmap.allocPixels(ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        if (!skia.readPixels(bitmap, 0, 0)) return null
        return bitmap.readPixels()
    } finally {
        bitmap.close()
    }
}
