package dev.kpui.editor.model.remote

import dev.kpui.editor.model.BINARY_START
import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitAnswer
import dev.kpui.editor.model.GitCall
import dev.kpui.editor.model.GitProgram
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.largerThan
import dev.kpui.editor.model.looksBinary
import dev.kpui.editor.model.sortedForListing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException

/**
 * The files of a machine that is reached over SSH, through its SFTP ([Sftp]): nothing of the
 * editor's runs there. Paths are that machine's own, with `/` between their parts.
 *
 * [connect] opens the connection, when the first file is asked for and again after one was
 * lost (a laptop that slept): what was asked then is asked once more. [runsGit] runs `git`
 * on the other machine, where there is a way to; without one the project shows no Git.
 * Folders are watched by listing them every few seconds, in [scope], since SFTP tells nothing
 * by itself; a save is written into the file that is there, which keeps whose it is and who may
 * read it.
 */
class SshFs(
    private val scope: CoroutineScope,
    runsGit: (suspend (GitCall) -> GitAnswer?)? = null,
    private val connect: suspend () -> Sftp,
) : ProjectFs, AutoCloseable {
    private val connecting = Mutex()
    private val watching: Job = SupervisorJob(scope.coroutineContext[Job])

    @Volatile
    private var sftp: Sftp? = null

    @Volatile
    private var closed = false

    private suspend fun connected(): Sftp = connecting.withLock {
        if (closed) throw RemoteException("The connection was closed")
        sftp?.takeIf { it.isOpen } ?: connect().also { sftp = it }
    }

    // Does [work] over the connection, and once more over a new one where the first one went away meanwhile.
    private suspend fun <T> on(work: suspend (Sftp) -> T): T {
        val first = connected()
        try {
            return work(first)
        } catch (failure: RemoteException) {
            if (first.isOpen || closed) throw failure
        }
        return work(connected())
    }

    override suspend fun list(path: String): List<FsEntry> = on { sftp ->
        sftp.list(path).map { entry ->
            val at = child(path, entry.name)
            // Where a link leads only the server knows.
            val folder = if (entry.attributes.isLink) sftp.attributes(at)?.isFolder == true else entry.attributes.isFolder
            FsEntry(entry.name, at, folder, isLink = folder && entry.attributes.isLink)
        }.sortedForListing()
    }

    override suspend fun read(path: String): String = on { it.read(path) }!!.decodeToString()

    override suspend fun readIfText(path: String): String? =
        on { it.read(path) { first -> (0 until minOf(first.size, BINARY_START)).any { at -> first[at] == 0.toByte() } } }?.decodeToString()?.takeUnless(::looksBinary)

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = on { it.read(path, atMost.toLong(), { largerThan(atMost) }) }!!

    override suspend fun write(path: String, text: String) {
        val bytes = text.encodeToByteArray()
        on { it.write(path, bytes) }
    }

    override val managesFiles: Boolean get() = true

    override suspend fun createFile(path: String) = on { sftp ->
        makeFolders(sftp, parent(path))
        sftp.write(path, ByteArray(0), new = true)
    }

    override suspend fun createFolder(path: String) = on { sftp ->
        if (sftp.attributes(path, link = true) != null) throw RemoteException("Cannot make $path: there is something of that name")
        makeFolders(sftp, parent(path))
        sftp.makeFolder(path)
    }

    // Makes [folder] and those above it that are missing.
    private suspend fun makeFolders(sftp: Sftp, folder: String?) {
        if (folder == null || sftp.attributes(folder) != null) return
        makeFolders(sftp, parent(folder))
        sftp.makeFolder(folder)
    }

    override suspend fun rename(from: String, to: String) = on { sftp ->
        if (sftp.attributes(to, link = true) != null) throw RemoteException("Cannot rename $from: there is a $to already")
        sftp.rename(from, to)
    }

    override suspend fun delete(path: String) = on { sftp ->
        val what = sftp.attributes(path, link = true) ?: throw RemoteException("Cannot delete $path: there is nothing of that name")
        remove(sftp, path, what)
    }

    // A link to a folder is removed, not what it leads to.
    private suspend fun remove(sftp: Sftp, path: String, what: Sftp.Attributes) {
        if (!what.isFolder) return sftp.remove(path)
        // Several at a time: each one is a way to the server and back.
        for (some in sftp.list(path).chunked(TOGETHER)) {
            coroutineScope { some.map { entry -> async { remove(sftp, child(path, entry.name), entry.attributes) } }.awaitAll() }
        }
        sftp.removeFolder(path)
    }

    override suspend fun isFolder(path: String): Boolean? = try {
        on { it.attributes(path) }?.isFolder
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    /** [path] as the server has it: absolute, from the folder the user arrives in where it does not start with `/`; `.` is that folder. */
    suspend fun realPath(path: String): String = on { it.realPath(path) }

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable {
        val job = scope.launch(watching) {
            var before = look(folder)
            while (isActive) {
                delay(LOOKS_EVERY)
                val now = look(folder) ?: continue
                val was = before
                before = now
                if (was == null) continue
                for ((name, state) in now) if (was[name] != state) changed(child(folder, name))
                for (name in was.keys) if (name !in now) changed(child(folder, name))
            }
        }
        return AutoCloseable { job.cancel() }
    }

    // What is in a folder and when each was written, or `null` where nobody can say now. A lost
    // connection is not opened again for this: that is for when the user does something.
    private suspend fun look(folder: String): Map<String, String>? {
        val open = sftp?.takeIf { it.isOpen } ?: return null
        return try {
            open.list(folder).associate { it.name to "${it.attributes.modified} ${it.attributes.size} ${it.attributes.mode}" }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }

    override val git: Git? = runsGit?.let { run ->
        GitProgram(
            remove = { path -> on { sftp -> if (sftp.attributes(path, link = true) != null) sftp.remove(path) } },
            read = { path -> if (isFolder(path) == false) read(path) else null },
            run = run,
        )
    }

    /** Ends the connection and the watching; what is asked afterwards fails. */
    override fun close() {
        closed = true
        watching.cancel()
        sftp?.close()
    }

    companion object {
        /** How often a watched folder is listed, in milliseconds. */
        const val LOOKS_EVERY: Long = 2_000

        private const val TOGETHER = 16

        /** The path of [name] in [folder]. */
        fun child(folder: String, name: String): String = if (folder.endsWith('/')) folder + name else "$folder/$name"

        /** The folder that [path] is in; `null` for the topmost one. */
        fun parent(path: String): String? {
            val trimmed = path.trimEnd('/')
            if (trimmed.isEmpty()) return null
            val slash = trimmed.lastIndexOf('/')
            return when {
                slash < 0 -> null
                slash == 0 -> "/"
                else -> trimmed.substring(0, slash)
            }
        }
    }
}
