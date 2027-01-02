package dev.kpui.examples.apps.files

import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * Whether a desktop that is asked to open [file] would start it instead of showing it
 * ([startsWhenOpened] by its name), with what the disk says of it.
 */
fun startsWhenOpened(file: File): Boolean = startsWhenOpened(file.name, marked = !WINDOWS && file.isFile && file.canExecute())

// There the mark says nothing: every file that can be read "can be executed".
private val WINDOWS = System.getProperty("os.name").orEmpty().startsWith("Windows")

/**
 * A [FileSource] on a folder of the disk: the phone's storage with access to all files, a
 * folder on the desktop, a test's temporary folder. The trash is the hidden folder
 * `.kpui-trash` at the root: each file keeps its content under an id, with a line of text
 * beside it that says where it came from.
 */
class DiskFiles(
    private val root: File,
    override val name: String = "Internal storage",
    /** Where the disk is read and written; a test's `settle()` waits for it. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Makes the picture of a file of a [FileKind]: the host's, which decodes it as its platform
     * does (`ContentImage` on Android, `FileImage` on the desktop). Called for pictures and
     * videos only.
     */
    private val pictures: ((File, FileKind) -> ImageRequest?)? = null,
    override val madeUp: Boolean = false,
    /** How many bytes can still be written on the disk that the folder given is on. */
    private val room: (File) -> Long = { it.usableSpace },
    /** The most files and folders a zip may hold to be unpacked. */
    private val mostEntries: Int = MOST_ENTRIES,
) : FileSource {
    private val trashDir = File(root, TRASH)

    private fun file(path: String): File {
        val f = if (path.isEmpty()) root else File(root, path)
        // A path is the app's own, but a name typed by the user must not lead out of the root.
        val canonical = f.canonicalFile
        val base = root.canonicalFile
        if (canonical != base && !canonical.path.startsWith(base.path + File.separator)) throw SaidException("This place is outside the storage the app shows")
        return f
    }

    private fun pathOf(f: File): String = f.relativeTo(root).invariantSeparatorsPath.let { if (it == ".") "" else it }

    private fun item(f: File): FileItem {
        val folder = f.isDirectory
        val size = if (folder) (f.list()?.size ?: 0).toLong() else f.length()
        return FileItem(pathOf(f), folder, size, f.lastModified())
    }

    override suspend fun list(path: String): List<FileItem> = withContext(io) {
        val dir = file(path)
        val entries = dir.listFiles() ?: throw SaidException(
            if (dir.exists()) "This folder cannot be opened. The system keeps some folders to itself"
            else "This folder is no longer there. It may have been moved or deleted",
        )
        entries.filter { !(path.isEmpty() && it.name == TRASH) }.map(::item)
    }

    override suspend fun all(): List<FileItem> = withContext(io) {
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            for (f in dir.listFiles() ?: continue) {
                if (f.name.startsWith(".")) continue
                // Apps' private data under Android/ is no user's file.
                if (dir == root && f.name == "Android") continue
                if (f.isDirectory) stack.add(f) else out += item(f)
            }
        }
        out
    }

    override suspend fun space(): Space = withContext(io) { Space(root.totalSpace, root.usableSpace) }

    override suspend fun measure(path: String): FolderSize = withContext(io) {
        var files = 0
        var bytes = 0L
        val stack = ArrayDeque<File>()
        stack.add(file(path))
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            for (f in dir.listFiles() ?: continue) {
                // The trash is not part of the root's size; links are not followed into a loop.
                if (dir == root && f.name == TRASH) continue
                if (f.isDirectory) {
                    if (f.canonicalFile.parentFile == dir.canonicalFile) stack.add(f)
                } else {
                    files++
                    bytes += f.length()
                }
            }
        }
        FolderSize(files, bytes)
    }

    override fun preview(item: FileItem): ImageRequest? {
        val make = pictures ?: return null
        val kind = item.kind
        if (kind != FileKind.Image && kind != FileKind.Video) return null
        return make(File(root, item.path), kind)
    }

    override suspend fun makeFolder(parent: String, name: String): String = withContext(io) {
        val clean = checkName(name)
        val dir = File(file(parent), clean)
        if (dir.exists()) throw SaidException("“$clean” is there already")
        if (!dir.mkdir()) throw SaidException("Could not make “$clean”")
        pathOf(dir)
    }

    override suspend fun rename(path: String, name: String): String = withContext(io) {
        val clean = checkName(name)
        val from = file(path)
        val to = File(from.parentFile, clean)
        if (to.exists() && !to.path.equals(from.path, ignoreCase = true)) throw SaidException("“$clean” is there already")
        if (!from.renameTo(to)) throw SaidException("Could not rename “${from.name}”")
        pathOf(to)
    }

    override suspend fun transfer(path: String, into: String, move: Boolean): String = withContext(io) {
        val from = file(path)
        val dir = file(into)
        if (!dir.isDirectory) throw SaidException("The folder to put it in is no longer there")
        val fromCanonical = from.canonicalFile
        val dirCanonical = dir.canonicalFile
        if (from.isDirectory && (dirCanonical == fromCanonical || dirCanonical.path.startsWith(fromCanonical.path + File.separator))) {
            throw SaidException("A folder cannot go into itself")
        }
        if (move && from.parentFile?.canonicalFile == dirCanonical) return@withContext path
        val to = free(dir, from.name)
        if (move && from.renameTo(to)) return@withContext pathOf(to)
        // Across storages a rename fails: copy, then delete what was copied.
        try {
            if (!from.copyRecursively(to, overwrite = false)) throw SaidException("Could not copy “${from.name}”")
        } catch (e: Exception) {
            // Half a copy looks like a whole one, and takes the room that just ran out.
            to.deleteRecursively()
            throw e
        }
        to.setLastModified(from.lastModified())
        if (move && !from.deleteRecursively()) throw SaidException("Copied, but could not remove “${from.name}”")
        pathOf(to)
    }

    override suspend fun trash(path: String, now: Long): TrashedFile = withContext(io) {
        val from = file(path)
        if (path.isEmpty() || !from.exists()) throw SaidException("Nothing to delete")
        trashDir.mkdirs()
        val id = "$now-${from.name.hashCode().toUInt()}-${(0..9999).random()}"
        val to = File(trashDir, id)
        val folder = from.isDirectory
        val size = if (folder) from.walkTopDown().filter { it.isFile }.sumOf { it.length() } else from.length()
        // First of all where it came from: the trash shows only what has this, so a file moved there
        // before a full storage refuses it would be in no place the user can see.
        val info = File(trashDir, "$id.info")
        try {
            info.writeText("$now\n$folder\n$size\n$path\n")
        } catch (e: IOException) {
            info.delete()
            throw SaidException("“${from.name}” was not deleted, because the trash does not take it. If the storage is full, empty the trash first", e)
        }
        if (!from.renameTo(to)) moveByCopy(from, to, info)
        TrashedFile(id, path, folder, size, now)
    }

    // Into the trash on another storage, where a rename fails. A failure leaves the file where it was
    // and nothing in the trash, or, once some of a folder is gone from its place, all of it there.
    private fun moveByCopy(from: File, to: File, info: File) {
        fun takeBack() {
            to.deleteRecursively()
            info.delete()
        }
        val copied = try {
            from.copyRecursively(to)
        } catch (e: Exception) {
            takeBack()
            throw e
        }
        if (copied && (from.deleteRecursively() || !from.exists())) return
        // What is in the trash and no longer in its place has its only copy there.
        if (copied && to.walkTopDown().any { !File(from, it.relativeTo(to).path).exists() }) {
            throw SaidException("Some of “${from.name}” could not be deleted. All of it is in the trash")
        }
        takeBack()
        throw SaidException("Could not delete “${from.name}”")
    }

    override suspend fun trashed(): List<TrashedFile> = withContext(io) {
        val infos = trashDir.listFiles { f -> f.name.endsWith(".info") } ?: return@withContext emptyList()
        infos.mapNotNull { info ->
            val lines = runCatching { info.readLines() }.getOrNull() ?: return@mapNotNull null
            if (lines.size < 4) return@mapNotNull null
            val id = info.name.removeSuffix(".info")
            if (!File(trashDir, id).exists()) return@mapNotNull null
            TrashedFile(id, lines[3], lines[1].toBoolean(), lines[2].toLongOrNull() ?: 0, lines[0].toLongOrNull() ?: 0)
        }.sortedByDescending { it.trashed }
    }

    override suspend fun restore(file: TrashedFile): String = withContext(io) {
        val stored = File(trashDir, file.id)
        val parent = file(file.from.substringBeforeLast('/', ""))
        parent.mkdirs()
        val to = free(parent, file.name)
        if (!stored.renameTo(to)) throw SaidException("Could not restore “${file.name}”")
        File(trashDir, "${file.id}.info").delete()
        pathOf(to)
    }

    override suspend fun deleteForever(file: TrashedFile) = withContext(io) {
        File(trashDir, file.id).deleteRecursively()
        File(trashDir, "${file.id}.info").delete()
        Unit
    }

    override suspend fun compress(paths: List<String>, into: String, name: String): String = withContext(io) {
        val zip = free(file(into), checkName(name))
        try {
            ZipOutputStream(zip.outputStream().buffered()).use { out ->
                for (path in paths) {
                    val top = file(path)
                    // Each entry is named from the folder the selection is in, so it unpacks as it was.
                    val base = top.parentFile
                    val stack = ArrayDeque<File>()
                    stack.add(top)
                    while (stack.isNotEmpty()) {
                        coroutineContext.ensureActive()
                        val f = stack.removeLast()
                        // The zip being written is not packed into itself.
                        if (f == zip) continue
                        val entry = f.relativeTo(base).invariantSeparatorsPath
                        if (f.isDirectory) {
                            out.putNextEntry(ZipEntry("$entry/").apply { time = f.lastModified() })
                            out.closeEntry()
                            for (child in f.listFiles().orEmpty().sortedByDescending { it.name }) stack.add(child)
                        } else {
                            out.putNextEntry(ZipEntry(entry).apply { time = f.lastModified() })
                            f.inputStream().use { it.copyTo(out) }
                            out.closeEntry()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Half a zip is no zip: it goes, and the reason stays.
            zip.delete()
            if (e is IOException || e is CancellationException) throw e
            throw SaidException("Could not make “${zip.name}”", e)
        }
        pathOf(zip)
    }

    override suspend fun extract(path: String): String = withContext(io) {
        val archive = file(path)
        val folder = free(archive.parentFile, archive.name.removeSuffix(".zip").removeSuffix(".ZIP").ifEmpty { "archive" })
        if (!folder.mkdir()) throw SaidException("Could not make “${folder.name}”")
        val base = folder.canonicalFile
        // A small zip can unpack to more than the storage holds, and a full one keeps every other
        // app from writing. Where little is free already, a small archive still may take some.
        val before = room(folder)
        val spare = minOf(SPARE_ROOM, before / 2)
        fun leaveRoom() {
            if (room(folder) < spare) throw SaidException("“${archive.name}” is too large: unpacked, it would leave too little free space")
        }
        try {
            var entries = 0
            val buffer = ByteArray(1 shl 16)
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zip.nextEntry ?: break
                    if (++entries > mostEntries) throw SaidException("“${archive.name}” holds more than $mostEntries files, too many to unpack")
                    leaveRoom()
                    val to = File(folder, entry.name).canonicalFile
                    // "Zip slip": a name with ../ in it must not write outside the folder.
                    if (to != base && !to.path.startsWith(base.path + File.separator)) {
                        throw outside(archive.name)
                    }
                    if (entry.isDirectory) {
                        to.mkdirs()
                    } else {
                        to.parentFile.mkdirs()
                        to.outputStream().use { out ->
                            var unchecked = 0
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = zip.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                unchecked += n
                                if (unchecked >= CHECKED_EVERY) {
                                    leaveRoom()
                                    unchecked = 0
                                }
                            }
                        }
                        if (entry.time > 0) to.setLastModified(entry.time)
                    }
                }
            }
            // A file that is no zip reads as one without entries.
            if (entries == 0) throw SaidException("“${archive.name}” is no zip file this app can open")
            // Where a piece is missing between two files, the reading ends there as if that were all.
            val held = entriesSaid(archive)
            if (held == null || held != MANY_ENTRIES && entries < held) throw unreadable(archive.name, whole = held != null)
        } catch (e: Exception) {
            folder.deleteRecursively()
            if (e is CancellationException) throw e
            throw zipTrouble(archive.name, e) { entriesSaid(archive) != null } ?: e
        }
        pathOf(folder)
    }

    // How many files and folders [archive] says it holds, in the record that closes a zip, behind
    // which only a comment may stand; `null` without that record, as in a zip that was cut short.
    private fun entriesSaid(archive: File): Int? = RandomAccessFile(archive, "r").use { file ->
        val tail = ByteArray(minOf(file.length(), END_RECORD + 0xFFFFL).toInt())
        file.seek(file.length() - tail.size)
        file.readFully(tail)
        fun at(i: Int) = tail[i].toInt() and 0xFF
        val start = (tail.size - END_RECORD downTo 0).firstOrNull { at(it) == 'P'.code && at(it + 1) == 'K'.code && at(it + 2) == 5 && at(it + 3) == 6 }
        start?.let { at(it + 10) or (at(it + 11) shl 8) }
    }

    // A name in [dir] like [name] that is not taken: "photo.jpg", "photo (2).jpg", ...
    private fun free(dir: File, name: String): File {
        var to = File(dir, name)
        if (!to.exists()) return to
        val dot = name.lastIndexOf('.').takeIf { it > 0 && !File(dir, name).isDirectory } ?: name.length
        val stem = name.substring(0, dot)
        val ext = name.substring(dot)
        var n = 2
        while (to.exists()) to = File(dir, "$stem (${n++})$ext")
        return to
    }

    private fun checkName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw SaidException("A name cannot be empty")
        if ('/' in clean || '\\' in clean || clean == "." || clean == "..") throw SaidException("A name cannot contain “/”")
        return clean
    }

    companion object {
        /** The trash's folder at the root. */
        const val TRASH = TRASH_FOLDER

        // What unpacking leaves free for everything else on the device.
        private const val SPARE_ROOM = 500L * 1024 * 1024

        // How much is written between two looks at what is free.
        private const val CHECKED_EVERY = 4 * 1024 * 1024

        private const val MOST_ENTRIES = 100_000

        // How long the record at a zip's end is without its comment, and what it says instead of a
        // number of files that it has no room for.
        private const val END_RECORD = 22
        private const val MANY_ENTRIES = 0xFFFF
    }
}

/**
 * What is wrong with the zip file [name], in words for whoever wanted it unpacked, after reading
 * it ended in [failure]; `null` where that is not the zip's fault but, say, the storage's. [whole]
 * tells whether the zip has its end. Java and Android have texts of their own for these, which
 * name streams and headers.
 */
internal fun zipTrouble(name: String, failure: Exception, whole: () -> Boolean): SaidException? {
    val said = failure.message.orEmpty()
    return when {
        failure is SaidException -> null
        // Android refuses such a name itself, before the app sees it.
        said.startsWith("Invalid zip entry path") -> outside(name, failure)
        failure is ZipException && "encrypted" in said -> SaidException("“$name” is locked with a password, and this app cannot unlock it", failure)
        failure is ZipException && ("compression method" in said || "EXT descriptor" in said) ->
            SaidException("“$name” is packed in a way this app does not know", failure)
        failure is ZipException || failure is EOFException -> unreadable(name, whole(), failure)
        failure is IOException -> null
        else -> SaidException("“$name” is no zip file this app can open", failure)
    }
}

private fun outside(name: String, cause: Exception? = null) =
    SaidException("“$name” holds a file outside its folder, so it was not unpacked", cause)

private fun unreadable(name: String, whole: Boolean, cause: Exception? = null) = SaidException(
    if (whole) "“$name” is damaged and cannot be unpacked. If you can, download or copy it again"
    else "“$name” ends too early, a part of it is missing. If you can, download or copy it again",
    cause,
)

/**
 * A made-up phone storage for the desktop, the tests and the screenshots, dated around [now]:
 * the folders a phone has, with pictures, downloads and documents in them. The files are empty
 * but have their sizes (sparse), so that nothing large is written.
 */
object SampleFiles {
    /** Writes the samples ([MadeUpFiles]) into [root], which should be empty. */
    fun create(root: File, now: Long) {
        for (entry in MadeUpFiles.files) {
            val f = File(root, entry.path)
            f.parentFile.mkdirs()
            RandomAccessFile(f, "rw").use { it.setLength(entry.size) }
            f.setLastModified(now - entry.age)
        }
        for (dir in MadeUpFiles.emptyFolders) File(root, dir).mkdirs()
        // Folders take the time of what was last put in them, as on a phone.
        root.walkBottomUp().filter { it.isDirectory && it != root }.forEach { dir ->
            dir.listFiles()?.maxOfOrNull { it.lastModified() }?.let { dir.setLastModified(it) } ?: dir.setLastModified(now - MadeUpFiles.EMPTY_FOLDER_AGE)
        }
    }
}
