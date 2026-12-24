package dev.kpui

// Images are RGBA here, premultiplied, row after row; there is no decoder for WebP so far.
internal actual fun decodeStillPixels(bytes: ByteArray): StillPixels {
    val image = decodeImage(bytes)
    val rgba = image.platformImage as? ByteArray ?: throw IllegalArgumentException("The image decoder gave no pixels")
    val argb = IntArray(image.width * image.height) { i ->
        ((rgba[i * 4].toInt() and 0xFF) shl 16) or ((rgba[i * 4 + 1].toInt() and 0xFF) shl 8) or
            (rgba[i * 4 + 2].toInt() and 0xFF) or ((rgba[i * 4 + 3].toInt() and 0xFF) shl 24)
    }
    return StillPixels(image.width, image.height, argb)
}
