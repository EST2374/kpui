package dev.kpui.skin

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.posix.memset
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

// The largest window there is, below zero: without the header and the sum of a zlib stream. A ZIP file has its own.
private const val RAW = -15

internal actual suspend fun inflated(packed: ByteArray, size: Int): ByteArray = unpacked(packed, size)

private fun unpacked(packed: ByteArray, size: Int): ByteArray = memScoped {
    if (packed.isEmpty()) throw SkinFileException("it ends early")
    val stream = alloc<z_stream>()
    memset(stream.ptr, 0, sizeOf<z_stream>().convert())
    if (inflateInit2_(stream.ptr, RAW, ZLIB_VERSION, sizeOf<z_stream>().toInt()) != Z_OK) throw SkinFileException("zlib does not start")
    try {
        // One byte more than it said shows that there is more.
        val out = ByteArray(size + 1)
        val state = packed.usePinned { from ->
            out.usePinned { to ->
                stream.next_in = from.addressOf(0).reinterpret()
                stream.avail_in = packed.size.convert()
                stream.next_out = to.addressOf(0).reinterpret()
                stream.avail_out = out.size.convert()
                inflate(stream.ptr, Z_FINISH)
            }
        }
        when {
            stream.avail_out == 0u -> throw SkinFileException("it is larger than it says")
            state == Z_BUF_ERROR || state == Z_OK -> throw SkinFileException("it ends early")
            state != Z_STREAM_END -> throw SkinFileException("it is damaged")
            stream.avail_out != 1u -> throw SkinFileException("it ends early")
            stream.avail_in != 0u -> throw SkinFileException("it does not end where it says")
        }
        out.copyOf(size)
    } finally {
        inflateEnd(stream.ptr)
    }
}
