package dev.kpui

import kotlin.concurrent.Volatile

/**
 * Decodes images on the native desktop. kpui-core reads JPEG, WebP and GIF itself and links no image library,
 * so the module that brings the platform installs a decoder here for everything else before images
 * are decoded (`kpui-native` reads PNG with libpng). An [Image] it returns carries its pixels in
 * [Image.platformImage] as a `ByteArray`: RGBA, premultiplied, row after row, which is what the
 * GPU renderer's image store takes.
 */
@ExperimentalKpuiApi
object NativeImageDecoder {
    /** Turns the bytes of an image file into an [Image]; throws [IllegalArgumentException] if it cannot. */
    @Volatile
    var decode: ((ByteArray) -> Image)? = null
}

actual fun decodeImage(bytes: ByteArray): Image {
    if (isJpeg(bytes)) return jpegImage(bytes)
    if (WebpFrames.isWebp(bytes)) return webpImage(bytes)
    if (AnimatedImage.isGif(bytes)) return AnimatedImage.gif(bytes).frame(0)
    val decoder = NativeImageDecoder.decode
        ?: throw UnsupportedOperationException("No image decoder installed: set NativeImageDecoder.decode (kpui-native does)")
    return decoder(bytes)
}

actual fun decodeImage(bytes: ByteArray, width: Int, height: Int): Image = smallImage(bytes, width, height)
