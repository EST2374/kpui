package dev.kpui

/**
 * The picture of a WebP file as the native desktop and the browser keep one: its
 * [Image.platformImage] holds RGBA bytes. Of an animated file it is the first frame. Throws
 * [IllegalArgumentException] if [bytes] are none.
 *
 * kpui reads WebP itself there for the reasons it reads JPEG itself ([JpegReader]): the native
 * desktop links libpng alone, and the browser's own decoders answer later. Skia and Android read
 * it themselves. Read is all that the format has, lossy ([WebpLossy]), lossless ([WebpLossless])
 * and lossy with transparency, with libwebp's arithmetic to the bit, so that a picture is the
 * same with every renderer; a camera's note of which way is up (EXIF) is followed. Colour profiles
 * are not looked at. A still file that ends early is refused, as libwebp does.
 */
internal fun webpImage(bytes: ByteArray): Image {
    val pixels = webpPixels(bytes)
    val rgba = ByteArray(pixels.argb.size * 4)
    var to = 0
    for (pixel in pixels.argb) {
        rgba[to++] = (pixel shr 16).toByte()
        rgba[to++] = (pixel shr 8).toByte()
        rgba[to++] = pixel.toByte()
        rgba[to++] = (pixel shr 24).toByte()
    }
    return Image(pixels.width, pixels.height, rgba)
}

/** The same picture as [webpImage], as pixels. */
internal fun webpPixels(bytes: ByteArray): StillPixels {
    fun byte(at: Int): Int = bytes[at].toInt() and 0xFF
    require(WebpFrames.isWebp(bytes)) { "Not a WebP image" }
    var at = 12
    var alphaFrom = -1
    var alphaEnd = 0
    var picture: StillPixels? = null
    var orientation = 1
    while (at + 8 <= bytes.size) {
        val tag = bytes.decodeToString(at, at + 4)
        val size = byte(at + 4) or (byte(at + 5) shl 8) or (byte(at + 6) shl 16) or (byte(at + 7) shl 24)
        val body = at + 8
        // A picture that was cut off is told so by the reader of its pixels.
        val end = if (size < 0 || size > bytes.size - body) bytes.size else body + size
        when (tag) {
            "ANMF" -> if (picture == null) {
                return WebpFrames(bytes, ::webpPixels).run {
                    composeUpTo(0)
                    StillPixels(width, height, canvas)
                }
            }
            "ALPH" -> if (alphaFrom < 0) { alphaFrom = body; alphaEnd = end }
            "VP8L" -> if (picture == null) picture = premultiplied(WebpLossless(bytes, body, end).picture())
            "VP8 " -> if (picture == null) {
                picture = WebpLossy(bytes, body, end).picture()
                if (alphaFrom >= 0) {
                    putAlpha(picture, bytes, alphaFrom, alphaEnd)
                    premultiplied(picture)
                }
            }
            "EXIF" -> {
                // Some programs write the name that the notes have in a JPEG before them.
                val named = end - body >= 6 && bytes.decodeToString(body, body + 4) == "Exif"
                orientation = exifOrientation(bytes, if (named) body + 6 else body, end)
            }
        }
        at = end + (size and 1)
    }
    requireNotNull(picture) { "The WebP image has no picture in it" }
    if (orientation == 1) return picture
    val argb = IntArray(picture.argb.size)
    turnUpright(picture.width, picture.height, orientation) { from, to -> argb[to] = picture.argb[from] }
    return if (liesOnItsSide(orientation)) StillPixels(picture.height, picture.width, argb) else StillPixels(picture.width, picture.height, argb)
}

/** Gives the opaque [picture] the transparency of an ALPH chunk. */
private fun putAlpha(picture: StillPixels, bytes: ByteArray, from: Int, end: Int) {
    val width = picture.width
    val argb = picture.argb
    val head = if (from < end) bytes[from].toInt() and 0xFF else 0xFF
    // How it is packed, how each row is told from the one above, and bits that must not be set.
    val packed = head and 3
    val told = (head shr 2) and 3
    require(packed <= 1 && head and 0xE0 == 0 && (packed == 1 || end - from - 1 >= argb.size)) { "The WebP image is damaged" }
    val greens = if (packed == 1) WebpLossless(bytes, from + 1, end).pixels(width, picture.height) else null
    var above = -1
    for (i in argb.indices) {
        val x = i % width
        val given = if (greens != null) greens[i] ushr 8 else bytes[from + 1 + i].toInt()
        // The first row is always told from the left, and the first pixel of a row from above.
        val left = if (x > 0) argb[i - 1] ushr 24 else if (above >= 0) argb[above] ushr 24 else 0
        val guess = when {
            told == 0 -> 0
            above < 0 || told == 1 || x == 0 -> left
            told == 2 -> argb[above + x] ushr 24
            else -> (left + (argb[above + x] ushr 24) - (argb[above + x - 1] ushr 24)).coerceIn(0, 255)
        }
        argb[i] = (((given + guess) and 0xFF) shl 24) or (argb[i] and 0xFFFFFF)
        if (x == width - 1) above = i - x
    }
}

private fun premultiplied(picture: StillPixels): StillPixels {
    val argb = picture.argb
    for (i in argb.indices) {
        val pixel = argb[i]
        val alpha = pixel ushr 24
        if (alpha == 255) continue
        // Rounded down, as libwebp does.
        val r = ((pixel shr 16) and 0xFF) * alpha / 255
        val g = ((pixel shr 8) and 0xFF) * alpha / 255
        val b = (pixel and 0xFF) * alpha / 255
        argb[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }
    return picture
}

/**
 * Refuses a size that an app could not hold ([MAX_PICTURE_PIXELS]), and one beyond what a file of
 * so many [bytes] can be expected to show. An empty picture takes hardly a byte however large it
 * is, so a damaged file could ask for anything.
 */
internal fun checkWebpSize(width: Int, height: Int, bytes: Int) {
    val pixels = width.toLong() * height
    require(pixels <= MAX_PICTURE_PIXELS && pixels <= (1L shl 25) + 1024L * bytes) {
        "A WebP image of $width × $height pixels is too large"
    }
}
