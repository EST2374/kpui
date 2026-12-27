package dev.kpui.editor.web

import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.largerThan
import dev.kpui.editor.model.sortedForListing
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.withContext
import kotlin.js.Promise

/** The browser refused something, with the reason in words. */
internal open class BrowserFilesException(message: String, val name: String = "") : Exception(message)

/**
 * A project the page can open: its folder's path in [WebProjectFs], and whether it is [inBrowser],
 * from a [repository] on a server, or else on the user's disk.
 */
internal class WebProject(val root: String, val inBrowser: Boolean, val repository: RepositoryAbout? = null)

/** What [WebProjectFs.openRepository] opened: the [path] of the project or of a file in it, and what is to be said about it. */
internal class OpenedRepository(val path: String, val note: String? = null)

/**
 * The files of a page: a page sees no disk, only folders the user handed to it and what the
 * browser keeps for it. Each such folder is a project, at a path of one part (`/notes`); two
 * folders of the same name get two names.
 *
 * - A folder of the user's disk ([pick]), in Chromium's browsers: what the editor writes is in
 *   the user's file. The browser remembers the folder for the page, and asks the user again
 *   whether the page may use it, most often once a visit.
 * - A project in the browser's own storage ([create], [copyIn]), which every browser has and no
 *   other program sees: the sample, and a copy of a folder where the page cannot be given the
 *   folder itself. [download] is the way out of it.
 * - A public repository on a server ([openRepository]), only to be read.
 *
 * What is dropped onto the page ([takeDropped]) comes in the same two ways. A file that is in none
 * of the folders goes into one for such files, `/Dropped files`: a list of files of the disk, for
 * this visit, or the copies in the browser.
 */
internal class WebProjectFs(private val files: BrowserFiles = browserFiles(), private val web: BrowserWeb = browserWeb()) : ProjectFs {
    private class Folder(private val given: JsAny?, val inBrowser: Boolean, val repository: Repository? = null) {
        /** The browser's folder, which a repository does not have. */
        val handle: JsAny get() = given ?: throw BrowserFilesException("a repository from ${repository?.about?.server} is only to be read here")

        val onDisk: Boolean get() = !inBrowser && repository == null
    }

    // By their first and only part.
    private val folders = LinkedHashMap<String, Folder>()
    private var storage: JsAny? = null

    // The folder of the files that were dropped one by one, once there is one.
    private var dropped: String? = null

    /** The projects there are. */
    val projects: List<WebProject> get() = folders.map { (name, folder) -> WebProject("/$name", folder.inBrowser, folder.repository?.about) }

    /** Whether the user can hand over a folder of the disk; else [copyIn] takes a copy. */
    val opensDisk: Boolean get() = files.canPick()

    /** Why the browser keeps no projects for the page, or null where it does. */
    var noStorage: String? = null
        private set

    /** Finds the projects of earlier visits. To be called once, before anything else. */
    suspend fun load() {
        try {
            val place = files.storage().value()!!
            storage = place
            for (entry in elements(files.list(place, "").value()!!)) {
                if (isFolder(entry)) folders[nameOf(entry)] = Folder(handleIn(place, nameOf(entry)).await<JsAny>(), inBrowser = true)
            }
        } catch (failure: BrowserFilesException) {
            // Firefox in a private window, for one.
            noStorage = failure.message
        }
        try {
            for ((name, repository) in Repository.kept(web)) folders[name] = Folder(null, inBrowser = false, repository)
        } catch (failure: BrowserFilesException) {
            // As above; each is there again once it is opened by its address.
        }
        if (!opensDisk) return
        try {
            for (entry in elements(files.kept().value()!!)) folders[nameOf(entry)] = Folder(handleOf(entry), inBrowser = false)
        } catch (failure: BrowserFilesException) {
            // Then the folders of the last visit have to be chosen again.
        }
    }

    /** Whether the project at [root] opens without a question of the browser's, which only a click can bring up. */
    suspend fun isReady(root: String): Boolean {
        val folder = folders[root.removePrefix("/")] ?: return false
        return !folder.onDisk || files.permission(folder.handle, ask = false).text() == "granted"
    }

    /** Asks the user for a folder of the disk; the project's path, or null when none was chosen. */
    suspend fun pick(): String? {
        return addDisk(files.pick().value() ?: return null)
    }

    private suspend fun addDisk(handle: JsAny): String {
        for ((name, folder) in folders) {
            if (folder.onDisk && files.same(folder.handle, handle).flag()) return "/$name"
        }
        val name = freeName(nameOf(handle))
        folders[name] = Folder(handle, inBrowser = false)
        try {
            files.keep(name, handle).value()
        } catch (failure: BrowserFilesException) {
            // It opens all the same, and has to be chosen again at the next visit.
        }
        return "/$name"
    }

    /** Asks the user for a folder and copies it into the browser; [begins] is called once it was chosen. Null when none was. */
    suspend fun copyIn(begins: () -> Unit): String? {
        val chosen = files.pickCopy().value() ?: return null
        begins()
        return addCopy(nameOf(chosen), filesOf(chosen))
    }

    private suspend fun addCopy(wanted: String, copied: JsAny): String {
        val place = place()
        val name = freeName(wanted)
        try {
            files.writeCopy(place, name, copied).value()
        } catch (failure: BrowserFilesException) {
            withContext(NonCancellable) { runCatching { files.remove(place, name).value() } }
            throw BrowserFilesException("Cannot copy $wanted: ${failure.message}")
        }
        folders[name] = Folder(handleIn(place, name).await<JsAny>(), inBrowser = true)
        return "/$name"
    }

    /**
     * Fetches the public repository that [text] is the address of ([RepositoryAddress]) and has it as
     * a project: its path, or that of the file in it that the address means. One that is here
     * already is brought to the newest state, and opens as it is where there is no network.
     */
    suspend fun openRepository(text: String): OpenedRepository {
        val address = RepositoryAddress.parse(text) ?: throw BrowserFilesException("\"${text.trim()}\" is not the address of a repository. One looks like github.com/owner/name.")
        return openRepository(address)
    }

    /** As the other one, by an [address] that is known. */
    suspend fun openRepository(address: RepositoryAddress): OpenedRepository {
        val fetched = try {
            RepositoryServers(web).fetch(address) { isHere(it) }
        } catch (failure: NoAnswerException) {
            return keptRepository(address) ?: throw failure
        }
        val about = fetched.about
        var name = folders.entries.firstOrNull { it.value.repository?.about?.isSame(about) == true }?.key
        if (name == null || fetched.paths != null || fetched.archive != null) {
            val own = name ?: freeName(address.name + if (about.ref.isEmpty()) "" else " (${about.ref})")
            val repository = Repository(about, own, web)
            repository.fill(fetched)
            folders[own] = Folder(null, inBrowser = false, repository)
            name = own
        }
        return opened(name, fetched.inside, if (fetched.isCut) "The repository has too many files to list. Some are missing here." else null)
    }

    private suspend fun isHere(about: RepositoryAbout): Boolean =
        folders.values.any { it.repository != null && it.repository.about.isSame(about) && it.repository.about.commit == about.commit && it.repository.isWhole() }

    private suspend fun keptRepository(address: RepositoryAddress): OpenedRepository? {
        val (name, folder) = folders.entries.firstOrNull { it.value.repository?.about?.isMeantBy(address) == true } ?: return null
        val ref = folder.repository!!.about.ref
        return opened(name, address.refs().first { it.first == ref }.second)
    }

    // A folder is shown by the project it is in.
    private suspend fun opened(name: String, inside: String, note: String? = null): OpenedRepository {
        val kind = if (inside.isEmpty()) true else isFolder("/$name/$inside")
        return OpenedRepository(if (kind == false) "/$name/$inside" else "/$name", note ?: if (kind == null) "There is no $inside in $name." else null)
    }

    /** Has [takeDropped] know what is let go over the page from now on. */
    fun followDrops() = files.followDrops()

    /** Has [takeDropped] know the files of the disk that the installed page is opened with, and calls [arrived] for each time. */
    fun followLaunches(arrived: () -> Unit) = files.followLaunches(arrived)

    /**
     * The paths of what was let go over the page last, or what it was opened with: of the first folder, which is a project now,
     * or else of the files. [copies] is called where they are copied into the browser.
     */
    suspend fun takeDropped(copies: () -> Unit): List<String> {
        val all = elements(files.dropped().value()!!)
        val first = all.firstOrNull() ?: return emptyList()
        if (all.any { givenHandle(it) == null }) copies()
        if (isFolder(first)) return listOf(givenHandle(first)?.let { addDisk(it) } ?: addCopy(nameOf(first), filesOf(first)))
        return all.map { file -> givenHandle(file)?.let { fileOfDisk(it) } ?: copyOfFile(nameOf(file), filesOf(file)) }
    }

    /** The path of a file of the disk: in the project it belongs to, where that is known here. */
    private suspend fun fileOfDisk(handle: JsAny): String {
        for ((name, folder) in folders) {
            if (!folder.onDisk) continue
            val inside = files.within(folder.handle, handle).value() ?: continue
            if (!mayUse(folder)) continue
            return "/$name/${asText(inside)}"
        }
        val name = dropped?.takeIf { it in folders } ?: freeName(DROPPED).also {
            folders[it] = Folder(files.looseFiles(), inBrowser = false)
            dropped = it
        }
        return "/$name/${files.putLoose(folders.getValue(name).handle, handle).text()}"
    }

    // The browser asks only where the user has just done something in the page, which opening a file in the system is not.
    private suspend fun mayUse(folder: Folder): Boolean = try {
        files.permission(folder.handle, ask = true).text() == "granted"
    } catch (failure: BrowserFilesException) {
        false
    }

    private suspend fun copyOfFile(wanted: String, copied: JsAny): String {
        val place = place()
        // An earlier visit may have made it.
        val folder = listOf(dropped, DROPPED).firstOrNull { folders[it]?.inBrowser == true } ?: freeName(DROPPED)
        dropped = folder
        // Beside an older copy of its name, in which something may have been written since.
        val taken = if (folder in folders) elements(files.list(place, folder).value()!!).map(::nameOf) else emptyList()
        val base = PathText.name(wanted)
        val ending = base.lastIndexOf('.').takeIf { it > 0 } ?: base.length
        val name = generateSequence(1) { it + 1 }
            .map { if (it == 1) base else "${base.take(ending)} $it${base.drop(ending)}" }
            .first { free -> taken.none { it.equals(free, ignoreCase = true) } }
        files.writeCopy(place, folder, renamed(copied, name)).value()
        folders[folder] = Folder(handleIn(place, folder).await<JsAny>(), inBrowser = true)
        return "/$folder/$name"
    }

    /** Makes a project in the browser with the files [texts], by their paths in it. */
    suspend fun create(wanted: String, texts: Map<String, String>): String {
        val place = place()
        val name = freeName(wanted)
        for ((path, text) in texts) {
            files.makeFolder(place, "$name/${path.substringBeforeLast('/', "")}").value()
            files.write(place, "$name/$path", text).value()
        }
        folders[name] = Folder(handleIn(place, name).await<JsAny>(), inBrowser = true)
        return "/$name"
    }

    /** Has the browser download the project at [root] as a ZIP archive. */
    suspend fun download(root: String) {
        val (folder, path) = find(root)
        files.download(folder.handle, path, "${root.removePrefix("/")}.zip").value()
    }

    /**
     * Lets the project at [root] go: one in the browser is deleted, as is what was fetched of a
     * repository; a folder of the disk stays as it is and is no longer known here.
     */
    suspend fun drop(root: String) {
        val name = root.removePrefix("/")
        val folder = folders[name] ?: return
        when {
            folder.repository != null -> folder.repository.clear()
            folder.inBrowser -> files.remove(place(), name).value()
            else -> files.keep(name, null).value()
        }
        folders.remove(name)
    }

    private fun place(): JsAny = storage ?: throw BrowserFilesException(noStorage ?: "This browser keeps no files for the page")

    // Letter case is no difference on many a disk, and none to the eye.
    private fun freeName(wanted: String): String {
        val base = wanted.replace('/', '\u2215').ifEmpty { "project" }
        var name = base
        var next = 2
        while (folders.keys.any { it.equals(name, ignoreCase = true) }) name = "$base ${next++}"
        return name
    }

    /** The project that [path] is in, and the way from its folder. */
    private fun find(path: String): Pair<Folder, String> {
        val name = path.removePrefix("/").substringBefore('/')
        val folder = folders[name] ?: throw BrowserFilesException("it is not there", "NotFoundError")
        return folder to path.removePrefix("/$name").trim('/')
    }

    override suspend fun list(path: String): List<FsEntry> = saying("Cannot list", path) {
        if (path == "/") return@saying folders.keys.map { FsEntry(it, "/$it", isDirectory = true) }.sortedForListing()
        val (folder, inside) = find(path)
        if (folder.repository != null) {
            return@saying folder.repository.list(inside).map { (name, isFolder) -> FsEntry(name, PathText.child(path, name), isFolder) }.sortedForListing()
        }
        // Opening a project begins here, and it is what the user has just clicked.
        if (inside.isEmpty() && !folder.inBrowser && files.permission(folder.handle, ask = true).text() != "granted") {
            throw BrowserFilesException("the browser was not allowed to use this folder")
        }
        elements(files.list(folder.handle, inside).value()!!).map { FsEntry(nameOf(it), PathText.child(path, nameOf(it)), isFolder(it)) }.sortedForListing()
    }

    override suspend fun read(path: String): String = saying("Cannot read", path) {
        val (folder, inside) = find(path)
        folder.repository?.read(inside) ?: files.read(folder.handle, inside).text()
    }

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = saying("Cannot read", path) {
        val (folder, inside) = find(path)
        bytesOf(files.readBytes(folder.handle, inside, atMost).value() ?: throw BrowserFilesException(largerThan(atMost)))
    }

    override suspend fun write(path: String, text: String) = saying("Cannot write", path) {
        val (folder, inside) = find(path)
        files.write(folder.handle, inside, text).value()
        Unit
    }

    /** Known without a look at the disk for a project itself, since a look may bring up the browser's question. */
    override suspend fun isFolder(path: String): Boolean? {
        if (path == "/") return true
        return try {
            val (folder, inside) = find(path)
            if (inside.isNotEmpty() && folder.repository != null) return folder.repository.isFolder(inside)
            inside.isEmpty() || files.kind(folder.handle, inside).text() == "folder"
        } catch (failure: BrowserFilesException) {
            null
        }
    }

    override val managesFiles: Boolean get() = true

    override fun isReadOnly(path: String): Boolean = repositoryAt(path) != null

    override fun isNear(path: String): Boolean = repositoryAt(path)?.isHere(path.removePrefix("/").substringAfter('/', "")) ?: true

    private fun repositoryAt(path: String): Repository? = folders[path.removePrefix("/").substringBefore('/')]?.repository

    override suspend fun createFile(path: String) = saying("Cannot make", path) {
        mustBeFree(path)
        val (folder, inside) = find(path)
        files.makeFolder(folder.handle, inside.substringBeforeLast('/', "")).value()
        files.write(folder.handle, inside, "").value()
        Unit
    }

    override suspend fun createFolder(path: String) = saying("Cannot make", path) {
        mustBeFree(path)
        val (folder, inside) = find(path)
        files.makeFolder(folder.handle, inside).value()
        Unit
    }

    /**
     * A copy under the new name, and then the old one goes: the browsers know no other way that
     * they share, and none for a folder.
     */
    override suspend fun rename(from: String, to: String) = saying("Cannot rename", from) {
        val (folder, old) = find(from)
        val (target, new) = find(to)
        if (old.isEmpty() || new.isEmpty() || folder !== target) throw BrowserFilesException("it can only move inside its project")
        if (new.startsWith("$old/")) throw BrowserFilesException("it cannot move into itself")
        if (files.kind(folder.handle, old).text().isEmpty() || from == to) return@saying
        mustBeFree(to)
        withContext(NonCancellable) {
            // Where the disk ignores case, the new name is the old one's own: there by way of a third.
            if (old.equals(new, ignoreCase = true)) {
                val between = "$old.renamed"
                move(folder, old, between)
                move(folder, between, new)
            } else {
                move(folder, old, new)
            }
        }
    }

    private suspend fun move(folder: Folder, from: String, to: String) {
        try {
            files.copy(folder.handle, from, to).value()
        } catch (failure: BrowserFilesException) {
            // Half a copy is of no use, and all of it is still where it was.
            runCatching { files.remove(folder.handle, to).value() }
            throw failure
        }
        files.remove(folder.handle, from).value()
    }

    override suspend fun delete(path: String) = saying("Cannot delete", path) {
        val (folder, inside) = find(path)
        if (inside.isEmpty()) throw BrowserFilesException("it is the project itself")
        files.remove(folder.handle, inside).value()
        Unit
    }

    // By the folder's own list: a disk that ignores case finds "Main.kt" under "main.kt", too.
    private suspend fun mustBeFree(path: String) {
        val (folder, inside) = find(path)
        if (inside.isEmpty()) throw BrowserFilesException("it is already there")
        val there = try {
            elements(files.list(folder.handle, inside.substringBeforeLast('/', "")).value()!!)
        } catch (failure: BrowserFilesException) {
            // A folder that is missing is made on the way.
            if (failure.name == "NotFoundError") return else throw failure
        }
        if (there.any { nameOf(it) == PathText.name(path) }) throw BrowserFilesException("it is already there")
    }

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val (project, inside) = try {
            find(folder)
        } catch (failure: BrowserFilesException) {
            return null
        }
        if (project.repository != null) return null
        val watching = files.watch(project.handle, inside) { changed(PathText.child(folder, it)) } ?: return null
        return AutoCloseable { close(watching) }
    }

    private inline fun <T> saying(what: String, path: String, work: () -> T): T = try {
        work()
    } catch (failure: BrowserFilesException) {
        throw BrowserFilesException("$what $path: ${failure.message}", failure.name)
    }

    private companion object {
        const val DROPPED = "Dropped files"
    }
}

/** What the promise brought, or a [BrowserFilesException] that says what went wrong in the words the other programs' files use. */
internal suspend fun Promise<JsAny>.value(): JsAny? {
    val answer = await<JsAny>()
    val error = errorOf(answer) ?: return valueOf(answer)
    throw BrowserFilesException(
        when (error) {
            "NotFoundError" -> "it is not there"
            "NotAllowedError" -> "the browser was not allowed to use it"
            "SecurityError" -> "the browser does not let the page use files here"
            "NoModificationAllowedError" -> "another page or program is writing to it"
            "QuotaExceededError" -> "there is no room left for it"
            "TypeMismatchError" -> "there is a folder where a file should be, or a file where a folder should be"
            else -> messageOf(answer)
        },
        error,
    )
}

internal suspend fun Promise<JsAny>.text(): String = asText(value()!!)

internal suspend fun Promise<JsAny>.flag(): Boolean = asFlag(value()!!)

internal fun elements(list: JsAny): List<JsAny> = List(count(list)) { element(list, it) }

private fun errorOf(answer: JsAny): String? = js("answer.error || null")

private fun messageOf(answer: JsAny): String = js("answer.message")

private fun valueOf(answer: JsAny): JsAny? = js("answer.value")

internal fun asText(value: JsAny): String = js("value")

private fun asFlag(value: JsAny): Boolean = js("value")

// Four bytes at a time: each look into the browser's memory is a call out of the program.
private fun bytesOf(view: JsAny): ByteArray {
    val bytes = ByteArray(length(view))
    var at = 0
    while (at + 4 <= bytes.size) {
        val four = fourBytes(view, at)
        for (i in 0..3) bytes[at + i] = (four ushr 8 * i).toByte()
        at += 4
    }
    while (at < bytes.size) bytes[at] = oneByte(view, at++).toByte()
    return bytes
}

private fun length(view: JsAny): Int = js("view.byteLength")

private fun fourBytes(view: JsAny, at: Int): Int = js("view.getInt32(at, true)")

private fun oneByte(view: JsAny, at: Int): Int = js("view.getInt8(at)")

private fun count(list: JsAny): Int = js("list.length")

private fun element(list: JsAny, index: Int): JsAny = js("list[index]")

private fun nameOf(entry: JsAny): String = js("entry.name")

private fun isFolder(entry: JsAny): Boolean = js("entry.folder")

private fun handleOf(entry: JsAny): JsAny = js("entry.handle")

private fun filesOf(chosen: JsAny): JsAny = js("chosen.files")

private fun givenHandle(dropped: JsAny): JsAny? = js("dropped.handle || null")

/** The one file of [copied] under another [name]. */
private fun renamed(copied: JsAny, name: String): JsAny = js("[{ path: name, file: copied[0].file }]")

private fun handleIn(folder: JsAny, name: String): Promise<JsAny> = js("folder.getDirectoryHandle(name)")

private fun close(watching: JsAny) { js("watching.close()") }
