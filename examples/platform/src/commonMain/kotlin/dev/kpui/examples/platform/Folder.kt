package dev.kpui.examples.platform

/**
 * What a system throws when a file cannot be read or written, or a server cannot be reached; on the
 * JVM and Android `java.io.IOException`.
 */
expect open class IOException(message: String?, cause: Throwable?) : Exception {
    constructor(message: String?)
}

/** A file or a folder as [Folder.list] names it. */
data class FolderEntry(
    val name: String,
    val isFolder: Boolean,
    /** When it was last changed, in milliseconds since 1970. */
    val modified: Long,
    /** How many bytes a file has; 0 for a folder. */
    val size: Long = 0,
)

/**
 * A folder an app keeps its files in, and everything below it. Paths go from the folder, with `/`
 * between names (`.trash/soup.md`), and the empty path is the folder itself; it need not be there
 * before something is written. Every call waits for the disk, so none belongs on the UI thread
 * ([WorkQueue]).
 */
interface Folder {
    /**
     * The files and folders directly in the folder [path], in no particular order; `null` when it is not
     * there or cannot be read. Pipes, devices and links that lead nowhere are left out.
     */
    fun list(path: String = ""): List<FolderEntry>?

    /** The file or the folder at [path]; `null` when there is none, as in [list]. */
    fun entry(path: String): FolderEntry?

    /** Whether there is a file or a folder at [path]. */
    fun exists(path: String): Boolean

    /** The bytes of the file [path]. Throws an [IOException] when they cannot be read. */
    fun read(path: String): ByteArray

    /**
     * Makes [bytes] the content of the file [path], and of [modified] the time it was changed, if
     * given. The folders above are made where they are missing. The file is written beside its place
     * first and then moved there, so a program that ends in the middle leaves the last whole file.
     * Throws an [IOException] when it cannot be written.
     */
    fun write(path: String, bytes: ByteArray, modified: Long? = null)

    /**
     * Moves the file [from] to [to], over a file that is there, and says whether it did; marks it as
     * changed at [modified], if given.
     */
    fun move(from: String, to: String, modified: Long? = null): Boolean

    /** Marks the file [path] as changed at [modified] without writing it, and says whether it did. */
    fun mark(path: String, modified: Long): Boolean

    /** Deletes the file, or the empty folder, [path] and says whether it did. */
    fun delete(path: String): Boolean

    /**
     * Opens the file [path] to read it in pieces ([OpenFile]). Throws an [IOException] when it cannot
     * be opened. A folder of a system that cannot hold a file open reads it whole once and gives
     * the pieces from memory.
     */
    fun open(path: String): OpenFile = WholeFile(read(path))
}

/**
 * A file held open and read at any place, without reading it whole: a log of gigabytes, of which a
 * screen of lines shows. It may grow or be cut short while it is open. Reading waits for the disk
 * as a [Folder]'s calls do, and several threads may read at once.
 */
interface OpenFile {
    /** How many bytes the file has now. Throws an [IOException] when the system does not say. */
    val size: Long

    /**
     * Reads up to [length] bytes from the place [at] on into [into], from its start, and gives how
     * many came: fewer where the file ends before, none at its end and after it. Throws an
     * [IOException] when the file cannot be read.
     */
    fun read(at: Long, into: ByteArray, length: Int = into.size): Int

    /** Gives the file back to the system; nothing is read from it afterwards. */
    fun close()
}

// A file that was read whole, for the folders that cannot hold one open.
private class WholeFile(private val bytes: ByteArray) : OpenFile {
    override val size: Long get() = bytes.size.toLong()

    override fun read(at: Long, into: ByteArray, length: Int): Int {
        if (at < 0) throw IOException("No place in a file: $at")
        val count = minOf(length.toLong(), bytes.size - at).toInt()
        if (count <= 0) return 0
        bytes.copyInto(into, 0, at.toInt(), at.toInt() + count)
        return count
    }

    override fun close() {}
}

/** The text of the file [path], which is UTF-8. Throws an [IOException] when it cannot be read. */
fun Folder.readText(path: String): String = read(path).decodeToString()

/** For the adapters: the name of the file that [Folder.write] writes for [path] before it moves it there. */
fun besides(path: String): String {
    val name = path.substringAfterLast('/')
    return path.substring(0, path.length - name.length) + ".$name.tmp"
}
