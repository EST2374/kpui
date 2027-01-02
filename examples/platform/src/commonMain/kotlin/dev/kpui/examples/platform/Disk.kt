package dev.kpui.examples.platform

/**
 * A [Folder] of files that are the user's own, for a program that shows them and moves them about:
 * with folders made for themselves, links, files too large to be held in memory, and the room that is
 * left. Nothing here looks at what a name or a link is good for; who takes paths from a person, or
 * out of a file, has to see to it that they stay in the folder ([real] says where they lead).
 */
interface Disk : Folder {
    /**
     * The names in the folder [path], in no particular order, those included that [list] leaves out;
     * `null` when it is not there or cannot be read.
     */
    fun names(path: String = ""): List<String>?

    /** Whether [path] itself is a link, wherever that leads. What else is said of a link is said of what it leads to. */
    fun isLink(path: String): Boolean

    /**
     * Where [path] is for the system once every link on the way is followed, with `/` between the
     * names; `null` when nothing is there.
     */
    fun real(path: String): String?

    /** Makes the folder [path] in one that is there, and says whether it did: not where there is something already. */
    fun makeFolder(path: String): Boolean

    /**
     * Gives the file or folder [from], with all it holds, the place [to], and says whether it did. It
     * does not from one storage to another, where its content has to go too. A file that is at [to] may
     * be lost, so look first.
     */
    fun rename(from: String, to: String): Boolean

    /**
     * Copies what is in the file [from] to the new file [to]. [step] is called before each piece, and
     * ends the work by throwing. Throws an [IOException] when it cannot be done; what there is of the
     * copy then is for the caller to delete.
     */
    fun copy(from: String, to: String, step: () -> Unit = {})

    /** Makes the file [path], in a folder that is there, to be written in pieces. Throws an [IOException] when there is one already, or none can be made. */
    fun create(path: String): NewFile

    /** How many bytes the disk has that the folder is on; `null` where the system does not say. */
    val total: Long?

    /** How many bytes can still be written in the folder [path], which may be on another disk; `null` where the system does not say. */
    fun free(path: String = ""): Long?
}

/** A file that is being written, at any place of it ([Disk.create]). For one thread. */
interface NewFile {
    /** Writes the first [length] of [bytes] from the place [at] on. Throws an [IOException] when they cannot be written. */
    fun write(at: Long, bytes: ByteArray, length: Int = bytes.size)

    /** Makes the file [size] bytes long. What is new of it reads as zeros and, where the disk can do that, takes no room. */
    fun resize(size: Long)

    /** Gives the file back to the system; a full disk may say so only here, with an [IOException]. */
    fun close()
}
