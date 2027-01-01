package dev.kpui.editor.model

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers

/**
 * The files the editor works on, behind what each platform has: `java.nio` on the desktop
 * ([NioProjectFs]), the Storage Access Framework on Android, a connection to another machine
 * in EM4. Paths are the implementation's own strings; the editor only hands back what [list]
 * gave it. Every call may take long (a large file, a slow disk, the network), so they suspend
 * and an implementation does its work off the UI thread.
 */
interface ProjectFs {
    /** The entries directly inside the folder [path], folders first, each group by name. */
    suspend fun list(path: String): List<FsEntry>

    /** The whole text of the file at [path], decoded as UTF-8. */
    suspend fun read(path: String): String

    /**
     * The whole text of the file at [path] for an editor, which keeps it as a rope. An
     * implementation that can read a large file in several places at the same time does.
     */
    suspend fun readRope(path: String): FileText = FileText(read(path))

    /**
     * The text of the file at [path], or `null` when it looks like none ([BINARY_START]): what a
     * search in every file of a project reads. An implementation that can tell from the file's
     * start leaves the rest of a picture unread.
     */
    suspend fun readIfText(path: String): String? = read(path).takeUnless(::looksBinary)

    /**
     * The text of the file at [path] where [wanted] may have a match in it; `null` where it has
     * none, or the file looks like no text ([readIfText]): what a search for a text in every file
     * of a project reads. By default every text; an implementation that has a file's bytes before
     * its text asks [wanted] about them, and makes a text only of the few files with a match.
     */
    suspend fun readIfHas(path: String, wanted: ByteScan): String? = readIfText(path)

    /**
     * Where the reads of this file system run by themselves. Who reads many files in a row, as a
     * search through a project does, runs there itself (`withContext(fs.readsOn)`): the reads
     * then change no thread for each file, which costs more than reading a small one. Where an
     * implementation does not say, such work runs where the computing does.
     */
    val readsOn: CoroutineContext get() = Dispatchers.Default

    /**
     * What a program began to read of these files before anybody asked for it ([ReadAhead]),
     * through whatever is wrapped around that; `null` where nothing was, which is the rule.
     */
    val ahead: ReadAhead? get() = null

    /**
     * The file at [path] as it is, for what is no text. Fails for one of more than [atMost]
     * bytes, before all of it was read where that is known: it has to fit into memory, and
     * maybe through a network. By default an implementation reads nothing but text.
     */
    suspend fun readBytes(path: String, atMost: Int): ByteArray = throw UnsupportedOperationException("Only text can be read here")

    /** Replaces the file at [path] with [text], encoded as UTF-8. */
    suspend fun write(path: String, text: String)

    /**
     * Whether files and folders can be made, renamed and deleted here ([createFile],
     * [createFolder], [rename], [delete]); the editor offers those commands only then. `false`
     * by default: an implementation says so once it has all four.
     */
    val managesFiles: Boolean get() = false

    /**
     * Whether what is at [path], a file or a project's folder, is only to be looked at: the editor
     * shows such files and offers no command that would change them.
     */
    fun isReadOnly(path: String): Boolean = false

    /**
     * Whether the file at [path] can be read without a second thought. Where reading one is a
     * request to somebody's server, a search through the whole project would be thousands: the
     * editor then looks only into the files that are here, those opened before.
     */
    fun isNear(path: String): Boolean = true

    /**
     * Whether [delete] puts things into the system's trash, where they can be found again,
     * instead of removing them for good; the editor's question before deleting says which.
     */
    val deletesToTrash: Boolean get() = false

    /** Makes an empty file at [path] and the folders above it that are missing. Fails when something is there already. */
    suspend fun createFile(path: String): Unit = throw UnsupportedOperationException("Files cannot be made here")

    /** Makes the folder [path] and the folders above it that are missing. Fails when something is there already. */
    suspend fun createFolder(path: String): Unit = throw UnsupportedOperationException("Folders cannot be made here")

    /** Gives the file or folder at [from] the path [to], in the same folder or in another one that is there. Fails when something is at [to] already. */
    suspend fun rename(from: String, to: String): Unit = throw UnsupportedOperationException("Nothing can be renamed here")

    /** Deletes the file at [path], or the folder with everything in it; see [deletesToTrash]. */
    suspend fun delete(path: String): Unit = throw UnsupportedOperationException("Nothing can be deleted here")

    /**
     * The name to show for the file at [path]. A path's last part by default; where paths are
     * opaque (Android's `content://` URIs) the implementation asks its provider.
     */
    suspend fun displayName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

    /**
     * Whether [path] names a folder (`true`), a file (`false`), or nothing that can be found
     * (`null`): what opening a typed or remembered path asks first. By default from the listing
     * of the folder it is in, which works wherever paths are the system's own ([PathText]); an
     * implementation that can ask directly does.
     */
    suspend fun isFolder(path: String): Boolean? {
        val parent = PathText.parent(path)
        return try {
            if (parent == null) {
                list(path)
                true
            } else {
                val name = PathText.name(path)
                list(parent).firstOrNull { it.name == name }?.isDirectory
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }

    /**
     * Calls [changed] with the path of an entry of the folder [folder] (not below it) that was
     * added, removed or written, on a thread of the implementation's choosing, until the
     * returned handle is closed. `null` where the implementation cannot watch, as by default:
     * the editor then shows what it listed until it lists again.
     */
    fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? = null

    /**
     * Whether a link on the way takes [path], which by its text is [folder] or lies in it, to
     * somewhere outside of [folder]; also of what is not there yet, and `true` where nobody can say.
     * It asks the disk at once, so the UI does not call it. `false`, as by default, where files
     * have no links.
     */
    fun leadsOut(folder: String, path: String): Boolean = false

    /**
     * Whether every folder of a project can be watched: not where each one is a message to
     * another machine, or where nothing can be watched at all.
     */
    val watchesProjects: Boolean get() = false

    /** What Git knows about the files here; `null`, as by default, where nobody can ask it. */
    val git: Git? get() = null

    /** The texts that the files here had before, or `null`, as by default, where nobody keeps them ([RecordedFs]). */
    val history: LocalHistory? get() = null
}

/**
 * An entry of a folder: its [name] to show, the [path] to ask [ProjectFs] about, and whether it is
 * a folder; [isLink] where that is known and it is a link to one somewhere else.
 */
data class FsEntry(val name: String, val path: String, val isDirectory: Boolean, val isLink: Boolean = false)

/** How much of a file's start tells whether it is a text: one with a NUL in it is none, as Git and grep have it. */
const val BINARY_START: Int = 4096

/** Whether [text] has a NUL among its first characters ([BINARY_START]). */
fun looksBinary(text: String): Boolean {
    for (i in 0 until minOf(text.length, BINARY_START)) if (text[i] == '\u0000') return true
    return false
}

/** Why a file is not read by [ProjectFs.readBytes] that may have [atMost] bytes and has more. */
fun largerThan(atMost: Int): String = "it is larger than ${fileSize(atMost.toLong())}"

/** Sorts entries the way [ProjectFs.list] returns them: folders first, then by name, ignoring case. */
fun List<FsEntry>.sortedForListing(): List<FsEntry> =
    sortedWith(compareBy<FsEntry> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
