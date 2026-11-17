package dev.kpui

/**
 * Not available yet on the native desktop: decoding comes with its host (stb_image or the
 * platform's codecs, roadmap M6). Until then images fail where they are decoded, not where
 * they are drawn.
 */
actual fun decodeImage(bytes: ByteArray): Image =
    throw UnsupportedOperationException("decodeImage is not implemented on Kotlin/Native yet (roadmap M6)")
