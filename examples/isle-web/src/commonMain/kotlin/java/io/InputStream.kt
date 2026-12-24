package java.io

/** Where bytes are read from, by Java's name. */
abstract class InputStream : AutoCloseable {
    /** Reads up to [length] bytes into [into] at [offset]; returns how many, or -1 at the end. */
    abstract fun read(into: ByteArray, offset: Int, length: Int): Int

    fun read(into: ByteArray): Int = read(into, 0, into.size)

    /** Everything here is in memory already. */
    fun buffered(): InputStream = this

    /** All that is left. */
    fun readBytes(): ByteArray = ByteArrayOutputStream().also { copyTo(it) }.toByteArray()

    fun copyTo(out: OutputStream): Long {
        val buffer = ByteArray(1 shl 16)
        var copied = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) return copied
            out.write(buffer, 0, n)
            copied += n
        }
    }

    override fun close() {}
}

/** Reads [bytes]. */
open class ByteArrayInputStream(private val bytes: ByteArray) : InputStream() {
    private var at = 0

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (at == bytes.size) return -1
        val n = minOf(length, bytes.size - at)
        bytes.copyInto(into, offset, at, at + n)
        at += n
        return n
    }
}

/** What reading past the end of a file throws. */
class EOFException(message: String? = null) : IOException(message)
