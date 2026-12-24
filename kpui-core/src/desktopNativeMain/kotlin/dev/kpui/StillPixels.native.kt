package dev.kpui

// kpui reads WebP itself here; the decoder installed for other pictures reads PNG.
internal actual fun decodeStillPixels(bytes: ByteArray): StillPixels =
    if (WebpFrames.isWebp(bytes)) webpPixels(bytes) else stillPixelsOf(decodeImage(bytes))
