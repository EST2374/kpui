package java.io

/** Where bytes are written, by Java's name. */
abstract class OutputStream : AutoCloseable {
    /** Writes all of [bytes]. */
    open fun write(bytes: ByteArray) = write(bytes, 0, bytes.size)

    /** Writes the lowest eight bits of [byte]. */
    open fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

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

    override fun write(byte: Int) {
        reserve(1)
        bytes[size++] = byte.toByte()
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        reserve(length)
        bytes.copyInto(this.bytes, size, offset, offset + length)
        size += length
    }

    private fun reserve(length: Int) {
        if (size + length > bytes.size) bytes = bytes.copyOf(maxOf(size + length, 2 * size))
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}
