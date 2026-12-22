package dev.kpui.editor.model

import kotlin.concurrent.AtomicReference
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.linux.IN_CLOEXEC
import platform.linux.IN_CLOSE_WRITE
import platform.linux.IN_CREATE
import platform.linux.IN_DELETE
import platform.linux.IN_MOVED_FROM
import platform.linux.IN_MOVED_TO
import platform.linux.inotify_add_watch
import platform.linux.inotify_init1
import platform.linux.inotify_rm_watch
import platform.posix.DT_DIR
import platform.posix.DT_REG
import platform.posix.EINTR
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.stat
import platform.posix.strerror

/**
 * [ProjectFs] on Linux's file system for the native editor (roadmap E4), through POSIX calls;
 * paths are the system's own, as with the JVM's `NioProjectFs`. Folders are watched with
 * inotify, all of them through one descriptor read on one thread.
 */
@OptIn(ExperimentalForeignApi::class)
object PosixProjectFs : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val dir = opendir(path) ?: fail("Cannot list", path)
        val entries = ArrayList<FsEntry>()
        try {
            while (true) {
                val entry = readdir(dir)?.pointed ?: break
                val name = entry.d_name.toKString()
                if (name == "." || name == "..") continue
                val child = if (path.endsWith('/')) path + name else "$path/$name"
                // The entry's type saves a stat for each, except for links, which count as what they point to.
                val type = entry.d_type.toInt()
                val folder = when (type) {
                    DT_DIR -> true
                    DT_REG -> false
                    else -> isDirectory(child)
                }
                entries.add(FsEntry(name, child, folder))
            }
        } finally {
            closedir(dir)
        }
        entries.sortedForListing()
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) {
        val fd = platform.posix.open(path, O_RDONLY or O_CLOEXEC)
        if (fd < 0) fail("Cannot read", path)
        try {
            var bytes = ByteArray(64 * 1024)
            var size = 0
            while (true) {
                if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
                val count = bytes.usePinned { platform.posix.read(fd, it.addressOf(size), (bytes.size - size).convert()) }
                if (count < 0L) {
                    if (errno == EINTR) continue
                    fail("Cannot read", path)
                }
                if (count == 0L) break
                size += count.toInt()
            }
            bytes.decodeToString(0, size)
        } finally {
            close(fd)
        }
    }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) {
            val bytes = text.encodeToByteArray()
            val fd = platform.posix.open(path, O_WRONLY or O_CREAT or O_TRUNC or O_CLOEXEC, 438u /* 0666, less the umask */)
            if (fd < 0) fail("Cannot write", path)
            try {
                var written = 0
                while (written < bytes.size) {
                    val count = bytes.usePinned { platform.posix.write(fd, it.addressOf(written), (bytes.size - written).convert()) }
                    if (count < 0L) {
                        if (errno == EINTR) continue
                        fail("Cannot write", path)
                    }
                    written += count.toInt()
                }
            } finally {
                close(fd)
            }
        }
    }

    override suspend fun isFolder(path: String): Boolean? = withContext(Dispatchers.IO) {
        memScoped {
            val info = alloc<stat>()
            if (stat(path, info.ptr) != 0) null else (info.st_mode.toInt() and S_IFMT) == S_IFDIR
        }
    }

    // Watched folders by inotify's watch descriptor; replaced as a whole, so the reading thread
    // and the UI thread never see one half changed.
    private class Watch(val folder: String, val listeners: List<(String) -> Unit>)
    private val watches = AtomicReference<Map<Int, Watch>>(emptyMap())
    private val events: Int by lazy {
        val fd = inotify_init1(IN_CLOEXEC)
        if (fd >= 0) CoroutineScope(Dispatchers.IO).launch { deliver(fd) }
        fd
    }

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val fd = events
        if (fd < 0) return null
        // The same folder gives the same descriptor; its watchers share it, as NioProjectFs's share a key.
        val wd = inotify_add_watch(fd, folder, (IN_CREATE or IN_DELETE or IN_CLOSE_WRITE or IN_MOVED_TO or IN_MOVED_FROM).convert())
        if (wd < 0) return null
        update { it + (wd to Watch(folder, (it[wd]?.listeners ?: emptyList()) + changed)) }
        return AutoCloseable {
            var last = false
            update { all ->
                val left = all[wd]?.listeners.orEmpty() - changed
                last = left.isEmpty()
                if (last) all - wd else all + (wd to Watch(folder, left))
            }
            if (last) inotify_rm_watch(fd, wd)
        }
    }

    private inline fun update(change: (Map<Int, Watch>) -> Map<Int, Watch>) {
        while (true) {
            val old = watches.value
            if (watches.compareAndSet(old, change(old))) return
        }
    }

    // Reads inotify's events for good: each is a watch descriptor, a mask, a cookie and the
    // length of the name after them, all four of 32 bits in the machine's order.
    private fun deliver(fd: Int) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = buffer.usePinned { platform.posix.read(fd, it.addressOf(0), buffer.size.convert()) }
            if (count < 0L && errno == EINTR) continue
            if (count <= 0L) return
            var at = 0
            while (at + 16 <= count) {
                val wd = buffer.int(at)
                val length = buffer.int(at + 12)
                var end = at + 16
                while (end < at + 16 + length && buffer[end] != 0.toByte()) end++
                val name = buffer.decodeToString(at + 16, end)
                at += 16 + length
                val watch = watches.value[wd] ?: continue
                if (name.isEmpty()) continue
                val path = if (watch.folder.endsWith('/')) watch.folder + name else "${watch.folder}/$name"
                for (listener in watch.listeners) listener(path)
            }
        }
    }

    // inotify writes in the machine's byte order, which is little-endian on x86-64 and ARM64 Linux.
    private fun ByteArray.int(at: Int): Int =
        (this[at].toInt() and 0xff) or ((this[at + 1].toInt() and 0xff) shl 8) or
            ((this[at + 2].toInt() and 0xff) shl 16) or ((this[at + 3].toInt() and 0xff) shl 24)

    private fun isDirectory(path: String): Boolean = memScoped {
        val info = alloc<stat>()
        stat(path, info.ptr) == 0 && (info.st_mode.toInt() and S_IFMT) == S_IFDIR
    }

    private fun fail(what: String, path: String): Nothing =
        throw IllegalStateException("$what $path: ${strerror(errno)?.toKString() ?: "error $errno"}")
}
