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

/** What a file is, by its name: what the list draws for it and which category it is in. */
enum class FileKind(val label: String) {
    Folder("Folders"),
    Image("Images"),
    Video("Videos"),
    Audio("Audio"),
    Document("Documents"),
    Archive("Archives"),
    Apk("APK files"),
    Other("Other files");

    companion object {
        private val byExtension: Map<String, FileKind> = buildMap {
            for (e in listOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "dng", "avif")) put(e, Image)
            for (e in listOf("mp4", "mkv", "webm", "mov", "3gp", "avi", "m4v")) put(e, Video)
            for (e in listOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "amr", "mid")) put(e, Audio)
            for (e in listOf("pdf", "txt", "md", "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp", "epub", "html", "json", "xml", "kt", "java", "py")) put(e, Document)
            for (e in listOf("zip", "rar", "7z", "tar", "gz", "tgz", "xz", "bz2")) put(e, Archive)
            put("apk", Apk)
            put("apks", Apk)
            put("xapk", Apk)
        }

        /** The kind of a file called [name]. */
        fun of(name: String): FileKind = byExtension[name.substringAfterLast('.', "").lowercase()] ?: Other
    }
}

/**
 * A file or folder as the app shows it: [path] is its place from the storage's root, with `/`
 * between folders (`Download/report.pdf`); the root itself is `""`. [size] is in bytes, for a
 * folder the number of entries in it; [modified] in milliseconds, 0 where the system does not say.
 */
data class FileItem(
    val path: String,
    val folder: Boolean,
    val size: Long,
    val modified: Long,
) {
    /** The last part of [path]. */
    val name: String get() = path.substringAfterLast('/')

    /** The folder it is in, `""` at the root. */
    val parent: String get() = path.substringBeforeLast('/', "")

    /** What it is. */
    val kind: FileKind get() = if (folder) FileKind.Folder else FileKind.of(name)

    /** Whether its name starts with a dot, which file managers hide. */
    val hidden: Boolean get() = name.startsWith(".")
}

/** A file in the trash: where it was ([from]) and when it went there ([trashed]). */
data class TrashedFile(val id: String, val from: String, val folder: Boolean, val size: Long, val trashed: Long) {
    /** The name it had. */
    val name: String get() = from.substringAfterLast('/')
}

/** What a folder holds, all the way down: its [files] and their [bytes]. */
data class FolderSize(val files: Int, val bytes: Long)

/** Room on the storage, in bytes. */
data class Space(val total: Long, val free: Long) {
    /** What is used. */
    val used: Long get() = (total - free).coerceAtLeast(0)
}

/**
 * The phone's storage, as the files app sees it (APPS-ROADMAP.md, W4). Paths are relative to its
 * root. Everything suspends and runs off the UI thread; what fails throws an [IOException] with a
 * message for the user.
 */
interface FileSource {
    /** What the storage is called: "Internal storage". */
    val name: String

    /**
     * Whether the files are made up for a demo ([SampleFiles]): names and sizes with nothing in
     * them. The app then opens none of them in another program, which could only fail on an
     * empty file, or start it.
     */
    val madeUp: Boolean get() = false

    /** Whether the files can only be looked at: the app then offers nothing that would change them. */
    val readOnly: Boolean get() = false

    /** The folder that downloads go to, or `null` where the storage has none. */
    val downloads: String? get() = "Download"

    /** The entries of the folder [path]; hidden ones too, the app filters them. */
    suspend fun list(path: String): List<FileItem>

    /**
     * Every file of the storage, for the categories, the recent files and the search; the
     * system's index where there is one, else a walk through the folders. Hidden folders and the
     * trash are left out.
     */
    suspend fun all(): List<FileItem>

    /** How much room there is, or `null` where the system does not say. */
    suspend fun space(): Space?

    /**
     * What the folder [path] holds with everything in its folders, for its details. A big
     * folder takes a while; the walk stops when the caller is cancelled.
     */
    suspend fun measure(path: String): FolderSize {
        var files = 0
        var bytes = 0L
        val stack = ArrayDeque<String>()
        stack.add(path)
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            for (item in list(stack.removeLast())) {
                if (item.folder) stack.add(item.path) else {
                    files++
                    bytes += item.size
                }
            }
        }
        return FolderSize(files, bytes)
    }

    /**
     * A picture of [item] for its row and its card, as Samsung's My Files shows one: the photo
     * itself, a video's frame; `null` where the file has none (the kind's icon stands then).
     */
    fun preview(item: FileItem): ImageRequest? = null

    /** Makes the folder [name] in [parent] and returns its path. */
    suspend fun makeFolder(parent: String, name: String): String

    /** Renames [path] to [name] in the same folder and returns the new path. */
    suspend fun rename(path: String, name: String): String

    /**
     * Copies or moves (when [move]) [path] into the folder [into]; a name taken there gets a
     * number (`photo (2).jpg`). Returns the new path.
     */
    suspend fun transfer(path: String, into: String, move: Boolean): String

    /**
     * Packs [paths], folders with all they hold, into the zip file [name] in the folder [into];
     * a name taken there gets a number. Returns the zip's path.
     */
    suspend fun compress(paths: List<String>, into: String, name: String): String = throw SaidException("Cannot make zip files here")

    /**
     * Unpacks the zip file [path] into a new folder beside it, named as the zip without
     * `.zip`, and returns the folder's path. An entry that would land outside it is refused.
     */
    suspend fun extract(path: String): String = throw SaidException("Cannot open zip files here")

    /** Moves [path] to the trash, as it was at [now]. */
    suspend fun trash(path: String, now: Long): TrashedFile

    /** What is in the trash, the latest first. */
    suspend fun trashed(): List<TrashedFile>

    /** Puts [file] back where it was (with a number when that name is taken now); returns its path. */
    suspend fun restore(file: TrashedFile): String

    /** Deletes [file] from the trash for good. */
    suspend fun deleteForever(file: TrashedFile)
}

/**
 * Whether a desktop that is asked to open [file] would start it instead of showing it: a
 * program, an installer, a script. A file manager that hands every tapped file to the system
 * (`Desktop.open`, `xdg-open`) must leave these out, or a tap runs what was only looked at; an
 * `.apk` is among them, since a desktop that knows no Android takes the archive for a Java
 * program. A file of no known kind counts when the disk marks it as a program.
 */
fun startsWhenOpened(file: File): Boolean {
    val extension = file.name.substringAfterLast('.', "").lowercase()
    if (extension in STARTED) return true
    if (FileKind.of(file.name) == FileKind.Apk) return true
    // Not by the mark alone: on a FAT or NTFS disk every photo carries it.
    return FileKind.of(file.name) == FileKind.Other && !WINDOWS && file.isFile && file.canExecute()
}

private val STARTED = setOf(
    "jar", "sh", "bash", "zsh", "fish", "run", "bin", "appimage", "desktop", "exe", "msi", "bat", "cmd", "com",
    "ps1", "vbs", "scr", "lnk", "command", "app", "deb", "rpm", "flatpakref",
)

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
        if (dir.exists()) throw SaidException("\"$clean\" is there already")
        if (!dir.mkdir()) throw SaidException("Could not make \"$clean\"")
        pathOf(dir)
    }

    override suspend fun rename(path: String, name: String): String = withContext(io) {
        val clean = checkName(name)
        val from = file(path)
        val to = File(from.parentFile, clean)
        if (to.exists() && !to.path.equals(from.path, ignoreCase = true)) throw SaidException("\"$clean\" is there already")
        if (!from.renameTo(to)) throw SaidException("Could not rename \"${from.name}\"")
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
            if (!from.copyRecursively(to, overwrite = false)) throw SaidException("Could not copy \"${from.name}\"")
        } catch (e: Exception) {
            // Half a copy looks like a whole one, and takes the room that just ran out.
            to.deleteRecursively()
            throw e
        }
        to.setLastModified(from.lastModified())
        if (move && !from.deleteRecursively()) throw SaidException("Copied, but could not remove \"${from.name}\"")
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
            throw SaidException("\"${from.name}\" was not deleted, because the trash does not take it. If the storage is full, empty the trash first", e)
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
            throw SaidException("Some of \"${from.name}\" could not be deleted. All of it is in the trash")
        }
        takeBack()
        throw SaidException("Could not delete \"${from.name}\"")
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
        if (!stored.renameTo(to)) throw SaidException("Could not restore \"${file.name}\"")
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
            throw SaidException("Could not make \"${zip.name}\"", e)
        }
        pathOf(zip)
    }

    override suspend fun extract(path: String): String = withContext(io) {
        val archive = file(path)
        val folder = free(archive.parentFile, archive.name.removeSuffix(".zip").removeSuffix(".ZIP").ifEmpty { "archive" })
        if (!folder.mkdir()) throw SaidException("Could not make \"${folder.name}\"")
        val base = folder.canonicalFile
        // A small zip can unpack to more than the storage holds, and a full one keeps every other
        // app from writing. Where little is free already, a small archive still may take some.
        val before = room(folder)
        val spare = minOf(SPARE_ROOM, before / 2)
        fun leaveRoom() {
            if (room(folder) < spare) throw SaidException("\"${archive.name}\" is too large: unpacked, it would leave too little free space")
        }
        try {
            var entries = 0
            val buffer = ByteArray(1 shl 16)
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zip.nextEntry ?: break
                    if (++entries > mostEntries) throw SaidException("\"${archive.name}\" holds more than $mostEntries files, too many to unpack")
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
            if (entries == 0) throw SaidException("\"${archive.name}\" is no zip file this app can open")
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
        if ('/' in clean || '\\' in clean || clean == "." || clean == "..") throw SaidException("A name cannot contain \"/\"")
        return clean
    }

    companion object {
        /** The trash's folder at the root. */
        const val TRASH = ".kpui-trash"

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
        failure is ZipException && "encrypted" in said -> SaidException("\"$name\" is locked with a password, and this app cannot unlock it", failure)
        failure is ZipException && ("compression method" in said || "EXT descriptor" in said) ->
            SaidException("\"$name\" is packed in a way this app does not know", failure)
        failure is ZipException || failure is EOFException -> unreadable(name, whole(), failure)
        failure is IOException -> null
        else -> SaidException("\"$name\" is no zip file this app can open", failure)
    }
}

private fun outside(name: String, cause: Exception? = null) =
    SaidException("\"$name\" holds a file outside its folder, so it was not unpacked", cause)

private fun unreadable(name: String, whole: Boolean, cause: Exception? = null) = SaidException(
    if (whole) "\"$name\" is damaged and cannot be unpacked. If you can, download or copy it again"
    else "\"$name\" ends too early, a part of it is missing. If you can, download or copy it again",
    cause,
)

/**
 * A made-up phone storage for the desktop, the tests and the screenshots, dated around [now]:
 * the folders a phone has, with pictures, downloads and documents in them. The files are empty
 * but have their sizes (sparse), so that nothing large is written.
 */
object SampleFiles {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    /** Writes the samples into [root], which should be empty. */
    fun create(root: File, now: Long) {
        fun file(path: String, size: Long, age: Long) {
            val f = File(root, path)
            f.parentFile.mkdirs()
            RandomAccessFile(f, "rw").use { it.setLength(size) }
            f.setLastModified(now - age)
        }
        file("DCIM/Camera/20261206_101512.jpg", 3_412_000, 2 * HOUR)
        file("DCIM/Camera/20261205_183044.jpg", 2_980_000, DAY + 5 * HOUR)
        file("DCIM/Camera/20261201_090210.mp4", 48_200_000, 5 * DAY)
        file("DCIM/Screenshots/Screenshot_20261204_221501.png", 812_000, 2 * DAY)
        file("Download/Rechnung_2026-11.pdf", 184_000, 3 * HOUR)
        file("Download/train-tickets.pdf", 96_000, 4 * DAY)
        file("Download/kpui-gallery.apk", 21_400_000, 9 * DAY)
        file("Download/holiday-photos.zip", 154_000_000, 12 * DAY)
        file("Documents/Lebenslauf.docx", 42_000, 30 * DAY)
        file("Documents/Budget 2027.xlsx", 28_000, 6 * DAY)
        file("Documents/Notes/garden.md", 2_100, 8 * DAY)
        file("Music/Morning Walk.mp3", 6_200_000, 40 * DAY)
        file("Music/Recordings/Voice 001.m4a", 1_150_000, 3 * DAY)
        file("Pictures/Wallpapers/Lake.jpg", 1_900_000, 60 * DAY)
        file("Movies/.thumbnails/1.jpg", 12_000, 60 * DAY)
        for (dir in listOf("Alarms", "Android/data", "Podcasts", "Ringtones")) File(root, dir).mkdirs()
        // Folders take the time of what was last put in them, as on a phone.
        root.walkBottomUp().filter { it.isDirectory && it != root }.forEach { dir ->
            dir.listFiles()?.maxOfOrNull { it.lastModified() }?.let { dir.setLastModified(it) } ?: dir.setLastModified(now - 90 * DAY)
        }
    }
}
