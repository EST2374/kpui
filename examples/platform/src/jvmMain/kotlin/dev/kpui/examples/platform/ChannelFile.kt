package dev.kpui.examples.platform

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

// [file] of the disk, held open. RandomAccessFile and not FileChannel.open: that one needs Android 8.
internal fun opened(file: File): OpenFile? = ChannelFile(RandomAccessFile(file, "r").channel)

// Asked of the system once, where java.io.File asks for each part of it: a phone answers slowly, and
// a folder may hold thousands.
internal fun entryOf(file: File): FolderEntry? = try {
    val found = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    if (!found.isDirectory && !found.isRegularFile) null
    else FolderEntry(file.name, found.isDirectory, found.lastModifiedTime().toMillis(), if (found.isDirectory) 0 else found.size())
} catch (_: IOException) {
    null
} catch (_: InvalidPathException) {
    asked(file)
} catch (_: LinkageError) {
    // Android 7 has none of these classes.
    asked(file)
}

private fun asked(file: File): FolderEntry? {
    val isFolder = file.isDirectory
    return if (isFolder || file.isFile) FolderEntry(file.name, isFolder, file.lastModified(), if (isFolder) 0 else file.length()) else null
}

// What java.io.File does not say. What Windows calls a junction is one too: a folder that is elsewhere.
internal fun isLink(file: File): Boolean = try {
    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).let { it.isSymbolicLink || it.isOther && file.isDirectory }
} catch (_: IOException) {
    false
} catch (_: InvalidPathException) {
    false
} catch (_: LinkageError) {
    // Android 7 has none of these classes. There is a link where the last name leads elsewhere.
    val place = File(file.absoluteFile.parentFile?.canonicalFile, file.name)
    place.canonicalFile != place
}

internal fun created(file: File): NewFile {
    if (!file.createNewFile()) throw IOException("${file.name} is there already")
    val channel = RandomAccessFile(file, "rw").channel
    return object : NewFile {
        override fun write(at: Long, bytes: ByteArray, length: Int) {
            val buffer = ByteBuffer.wrap(bytes, 0, length)
            while (buffer.hasRemaining()) channel.write(buffer, at + buffer.position())
        }

        override fun resize(size: Long) {
            // A channel makes a file shorter and not longer, but by writing behind its end.
            if (size < channel.size()) channel.truncate(size) else if (size > channel.size()) write(size - 1, ByteArray(1))
        }

        override fun close() = channel.close()
    }
}

internal fun copied(from: File, to: File, step: () -> Unit) {
    from.inputStream().use { source ->
        if (!to.createNewFile()) throw IOException("${to.name} is there already")
        to.outputStream().use { target ->
            val piece = ByteArray(1024 * 1024)
            while (true) {
                step()
                val count = source.read(piece)
                if (count < 0) break
                target.write(piece, 0, count)
            }
        }
    }
}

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
