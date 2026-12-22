package dev.kpui.editor.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.AccessDeniedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** [ProjectFs] on the desktop's file system, through `java.nio`; paths are the system's own. */
object NioProjectFs : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        saying("Cannot list", path) {
            Files.list(Paths.get(path)).use { entries ->
                entries.map { FsEntry(it.name, it.toString(), it.isDirectory()) }.toList()
            }.sortedForListing()
        }
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) { saying("Cannot read", path) { Path.of(path).readText() } }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) { saying("Cannot write", path) { Path.of(path).writeText(text) } }
    }

    override suspend fun isFolder(path: String): Boolean? = withContext(Dispatchers.IO) {
        try {
            val file = Path.of(path)
            if (Files.isDirectory(file)) true else if (Files.exists(file)) false else null
        } catch (failure: InvalidPathException) {
            null
        }
    }

    // java.nio's file system exceptions carry only the path as their message: "/root" in place
    // of the tree says nothing. They are thrown again with what was tried and why it failed.
    private inline fun <T> saying(what: String, path: String, work: () -> T): T = try {
        work()
    } catch (failure: FileSystemException) {
        val why = when (failure) {
            is AccessDeniedException -> "permission denied"
            is NoSuchFileException -> "it is not there"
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

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val dir = Path.of(folder)
        val key = try {
            dir.register(service, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
        } catch (failure: Exception) {
            return null
        }
        val list = listeners.computeIfAbsent(key) { java.util.concurrent.CopyOnWriteArrayList() }
        list.add(changed)
        return AutoCloseable {
            list.remove(changed)
            // The same key is shared by every watcher of the folder; it goes with the last.
            if (list.isEmpty()) {
                listeners.remove(key)
                key.cancel()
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
                val name = event.context() as? Path ?: continue
                val path = dir.resolve(name).toString()
                listeners[key]?.forEach { it(path) }
            }
            key.reset()
        }
    }
}
