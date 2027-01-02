package dev.kpui.examples.apps.files

import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.FolderEntry
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * A [FileSource] on a folder of a disk: the phone's storage with access to all files, a folder on
 * the desktop, with or without a JVM, a test's temporary folder. The trash is the hidden folder
 * [TRASH_FOLDER] at the root: each file keeps its content under an id, with a line of text beside
 * it that says where it came from.
 *
 * What it holds to, whatever system the [disk] is on: no name a person types, no path, no link and
 * no name in a zip leads out of the folder; what is deleted or moved takes a link with it and not
 * what the link leads to; nothing that is there is written over.
 */
class DiskFiles(
    private val disk: Disk,
    private val zips: Zips,
    override val name: String = "Internal storage",
    override val madeUp: Boolean = false,
    /** Where the disk is read and written; a test's `settle()` waits for it. */
    private val io: CoroutineDispatcher = waitingDispatcher,
    /** What the folder for downloads may be called; the first that is there is taken. */
    private val downloadsAre: List<String> = listOf("Download"),
    /** A folder at the root whose files are no user's, which [all] leaves out. */
    private val apart: String? = null,
    /** The picture of an image or a video for its row, which the system decodes; `null` where it has none. */
    private val pictures: ((FileItem) -> ImageRequest?)? = null,
    /** How many bytes can still be written in the folder given. */
    private val room: (folder: String) -> Long = { disk.free(it) ?: Long.MAX_VALUE },
    /** The most files and folders a zip may hold to be unpacked. */
    private val mostEntries: Int = MOST_ENTRIES,
) : FileSource {
    override val downloads: String? get() = downloadsAre.singleOrNull() ?: downloadsAre.firstOrNull(::isFolder)

    // The place [path] names, which a person may have typed or a link may lead elsewhere.
    private fun at(path: String): String {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (".." in parts) throw outside()
        val place = parts.joinToString("/")
        // What there is of it, followed to where it is. A link that leads nowhere is only itself.
        var there = place
        while (there.isNotEmpty() && !isThere(there)) there = parentOf(there)
        val real = disk.real(there) ?: return place
        // A root that is not there holds no link; reading it says that it is gone.
        val base = disk.real("") ?: return place
        if (!inside(real, base)) throw outside()
        return place
    }

    private fun outside() = SaidException("This place is outside the storage the app shows")

    private fun gone(place: String) = SaidException("“${nameOf(place)}” is no longer there. It may have been moved or deleted")

    // A link that leads nowhere is there too: what is written at its place would be written where it leads.
    private fun isThere(place: String): Boolean = disk.exists(place) || disk.isLink(place)

    private fun isFolder(place: String): Boolean = disk.entry(place)?.isFolder == true

    // With nothing known of it, as of a link that leads nowhere, a file of no size.
    private fun item(place: String): FileItem {
        val entry = disk.entry(place) ?: return FileItem(place, false, 0, 0)
        return FileItem(place, entry.isFolder, if (entry.isFolder) (disk.names(place)?.size ?: 0).toLong() else entry.size, entry.modified)
    }

    override suspend fun list(path: String): List<FileItem> = withContext(io) {
        val dir = at(path)
        val names = disk.names(dir) ?: throw SaidException(
            if (disk.exists(dir)) "This folder cannot be opened. The system keeps some folders to itself"
            else "This folder is no longer there. It may have been moved or deleted",
        )
        names.filter { dir.isNotEmpty() || it != TRASH_FOLDER }.map { item(below(dir, it)) }
    }

    override suspend fun all(): List<FileItem> = withContext(io) {
        val out = ArrayList<FileItem>()
        for ((place, entry) in allIn("") { nameOf(it).startsWith(".") || it == apart }) {
            coroutineContext.ensureActive()
            if (!entry.isFolder) out += FileItem(place, false, entry.size, entry.modified)
        }
        out
    }

    // All there is below [top] but for what is to be passed over, a folder before what is in it. A
    // link to a file is one; a link to a folder is not gone through, since it can lead back to where
    // the way came from. What is no file and no folder, as a link that leads nowhere, is left out.
    private fun allIn(top: String, passOver: (String) -> Boolean = { false }): Sequence<Pair<String, FolderEntry>> = sequence {
        val stack = ArrayDeque<String>()
        stack.add(top)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            for (name in disk.names(dir).orEmpty()) {
                val place = below(dir, name)
                if (passOver(place)) continue
                val entry = disk.entry(place) ?: continue
                if (entry.isFolder) {
                    if (disk.isLink(place)) continue
                    stack.add(place)
                }
                yield(place to entry)
            }
        }
    }

    override suspend fun space(): Space? = withContext(io) {
        disk.total?.let { total -> disk.free()?.let { Space(total, it) } }
    }

    // The trash is not part of the root's size.
    override suspend fun measure(path: String): FolderSize = withContext(io) { sizeOf(at(path)) }

    private suspend fun sizeOf(folder: String): FolderSize {
        var files = 0
        var bytes = 0L
        for ((_, entry) in allIn(folder) { it == TRASH_FOLDER }) {
            coroutineContext.ensureActive()
            if (entry.isFolder) continue
            files++
            bytes += entry.size
        }
        return FolderSize(files, bytes)
    }

    override fun preview(item: FileItem): ImageRequest? =
        if (item.kind == FileKind.Image || item.kind == FileKind.Video) pictures?.invoke(item)?.let { Inside(it, item.path) } else null

    // A picture of a file that a link lets lie elsewhere is none of the storage's. That is for the
    // disk to say, so it is asked as the picture is loaded and not as its row is drawn.
    private inner class Inside(private val picture: ImageRequest, private val path: String) : ImageRequest() {
        override val key: Any get() = picture.key

        override suspend fun load(width: Int, height: Int): Image? = if (isInside()) picture.load(width, height) else null

        override suspend fun loadAnimation(): AnimatedImage? = if (isInside()) picture.loadAnimation() else null

        private suspend fun isInside() = withContext(io) { runCatching { at(path) }.isSuccess }
    }

    override suspend fun makeFolder(parent: String, name: String): String = withContext(io) {
        val clean = checkName(name)
        val dir = below(at(parent), clean)
        if (isThere(dir)) throw SaidException("“$clean” is there already")
        if (!disk.makeFolder(dir)) throw SaidException("Could not make “$clean”")
        dir
    }

    override suspend fun rename(path: String, name: String): String = withContext(io) {
        val clean = checkName(name)
        val from = at(path)
        val to = below(parentOf(from), clean)
        // Where capitals make no other name, as on a phone, "photo" is there when "Photo" is looked for:
        // it is the same file then, and may be called so. Where they do, both can be in the folder.
        val taken = isThere(to) && (!to.equals(from, ignoreCase = true) || to != from && clean in disk.names(parentOf(from)).orEmpty())
        if (taken) throw SaidException("“$clean” is there already")
        if (!disk.rename(from, to)) throw SaidException("Could not rename “${nameOf(from)}”")
        to
    }

    override suspend fun transfer(path: String, into: String, move: Boolean): String = withContext(io) {
        val from = at(path)
        val dir = at(into)
        if (!isFolder(dir)) throw SaidException("The folder to put it in is no longer there")
        if (!isThere(from)) throw gone(from)
        val dirReal = disk.real(dir)
        val fromReal = disk.real(from)
        if (isFolder(from) && dirReal != null && fromReal != null && inside(dirReal, fromReal)) throw SaidException("A folder cannot go into itself")
        if (move && disk.real(parentOf(from)) == dirReal) return@withContext from
        val to = free(dir, nameOf(from))
        if (move) carry(from, to) else copied(from, to)
        to
    }

    // From one storage to another a rename fails: copy, then delete what was copied.
    private suspend fun carry(from: String, to: String) {
        if (disk.rename(from, to)) return
        copied(from, to)
        if (!deleteAll(from)) throw SaidException("Copied, but could not remove “${nameOf(from)}”")
    }

    // [from] with all it holds as [to], or nothing at all.
    private suspend fun copied(from: String, to: String) {
        val context = coroutineContext
        val modified = disk.entry(from)?.modified
        try {
            walk(from, emptySet(), "copied") { place, name, entry ->
                // Named from the folder the way began in, so the first is the copy itself.
                val copy = to + name.substring(nameOf(from).length)
                if (!entry.isFolder) disk.copy(place, copy) { context.ensureActive() }
                else if (!disk.makeFolder(copy)) throw SaidException("Could not make “${nameOf(copy)}”")
            }
            if (!isThere(to)) throw SaidException("Could not copy “${nameOf(from)}”")
        } catch (e: Exception) {
            // Half a copy looks like a whole one, and takes the room that just ran out.
            deleteAll(to)
            throw e
        }
        if (modified != null) disk.mark(to, modified)
    }

    // A file or folder on the way through a tree: its name from the folder the way began in, where it
    // is once links are followed, and the folder it was come to from.
    private class Step(val place: String, val name: String, val real: String, val from: Step?)

    // Tells [visit] of [top] and all it holds, a folder before what is in it. A link counts as what it
    // leads to, but for one that leads nowhere, out of the storage, whose other files nobody chose, or
    // back to where the way came from, where it would not end. What is no file, a pipe say, is passed
    // over, and so is what [never] says by where it is. [done] is what would have been done to a folder
    // that cannot be read: to go on without it would leave files out, and nobody would know.
    private suspend fun walk(top: String, never: Set<String>, done: String, visit: (place: String, name: String, entry: FolderEntry) -> Unit) {
        val storage = disk.real("") ?: throw gone(top)
        val stack = ArrayDeque<Step>()
        stack.add(Step(top, nameOf(top), disk.real(top) ?: throw gone(top), null))
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val next = stack.removeLast()
            if (next.real in never || !inside(next.real, storage)) continue
            val entry = disk.entry(next.place) ?: continue
            if (entry.isFolder && generateSequence(next.from) { it.from }.any { it.real == next.real }) continue
            visit(next.place, next.name, entry)
            if (!entry.isFolder) continue
            val names = disk.names(next.place) ?: throw SaidException("The folder “${nameOf(next.place)}” cannot be opened, so nothing was $done")
            for (name in names.sortedDescending()) {
                val place = below(next.place, name)
                val real = if (disk.isLink(place)) disk.real(place) ?: continue else within(next.real) + name
                stack.add(Step(place, "${next.name}/$name", real, next))
            }
        }
    }

    // As far as that goes: what cannot be deleted stays, and with it the folders it is in. A link goes
    // itself, and not what it leads to.
    private fun deleteAll(place: String): Boolean {
        if (disk.delete(place)) return true
        if (!disk.isLink(place)) for (name in disk.names(place).orEmpty()) deleteAll(below(place, name))
        return disk.delete(place) || !isThere(place)
    }

    override suspend fun trash(path: String, now: Long): TrashedFile = withContext(io) {
        val from = at(path)
        if (from.isEmpty() || !isThere(from)) throw SaidException("Nothing to delete")
        val id = "$now-${nameOf(from).hashCode().toUInt()}-${(0..9999).random()}"
        val to = below(TRASH_FOLDER, id)
        val entry = disk.entry(from)
        val folder = entry?.isFolder == true
        val size = if (folder) sizeOf(from).bytes else entry?.size ?: 0
        // First of all where it came from: the trash shows only what has this, so a file moved there
        // before a full storage refuses it would be in no place the user can see.
        val info = "$to$INFO"
        try {
            disk.write(info, "$now\n$folder\n$size\n$from\n".encodeToByteArray())
        } catch (e: IOException) {
            throw SaidException("“${nameOf(from)}” was not deleted, because the trash does not take it. If the storage is full, empty the trash first", e)
        }
        if (!disk.rename(from, to)) moveByCopy(from, to, info)
        TrashedFile(id, from, folder, size, now)
    }

    // Into the trash on another storage, where a rename fails. A failure leaves the file where it was
    // and nothing in the trash, or, once some of a folder is gone from its place, all of it there.
    private suspend fun moveByCopy(from: String, to: String, info: String) {
        try {
            copied(from, to)
        } catch (e: Exception) {
            disk.delete(info)
            throw e
        }
        if (deleteAll(from)) return
        // What is in the trash and no longer in its place has its only copy there.
        if (allIn(to).any { (place) -> !isThere(from + place.substring(to.length)) }) {
            throw SaidException("Some of “${nameOf(from)}” could not be deleted. All of it is in the trash")
        }
        deleteAll(to)
        disk.delete(info)
        throw SaidException("Could not delete “${nameOf(from)}”")
    }

    override suspend fun trashed(): List<TrashedFile> = withContext(io) {
        disk.names(TRASH_FOLDER).orEmpty().filter { it.endsWith(INFO) }.mapNotNull { info ->
            val lines = runCatching { disk.read(below(TRASH_FOLDER, info)).decodeToString() }.getOrNull()?.lines() ?: return@mapNotNull null
            if (lines.size < 4) return@mapNotNull null
            val id = info.removeSuffix(INFO)
            if (!isThere(below(TRASH_FOLDER, id))) return@mapNotNull null
            // The path goes to the end, since a name can have a line break in it.
            val from = lines.drop(3).joinToString("\n").removeSuffix("\n")
            TrashedFile(id, from, lines[1].toBoolean(), lines[2].toLongOrNull() ?: 0, lines[0].toLongOrNull() ?: 0)
        }.sortedByDescending { it.trashed }
    }

    override suspend fun restore(file: TrashedFile): String = withContext(io) {
        val stored = below(TRASH_FOLDER, file.id)
        val parent = at(file.from.substringBeforeLast('/', ""))
        makeFolders(parent)
        val to = free(parent, file.name)
        if (!disk.rename(stored, to)) {
            if (!isThere(stored)) throw SaidException("Could not restore “${file.name}”")
            carry(stored, to)
        }
        disk.delete(stored + INFO)
        to
    }

    override suspend fun deleteForever(file: TrashedFile) = withContext(io) {
        val stored = below(TRASH_FOLDER, file.id)
        // Without its line of text it would be there still, and take room, where nobody sees it.
        if (!deleteAll(stored)) throw SaidException("Could not delete “${file.name}”")
        disk.delete(stored + INFO)
        Unit
    }

    override suspend fun compress(paths: List<String>, into: String, name: String): String = withContext(io) {
        val zip = free(at(into), checkName(name))
        val context = coroutineContext
        var count = 0
        try {
            val out = zips.create(zip)
            try {
                // The zip being written is not packed into itself, and what was deleted into none.
                val never = setOfNotNull(disk.real(zip), disk.real(TRASH_FOLDER))
                for (path in paths) walk(at(path), never, "packed") { place, way, entry ->
                    // A letter like others here, and between two folders to who unpacks it ([wayOf]).
                    val called = way.replace('\\', '_')
                    if (entry.isFolder) out.folder(called, entry.modified) else {
                        val content = disk.open(place)
                        try {
                            out.file(called, entry.modified, content) { context.ensureActive() }
                        } finally {
                            content.close()
                        }
                    }
                    count++
                }
                if (count == 0) throw SaidException("There is nothing in it that can be packed")
                out.finish()
            } finally {
                out.close()
            }
        } catch (e: Exception) {
            // Half a zip is no zip: it goes, and the reason stays.
            disk.delete(zip)
            if (e is IOException || e is CancellationException) throw e
            throw SaidException("Could not make “${nameOf(zip)}”", e)
        }
        zip
    }

    override suspend fun extract(path: String): String = withContext(io) {
        val archive = at(path)
        val name = nameOf(archive)
        val zip = zips.open(archive)
        try {
            if ((zip.count ?: 0) > mostEntries) throw ZipTrouble.tooMany(name, mostEntries)
            val folder = free(parentOf(archive), name.removeSuffix(".zip").removeSuffix(".ZIP").ifEmpty { "archive" })
            if (!disk.makeFolder(folder)) throw SaidException("Could not make “${nameOf(folder)}”")
            try {
                unpack(zip, name, folder)
            } catch (e: Exception) {
                // What was unpacked of it goes; why it failed (a full storage, say) is said as it is.
                deleteAll(folder)
                throw e
            }
            folder
        } finally {
            zip.close()
        }
    }

    private suspend fun unpack(zip: ZipSource, name: String, folder: String) {
        // A small zip can unpack to more than the storage holds, and a full one keeps every other
        // program from writing. Where little is free already, a small archive still may take some.
        val before = room(folder)
        val spare = minOf(SPARE_ROOM, before / 2)
        fun leaveRoom() {
            if (room(folder) < spare) throw ZipTrouble.tooLarge(name)
        }
        // By what the zip says of itself, which need not be true: the room is looked at on the way too.
        if ((zip.size ?: 0.0) > before - spare) throw ZipTrouble.tooLarge(name)
        val context = coroutineContext
        var entries = 0
        while (true) {
            context.ensureActive()
            val part = zip.next() ?: break
            if (++entries > mostEntries) throw ZipTrouble.tooMany(name, mostEntries)
            leaveRoom()
            // "Zip slip": a name with ../ in it must not write outside the folder.
            val way = wayOf(part.name) ?: throw ZipTrouble.leadsOutside(name)
            if (way.isEmpty()) continue
            val to = below(folder, way.joinToString("/"))
            if (part.name.last() in SEPARATORS) {
                makeFolders(to)
                continue
            }
            makeFolders(parentOf(to))
            // The same name twice, which a zip may have: the last one stays.
            if (isThere(to)) disk.delete(to)
            val file = disk.create(to)
            try {
                var size = 0L
                var unchecked = 0
                zip.content { bytes, count ->
                    context.ensureActive()
                    file.write(size, bytes, count)
                    size += count
                    unchecked += count
                    if (unchecked >= CHECKED_EVERY) {
                        leaveRoom()
                        unchecked = 0
                    }
                }
            } finally {
                file.close()
            }
            part.modified?.takeIf { it > 0 }?.let { disk.mark(to, it) }
        }
    }

    // The folders and the name an entry of a zip is called by, `null` where they lead out of it. Some
    // programs for Windows write the folders with the strokes they have there.
    private fun wayOf(name: String): List<String>? {
        val out = ArrayList<String>()
        for (part in name.split(*SEPARATORS)) when (part) {
            "", "." -> {}
            ".." -> out.removeLastOrNull() ?: return null
            else -> out += part
        }
        return out
    }

    // The folder [place] and those it is in; one that cannot be made shows in what is done there next.
    private fun makeFolders(place: String) {
        if (place.isEmpty() || disk.exists(place)) return
        makeFolders(parentOf(place))
        disk.makeFolder(place)
    }

    // A name in [dir] like [name] that is not taken: "photo.jpg", "photo (2).jpg", ...
    private fun free(dir: String, name: String): String {
        var to = below(dir, name)
        if (!isThere(to)) return to
        val dot = name.lastIndexOf('.').takeIf { it > 0 && !isFolder(to) } ?: name.length
        val stem = name.substring(0, dot)
        val ext = name.substring(dot)
        var n = 2
        while (isThere(to)) to = below(dir, "$stem (${n++})$ext")
        return to
    }

    private fun checkName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw SaidException("A name cannot be empty")
        if ('/' in clean || '\\' in clean || clean == "." || clean == "..") throw SaidException("A name cannot contain “/”")
        return clean
    }

    /**
     * Writes the made-up storage ([MadeUpFiles]) into the root, which should be empty, dated around
     * [now]. The files are empty but have their sizes, so that nothing large is written.
     */
    fun writeSamples(now: Long) {
        for (entry in MadeUpFiles.files) {
            makeFolders(parentOf(entry.path))
            disk.delete(entry.path)
            disk.create(entry.path).run { try { resize(entry.size) } finally { close() } }
            disk.mark(entry.path, now - entry.age)
        }
        for (dir in MadeUpFiles.emptyFolders) makeFolders(dir)
        // Folders take the time of what was last put in them, as on a phone; the innermost first.
        for (dir in allIn("").filter { (_, entry) -> entry.isFolder }.map { it.first }.sortedByDescending { dir -> dir.count { it == '/' } }.toList()) {
            val latest = disk.names(dir).orEmpty().mapNotNull { disk.entry(below(dir, it))?.modified }.maxOrNull()
            disk.mark(dir, latest ?: (now - MadeUpFiles.EMPTY_FOLDER_AGE))
        }
    }

    companion object {
        /** The trash's folder at the root. */
        const val TRASH = TRASH_FOLDER

        // What a file in the trash came from is beside it under its id with this.
        private const val INFO = ".info"

        // What unpacking leaves free for everything else on the device.
        private const val SPARE_ROOM = 500L * 1024 * 1024

        // How much is written between two looks at what is free.
        private const val CHECKED_EVERY = 4 * 1024 * 1024

        private const val MOST_ENTRIES = 100_000

        // What stands between the folders in a zip's names: the first as it should be.
        private val SEPARATORS = charArrayOf('/', '\\')
    }
}

private fun nameOf(place: String): String = place.substringAfterLast('/')

private fun parentOf(place: String): String = place.substringBeforeLast('/', "")

private fun below(dir: String, name: String): String = if (dir.isEmpty()) name else "$dir/$name"

// "/" itself ends in the stroke every other folder needs.
private fun within(folder: String): String = if (folder.endsWith("/")) folder else "$folder/"

private fun inside(place: String, folder: String): Boolean = place == folder || place.startsWith(within(folder))
