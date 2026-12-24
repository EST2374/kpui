// A page packs and unpacks without the apps: the browser asks servers for packed answers itself
// and hands them on unpacked. Its own streams for that answer later, which these cannot wait for.
package java.util.zip

import java.io.InputStream
import java.io.IOException
import java.io.OutputStream

/** Fails, as for bytes that are not packed. */
class GZIPInputStream(@Suppress("UNUSED_PARAMETER") input: InputStream) : InputStream() {
    init {
        throw IOException("A page cannot unpack without waiting")
    }

    override fun read(into: ByteArray, offset: Int, length: Int): Int = -1
}

/** Fails: what a page sends itself needs no packing. */
class GZIPOutputStream(@Suppress("UNUSED_PARAMETER") out: OutputStream) : OutputStream() {
    init {
        throw IOException("A page cannot pack without waiting")
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {}
}
