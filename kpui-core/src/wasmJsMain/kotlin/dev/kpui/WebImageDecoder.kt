package dev.kpui

/**
 * Decodes images in the browser. The browser's own decoders answer asynchronously and
 * [decodeImage] has to answer at once, so kpui-core decodes nothing itself: the module that
 * brings the page (roadmap M10) installs a decoder here before images are decoded. An [Image]
 * it returns carries its pixels in [Image.platformImage] as a `ByteArray`: RGBA, premultiplied,
 * row after row, as on the native desktop, which is what the GPU renderer's image store takes.
 */
@ExperimentalKpuiApi
object WebImageDecoder {
    /** Turns the bytes of an image file into an [Image]; throws [IllegalArgumentException] if it cannot. */
    var decode: ((ByteArray) -> Image)? = null
}

actual fun decodeImage(bytes: ByteArray): Image {
    val decoder = WebImageDecoder.decode
        ?: throw UnsupportedOperationException("No image decoder installed: set WebImageDecoder.decode")
    return decoder(bytes)
}
