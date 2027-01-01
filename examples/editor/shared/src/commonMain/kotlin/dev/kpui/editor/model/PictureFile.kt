package dev.kpui.editor.model

import kotlin.math.roundToLong

/** What the first bytes of a picture's file say: its size in pixels, and whether it has more than one frame. */
data class PictureHeader(val width: Int, val height: Int, val moves: Boolean = false)

/**
 * The files the editor shows as pictures: PNG, JPEG, WebP and GIF. What is in them is found
 * without decoding them, since the pixels of a picture may take a thousand times the memory of
 * its file.
 */
object PictureFile {
    /** The largest file that is read as a picture. */
    const val MAX_BYTES: Int = 16 * 1024 * 1024

    /** How many pixels a side the renderers that draw on the graphics card take. */
    const val MAX_SIDE: Int = 8192

    /** How many pixels in all: Android refuses to draw a bitmap of more than a hundred megabytes. */
    const val MAX_PIXELS: Int = 26_000_000

    private val endings = setOf("png", "jpg", "jpeg", "webp", "gif")

    /** Whether a file called [name] is a picture by its ending. */
    fun isPicture(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in endings

    /** What the start of [bytes] says about the picture, or `null` when they are none that the editor knows, whatever the file is called. */
    fun header(bytes: ByteArray): PictureHeader? {
        val found = when {
            bytes.says(1, "PNG") && bytes.says(12, "IHDR") && bytes.size >= 24 ->
                PictureHeader(bytes.big(16, 4), bytes.big(20, 4), moves = pngMoves(bytes))
            // One frame or many is said nowhere at the start of a GIF; who reads it finds out.
            bytes.says(0, "GIF8") && bytes.size >= 10 -> PictureHeader(bytes.little(6, 2), bytes.little(8, 2), moves = true)
            bytes.says(0, "RIFF") && bytes.says(8, "WEBP") && bytes.size >= 30 -> webp(bytes)
            bytes.size >= 4 && bytes.big(0, 2) == 0xFFD8 -> jpeg(bytes)
            else -> null
        }
        return found?.takeIf { it.width > 0 && it.height > 0 }
    }

    /** Why the editor does not show a picture as large as [header] says, or `null` when it does. */
    fun refused(header: PictureHeader): String? {
        val (width, height) = header
        if (width <= MAX_SIDE && height <= MAX_SIDE && width.toLong() * height <= MAX_PIXELS) return null
        return "The picture has $width × $height pixels. The editor shows up to $MAX_SIDE a side and ${MAX_PIXELS / 1_000_000} million in all."
    }

    // An animated PNG says so in a chunk before the picture itself.
    private fun pngMoves(bytes: ByteArray): Boolean {
        var at = 8
        while (at + 12 <= bytes.size) {
            if (bytes.says(at + 4, "acTL")) return bytes.big(at + 8, 4) > 1
            if (bytes.says(at + 4, "IDAT")) return false
            val length = bytes.big(at, 4)
            if (length < 0 || length > bytes.size - at - 12) return false
            at += 12 + length
        }
        return false
    }

    private fun webp(bytes: ByteArray): PictureHeader? = when {
        bytes.says(12, "VP8X") -> PictureHeader(bytes.little(24, 3) + 1, bytes.little(27, 3) + 1, moves = bytes.little(20, 1) and 0x02 != 0)
        bytes.says(12, "VP8L") -> bytes.little(21, 4).let { PictureHeader((it and 0x3FFF) + 1, (it ushr 14 and 0x3FFF) + 1) }
        bytes.says(12, "VP8 ") -> PictureHeader(bytes.little(26, 2) and 0x3FFF, bytes.little(28, 2) and 0x3FFF)
        else -> null
    }

    // The size of a JPEG is in the header of its frame, behind whatever a camera wrote before it.
    private fun jpeg(bytes: ByteArray): PictureHeader? {
        var at = 2
        while (at + 9 <= bytes.size) {
            if (bytes.little(at, 1) != 0xFF) return null
            val marker = bytes.little(at + 1, 1)
            if (marker == 0xFF) {
                // Filled up between two segments.
                at++
                continue
            }
            // Not the tables that share their row of numbers: C4, C8 and CC.
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                return PictureHeader(bytes.big(at + 7, 2), bytes.big(at + 5, 2))
            }
            if (marker == 0xDA || marker == 0xD9) return null
            at += if (marker == 0x01 || marker in 0xD0..0xD7) 2 else 2 + bytes.big(at + 2, 2)
        }
        return null
    }

    private fun ByteArray.says(at: Int, what: String): Boolean = size >= at + what.length && what.indices.all { this[at + it].toInt() == what[it].code }

    private fun ByteArray.big(at: Int, count: Int): Int {
        var value = 0
        for (i in at until at + count) value = value shl 8 or (this[i].toInt() and 0xFF)
        return value
    }

    private fun ByteArray.little(at: Int, count: Int): Int {
        var value = 0
        for (i in at + count - 1 downTo at) value = value shl 8 or (this[i].toInt() and 0xFF)
        return value
    }
}

/** How large a file of [bytes] is, for a person: `812 B`, `12 kB`, `3.4 MB`. */
fun fileSize(bytes: Long): String = when {
    bytes < 1000 -> "$bytes B"
    bytes < 999_500 -> "${(bytes / 1000.0).roundToLong()} kB"
    else -> (bytes / 100_000.0).roundToLong().let { if (it % 10 == 0L) "${it / 10} MB" else "${it / 10}.${it % 10} MB" }
}
