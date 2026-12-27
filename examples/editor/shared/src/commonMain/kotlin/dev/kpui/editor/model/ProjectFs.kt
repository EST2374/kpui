package dev.kpui.editor.model

import kotlin.coroutines.cancellation.CancellationException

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

    /** Gives the file or folder at [from] the path [to]. Fails when something is there already. */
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

    /** What Git knows about the files here; `null`, as by default, where nobody can ask it. */
    val git: Git? get() = null
}

/** An entry of a folder: its [name] to show, the [path] to ask [ProjectFs] about, and whether it is a folder. */
data class FsEntry(val name: String, val path: String, val isDirectory: Boolean)

/** Sorts entries the way [ProjectFs.list] returns them: folders first, then by name, ignoring case. */
fun List<FsEntry>.sortedForListing(): List<FsEntry> =
    sortedWith(compareBy<FsEntry> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
