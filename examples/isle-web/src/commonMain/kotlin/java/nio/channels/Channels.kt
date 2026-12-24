package java.nio.channels

import java.nio.ByteBuffer

/**
 * An open file that can seek, by Java's name. A page has none: a log is read as a stream there,
 * and these are only what the log viewer's code names.
 */
interface SeekableByteChannel : AutoCloseable {
    fun size(): Long
    fun position(at: Long): SeekableByteChannel
    fun read(into: ByteBuffer): Int
}

/** A channel that also reads at a position of its own. */
interface FileChannel : SeekableByteChannel {
    fun read(into: ByteBuffer, at: Long): Int
}
