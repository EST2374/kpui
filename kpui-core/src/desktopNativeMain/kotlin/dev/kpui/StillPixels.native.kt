package dev.kpui

// There is no decoder here to ask, so kpui reads WebP itself.
internal actual fun decodeStillPixels(bytes: ByteArray): StillPixels = webpPixels(bytes)
