package dev.kpui.examples.platform

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel

// [file] of the disk, held open. RandomAccessFile and not FileChannel.open: that one needs Android 8.
internal fun opened(file: File): OpenFile? = ChannelFile(RandomAccessFile(file, "r").channel)

/**
 * [channel] as an [OpenFile]: a file of the disk, or what an Android provider hands over as a file
 * descriptor. A [FileChannel] reads at a place without moving one that is shared; any other
 * channel that can seek takes turns.
 */
class ChannelFile(private val channel: SeekableByteChannel) : OpenFile {
    override val size: Long get() = channel.size()

    override fun read(at: Long, into: ByteArray, length: Int): Int {
        val buffer = ByteBuffer.wrap(into, 0, length)
        if (channel is FileChannel) {
            var position = at
            while (buffer.hasRemaining()) {
                val count = channel.read(buffer, position)
                if (count < 0) break
                position += count
            }
        } else {
            synchronized(channel) {
                channel.position(at)
                while (buffer.hasRemaining()) if (channel.read(buffer) < 0) break
            }
        }
        return buffer.position()
    }

    override fun close() = channel.close()
}
