package dev.kpui.editor.model

import java.io.InputStream

/** The text that this stream has, or `null` when it looks like none: then no more than its start is read. */
internal fun InputStream.readIfText(): String? = readIfHas(null)

/**
 * As [readIfText], and `null` as well where [wanted] finds no match in the bytes: then no text is
 * made of them ([ProjectFs.readIfHas]).
 */
internal fun InputStream.readIfHas(wanted: ByteScan?): String? {
    // One byte more than the stream says it has, so that its end is seen without a larger array.
    // Not readNBytes, which Android has only from version 13 on.
    var bytes = ByteArray(maxOf(BINARY_START, available() + 1))
    var size = 0
    var looked = false
    while (true) {
        if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
        // Of a large file only the start at first: a picture or an archive ends there.
        val most = if (!looked && bytes.size > READ_WHOLE) BINARY_START - size else bytes.size - size
        val count = read(bytes, size, most)
        if (count < 0) break
        size += count
        if (!looked && size >= BINARY_START) {
            if (looksBinary(bytes, size)) return null
            looked = true
        }
    }
    if (!looked && looksBinary(bytes, size)) return null
    if (wanted != null && !wanted.mayBeIn(bytes, size)) return null
    return bytes.decodeToString(0, size)
}

// A stream of no more bytes is read at once, before it is known to be a text.
private const val READ_WHOLE = 64 * 1024

// Whether there is a NUL among the first bytes ([BINARY_START]) of the [size] that were read.
private fun looksBinary(bytes: ByteArray, size: Int): Boolean {
    for (i in 0 until minOf(size, BINARY_START)) if (bytes[i] == 0.toByte()) return true
    return false
}
