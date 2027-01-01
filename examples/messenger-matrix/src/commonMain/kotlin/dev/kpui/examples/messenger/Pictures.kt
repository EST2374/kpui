package dev.kpui.examples.messenger

import dev.kpui.Image

/** A picture as the bytes of a file. */
internal class Encoded(val bytes: ByteArray, val type: String, val width: Int, val height: Int)

/** The most pixels a picture may have to be opened: 200 million, as many as phones' cameras make. */
internal const val MOST_PIXELS = 200_000_000L

/**
 * Decodes the picture in [bytes], turned as its camera was held, so that it covers [width] ×
 * [height] pixels, or whole where it is smaller. `null` for what is no picture here, or one of
 * more than [MOST_PIXELS]: anybody can send a small file that says it is larger than the memory.
 */
internal expect suspend fun readPicture(bytes: ByteArray, width: Int, height: Int): Image?

/**
 * [image] as a file, no side of it longer than [side]: a JPEG, or a PNG where it is [exact] or
 * one can see through it. Nothing is in the file but the picture.
 */
internal expect suspend fun writePicture(image: Image, side: Int, exact: Boolean): Encoded

/** What kind of picture [bytes] begin with, whatever the file is called; `null` for another file. */
internal fun pictureType(bytes: ByteArray): String? = when {
    bytes.has(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
    bytes.has(0, 0x89, 'P'.code, 'N'.code, 'G'.code) -> "image/png"
    bytes.has(0, 'G'.code, 'I'.code, 'F'.code, '8'.code) -> "image/gif"
    bytes.has(0, 'R'.code, 'I'.code, 'F'.code, 'F'.code) && bytes.has(8, 'W'.code, 'E'.code, 'B'.code, 'P'.code) -> "image/webp"
    else -> null
}

/** Whether the picture may move: a GIF, or a WebP with frames. */
internal fun moves(bytes: ByteArray): Boolean = when (pictureType(bytes)) {
    "image/gif" -> true
    "image/webp" -> bytes.has(12, 'V'.code, 'P'.code, '8'.code, 'X'.code) && bytes.size > 20 && bytes[20].toInt() and 2 != 0
    else -> false
}

private fun ByteArray.has(at: Int, vararg values: Int): Boolean =
    size >= at + values.size && values.indices.all { this[at + it].toInt() and 0xFF == values[it] }
