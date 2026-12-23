package dev.kpui

internal actual fun imagePixels(image: Image): IntArray? =
    (image.platformImage as? ByteArray)?.let { pixelsOfRgbaBytes(it, image.width * image.height) }
