package dev.kpui.editor.model

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** The text that this stream has, or `null` when it looks like none: then no more than its start is read. */
internal fun InputStream.readIfText(): String? {
    // Not readNBytes, which Android has only from version 13 on.
    val start = ByteArray(BINARY_START)
    var size = 0
    while (size < start.size) {
        val count = read(start, size, start.size - size)
        if (count < 0) break
        size += count
    }
    for (i in 0 until size) if (start[i] == 0.toByte()) return null
    if (size < start.size) return start.decodeToString(0, size)
    val all = ByteArrayOutputStream(maxOf(4 * BINARY_START, size + available()))
    all.write(start)
    copyTo(all)
    return all.toByteArray().decodeToString()
}
