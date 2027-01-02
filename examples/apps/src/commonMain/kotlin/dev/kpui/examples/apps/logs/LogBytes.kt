package dev.kpui.examples.apps.logs

import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.OpenFile

/**
 * The bytes of a log as UTF-8: where [LogModel] reads a line's text when it is shown or filtered.
 * The model keeps only where each line ends; the text stays here, in a file where it lies when
 * there is one ([FileBytes]), or in memory as it was written ([MemoryBytes]), which is still
 * a third of what the lines taken apart took.
 */
internal abstract class LogBytes {
    /** How many bytes there are now; a followed file grows. */
    abstract val size: Long

    /** Reads exactly [length] bytes from [at] into [into], from its start. */
    abstract fun read(at: Long, into: ByteArray, length: Int)

    /** Reads what there is from [at], up to [length] bytes, and gives how many; for reading a file in pieces. */
    open fun readSome(at: Long, into: ByteArray, length: Int): Int {
        val n = minOf(length.toLong(), size - at).toInt()
        if (n <= 0) return 0
        read(at, into, n)
        return n
    }

    open fun close() {}
}

/** Text that arrived (logcat, a stream), kept as its bytes in pieces of a megabyte: no copy as it grows. */
internal class MemoryBytes : LogBytes() {
    private val chunks = ArrayList<ByteArray>()

    override var size = 0L
        private set

    fun add(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
        var i = from
        while (i < to) {
            val within = (size % CHUNK).toInt()
            if (within == 0) chunks.add(ByteArray(CHUNK))
            val n = minOf(CHUNK - within, to - i)
            bytes.copyInto(chunks.last(), within, i, i + n)
            i += n
            size += n
        }
    }

    override fun read(at: Long, into: ByteArray, length: Int) {
        if (at < 0 || at + length > size) throw IOException("$length bytes at $at of $size")
        var done = 0
        while (done < length) {
            val position = at + done
            val chunk = chunks[(position / CHUNK).toInt()]
            val within = (position % CHUNK).toInt()
            val n = minOf(CHUNK - within, length - done)
            chunk.copyInto(into, done, within, within + n)
            done += n
        }
    }

    private companion object {
        const val CHUNK = 1 shl 20
    }
}

/** A file handed over whole (the picker's bytes): read where they are. */
internal class ArrayBytes(private val bytes: ByteArray) : LogBytes() {
    override val size: Long get() = bytes.size.toLong()

    override fun read(at: Long, into: ByteArray, length: Int) {
        if (at < 0 || at + length > size) throw IOException("$length bytes at $at of $size")
        bytes.copyInto(into, 0, at.toInt(), at.toInt() + length)
    }
}

/**
 * A file read where it lies ([OpenFile]): the desktop's file, an Android provider's file
 * descriptor, a file of a folder on Linux. The UI thread reads the lines in view while the reader
 * reads on.
 */
internal class FileBytes(private val file: OpenFile) : LogBytes() {
    override val size: Long get() = file.size

    override fun read(at: Long, into: ByteArray, length: Int) {
        if (file.read(at, into, length) < length) throw IOException("$length bytes at $at")
    }

    override fun readSome(at: Long, into: ByteArray, length: Int): Int = file.read(at, into, length)

    override fun close() {
        file.close()
    }
}
