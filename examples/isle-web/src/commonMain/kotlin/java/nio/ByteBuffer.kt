package java.nio

/** Bytes by Java's name: read as a number, or named by a channel, which nothing in a page makes, so that it never fills one. */
class ByteBuffer private constructor(private val bytes: ByteArray, private val offset: Int, private val length: Int) {
    fun hasRemaining(): Boolean = length > 0

    /** The first eight bytes, the highest one first. */
    val long: Long get() = (0 until 8).fold(0L) { number, at -> (number shl 8) or (bytes[offset + at].toLong() and 0xFF) }

    companion object {
        fun wrap(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) = ByteBuffer(bytes, offset, minOf(length, bytes.size - offset))
    }
}
