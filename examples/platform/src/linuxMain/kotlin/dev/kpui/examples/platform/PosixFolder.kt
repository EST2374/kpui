package dev.kpui.examples.platform

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.linux.statvfs
import platform.posix.EINTR
import platform.posix.F_OK
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.S_IFDIR
import platform.posix.S_IFLNK
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.X_OK
import platform.posix.access
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.free
import platform.posix.fstat
import platform.posix.ftruncate
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.open
import platform.posix.opendir
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.read
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.remove
import platform.posix.rename as posixRename
import platform.posix.stat
import platform.posix.strerror
import platform.posix.timeval
import platform.posix.utimes
import platform.posix.write

/** [Folder], and [Disk], over the system's files; [root] is the folder's path. */
class PosixFolder(root: String) : Disk {
    private val root = root.trimEnd('/')

    private fun at(path: String) = if (path.isEmpty()) root.ifEmpty { "/" } else "$root/$path"

    override fun list(path: String): List<FolderEntry>? {
        // One that may be listed and not entered names files of which nothing else can be known.
        if (access(at(path), X_OK) != 0) return null
        // One that has gone since it was named is left out.
        return names(path)?.mapNotNull { entry(at(if (path.isEmpty()) it else "$path/$it"), it) }
    }

    override fun names(path: String): List<String>? {
        val dir = opendir(at(path)) ?: return null
        try {
            val names = ArrayList<String>()
            while (true) {
                val name = readdir(dir)?.pointed?.d_name?.toKString() ?: return names
                if (name != "." && name != "..") names += name
            }
        } finally {
            closedir(dir)
        }
    }

    override fun entry(path: String): FolderEntry? = entry(at(path), path.substringAfterLast('/'))

    private fun entry(path: String, name: String): FolderEntry? = memScoped {
        val info = alloc<stat>()
        if (stat(path, info.ptr) != 0) return null
        val kind = info.st_mode.toInt() and S_IFMT
        if (kind != S_IFDIR && kind != S_IFREG) return null
        FolderEntry(
            name,
            isFolder = kind == S_IFDIR,
            modified = info.st_mtim.tv_sec * 1000 + info.st_mtim.tv_nsec / 1_000_000,
            size = if (kind == S_IFDIR) 0 else info.st_size,
        )
    }

    override fun exists(path: String): Boolean = access(at(path), F_OK) == 0

    override fun isLink(path: String): Boolean = memScoped {
        val info = alloc<stat>()
        lstat(at(path), info.ptr) == 0 && info.st_mode.toInt() and S_IFMT == S_IFLNK
    }

    override fun real(path: String): String? {
        val found = realpath(at(path), null) ?: return null
        return found.toKString().also { free(found) }
    }

    override fun makeFolder(path: String): Boolean = mkdir(at(path), 0x1FFu) == 0 // rwxrwxrwx, less the umask

    override fun rename(from: String, to: String): Boolean = posixRename(at(from), at(to)) == 0

    override val total: Long? get() = disk("") { it.f_blocks.toLong() * it.f_frsize.toLong() }

    // What is kept for root is not for this program.
    override fun free(path: String): Long? = disk(path) { it.f_bavail.toLong() * it.f_frsize.toLong() }

    private fun disk(path: String, said: (statvfs) -> Long): Long? = memScoped {
        val info = alloc<statvfs>()
        if (statvfs(at(path), info.ptr) == 0) said(info) else null
    }

    override fun create(path: String): NewFile {
        val file = open(at(path), O_RDWR or O_CREAT or O_EXCL or O_CLOEXEC, 0x1B6) // rw-rw-rw-, less the user's umask
        if (file < 0) throw failure("open", path)
        return PosixNewFile(file, path)
    }

    private inner class PosixNewFile(private val file: Int, private val path: String) : NewFile {
        private var open = true

        override fun write(at: Long, bytes: ByteArray, length: Int) {
            require(length in 0..bytes.size) { "$length bytes of ${bytes.size}" }
            var done = 0
            while (done < length) {
                val count = bytes.usePinned { pwrite(file, it.addressOf(done), (length - done).convert(), at + done) }
                if (count >= 0) done += count.toInt() else if (errno != EINTR) throw failure("write", path)
            }
        }

        override fun resize(size: Long) {
            if (ftruncate(file, size) != 0) throw failure("ftruncate", path)
        }

        override fun close() {
            if (!open) return
            open = false
            if (close(file) != 0 && errno != EINTR) throw failure("close", path)
        }
    }

    override fun copy(from: String, to: String, step: () -> Unit) {
        val source = open(from)
        try {
            val target = create(to)
            try {
                val piece = ByteArray(COPIED)
                var at = 0L
                while (true) {
                    step()
                    val count = source.read(at, piece)
                    if (count == 0) break
                    target.write(at, piece, count)
                    at += count
                }
            } finally {
                target.close()
            }
        } finally {
            source.close()
        }
    }

    override fun read(path: String): ByteArray {
        val file = open(at(path), O_RDONLY or O_CLOEXEC)
        if (file < 0) throw failure("open", path)
        try {
            // Read to its end and not by its size: some files have none, and one may grow meanwhile.
            val parts = ArrayList<ByteArray>()
            var size = 0
            while (true) {
                val part = ByteArray(PART)
                val count = part.usePinned { read(file, it.addressOf(0), PART.convert()) }
                if (count < 0) {
                    if (errno == EINTR) continue
                    throw failure("read", path)
                }
                if (count == 0L) break
                parts += if (count.toInt() == PART) part else part.copyOf(count.toInt())
                size += count.toInt()
            }
            val all = ByteArray(size)
            var from = 0
            for (part in parts) {
                part.copyInto(all, from)
                from += part.size
            }
            return all
        } finally {
            close(file)
        }
    }

    override fun open(path: String): OpenFile {
        val file = open(at(path), O_RDONLY or O_CLOEXEC)
        if (file < 0) throw failure("open", path)
        return PosixFile(file, path)
    }

    // The kernel reads at a place without a position of the file's own, so threads do not wait for each other.
    private inner class PosixFile(private val file: Int, private val path: String) : OpenFile {
        override val size: Long get() = memScoped {
            val info = alloc<stat>()
            if (fstat(file, info.ptr) != 0) throw failure("stat", path)
            info.st_size
        }

        override fun read(at: Long, into: ByteArray, length: Int): Int {
            require(length in 0..into.size) { "$length bytes into ${into.size}" }
            var done = 0
            while (done < length) {
                val count = into.usePinned { pread(file, it.addressOf(done), (length - done).convert(), at + done) }
                if (count < 0) {
                    if (errno == EINTR) continue
                    throw failure("read", path)
                }
                if (count == 0L) break
                done += count.toInt()
            }
            return done
        }

        override fun close() {
            close(file)
        }
    }

    override fun write(path: String, bytes: ByteArray, modified: Long?) {
        val temp = besides(path)
        makeFolders(at(temp))
        try {
            writeAll(temp, bytes)
            if (modified != null) mark(temp, modified)
            if (posixRename(at(temp), at(path)) != 0) throw failure("rename", path)
        } catch (e: IOException) {
            remove(at(temp))
            throw e
        }
    }

    private fun writeAll(path: String, bytes: ByteArray) {
        val file = open(at(path), O_WRONLY or O_CREAT or O_TRUNC or O_CLOEXEC, 0x1B6) // rw-rw-rw-, less the user's umask
        if (file < 0) throw failure("open", path)
        var closed = false
        try {
            var from = 0
            if (bytes.isNotEmpty()) bytes.usePinned {
                while (from < bytes.size) {
                    val count = write(file, it.addressOf(from), (bytes.size - from).convert())
                    if (count >= 0) from += count.toInt() else if (errno != EINTR) throw failure("write", path)
                }
            }
            // A full disk may say so only here.
            closed = true
            if (close(file) != 0 && errno != EINTR) throw failure("close", path)
        } finally {
            if (!closed) close(file)
        }
    }

    override fun move(from: String, to: String, modified: Long?): Boolean {
        if (!exists(from)) return false
        makeFolders(at(to))
        if (posixRename(at(from), at(to)) != 0) return false
        if (modified != null) mark(to, modified)
        return true
    }

    override fun delete(path: String): Boolean = remove(at(path)) == 0

    /** The folders above [path]; one that cannot be made shows in what is done there next. */
    private fun makeFolders(path: String) {
        for (end in 1 until path.length) if (path[end] == '/') mkdir(path.substring(0, end), 0x1FFu) // rwxrwxrwx, less the umask
    }

    override fun mark(path: String, modified: Long): Boolean = memScoped {
        // When it was last read, and when it was changed.
        val times = allocArray<timeval>(2)
        for (i in 0 until 2) {
            times[i].tv_sec = modified.floorDiv(1000L)
            times[i].tv_usec = modified.mod(1000L) * 1000
        }
        utimes(at(path), times) == 0
    }

    // In Android's words, which the apps recognize ("open failed: No space left on device").
    private fun failure(what: String, path: String) = errno.let { IOException("${path.substringAfterLast('/')}: $what failed: ${strerror(it)?.toKString()}") }

    private companion object {
        const val PART = 64 * 1024

        // How much is copied between two looks at whether to go on.
        const val COPIED = 1024 * 1024
    }
}
