package dev.kpui.examples.platform

import java.io.File
import java.io.RandomAccessFile

// What JavaFolder asks of the system beyond java.io.File. A page's own files are in memory, so there
// is nothing to hold open: the folder reads a file whole.
@Suppress("UNUSED_PARAMETER")
internal fun opened(file: File): OpenFile? = null

internal fun entryOf(file: File): FolderEntry? {
    val isFolder = file.isDirectory
    return if (isFolder || file.isFile) FolderEntry(file.name, isFolder, file.lastModified(), if (isFolder) 0 else file.length()) else null
}

// There are none here.
@Suppress("UNUSED_PARAMETER")
internal fun isLink(file: File): Boolean = false

// Without reading it, since a made-up file has a size and nothing in it.
internal fun copied(from: File, to: File, step: () -> Unit) {
    step()
    from.copyTo(to)
}

internal fun created(file: File): NewFile {
    if (file.exists()) throw IOException("${file.name} is there already")
    file.writeBytes(ByteArray(0))
    return object : NewFile {
        // What was written, with room behind it, and how long the file is.
        private var all = ByteArray(0)
        private var written = 0
        private var size = 0L

        override fun write(at: Long, bytes: ByteArray, length: Int) {
            val end = at.toInt() + length
            if (end > all.size) all = all.copyOf(maxOf(end, all.size * 2))
            bytes.copyInto(all, at.toInt(), 0, length)
            written = maxOf(written, end)
            size = maxOf(size, end.toLong())
        }

        override fun resize(size: Long) {
            this.size = size
        }

        override fun close() {
            file.writeBytes(all.copyOf(minOf(written.toLong(), size).toInt()))
            if (size > written) RandomAccessFile(file, "rw").setLength(size)
        }
    }
}
