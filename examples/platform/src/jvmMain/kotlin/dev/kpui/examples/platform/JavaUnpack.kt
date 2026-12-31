package dev.kpui.examples.platform

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

actual fun unpacked(bytes: ByteArray, most: Int): ByteArray {
    val packed = ByteArrayInputStream(bytes)
    return (if (isGzip(bytes)) GZIPInputStream(packed) else InflaterInputStream(packed)).use { stream ->
        val out = ByteArrayOutputStream(bytes.size * 4)
        val part = ByteArray(16 * 1024)
        while (true) {
            val count = stream.read(part)
            if (count < 0) break
            if (out.size() + count > most) throw IOException("More than $most bytes")
            out.write(part, 0, count)
        }
        out.toByteArray()
    }
}
