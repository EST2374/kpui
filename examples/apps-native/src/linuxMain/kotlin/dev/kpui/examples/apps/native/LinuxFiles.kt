package dev.kpui.examples.apps.native

import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FolderSize
import dev.kpui.examples.apps.files.MadeUpFiles
import dev.kpui.examples.apps.files.Space
import dev.kpui.examples.apps.files.TRASH_FOLDER
import dev.kpui.examples.apps.files.TrashedFile
import dev.kpui.examples.apps.files.ZipTrouble
import dev.kpui.examples.apps.zip.ZipDamagedException
import dev.kpui.examples.apps.zip.ZipListed
import dev.kpui.examples.apps.zip.ZipWriter
import dev.kpui.examples.apps.zip.startsAsZip
import dev.kpui.examples.apps.zip.unpack
import dev.kpui.examples.apps.zip.zipEnd
import dev.kpui.examples.apps.zip.zipListed
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.systemZone
import dev.kpui.examples.platform.waitingDispatcher
import kotlin.coroutines.coroutineContext
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.use
import platform.linux.statvfs
import platform.posix.utimbuf
import platform.posix.utime

/**
 * A [FileSource] on a folder of a Linux system without a JVM, laid out as the JVM's `DiskFiles`
 * has it, so that both can show the same folder: the trash is the hidden folder [TRASH_FOLDER]
 * at the root, where each file keeps its content under an id, with a line of text beside it that
 * says where it came from.
 *
 * The files go through Okio's file system. What that has not comes from the C library: the room
 * on the disk and a copy's date. Zip files are packed and unpacked by [ZipWriter] and [unpack].
 */
class LinuxFiles(
    root: String,
    override val name: String = "Files",
    /** Where the disk is read and written; a test's `settle()` waits for it. */
    private val io: CoroutineDispatcher = waitingDispatcher,
    override val madeUp: Boolean = false,
    files: FileSystem = FileSystem.SYSTEM,
    /** How many bytes can still be written on the disk that the folder given is on. */
    private val room: (Path) -> Long = { spaceAt(it.toString())?.free ?: Long.MAX_VALUE },
    /** The most files and folders a zip may hold to be unpacked. */
    private val mostEntries: Int = MOST_ENTRIES,
    /** Where pictures are decoded for their rows. */
    private val pictures: CoroutineDispatcher = decoding,
) : FileSource {
    private val files = LinuxNames(files)
    private val root: Path = root.toPath(normalize = true)
    private val trash: Path = this.root / TRASH_FOLDER

    // A Linux system has no folder that downloads must go to; the usual one is named where it exists.
    override val downloads: String? get() = listOf("Downloads", "Download").firstOrNull { isFolder(root / it) }

    // Off the UI thread, and with Okio's failures as the apps' own, which is what a [FileSource] throws.
    private suspend fun <T> onDisk(work: suspend () -> T): T = withContext(io) {
        try {
            work()
        } catch (e: okio.IOException) {
            throw IOException(e.message, e)
        }
    }

    private fun at(path: String): Path {
        // A path is the app's own, but a name typed by the user must not lead out of the root,
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (".." in parts) throw outside()
        val place = parts.fold(root, ::below)
        // and neither must a link that lies in it: what there is of the path, followed to where it
        // is. (A link that leads nowhere is only itself.)
        var there = place
        while (!files.exists(there)) there = there.parent ?: break
        val real = runCatching { files.canonicalize(there) }.getOrNull() ?: return place
        // A root that is not there holds no link; reading it says that it is gone.
        val base = runCatching { files.canonicalize(root) }.getOrNull() ?: return place
        if (!inside(real, base)) throw outside()
        return place
    }

    private fun outside() = SaidException("This place is outside the storage the app shows")

    private fun inside(place: Path, folder: Path): Boolean = inside(place.toString(), folder.toString())

    private fun inside(place: String, folder: String): Boolean = place == folder || place.startsWith(within(folder))

    private fun pathOf(place: Path): String = if (place == root) "" else place.toString().removePrefix(within(root))

    // A link counts as what it leads to, as for Java's File; one that leads nowhere is a file of no size.
    private fun about(place: Path) = files.metadataOrNull(place)?.let { found ->
        if (found.symlinkTarget == null) found else runCatching { files.metadataOrNull(files.canonicalize(place)) }.getOrNull() ?: found
    }

    private fun isFolder(place: Path): Boolean = about(place)?.isDirectory == true

    private fun item(place: Path): FileItem? {
        val found = about(place) ?: return null
        val size = if (found.isDirectory) (files.listOrNull(place)?.size ?: 0).toLong() else found.size ?: 0
        return FileItem(pathOf(place), found.isDirectory, size, found.lastModifiedAtMillis ?: 0)
    }

    override suspend fun list(path: String): List<FileItem> = onDisk {
        val dir = at(path)
        val entries = files.listOrNull(dir) ?: throw SaidException(
            if (files.exists(dir)) "This folder cannot be opened. The system keeps some folders to itself"
            else "This folder is no longer there. It may have been moved or deleted",
        )
        entries.filter { !(path.isEmpty() && it.name == TRASH_FOLDER) }.mapNotNull(::item)
    }

    override suspend fun all(): List<FileItem> = onDisk {
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<Path>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            for (place in files.listOrNull(stack.removeLast()) ?: continue) {
                if (place.name.startsWith(".")) continue
                // Not through a link: it can lead back to where the walk came from.
                val found = files.metadataOrNull(place) ?: continue
                if (found.isDirectory) stack.add(place) else item(place)?.takeIf { !it.folder }?.let { out += it }
            }
        }
        out
    }

    override suspend fun space(): Space? = onDisk { spaceAt(root.toString()) }

    override suspend fun measure(path: String): FolderSize = onDisk {
        var count = 0
        var bytes = 0L
        val stack = ArrayDeque<Path>()
        stack.add(at(path))
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            for (place in files.listOrNull(dir) ?: continue) {
                // The trash is not part of the root's size; links are not followed into a loop.
                if (dir == root && place.name == TRASH_FOLDER) continue
                val found = files.metadataOrNull(place) ?: continue
                if (found.isDirectory) stack.add(place) else if (found.symlinkTarget == null) {
                    count++
                    bytes += found.size ?: 0
                }
            }
        }
        FolderSize(count, bytes)
    }

    // The made-up files have nothing in them but their size.
    override fun preview(item: FileItem): ImageRequest? =
        if (madeUp || item.folder || !StoredImage.reads(item.name)) null else StoredImage(files, item.path, item.modified, pictures) { at(item.path) }

    override suspend fun makeFolder(parent: String, name: String): String = onDisk {
        val clean = checkName(name)
        val dir = below(at(parent), clean)
        if (files.exists(dir)) throw SaidException("“$clean” is there already")
        files.createDirectory(dir, mustCreate = true)
        pathOf(dir)
    }

    override suspend fun rename(path: String, name: String): String = onDisk {
        val clean = checkName(name)
        val from = at(path)
        val to = below(from.parent ?: root, clean)
        if (files.exists(to) && !to.toString().equals(from.toString(), ignoreCase = true)) throw SaidException("“$clean” is there already")
        files.atomicMove(from, to)
        pathOf(to)
    }

    override suspend fun transfer(path: String, into: String, move: Boolean): String = onDisk {
        val from = at(path)
        val dir = at(into)
        if (!isFolder(dir)) throw SaidException("The folder to put it in is no longer there")
        val fromReal = files.canonicalize(from)
        val dirReal = files.canonicalize(dir)
        if (isFolder(from) && inside(dirReal, fromReal)) throw SaidException("A folder cannot go into itself")
        if (move && fromReal.parent == dirReal) return@onDisk path
        val to = free(dir, from.name)
        if (move && moved(from, to)) return@onDisk pathOf(to)
        // Across storages a rename fails: copy, then delete what was copied.
        try {
            copy(from, to)
        } catch (e: Exception) {
            // Half a copy looks like a whole one, and takes the room that just ran out.
            runCatching { files.deleteRecursively(to) }
            throw e
        }
        about(from)?.lastModifiedAtMillis?.let { setModified(to, it) }
        if (move) {
            try {
                files.deleteRecursively(from)
            } catch (e: okio.IOException) {
                throw SaidException("Copied, but could not remove “${from.name}”", e)
            }
        }
        pathOf(to)
    }

    // A rename, which is all a move takes on one storage; `false` where it has to be a copy.
    private fun moved(from: Path, to: Path): Boolean = try {
        files.atomicMove(from, to)
        true
    } catch (_: okio.IOException) {
        false
    }

    // With all a folder holds; a link is copied as what it leads to, as Java's File copies it.
    private suspend fun copy(from: Path, to: Path) {
        coroutineContext.ensureActive()
        if (isFolder(from)) {
            files.createDirectory(to, mustCreate = true)
            if (files.leavesOut(from)) throw unnamed(from)
            for (child in files.list(from)) copy(child, below(to, child.name))
        } else {
            files.copy(from, to)
        }
    }

    // A copy or a zip of [folder] would be without a file, and nobody would know.
    private fun unnamed(folder: Path) = SaidException("“${folder.name}” holds a file with “\\” in its name, which this app cannot read")

    override suspend fun trash(path: String, now: Long): TrashedFile = onDisk {
        val from = at(path)
        if (path.isEmpty() || !files.exists(from)) throw SaidException("Nothing to delete")
        files.createDirectories(trash)
        val id = "$now-${from.name.hashCode().toUInt()}-${(0..9999).random()}"
        val to = below(trash, id)
        val folder = isFolder(from)
        val size = if (folder) sizeOf(from) else about(from)?.size ?: 0
        // First of all where it came from: the trash shows only what has this, so a file moved there
        // before a full storage refuses it would be in no place the user can see.
        val info = below(trash, "$id.info")
        try {
            files.write(info) { writeUtf8("$now\n$folder\n$size\n$path\n") }
        } catch (e: okio.IOException) {
            runCatching { files.delete(info) }
            throw SaidException("“${from.name}” was not deleted, because the trash does not take it. If the storage is full, empty the trash first", e)
        }
        if (!moved(from, to)) moveByCopy(from, to, info)
        TrashedFile(id, path, folder, size, now)
    }

    private fun sizeOf(folder: Path): Long =
        allIn(folder).sumOf { place -> files.metadataOrNull(place)?.takeIf { it.isRegularFile }?.size ?: 0 }

    // Everything below [folder], each folder before what is in it; links are not followed.
    private fun allIn(folder: Path): Sequence<Path> = sequence {
        for (place in files.listOrNull(folder).orEmpty()) {
            yield(place)
            if (files.metadataOrNull(place)?.isDirectory == true) yieldAll(allIn(place))
        }
    }

    // Into the trash on another storage, where a rename fails. A failure leaves the file where it was
    // and nothing in the trash, or, once some of a folder is gone from its place, all of it there.
    private suspend fun moveByCopy(from: Path, to: Path, info: Path) {
        fun takeBack() {
            runCatching { files.deleteRecursively(to) }
            runCatching { files.delete(info) }
        }
        try {
            copy(from, to)
        } catch (e: Exception) {
            takeBack()
            throw e
        }
        deleteWhatCanBe(from)
        if (!files.exists(from)) return
        // What is in the trash and no longer in its place has its only copy there.
        if (allIn(to).any { !files.exists((within(from) + it.toString().removePrefix(within(to))).toPath()) }) {
            throw SaidException("Some of “${from.name}” could not be deleted. All of it is in the trash")
        }
        takeBack()
        throw SaidException("Could not delete “${from.name}”")
    }

    // As far as that goes: what cannot be deleted stays, and with it the folders it is in.
    private fun deleteWhatCanBe(place: Path) {
        if (files.metadataOrNull(place)?.isDirectory == true) for (inside in files.listOrNull(place).orEmpty()) deleteWhatCanBe(inside)
        runCatching { files.delete(place) }
    }

    override suspend fun trashed(): List<TrashedFile> = onDisk {
        val infos = files.listOrNull(trash)?.filter { it.name.endsWith(".info") } ?: return@onDisk emptyList()
        infos.mapNotNull { info ->
            val lines = runCatching { files.read(info) { readUtf8() } }.getOrNull()?.lines() ?: return@mapNotNull null
            if (lines.size < 4) return@mapNotNull null
            val id = info.name.removeSuffix(".info")
            if (!files.exists(below(trash, id))) return@mapNotNull null
            TrashedFile(id, lines[3], lines[1].toBoolean(), lines[2].toLongOrNull() ?: 0, lines[0].toLongOrNull() ?: 0)
        }.sortedByDescending { it.trashed }
    }

    override suspend fun restore(file: TrashedFile): String = onDisk {
        val parent = at(file.from.substringBeforeLast('/', ""))
        files.createDirectories(parent)
        val to = free(parent, file.name)
        if (!moved(below(trash, file.id), to)) throw SaidException("Could not restore “${file.name}”")
        runCatching { files.delete(below(trash, "${file.id}.info")) }
        pathOf(to)
    }

    override suspend fun deleteForever(file: TrashedFile) = onDisk {
        files.deleteRecursively(below(trash, file.id))
        files.delete(below(trash, "${file.id}.info"))
    }

    override suspend fun compress(paths: List<String>, into: String, name: String): String = onDisk {
        val zip = free(at(into), checkName(name))
        val out = ZipWriter(files, zip, systemZone)
        try {
            for (path in paths) pack(at(path), zip, out)
            if (out.count == 0) throw SaidException("There is nothing in it that can be packed")
            out.finish()
        } catch (e: Exception) {
            // Half a zip is no zip: it goes, and the reason stays.
            runCatching { out.close() }
            runCatching { files.delete(zip) }
            throw e
        }
        pathOf(zip)
    }

    // A file or folder on its way into a zip: its name there, where it is once links are followed, and
    // the folder it was come to from.
    private class Packing(val place: Path, val name: String, val real: String, val from: Packing?)

    private fun real(place: Path): String? = runCatching { files.canonicalize(place) }.getOrNull()?.toString()

    // [top] with all it holds, named from the folder it is in, so that it unpacks as it was. A link is
    // packed as what it leads to, as it is copied, but for one that leads nowhere, out of the storage,
    // whose other files nobody chose, or back to where the way came from, where it would not end.
    private suspend fun pack(top: Path, zip: Path, out: ZipWriter) {
        val context = coroutineContext
        val storage = files.canonicalize(root).toString()
        // The zip being written is not packed into itself, and what was deleted into none.
        val never = setOf(files.canonicalize(zip).toString(), within(storage) + TRASH_FOLDER)
        val start = real(top) ?: throw SaidException("“${top.name}” is no longer there. It may have been moved or deleted")
        val stack = ArrayDeque<Packing>()
        stack.add(Packing(top, top.name, start, null))
        while (stack.isNotEmpty()) {
            context.ensureActive()
            val next = stack.removeLast()
            if (next.real in never || !inside(next.real, storage)) continue
            val found = about(next.place) ?: continue
            if (found.isDirectory) {
                if (generateSequence(next.from) { it.from }.any { it.real == next.real }) continue
                out.folder(next.name, found.lastModifiedAtMillis)
                val children = files.listOrNull(next.place)
                    ?: throw SaidException("The folder “${next.place.name}” cannot be opened, so nothing was packed")
                if (files.leavesOut(next.place)) throw unnamed(next.place)
                for (child in children.sortedByDescending { it.name }) {
                    val link = files.metadataOrNull(child)?.symlinkTarget != null
                    val real = if (link) real(child) ?: continue else within(next.real) + child.name
                    stack.add(Packing(child, "${next.name}/${child.name}", real, next))
                }
            } else if (found.isRegularFile) {
                files.source(next.place).use { content ->
                    out.file(next.name, found.lastModifiedAtMillis, found.size ?: 0, content) { context.ensureActive() }
                }
            }
        }
    }

    override suspend fun extract(path: String): String = onDisk {
        val archive = at(path)
        try {
            unpacked(archive)
        } catch (e: ZipDamagedException) {
            throw ZipTrouble.damaged(archive.name, e)
        }
    }

    private suspend fun unpacked(archive: Path): String {
        val name = archive.name
        val end = zipEnd(files, archive) ?: throw if (startsAsZip(files, archive)) ZipTrouble.cutShort(name) else ZipTrouble.notAZip(name)
        if (end.entries > mostEntries) throw ZipTrouble.tooMany(name, mostEntries)
        val entries = zipListed(files, archive, end)
        // What only says zip is none, and one of nothing has nothing to show for it.
        if (entries.isEmpty()) throw ZipTrouble.notAZip(name)
        if (entries.any { it.locked }) throw ZipTrouble.locked(name)
        if (entries.any { !it.known }) throw ZipTrouble.unknownPacking(name)
        // "Zip slip": a name with ../ in it must not write outside the folder.
        val parts = entries.map { entry -> partsOf(entry.name) ?: throw ZipTrouble.leadsOutside(name) }

        val folder = free(archive.parent ?: root, name.removeSuffix(".zip").removeSuffix(".ZIP").ifEmpty { "archive" })
        files.createDirectory(folder, mustCreate = true)
        // A small zip can unpack to more than the storage holds, and a full one keeps every other
        // program from writing. Where little is free already, a small archive still may take some.
        val before = room(folder)
        val spare = minOf(SPARE_ROOM, before / 2)
        fun leaveRoom() {
            if (room(folder) < spare) throw ZipTrouble.tooLarge(name)
        }
        try {
            // By what the zip says of itself, which need not be true: the room is looked at on the way too.
            if (entries.sumOf { it.size.toDouble() } > before - spare) throw ZipTrouble.tooLarge(name)
            val context = coroutineContext
            val zone = systemZone
            files.openReadOnly(archive).use { zip ->
                for ((entry, way) in entries zip parts) {
                    context.ensureActive()
                    leaveRoom()
                    val to = way.fold(folder, ::below)
                    if (to == folder) continue
                    if (entry.name.last() in SEPARATORS) {
                        files.createDirectories(to)
                        continue
                    }
                    to.parent?.let { files.createDirectories(it) }
                    var unchecked = 0L
                    files.sink(to).use { out ->
                        unpack(zip, entry, out) { bytes ->
                            context.ensureActive()
                            unchecked += bytes
                            if (unchecked >= CHECKED_EVERY) {
                                leaveRoom()
                                unchecked = 0
                            }
                        }
                    }
                    entry.modified(zone)?.takeIf { it > 0 }?.let { setModified(to, it) }
                }
            }
        } catch (e: Exception) {
            // What was unpacked of it goes; why it failed (a full storage, say) is said as it is.
            runCatching { files.deleteRecursively(folder) }
            throw e
        }
        return pathOf(folder)
    }

    // The folders and the name an entry of a zip is called by, `null` where they lead out of it. Some
    // programs for Windows write the folders with the strokes they have there.
    private fun partsOf(name: String): List<String>? {
        val out = ArrayList<String>()
        for (part in name.split(*SEPARATORS)) when (part) {
            "", "." -> {}
            ".." -> out.removeLastOrNull() ?: return null
            else -> out += part
        }
        return out
    }

    // A name in [dir] like [name] that is not taken: "photo.jpg", "photo (2).jpg", ...
    private fun free(dir: Path, name: String): Path {
        var to = below(dir, name)
        if (!files.exists(to)) return to
        val dot = name.lastIndexOf('.').takeIf { it > 0 && !isFolder(to) } ?: name.length
        val stem = name.substring(0, dot)
        val ext = name.substring(dot)
        var n = 2
        while (files.exists(to)) to = below(dir, "$stem (${n++})$ext")
        return to
    }

    private fun checkName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw SaidException("A name cannot be empty")
        if ('/' in clean || '\\' in clean || clean == "." || clean == "..") throw SaidException("A name cannot contain “/”")
        return clean
    }

    /** Writes the made-up storage ([MadeUpFiles]) into the root, which should be empty, dated around [now]. */
    fun writeSamples(now: Long) {
        for (entry in MadeUpFiles.files) {
            val place = root / entry.path
            place.parent?.let { files.createDirectories(it) }
            // Empty but of its size: a hole, of which nothing is written.
            files.openReadWrite(place, mustCreate = true).use { it.resize(entry.size) }
            setModified(place, now - entry.age)
        }
        for (dir in MadeUpFiles.emptyFolders) files.createDirectories(root / dir)
        // Folders take the time of what was last put in them, as on a phone; the innermost first.
        for (dir in allIn(root).filter { isFolder(it) }.toList().sortedByDescending { it.segments.size }) {
            val latest = files.list(dir).mapNotNull { files.metadataOrNull(it)?.lastModifiedAtMillis }.maxOrNull()
            setModified(dir, latest ?: (now - MadeUpFiles.EMPTY_FOLDER_AGE))
        }
    }

    private companion object {
        // What unpacking leaves free for everything else on the device.
        const val SPARE_ROOM = 500L * 1024 * 1024

        // How much is written between two looks at what is free.
        const val CHECKED_EVERY = 4L * 1024 * 1024

        const val MOST_ENTRIES = 100_000

        // What stands between the folders in a zip's names: the first as it should be.
        val SEPARATORS = charArrayOf('/', '\\')
    }
}

// "/" itself ends in the stroke every other folder needs.
private fun within(folder: String): String = if (folder.endsWith("/")) folder else "$folder/"

private fun within(folder: Path): String = within(folder.toString())

// What is called [name] in the folder [dir]. Okio's own way to say so, `dir / name`, knows Windows too
// and takes a name that begins as a drive there does, `B: bills`, for a path of its own, which leads
// out of every folder. A `\`, a letter like others here, is a stroke between folders to it wherever it
// stands: a file with one in its name has no path in Okio, and the one it is taken for is another's.
private fun below(dir: Path, name: String): Path {
    if ('\\' in name) throw SaidException("This app cannot open what has “\\” in its name")
    return (within(dir) + name).toPath()
}

/** The disk with the files of a folder under the names they have (see [below]); those that Okio has no path for are left out. */
internal class LinuxNames(files: FileSystem) : ForwardingFileSystem(files) {
    override fun list(dir: Path): List<Path> = super.list(dir).mapNotNull { named(dir, it) }

    override fun listOrNull(dir: Path): List<Path>? = super.listOrNull(dir)?.mapNotNull { named(dir, it) }

    /** Whether something in [dir] is left out of its list. */
    fun leavesOut(dir: Path): Boolean = super.listOrNull(dir).orEmpty().any { named(dir, it) == null }

    private fun named(dir: Path, found: Path): Path? = found.toString().let { name ->
        if (name.none { it == '/' || it == '\\' }) (within(dir) + name).toPath() else found.takeIf { it.parent == dir }
    }
}

// The room on the disk [path] is on, as the C library counts it for a program that is not root.
private fun spaceAt(path: String): Space? = memScoped {
    val disk = alloc<statvfs>()
    if (statvfs(path, disk.ptr) != 0) return null
    val block = disk.f_frsize.toLong()
    Space(disk.f_blocks.toLong() * block, disk.f_bavail.toLong() * block)
}

// Okio sets no dates. To the second, which is what a list shows.
private fun setModified(place: Path, millis: Long) = memScoped {
    val times = alloc<utimbuf>()
    times.actime = (millis / 1000).convert()
    times.modtime = (millis / 1000).convert()
    utime(place.toString(), times.ptr)
}
