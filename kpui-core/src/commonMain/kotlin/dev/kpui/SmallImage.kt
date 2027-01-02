package dev.kpui

/**
 * Decodes the bytes of an image file for a place of [width] × [height] pixels, which is what an
 * [ImageRequest.load] is to give: the picture scaled down, but still covering the place and with
 * its aspect ratio kept (one side may come out larger), or at its own size where that is smaller.
 * A photo of a phone takes some fifty megabytes as it is and less than one in a list.
 *
 * How near the picture comes to the place is the platform's: Android scales by powers of two. On
 * the native desktop and in the browser, where kpui reads JPEG itself, a photo for a place of at
 * most an eighth of its size is read in less time and hardly any memory. Throws as [decodeImage]
 * does if it cannot, and takes as long, so call it off the UI thread.
 */
expect fun decodeImage(bytes: ByteArray, width: Int, height: Int): Image

/** The same where a picture holds its pixels as RGBA bytes: on the native desktop and in the browser. */
internal fun smallImage(bytes: ByteArray, width: Int, height: Int): Image {
    val image = if (isJpeg(bytes)) JpegReader(bytes, width, height).read() else decodeImage(bytes)
    val pixels = image.platformImage as? ByteArray ?: return image
    val scale = maxOf(width.toFloat() / image.width, height.toFloat() / image.height)
    if (scale >= 1f) return image
    val w = (image.width * scale + 0.5f).toInt().coerceIn(1, image.width)
    val h = (image.height * scale + 0.5f).toInt().coerceIn(1, image.height)
    return Image(w, h, scaledDown(pixels, image.width, image.height, w, h))
}

/**
 * The picture [from] of [width] × [height] pixels, RGBA and premultiplied, at the size [w] × [h],
 * which is no larger either way. Each pixel is the mean of what it covers, parts of pixels
 * included: taking only some of them makes edges rough and fine patterns into others.
 */
internal fun scaledDown(from: ByteArray, width: Int, height: Int, w: Int, h: Int): ByteArray {
    val out = ByteArray(4 * w * h)
    // A row at its new width, each number times 256, and the sum of those that the next row out covers.
    val row = IntArray(4 * w)
    val sum = LongArray(4 * w)
    // Lengths are counted in parts of which a pixel of the picture has [w], or [h] downwards, and a
    // pixel of the result [width], or [height].
    var left = height
    var to = 0
    for (y in 0 until height) {
        scaleRow(from, 4 * width * y, width, row, w)
        val here = minOf(h, left)
        for (i in row.indices) sum[i] += row[i].toLong() * here
        left -= here
        if (left > 0) continue
        for (i in sum.indices) out[to++] = ((sum[i] / height + 128) shr 8).toInt().toByte()
        // What is over of this row begins the next one.
        for (i in row.indices) sum[i] = row[i].toLong() * (h - here)
        left = height - (h - here)
    }
    return out
}

private fun scaleRow(from: ByteArray, start: Int, width: Int, into: IntArray, w: Int) {
    var at = start
    var to = 0
    var left = width
    var r = 0L
    var g = 0L
    var b = 0L
    var a = 0L
    val round = width / 2
    for (x in 0 until width) {
        val pr = from[at].toLong() and 0xFF
        val pg = from[at + 1].toLong() and 0xFF
        val pb = from[at + 2].toLong() and 0xFF
        val pa = from[at + 3].toLong() and 0xFF
        at += 4
        val here = if (w < left) w else left
        r += pr * here
        g += pg * here
        b += pb * here
        a += pa * here
        left -= here
        if (left > 0) continue
        into[to] = (((r shl 8) + round) / width).toInt()
        into[to + 1] = (((g shl 8) + round) / width).toInt()
        into[to + 2] = (((b shl 8) + round) / width).toInt()
        into[to + 3] = (((a shl 8) + round) / width).toInt()
        to += 4
        val over = w - here
        r = pr * over
        g = pg * over
        b = pb * over
        a = pa * over
        left = width - over
    }
}
