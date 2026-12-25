package java.io

/** Where bytes are written, by Java's name. */
abstract class OutputStream : AutoCloseable {
    /** Writes all of [bytes]. */
    open fun write(bytes: ByteArray) = write(bytes, 0, bytes.size)

    /** Writes [length] of [bytes], from [offset] on. */
    abstract fun write(bytes: ByteArray, offset: Int, length: Int)

    /** Everything here goes to memory already. */
    fun buffered(): OutputStream = this

    override fun close() {}
}

/** Keeps what is written. */
open class ByteArrayOutputStream : OutputStream() {
    private var bytes = ByteArray(1024)
    private var size = 0

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (size + length > this.bytes.size) this.bytes = this.bytes.copyOf(maxOf(size + length, 2 * size))
        bytes.copyInto(this.bytes, size, offset, offset + length)
        size += length
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}
