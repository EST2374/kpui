package java.io

/** Where bytes are written, by Java's name. */
abstract class OutputStream : AutoCloseable {
    /** Writes all of [bytes]. */
    abstract fun write(bytes: ByteArray)

    override fun close() {}
}
