package dev.kpui.skin

import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal actual suspend fun inflated(packed: ByteArray, size: Int): ByteArray {
    // Without the header and the sum of a zlib stream: a ZIP file has its own.
    val inflater = Inflater(true)
    try {
        inflater.setInput(packed)
        val out = ByteArray(size)
        var at = 0
        while (at < size) {
            val count = inflater.inflate(out, at, size - at)
            if (count == 0) throw SkinFileException("it ends early")
            at += count
        }
        // One byte more than it said shows that there is more.
        if (inflater.inflate(ByteArray(1)) != 0) throw SkinFileException("it is larger than it says")
        if (!inflater.finished() || inflater.remaining != 0) throw SkinFileException("it does not end where it says")
        return out
    } catch (e: DataFormatException) {
        throw SkinFileException("it is damaged")
    } finally {
        inflater.end()
    }
}
