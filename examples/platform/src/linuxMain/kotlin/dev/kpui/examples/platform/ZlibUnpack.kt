package dev.kpui.examples.platform

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.memset
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

// The largest window there is, and 32 more for zlib to tell gzip and its own streams apart.
private const val EITHER = 15 + 32

actual fun unpacked(bytes: ByteArray, most: Int): ByteArray = memScoped {
    if (bytes.isEmpty()) throw IOException("Nothing to unpack")
    val stream = alloc<z_stream>()
    memset(stream.ptr, 0, sizeOf<z_stream>().convert())
    if (inflateInit2_(stream.ptr, EITHER, ZLIB_VERSION, sizeOf<z_stream>().toInt()) != Z_OK) throw IOException("zlib does not start")
    try {
        var out = ByteArray((bytes.size.toLong() * 4).coerceIn(64, most.toLong().coerceAtLeast(64)).toInt())
        var size = 0
        bytes.usePinned { packed ->
            stream.next_in = packed.addressOf(0).reinterpret()
            stream.avail_in = bytes.size.convert()
            while (true) {
                val room = out.size - size
                val state = out.usePinned {
                    stream.next_out = it.addressOf(size).reinterpret()
                    stream.avail_out = room.convert()
                    inflate(stream.ptr, Z_NO_FLUSH)
                }
                size += room - stream.avail_out.toInt()
                if (size > most) throw IOException("More than $most bytes")
                if (state == Z_STREAM_END) break
                // Without progress although there was room: the stream ends before its end.
                if (state == Z_BUF_ERROR || state == Z_OK && stream.avail_out > 0u) throw IOException("A packed stream that ends early")
                if (state != Z_OK) throw IOException(stream.msg?.toKString() ?: "Not a packed stream")
                // One byte more than allowed shows that there is more.
                if (size == out.size) out = out.copyOf((out.size.toLong() * 2).coerceAtMost(most.toLong() + 1).toInt())
            }
        }
        if (size == out.size) out else out.copyOf(size)
    } finally {
        inflateEnd(stream.ptr)
    }
}
