package dev.kpui.editor.model

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * [ProjectFs] on the desktop's file system, through `java.nio`. It takes paths as the system writes
 * them and gives them with slashes, on Windows too: the editor compares and cuts paths as text, and
 * Git and the language servers write them so.
 */
object NioProjectFs : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        saying("Cannot list", path) {
            Files.list(Paths.get(path)).use { entries ->
                entries.map { entry -> entry.isDirectory().let { FsEntry(entry.name, entry.invariantSeparatorsPathString, it, isLink = it && Files.isSymbolicLink(entry)) } }.toList()
            }.sortedForListing()
        }
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) { saying("Cannot read", path) { Path.of(path).readText() } }

    override suspend fun readRope(path: String): FileText = withContext(Dispatchers.IO) {
        saying("Cannot read", path) {
            FileChannel.open(Path.of(path)).use { file ->
                val size = file.size()
                if (size < FileText.LARGE) return@use null
                FileText.readInParts(size) { at, bytes, count ->
                    val into = ByteBuffer.wrap(bytes, 0, count)
                    while (into.hasRemaining()) if (file.read(into, at + into.position()) < 0) break
                    into.position()
                }
            }
        }
    } ?: FileText(read(path))

    override suspend fun readIfText(path: String): String? = withContext(Dispatchers.IO) {
        saying("Cannot read", path) { Files.newInputStream(Path.of(path)).use { it.readIfText() } }
    }

    override suspend fun readIfHas(path: String, wanted: ByteScan): String? = withContext(Dispatchers.IO) {
        saying("Cannot read", path) { Files.newInputStream(Path.of(path)).use { it.readIfHas(wanted) } }
    }

    override val readsOn: CoroutineContext get() = Dispatchers.IO

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = withContext(Dispatchers.IO) {
        saying("Cannot read", path) {
            // One byte more than allowed says that there is more, however the file grows meanwhile.
            val bytes = Files.newInputStream(Path.of(path)).use { it.readNBytes(atMost + 1) }
            if (bytes.size > atMost) throw IOException("Cannot read $path: ${largerThan(atMost)}")
            bytes
        }
    }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) {
            saying("Cannot write", path) {
                val file = Path.of(path)
                val bytes = ByteBuffer.wrap(text.encodeToByteArray())
                if (!replace(file) { while (bytes.hasRemaining()) it.write(bytes) }) file.writeText(text)
            }
        }
    }

    /**
     * Puts a new file with what [fill] writes in the place of [file], which has its old text until
     * then and keeps it where [fill] fails. Returns `false`, with nothing changed, where the new
     * file would not be the old one with another text: for a link, a file with several names, one
     * of another user or group, and where the disk has no such marks. Those are written in place.
     */
    internal fun replace(file: Path, fill: (FileChannel) -> Unit): Boolean {
        val folder = file.toAbsolutePath().parent ?: return false
        val old = marksOf(file) ?: return false
        // A file that may not be written is refused, though its folder would let another take its place.
        if (!old.isPlain || old.names != 1 || !Files.isWritable(file)) return false
        val beside = try {
            // Nobody else may read it until it has the old one's rights.
            Files.createTempFile(folder, WrittenBeside.START, WrittenBeside.END)
        } catch (refused: AccessDeniedException) {
            return false
        }
        var isMoved = false
        try {
            val new = marksOf(beside)
            if (new == null || new.owner != old.owner || new.group != old.group) return false
            FileChannel.open(beside, StandardOpenOption.WRITE).use {
                fill(it)
                Files.setAttribute(beside, "unix:mode", old.rights)
                // On the disk before the name is: after a crash the name would stand for an empty file.
                it.force(true)
            }
            isMoved = try {
                Files.move(beside, file, StandardCopyOption.ATOMIC_MOVE)
                true
            } catch (refused: FileSystemException) {
                // A file that something is mounted on keeps its place.
                false
            }
        } finally {
            if (!isMoved) runCatching { Files.deleteIfExists(beside) }
        }
        return isMoved
    }

    private class Marks(val isPlain: Boolean, val rights: Int, val names: Int, val owner: Any?, val group: Any?)

    // Of what is at path itself, a link as one; null where nothing is, and on Windows, which has no such marks.
    private fun marksOf(path: Path): Marks? = try {
        val all = Files.readAttributes(path, "unix:mode,nlink,uid,gid", LinkOption.NOFOLLOW_LINKS)
        val mode = all["mode"] as Int
        Marks(mode and FILE_KIND == PLAIN_FILE, mode and FILE_RIGHTS, all["nlink"] as Int, all["uid"], all["gid"])
    } catch (unknown: UnsupportedOperationException) {
        null
    } catch (gone: NoSuchFileException) {
        null
    }

    // The parts of a file's mode, as stat(2) has them.
    private const val FILE_KIND = 0xf000
    private const val PLAIN_FILE = 0x8000
    private const val FILE_RIGHTS = 0xfff

    override val managesFiles: Boolean get() = true

    // GNOME's `gio trash` puts things where the file manager's trash shows them; without it
    // (another desktop, a server) delete removes for good, and the editor's question says so.
    // Tests set it to null, so that nothing of theirs lands in someone's trash.
    internal var gio: String? = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
        .map { File(it, "gio") }.firstOrNull { it.canExecute() }?.path

    override val deletesToTrash: Boolean get() = gio != null

    override suspend fun createFile(path: String) {
        withContext(Dispatchers.IO) {
            saying("Cannot make", path) {
                val file = Path.of(path)
                file.parent?.let { Files.createDirectories(it) }
                Files.createFile(file)
            }
        }
    }

    override suspend fun createFolder(path: String) {
        withContext(Dispatchers.IO) {
            saying("Cannot make", path) {
                val folder = Path.of(path)
                if (Files.exists(folder)) throw FileAlreadyExistsException(path)
                Files.createDirectories(folder)
            }
        }
    }

    override suspend fun rename(from: String, to: String) {
        withContext(Dispatchers.IO) {
            saying("Cannot rename", from) {
                val target = Path.of(to)
                // Files.move replaces an empty folder silently on some systems; nothing is replaced here.
                // The same name in other letters is no other file where the disk ignores case.
                val sameName = from.equals(to, ignoreCase = true) && Files.exists(target) && Files.isSameFile(Path.of(from), target)
                if (!sameName && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw FileAlreadyExistsException(to)
                Files.move(Path.of(from), target)
            }
        }
    }

    override suspend fun delete(path: String) {
        withContext(Dispatchers.IO) {
            saying("Cannot delete", path) {
                val file = Path.of(path)
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) throw NoSuchFileException(path)
                val trash = gio
                if (trash != null) {
                    val process = ProcessBuilder(trash, "trash", "--", path).redirectErrorStream(true).start()
                    val said = process.inputStream.bufferedReader().readText().trim()
                    if (process.waitFor() != 0) throw IOException("Cannot move $path to the trash: ${said.ifEmpty { "gio failed" }}")
                } else {
                    // Deepest first; a link is removed, not what it points to.
                    Files.walk(file).use { all -> all.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
                }
            }
        }
    }

    override suspend fun isFolder(path: String): Boolean? = withContext(Dispatchers.IO) {
        try {
            val file = Path.of(path)
            if (Files.isDirectory(file)) true else if (Files.exists(file)) false else null
        } catch (failure: InvalidPathException) {
            null
        }
    }

    override fun leadsOut(folder: String, path: String): Boolean = try {
        !real(Path.of(path)).startsWith(real(Path.of(folder)))
    } catch (failure: IOException) {
        true
    } catch (failure: InvalidPathException) {
        true
    }

    // Where [path] is once every link in it is followed. Of what is not there yet that is known for the
    // folders before it; a link to nothing is there, and fails, since writing to it makes a file at its end.
    private fun real(path: Path): Path {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return path.toRealPath()
        return real(path.parent ?: return path).resolve(path.fileName)
    }

    // java.nio's file system exceptions carry only the path as their message: "/root" in place
    // of the tree says nothing. They are thrown again with what was tried and why it failed.
    private inline fun <T> saying(what: String, path: String, work: () -> T): T = try {
        work()
    } catch (failure: FileSystemException) {
        val why = when (failure) {
            is AccessDeniedException -> "permission denied"
            is NoSuchFileException -> "it is not there"
            is FileAlreadyExistsException -> "it is already there"
            is NotDirectoryException -> "it is not a folder"
            else -> failure.reason ?: failure::class.simpleName
        }
        throw IOException("$what $path: $why", failure)
    } catch (failure: UncheckedIOException) {
        // Files.list reports what goes wrong while it reads through its stream this way.
        throw IOException("$what $path: ${failure.cause?.message ?: failure.message}", failure)
    }

    // One watch service and one thread for every folder watched: a project has hundreds.
    private val listeners = ConcurrentHashMap<WatchKey, MutableList<(String) -> Unit>>()
    private val service: WatchService by lazy {
        FileSystems.getDefault().newWatchService().also { service ->
            Thread({ deliver(service) }, "kpui-editor-watch").apply { isDaemon = true }.start()
        }
    }

    override val watchesProjects: Boolean get() = true

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val dir = Path.of(folder)
        val key = try {
            dir.register(service, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
        } catch (failure: Exception) {
            return null
        }
        val list = listeners.computeIfAbsent(key) { java.util.concurrent.CopyOnWriteArrayList() }
        val told: (String) -> Unit = { path -> if (!WrittenBeside.has(path)) changed(path) }
        list.add(told)
        return AutoCloseable {
            list.remove(told)
            // The same key is shared by every watcher of the folder; it goes with the last.
            if (list.isEmpty()) {
                listeners.remove(key)
                key.cancel()
            }
        }
    }

    /** Through the `git` on the `PATH`. */
    override val git: Git = gitWith(emptyMap())

    /** [git] with more in its environment, for tests that have settings of their own for the user. */
    internal fun gitWith(environment: Map<String, String>): Git = GitProgram(
        remove = { path -> withContext(Dispatchers.IO) { Files.deleteIfExists(Path.of(path)) } },
        read = { path -> if (isFolder(path) == false) read(path) else null },
    ) { call ->
        withContext(Dispatchers.IO) {
            try {
                val builder = ProcessBuilder(listOf("git") + ProcessArguments.of(call.arguments))
                if (call.complaints) builder.redirectErrorStream(true) else builder.redirectError(ProcessBuilder.Redirect.DISCARD)
                builder.environment() += environment + call.environment
                val process = builder.start()
                // What reads something says nothing before it has all of it.
                process.outputStream.use { input -> call.input?.let { input.write(it.encodeToByteArray()) } }
                val printed = process.inputStream.readBytes()
                GitAnswer(process.waitFor() == 0, printed)
            } catch (failure: IOException) {
                // Not installed.
                null
            }
        }
    }

    private fun deliver(service: WatchService) {
        while (true) {
            val key = try {
                service.take()
            } catch (closed: ClosedWatchServiceException) {
                return
            } catch (interrupted: InterruptedException) {
                return
            }
            val dir = key.watchable() as Path
            for (event in key.pollEvents()) {
                val name = event.context() as? Path
                // More at once than are kept, as when another branch is checked out: any of the
                // folder's files may be among them.
                val paths = if (name != null) listOf(dir.resolve(name)) else runCatching { Files.list(dir).use { it.toList() } }.getOrDefault(emptyList())
                for (path in paths) listeners[key]?.forEach { it(path.invariantSeparatorsPathString) }
            }
            key.reset()
        }
    }
}
