package java.nio

/** Bytes a channel reads into, by Java's name. Nothing in a page makes a channel, so it is never filled. */
class ByteBuffer private constructor(private val length: Int) {
    fun hasRemaining(): Boolean = length > 0

    companion object {
        fun wrap(bytes: ByteArray, offset: Int, length: Int) = ByteBuffer(minOf(length, bytes.size - offset))
    }
}
