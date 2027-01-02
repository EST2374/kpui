package dev.kpui.examples.platform

import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.linux.posix_spawnp
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.F_SETLKW
import platform.posix.F_WRLCK
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_WRONLY
import platform.posix.POLLIN
import platform.posix.SEEK_SET
import platform.posix.SIGKILL
import platform.posix.__environ
import platform.posix.close
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.flock
import platform.posix.ftruncate
import platform.posix.getenv
import platform.posix.kill
import platform.posix.open
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.read
import platform.posix.strerror
import platform.posix.waitpid

/** [Programs] of a Linux system, through the C library. */
object PosixPrograms : Programs {
    override fun variable(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }

    override fun run(command: List<String>): String? = memScoped {
        val ends = allocArray<IntVar>(2)
        if (pipe(ends) != 0) return null
        val from = ends[0]
        val to = ends[1]
        // Only the child's copy as its output stays open in it.
        fcntl(from, F_SETFD, FD_CLOEXEC)
        fcntl(to, F_SETFD, FD_CLOEXEC)
        val actions = alloc<posix_spawn_file_actions_t>()
        posix_spawn_file_actions_init(actions.ptr)
        posix_spawn_file_actions_addopen(actions.ptr, 0, "/dev/null", O_RDONLY, 0u)
        posix_spawn_file_actions_adddup2(actions.ptr, to, 1)
        posix_spawn_file_actions_addopen(actions.ptr, 2, "/dev/null", O_WRONLY, 0u)
        val arguments = allocArrayOf(command.map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
        val child = alloc<IntVar>()
        val failed = posix_spawnp(child.ptr, command.first(), actions.ptr, null, arguments, __environ)
        posix_spawn_file_actions_destroy(actions.ptr)
        close(to)
        if (failed != 0) {
            close(from)
            return null
        }
        val printed = printed(from)
        close(from)
        if (printed == null) kill(child.value, SIGKILL)
        val status = alloc<IntVar>()
        while (waitpid(child.value, status.ptr, 0) < 0) if (errno != EINTR) return null
        printed?.takeIf { status.value == 0 }?.decodeToString()
    }

    // All that comes out of the pipe [from] until its last writer has closed it, or `null` if that takes too long.
    private fun printed(from: Int): ByteArray? = memScoped {
        val end = TimeSource.Monotonic.markNow() + 10.seconds
        val waiting = alloc<pollfd> {
            fd = from
            events = POLLIN.convert()
        }
        var bytes = ByteArray(4096)
        var size = 0
        while (true) {
            val left = -end.elapsedNow().inWholeMilliseconds
            if (left <= 0) return null
            val ready = poll(waiting.ptr, 1u, left.toInt())
            if (ready < 0 && errno != EINTR) return null
            if (ready <= 0) continue
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            val count = bytes.usePinned { read(from, it.addressOf(size), (bytes.size - size).convert()) }
            if (count < 0 && errno == EINTR) continue
            if (count <= 0) return bytes.copyOf(size)
            size += count.toInt()
        }
        @Suppress("UNREACHABLE_CODE") null
    }
}

/**
 * A [HeldFile] on Linux, held by the same lock of the system's that Java's files take, so a program
 * with a JVM and one without wait for each other. Throws an [IOException] when the file at [path]
 * cannot be made, as in a folder that is not there.
 */
class PosixHeldFile(private val path: String) : HeldFile {
    private val file = open(path, O_RDWR or O_CREAT or O_CLOEXEC, 0x1B6) // rw-rw-rw-, less the user's umask

    init {
        if (file < 0) throw failure("open")
        memScoped {
            val all = alloc<flock> {
                l_type = F_WRLCK.convert()
                l_whence = SEEK_SET.convert()
                l_start = 0
                l_len = 0
            }
            while (fcntl(file, F_SETLKW, all.ptr) != 0) if (errno != EINTR) {
                val failure = failure("lock")
                close(file)
                throw failure
            }
        }
    }

    override fun read(): String {
        var bytes = ByteArray(256)
        var size = 0
        while (true) {
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            val count = bytes.usePinned { pread(file, it.addressOf(size), (bytes.size - size).convert(), size.convert()) }
            if (count < 0) {
                if (errno == EINTR) continue
                throw failure("read")
            }
            if (count == 0L) return bytes.decodeToString(0, size)
            size += count.toInt()
        }
    }

    override fun write(text: String) {
        val bytes = text.encodeToByteArray()
        if (ftruncate(file, 0) != 0) throw failure("write")
        var from = 0
        if (bytes.isNotEmpty()) bytes.usePinned {
            while (from < bytes.size) {
                val count = pwrite(file, it.addressOf(from), (bytes.size - from).convert(), from.convert())
                if (count >= 0) from += count.toInt() else if (errno != EINTR) throw failure("write")
            }
        }
    }

    override fun close() {
        close(file)
    }

    private fun failure(what: String) = IOException("${path.substringAfterLast('/')}: $what failed: ${strerror(errno)?.toKString()}")
}
