package dev.kpui

// A camera's notes in a picture file, of which kpui follows one: which way up the picture is.

/**
 * Which way up a picture is to be shown, 1 (as it is) to 8, from the EXIF notes in [data] whose
 * TIFF header is at [from]; 1 if they do not say or are damaged.
 */
internal fun exifOrientation(data: ByteArray, from: Int, end: Int): Int {
    if (end - from < 8) return 1
    val little = data[from] == 'I'.code.toByte()
    fun two(p: Int): Int {
        val a = data[p].toInt() and 0xFF
        val b = data[p + 1].toInt() and 0xFF
        return if (little) a or (b shl 8) else (a shl 8) or b
    }
    val list = if (little) two(from + 4) or (two(from + 6) shl 16) else (two(from + 4) shl 16) or two(from + 6)
    if (list < 8 || list > end - from - 2) return 1
    val first = from + list
    for (i in 0 until two(first)) {
        val p = first + 2 + 12 * i
        if (p + 12 > end) return 1
        if (two(p) == 0x0112) return two(p + 8).takeIf { it in 1..8 } ?: 1
    }
    return 1
}

/** Whether [orientation] lays a picture on its side, so that its width and height change places. */
internal fun liesOnItsSide(orientation: Int): Boolean = orientation >= 5

/**
 * Turns a picture of [width] × [height] pixels the way up that [orientation] says: [place] is told
 * for each pixel where it stands and where it goes, counted row after row in either picture.
 */
internal inline fun turnUpright(width: Int, height: Int, orientation: Int, place: (from: Int, to: Int) -> Unit) {
    val sideways = liesOnItsSide(orientation)
    val w = if (sideways) height else width
    val h = if (sideways) width else height
    for (y in 0 until h) {
        for (x in 0 until w) {
            val fromX = when (orientation) {
                2, 3 -> width - 1 - x
                5, 6 -> y
                7, 8 -> width - 1 - y
                else -> x
            }
            val fromY = when (orientation) {
                3, 4 -> height - 1 - y
                5, 8 -> x
                6, 7 -> height - 1 - x
                else -> y
            }
            place(fromY * width + fromX, y * w + x)
        }
    }
}
