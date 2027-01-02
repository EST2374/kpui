package dev.kpui.examples.apps.files

import dev.kpui.examples.platform.OpenFile

/**
 * How [DiskFiles] writes and reads zip files: Java's classes on the JVM and on Android, Kotlin's own
 * (`OkioZips` of `examples/apps-native`) where there is no Java. Paths are the storage's, as
 * [DiskFiles] has them, which also looks after what may be written where; of a zip's names nothing
 * is checked here. What is wrong with a zip itself is thrown in the words of [ZipTrouble].
 */
interface Zips {
    /** Begins the zip file [path], which is not there yet. */
    fun create(path: String): ZipTarget

    /** Opens the zip file [path] to unpack it. */
    fun open(path: String): ZipSource
}

/** A zip file that is being written: [folder] and [file] for what it holds, then [finish]; [close] in every case. */
interface ZipTarget {
    /** Adds the folder [name], changed at [modified]. */
    fun folder(name: String, modified: Long?)

    /** Adds the file [name], changed at [modified], with what [content] has. [step] is called before each piece, and ends the work by throwing. */
    fun file(name: String, modified: Long?, content: OpenFile, step: () -> Unit)

    /** Writes what makes the file a zip. */
    fun finish()

    /** Lets go of the file. One that was not finished is no zip, and for the caller to delete. */
    fun close()
}

/** A zip file that is being unpacked: [next], then its [content], until there is none. */
interface ZipSource {
    /** How many files and folders it says it has; `null` where only the end of it would tell. */
    val count: Long?

    /** How many bytes it says they have, which need not be true; `null` where only the end of it would tell. */
    val size: Double?

    /** The next file or folder, `null` after the last. */
    fun next(): ZipPart?

    /** Gives [piece] the content of the last [next], in pieces: so many bytes from the start of the array, which is used again. */
    fun content(piece: (bytes: ByteArray, count: Int) -> Unit)

    /** Lets go of the file. */
    fun close()
}

/** A file or folder in a zip: its [name] as the zip has it, with the folders it is in and a stroke at the end of a folder's, and when it was changed, if it says. */
class ZipPart(val name: String, val modified: Long?)
