package dev.kpui

/**
 * Decodes images in the browser. The browser's own decoders answer asynchronously and
 * [decodeImage] has to answer at once, so kpui-core reads JPEG, WebP and GIF itself, and the module that
 * brings the page (roadmap M10) installs a decoder here for everything else before images are
 * decoded (`kpui-web` reads PNG). An [Image] it returns carries its pixels in
 * [Image.platformImage] as a `ByteArray`: RGBA, premultiplied, row after row, as on the native
 * desktop, which is what the GPU renderer's image store takes.
 */
@ExperimentalKpuiApi
object WebImageDecoder {
    /** Turns the bytes of an image file into an [Image]; throws [IllegalArgumentException] if it cannot. */
    var decode: ((ByteArray) -> Image)? = null
}

actual fun decodeImage(bytes: ByteArray): Image {
    if (isJpeg(bytes)) return jpegImage(bytes)
    if (WebpFrames.isWebp(bytes)) return webpImage(bytes)
    if (AnimatedImage.isGif(bytes)) return AnimatedImage.gif(bytes).frame(0)
    val decoder = WebImageDecoder.decode
        ?: throw UnsupportedOperationException("No image decoder installed: set WebImageDecoder.decode")
    return decoder(bytes)
}

actual fun decodeImage(bytes: ByteArray, width: Int, height: Int): Image = smallImage(bytes, width, height)
