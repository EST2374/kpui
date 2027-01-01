package dev.kpui.editor.model

import kotlin.concurrent.AtomicReference
import kotlin.random.Random
import dev.kpui.editor.model.lsp.PosixLspTransport
import dev.kpui.editor.pdf.Printed
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.coroutines.CoroutineContext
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
import platform.linux.IN_Q_OVERFLOW
import platform.linux.inotify_add_watch
import platform.linux.inotify_init1
import platform.linux.inotify_rm_watch
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.posix.DT_DIR
import platform.posix.DT_LNK
import platform.posix.DT_REG
import platform.posix.EACCES
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.EINVAL
import platform.posix.EPERM
import platform.posix.FD_CLOEXEC
import platform.posix.FILE
import platform.posix.F_SETFD
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.W_OK
import platform.posix.__environ
import platform.posix.access
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fchmod
import platform.posix.fclose
import platform.posix.fcntl
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.free
import platform.posix.fstat
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.opendir
import platform.posix.pipe
import platform.posix.pread
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.rewind
import platform.posix.rmdir
import platform.posix.stat
import platform.posix.strerror
import platform.posix.tmpfile
import platform.posix.unlink
import platform.posix.waitpid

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
                entries.add(FsEntry(name, child, folder, isLink = folder && type == DT_LNK))
            }
        } finally {
            closedir(dir)
        }
        entries.sortedForListing()
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) { bytesOf(path, Int.MAX_VALUE) { bytes, size -> bytes.decodeToString(0, size) } }

    override suspend fun readRope(path: String): FileText = withContext(Dispatchers.IO) {
        val fd = platform.posix.open(path, O_RDONLY or O_CLOEXEC)
        if (fd < 0) fail("Cannot read", path)
        try {
            val size = memScoped {
                val info = alloc<stat>()
                if (fstat(fd, info.ptr) == 0) info.st_size else 0L
            }
            if (size < FileText.LARGE) null else FileText.readInParts(size) { at, bytes, count ->
                var done = 0
                while (done < count) {
                    val read = bytes.usePinned { pread(fd, it.addressOf(done), (count - done).convert(), at + done) }
                    if (read < 0L && errno == EINTR) continue
                    if (read <= 0L) break
                    done += read.toInt()
                }
                done
            }
        } finally {
            close(fd)
        }
    } ?: FileText(read(path))

    override suspend fun readIfText(path: String): String? = withContext(Dispatchers.IO) {
        bytesOf(path, Int.MAX_VALUE, textOnly = true) { bytes, size -> if (looksBinary(bytes, size)) null else bytes.decodeToString(0, size) }
    }

    override suspend fun readIfHas(path: String, wanted: ByteScan): String? = withContext(Dispatchers.IO) {
        bytesOf(path, Int.MAX_VALUE, textOnly = true) { bytes, size ->
            if (looksBinary(bytes, size) || !wanted.mayBeIn(bytes, size)) null else bytes.decodeToString(0, size)
        }
    }

    private fun looksBinary(bytes: ByteArray, size: Int): Boolean {
        for (i in 0 until minOf(size, BINARY_START)) if (bytes[i] == 0.toByte()) return true
        return false
    }

    override val readsOn: CoroutineContext get() = Dispatchers.IO

    override suspend fun readBytes(path: String, atMost: Int): ByteArray = withContext(Dispatchers.IO) { bytesOf(path, atMost) { bytes, size -> bytes.copyOf(size) } }

    // Hands the file to [use] in the array it was read into, which is longer than the file; with
    // [textOnly] no more than the start of one that is no text.
    private inline fun <T> bytesOf(path: String, atMost: Int, textOnly: Boolean = false, use: (bytes: ByteArray, size: Int) -> T): T {
        val fd = platform.posix.open(path, O_RDONLY or O_CLOEXEC)
        if (fd < 0) fail("Cannot read", path)
        try {
            // One byte more than the file has, so that its end is seen without a larger array. A file
            // that says it is empty may be one of the kernel's.
            val expected = memScoped {
                val info = alloc<stat>()
                if (fstat(fd, info.ptr) == 0) info.st_size.coerceIn(0, atMost.toLong().coerceAtMost(LARGEST_AT_ONCE)) else 0L
            }
            var bytes = ByteArray(maxOf(expected.toInt() + 1, BINARY_START))
            var size = 0
            while (true) {
                if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
                // Of a large file only the start at first: a picture or an archive ends there.
                val most = if (textOnly && size == 0 && bytes.size > READ_WHOLE) BINARY_START else bytes.size - size
                val count = bytes.usePinned { platform.posix.read(fd, it.addressOf(size), most.convert()) }
                if (count < 0L) {
                    if (errno == EINTR) continue
                    fail("Cannot read", path)
                }
                if (count == 0L) break
                val isStart = size == 0
                size += count.toInt()
                if (textOnly && isStart && looksBinary(bytes, size)) break
                if (size > atMost) throw IllegalStateException("Cannot read $path: ${largerThan(atMost)}")
            }
            return use(bytes, size)
        } finally {
            close(fd)
        }
    }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) {
            val bytes = text.encodeToByteArray()
            if (replace(path, bytes)) return@withContext
            val fd = platform.posix.open(path, O_WRONLY or O_CREAT or O_TRUNC or O_CLOEXEC, 438u /* 0666, less the umask */)
            if (fd < 0) fail("Cannot write", path)
            try {
                writeAll(fd, bytes, path)
            } finally {
                close(fd)
            }
        }
    }

    private fun writeAll(fd: Int, bytes: ByteArray, path: String) {
        var written = 0
        while (written < bytes.size) {
            val count = bytes.usePinned { platform.posix.write(fd, it.addressOf(written), (bytes.size - written).convert()) }
            if (count < 0L) {
                if (errno == EINTR) continue
                fail("Cannot write", path)
            }
            written += count.toInt()
        }
    }

    // Puts a new file with [bytes] in the place of the one at path, which has its old text until
    // then and keeps it where that fails. False, with nothing changed, where the new file would not
    // be the old one with another text, as in NioProjectFs: those are written in place.
    private fun replace(path: String, bytes: ByteArray): Boolean = memScoped {
        val old = alloc<stat>()
        if (lstat(path, old.ptr) != 0) return false
        if ((old.st_mode.toInt() and S_IFMT) != S_IFREG || old.st_nlink.toLong() != 1L) return false
        // A file that may not be written is refused, though its folder would let another take its place.
        if (access(path, W_OK) != 0) return false
        val folder = path.substring(0, path.lastIndexOf('/') + 1)
        var beside: String
        var fd: Int
        do {
            beside = folder + WrittenBeside.START + Random.nextLong().toULong().toString(36) + WrittenBeside.END
            // Nobody else may read it until it has the old one's rights.
            fd = platform.posix.open(beside, O_WRONLY or O_CREAT or O_EXCL or O_CLOEXEC, 384u /* 0600 */)
        } while (fd < 0 && errno == EEXIST)
        if (fd < 0) {
            if (errno == EACCES || errno == EPERM) return false
            fail("Cannot write", path)
        }
        var isMoved = false
        try {
            try {
                val new = alloc<stat>()
                if (fstat(fd, new.ptr) != 0 || new.st_uid != old.st_uid || new.st_gid != old.st_gid) return false
                writeAll(fd, bytes, path)
                if (fchmod(fd, old.st_mode and FILE_RIGHTS) != 0) fail("Cannot write", path)
                // On the disk before the name is: after a crash the name would stand for an empty
                // file. Some disks cannot be asked for that.
                if (fsync(fd) != 0 && errno != EINVAL) fail("Cannot write", path)
            } finally {
                close(fd)
            }
            // A file that something is mounted on keeps its place.
            isMoved = platform.posix.rename(beside, path) == 0
        } finally {
            if (!isMoved) unlink(beside)
        }
        isMoved
    }

    override val managesFiles: Boolean get() = true

    // As in NioProjectFs: GNOME's `gio trash` where it is installed, else deleting is for good.
    // Tests set it to null, so that nothing of theirs lands in someone's trash.
    internal var gio: String? = PosixLspTransport.find("gio")

    override val deletesToTrash: Boolean get() = gio != null

    override suspend fun createFile(path: String) {
        withContext(Dispatchers.IO) {
            makeParents(path)
            // O_EXCL makes it fail for anything that is there, a link that points nowhere too.
            val fd = platform.posix.open(path, O_WRONLY or O_CREAT or O_EXCL or O_CLOEXEC, 438u /* 0666, less the umask */)
            if (fd < 0) fail("Cannot make", path)
            close(fd)
        }
    }

    override suspend fun createFolder(path: String) {
        withContext(Dispatchers.IO) {
            makeParents(path)
            if (mkdir(path, FOLDER_MODE) != 0) fail("Cannot make", path)
        }
    }

    // The missing folders above path, from the top; one that is there already is no failure.
    private fun makeParents(path: String) {
        val parent = PathText.parent(path) ?: return
        if (isDirectory(parent)) return
        makeParents(parent)
        if (mkdir(parent, FOLDER_MODE) != 0 && errno != EEXIST) fail("Cannot make", parent)
    }

    override suspend fun rename(from: String, to: String) {
        withContext(Dispatchers.IO) {
            memScoped {
                val old = alloc<stat>()
                val new = alloc<stat>()
                if (lstat(from, old.ptr) != 0) fail("Cannot rename", from)
                // rename(2) replaces a file silently; nothing is replaced here. The same name in
                // other letters is no other file where the disk ignores case.
                if (lstat(to, new.ptr) == 0) {
                    val sameName = from.equals(to, ignoreCase = true) && old.st_dev == new.st_dev && old.st_ino == new.st_ino
                    if (!sameName) throw IllegalStateException("Cannot rename $from: $to is already there")
                }
            }
            if (platform.posix.rename(from, to) != 0) fail("Cannot rename", from)
        }
    }

    override suspend fun delete(path: String) {
        withContext(Dispatchers.IO) {
            if (kindOf(path) == null) fail("Cannot delete", path)
            val trash = gio
            if (trash == null) remove(path) else moveToTrash(trash, path)
        }
    }

    // A link is removed, not what it points to.
    private fun remove(path: String) {
        if (kindOf(path) != S_IFDIR) {
            if (unlink(path) != 0) fail("Cannot delete", path)
            return
        }
        val dir = opendir(path) ?: fail("Cannot delete", path)
        val names = ArrayList<String>()
        try {
            while (true) {
                val name = (readdir(dir)?.pointed ?: break).d_name.toKString()
                if (name != "." && name != "..") names.add(name)
            }
        } finally {
            closedir(dir)
        }
        for (name in names) remove(if (path.endsWith('/')) path + name else "$path/$name")
        if (rmdir(path) != 0) fail("Cannot delete", path)
    }

    // The path is an argument, never parsed by a shell.
    private fun moveToTrash(gio: String, path: String) = memScoped {
        val argv = allocArrayOf(listOf(gio, "trash", "--", path).map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
        val child = alloc<IntVar>()
        val started = posix_spawn(child.ptr, gio, null, null, argv, __environ)
        if (started != 0) throw IllegalStateException("Cannot move $path to the trash: ${strerror(started)?.toKString()}")
        val status = alloc<IntVar>()
        while (waitpid(child.value, status.ptr, 0) < 0) if (errno != EINTR) fail("Cannot move to the trash", path)
        // Why it failed gio said on the program's error output; most often the disk has no trash.
        if (status.value != 0) throw IllegalStateException("Cannot move $path to the trash")
    }

    // The type bits of what is at path itself, a link's own; null where nothing is.
    private fun kindOf(path: String): Int? = memScoped {
        val info = alloc<stat>()
        if (lstat(path, info.ptr) != 0) null else info.st_mode.toInt() and S_IFMT
    }

    override suspend fun isFolder(path: String): Boolean? = withContext(Dispatchers.IO) {
        memScoped {
            val info = alloc<stat>()
            if (stat(path, info.ptr) != 0) null else (info.st_mode.toInt() and S_IFMT) == S_IFDIR
        }
    }

    override fun leadsOut(folder: String, path: String): Boolean {
        val top = real(folder) ?: return true
        val end = real(path) ?: return true
        return end != top && !PathText.isInside(end, top)
    }

    // Where [path] is once every link in it is followed. Of what is not there yet that is known for the
    // folders before it; a link to nothing is there, and has no answer, since writing to it makes a file at its end.
    private fun real(path: String): String? = memScoped {
        if (lstat(path, alloc<stat>().ptr) == 0) {
            val found = realpath(path, null) ?: return null
            return found.toKString().also { free(found) }
        }
        val parent = PathText.parent(path) ?: return null
        return real(parent)?.let { PathText.child(it, PathText.name(path)) }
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

    override val watchesProjects: Boolean get() = events >= 0

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val fd = events
        if (fd < 0) return null
        // The same folder gives the same descriptor; its watchers share it, as NioProjectFs's share a key.
        val wd = inotify_add_watch(fd, folder, (IN_CREATE or IN_DELETE or IN_CLOSE_WRITE or IN_MOVED_TO or IN_MOVED_FROM).convert())
        if (wd < 0) return null
        val told: (String) -> Unit = { path -> if (!WrittenBeside.has(path)) changed(path) }
        update { it + (wd to Watch(folder, (it[wd]?.listeners ?: emptyList()) + told)) }
        return AutoCloseable {
            var last = false
            update { all ->
                val left = all[wd]?.listeners.orEmpty() - told
                last = left.isEmpty()
                if (last) all - wd else all + (wd to Watch(folder, left))
            }
            if (last) inotify_rm_watch(fd, wd)
        }
    }

    /** Through the `git` on the `PATH`. */
    override val git: Git = GitProgram(
        remove = { path -> withContext(Dispatchers.IO) { unlink(path) } },
        read = { path -> if (isFolder(path) == false) read(path) else null },
    ) { call ->
        withContext(Dispatchers.IO) { PosixLspTransport.find("git")?.let { answerOf(it, call) } }
    }

    private fun answerOf(program: String, call: GitCall): GitAnswer? =
        printed(program, call.arguments, call.input?.encodeToByteArray(), call.complaints, call.environment)
            ?.let { GitAnswer(it.isFine, it.bytes) }

    /** Starts [program], the path of one, and waits for its end: what it printed, or `null` when it does not start. */
    internal fun printed(
        program: String, arguments: List<String>, given: ByteArray?, complaints: Boolean, environment: Map<String, String> = emptyMap(),
    ): Printed? = memScoped {
        val command = listOf(program) + arguments
        // What it reads comes from a file without a name, not from a pipe: a program that ends
        // before it has read all of it would end this one, too.
        val input = given?.let { bytes -> unnamed(bytes) ?: return null }
        val fds = allocArray<IntVar>(2)
        if (pipe(fds) != 0) {
            input?.let { fclose(it) }
            return null
        }
        val from = fds[0]
        val to = fds[1]
        // Only the child's copy as its output stays open in it.
        fcntl(from, F_SETFD, FD_CLOEXEC)
        fcntl(to, F_SETFD, FD_CLOEXEC)
        val actions = alloc<posix_spawn_file_actions_t>()
        posix_spawn_file_actions_init(actions.ptr)
        if (input == null) posix_spawn_file_actions_addopen(actions.ptr, 0, "/dev/null", O_RDONLY, 0u)
        else posix_spawn_file_actions_adddup2(actions.ptr, fileno(input), 0)
        posix_spawn_file_actions_adddup2(actions.ptr, to, 1)
        if (complaints) posix_spawn_file_actions_adddup2(actions.ptr, to, 2)
        else posix_spawn_file_actions_addopen(actions.ptr, 2, "/dev/null", O_WRONLY, 0u)
        val argv = allocArrayOf(command.map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
        val child = alloc<IntVar>()
        val started = posix_spawn(child.ptr, program, actions.ptr, null, argv, environmentWith(environment))
        posix_spawn_file_actions_destroy(actions.ptr)
        input?.let { fclose(it) }
        close(to)
        if (started != 0) {
            close(from)
            return null
        }
        var bytes = ByteArray(64 * 1024)
        var size = 0
        while (true) {
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            val count = bytes.usePinned { platform.posix.read(from, it.addressOf(size), (bytes.size - size).convert()) }
            if (count < 0L && errno == EINTR) continue
            if (count <= 0L) break
            size += count.toInt()
        }
        close(from)
        val status = alloc<IntVar>()
        while (waitpid(child.value, status.ptr, 0) < 0) if (errno != EINTR) return null
        Printed(status.value == 0, bytes.copyOf(size))
    }

    // This program's environment with [more] in it.
    private fun MemScope.environmentWith(more: Map<String, String>): CPointer<CPointerVar<ByteVar>>? {
        val own = __environ
        if (more.isEmpty() || own == null) return own
        val all = ArrayList<CPointer<ByteVar>?>()
        // The first of two with one name counts.
        for ((name, value) in more) all += "$name=$value".cstr.getPointer(this)
        var at = 0
        while (true) all += own[at++] ?: break
        all += null
        return allocArrayOf(all)
    }

    // An open file with [bytes] in it, at its start; it is gone when it is closed.
    private fun unnamed(bytes: ByteArray): CPointer<FILE>? {
        val file = tmpfile() ?: return null
        val written = if (bytes.isEmpty()) 0uL else bytes.usePinned { fwrite(it.addressOf(0), 1u, bytes.size.convert(), file) }
        if (written == bytes.size.toULong() && fflush(file) == 0) {
            rewind(file)
            return file
        }
        fclose(file)
        return null
    }

    private inline fun update(change: (Map<Int, Watch>) -> Map<Int, Watch>) {
        while (true) {
            val old = watches.value
            if (watches.compareAndSet(old, change(old))) return
        }
    }

    // Reads inotify's events for good.
    private fun deliver(fd: Int) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = buffer.usePinned { platform.posix.read(fd, it.addressOf(0), buffer.size.convert()) }
            if (count < 0L && errno == EINTR) continue
            if (count <= 0L) return
            deliver(buffer, count.toInt())
        }
    }

    /**
     * Tells the watchers of the events in the first [count] bytes of [events], as inotify writes
     * them: each is a watch descriptor, a mask, a cookie and the length of the name after them, all
     * four of 32 bits in the machine's order.
     */
    internal fun deliver(events: ByteArray, count: Int) {
        var at = 0
        while (at + 16 <= count) {
            val wd = events.int(at)
            val mask = events.int(at + 4)
            val length = events.int(at + 12)
            var end = at + 16
            while (end < at + 16 + length && events[end] != 0.toByte()) end++
            val name = events.decodeToString(at + 16, end)
            at += 16 + length
            if (mask and IN_Q_OVERFLOW != 0) {
                // More at once than are kept, as when another branch is checked out. The event is of
                // no folder: any file in any of them may be among those that were lost.
                for (watch in watches.value.values) for (path in pathsIn(watch.folder)) for (listener in watch.listeners) listener(path)
                continue
            }
            val watch = watches.value[wd] ?: continue
            if (name.isEmpty()) continue
            val path = if (watch.folder.endsWith('/')) watch.folder + name else "${watch.folder}/$name"
            for (listener in watch.listeners) listener(path)
        }
    }

    // What is in folder; nothing where it is gone.
    private fun pathsIn(folder: String): List<String> {
        val dir = opendir(folder) ?: return emptyList()
        val paths = ArrayList<String>()
        try {
            while (true) {
                val name = (readdir(dir)?.pointed ?: break).d_name.toKString()
                if (name != "." && name != "..") paths += if (folder.endsWith('/')) folder + name else "$folder/$name"
            }
        } finally {
            closedir(dir)
        }
        return paths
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

    // How much room a file gets at once for the size it says it has.
    private const val LARGEST_AT_ONCE = 64L * 1024 * 1024

    // The rights in a file's mode, 07777.
    private const val FILE_RIGHTS = 4095u
    // A file of no more bytes is read at once where only a text is wanted, before it is known to be one.
    private const val READ_WHOLE = 64 * 1024

    // 0777, less the umask.
    private const val FOLDER_MODE = 511u
}
