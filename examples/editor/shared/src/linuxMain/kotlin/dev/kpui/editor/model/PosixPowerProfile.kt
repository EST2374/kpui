package dev.kpui.editor.model

import kotlin.concurrent.Volatile
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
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
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.O_WRONLY
import platform.posix.__environ
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.pipe
import platform.posix.waitpid

/**
 * Follows the system's power profile for the native editor, as `PowerProfileWatch` does on the
 * JVM: runs [PowerProfile.SCRIPT] in the shell and calls [onChange] with whether the system
 * saves power, once at the start and on every change, on a thread of its own. Where the system
 * has no such profile it never calls. [close] ends it, and so does the end of the program: the
 * script stops what it started when its input ends.
 */
@OptIn(ExperimentalForeignApi::class)
class PosixPowerProfile(
    script: String = PowerProfile.SCRIPT,
    private val onChange: (saving: Boolean) -> Unit,
) {
    // The end of the script's input that stays open for as long as it shall run; -1 without one.
    @Volatile private var input = -1

    init {
        val toScript = IntArray(2)
        val fromScript = IntArray(2)
        if (newPipe(toScript) && newPipe(fromScript)) {
            // Only the copies the script gets as 0 and 1 survive its exec; what the editor
            // starts later does not inherit these, and so does not keep the script's input open.
            for (fd in toScript + fromScript) fcntl(fd, F_SETFD, FD_CLOEXEC)
            val pid = memScoped {
                val actions = alloc<posix_spawn_file_actions_t>()
                posix_spawn_file_actions_init(actions.ptr)
                posix_spawn_file_actions_adddup2(actions.ptr, toScript[0], 0)
                posix_spawn_file_actions_adddup2(actions.ptr, fromScript[1], 1)
                posix_spawn_file_actions_addopen(actions.ptr, 2, "/dev/null", O_WRONLY, 0u)
                val argv = allocArrayOf(listOf("/bin/sh", "-c", script).map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
                val child = alloc<IntVar>()
                val started = posix_spawn(child.ptr, "/bin/sh", actions.ptr, null, argv, __environ)
                posix_spawn_file_actions_destroy(actions.ptr)
                if (started == 0) child.value else -1
            }
            platform.posix.close(toScript[0])
            platform.posix.close(fromScript[1])
            if (pid > 0) {
                input = toScript[1]
                CoroutineScope(Dispatchers.IO).launch {
                    lines(fromScript[0]) { line -> PowerProfile.saving(line)?.let(onChange) }
                    platform.posix.close(fromScript[0])
                    // Collects the shell, so that it does not stay behind as a zombie.
                    waitpid(pid, null, 0)
                }
            } else {
                platform.posix.close(toScript[1])
                platform.posix.close(fromScript[0])
            }
        }
    }

    /** Stops following. */
    fun close() {
        val fd = input
        if (fd < 0) return
        input = -1
        platform.posix.close(fd)
    }

    private fun newPipe(into: IntArray): Boolean = memScoped {
        val fds = allocArray<IntVar>(2)
        if (pipe(fds) != 0) return false
        into[0] = fds[0]
        into[1] = fds[1]
        true
    }

    // Reads [fd] to its end and hands on each line; they are short, and few.
    private inline fun lines(fd: Int, take: (String) -> Unit) {
        val buffer = ByteArray(1024)
        var line = ByteArray(256)
        var size = 0
        while (true) {
            val count = buffer.usePinned { platform.posix.read(fd, it.addressOf(0), buffer.size.convert()) }
            if (count < 0L && errno == EINTR) continue
            if (count <= 0L) break
            for (i in 0 until count.toInt()) {
                val byte = buffer[i]
                if (byte == '\n'.code.toByte()) {
                    take(line.decodeToString(0, size))
                    size = 0
                } else {
                    if (size == line.size) line = line.copyOf(size * 2)
                    line[size++] = byte
                }
            }
        }
        if (size > 0) take(line.decodeToString(0, size))
    }
}
