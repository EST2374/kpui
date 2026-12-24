package dev.kpui.editor.model

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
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
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.linux.posix_spawnattr_destroy
import platform.linux.posix_spawnattr_init
import platform.linux.posix_spawnattr_setflags
import platform.linux.posix_spawnattr_setsigdefault
import platform.linux.posix_spawnattr_setsigmask
import platform.linux.posix_spawnattr_t
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.F_SETFL
import platform.posix.O_NOCTTY
import platform.posix.O_NONBLOCK
import platform.posix.O_RDWR
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.TIOCSWINSZ
import platform.posix.WNOHANG
import platform.posix.X_OK
import platform.posix.__environ
import platform.posix.access
import platform.posix.dlsym
import platform.posix.fcntl
import platform.posix.getenv
import platform.posix.grantpt
import platform.posix.ioctl
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_openpt
import platform.posix.sigemptyset
import platform.posix.sigfillset
import platform.posix.sigset_t
import platform.posix.unlockpt
import platform.posix.waitpid
import platform.posix.winsize

/** The user's shell at a pseudo-terminal, for the native editor, as `LinuxShells` is on the JVM. */
@OptIn(ExperimentalForeignApi::class)
object PosixShells : Shells {
    private val shell: String = getenv("SHELL")?.toKString()?.takeIf { it.startsWith('/') && access(it, X_OK) == 0 } ?: "/bin/sh"

    override val name: String = shell.substringAfterLast('/')

    override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell =
        withContext(Dispatchers.IO) { PtyShell(PosixPty(PtyShell.command(folder, shell, command), columns, rows)) }
}

/** [command] started at a new pseudo-terminal, with the editor's environment. */
@OptIn(ExperimentalForeignApi::class)
internal class PosixPty(command: List<String>, columns: Int, rows: Int) : PtyCalls {
    override val dispatcher: CoroutineDispatcher get() = Dispatchers.IO

    // The editor's side of the terminal, and a pipe that ends a wait.
    private val terminal: Int
    private val woken: Int
    private val waker: Int
    private val pid: Int
    private var status: Int? = null

    init {
        terminal = posix_openpt(O_RDWR or O_NOCTTY)
        check(terminal >= 0) { "Could not open a terminal" }
        val fds = IntArray(2)
        if (fds.usePinned { pipe(it.addressOf(0)) } != 0) {
            platform.posix.close(terminal)
            error("Could not open a pipe")
        }
        woken = fds[0]
        waker = fds[1]
        for (fd in listOf(terminal, woken, waker)) {
            fcntl(fd, F_SETFD, FD_CLOEXEC)
            fcntl(fd, F_SETFL, O_NONBLOCK)
        }
        resize(columns, rows)
        val started = spawn(command)
        if (started == null) {
            for (fd in listOf(terminal, woken, waker)) platform.posix.close(fd)
            error("Could not start ${command.last()}")
        }
        pid = started
    }

    private fun spawn(command: List<String>): Int? = memScoped {
        // ptsname() is not made for several threads, and its other form is not in the bindings.
        val number = alloc<IntVar>()
        if (grantpt(terminal) != 0 || unlockpt(terminal) != 0 || ioctl(terminal, TERMINAL_NUMBER.convert(), number.ptr) != 0) return null
        val attributes = alloc<posix_spawnattr_t>()
        val actions = alloc<posix_spawn_file_actions_t>()
        val signals = alloc<sigset_t>()
        posix_spawnattr_init(attributes.ptr)
        posix_spawn_file_actions_init(actions.ptr)
        // A session of its own, whose terminal becomes the first one it opens; and every signal
        // as a program expects it: the editor ignores SIGPIPE, which would be handed down.
        posix_spawnattr_setflags(attributes.ptr, (SETSID or SETSIGDEF or SETSIGMASK).convert())
        sigemptyset(signals.ptr)
        posix_spawnattr_setsigmask(attributes.ptr, signals.ptr)
        sigfillset(signals.ptr)
        posix_spawnattr_setsigdefault(attributes.ptr, signals.ptr)
        posix_spawn_file_actions_addopen(actions.ptr, 0, "/dev/pts/${number.value}", O_RDWR, 0u)
        posix_spawn_file_actions_adddup2(actions.ptr, 0, 1)
        posix_spawn_file_actions_adddup2(actions.ptr, 0, 2)
        // The editor's own files and connections are none of the shell's. From glibc 2.34 on,
        // which Kotlin/Native's sysroot is older than.
        dlsym(null, "posix_spawn_file_actions_addclosefrom_np")
            ?.reinterpret<CFunction<(COpaquePointer?, Int) -> Int>>()?.invoke(actions.ptr, 3)
        val argv = allocArrayOf(command.map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
        val child = alloc<IntVar>()
        val failed = posix_spawn(child.ptr, command.first(), actions.ptr, attributes.ptr, argv, __environ)
        posix_spawn_file_actions_destroy(actions.ptr)
        posix_spawnattr_destroy(attributes.ptr)
        if (failed == 0) child.value else null
    }

    override fun wait(writing: Boolean): Int = memScoped {
        val fds = allocArray<pollfd>(2)
        fds[0].fd = terminal
        fds[0].events = (if (writing) POLLIN or POLLOUT else POLLIN).convert()
        fds[1].fd = woken
        fds[1].events = POLLIN.convert()
        // A signal ends it early, with nothing to report.
        if (poll(fds, 2u, -1) <= 0) return 0
        if (fds[1].revents.toInt() != 0) {
            val drained = ByteArray(64)
            while (drained.usePinned { platform.posix.read(woken, it.addressOf(0), drained.size.convert()) } > 0) Unit
        }
        val came = fds[0].revents.toInt()
        (if (came and POLLOUT.inv() != 0) PtyCalls.READ else 0) or (if (came and POLLOUT != 0) PtyCalls.WRITE else 0)
    }

    override fun read(buffer: ByteArray, offset: Int): Int = memScoped {
        val count = buffer.usePinned { platform.posix.read(terminal, it.addressOf(offset), (buffer.size - offset).convert()) }.toInt()
        if (count > 0) return count
        // Nothing for now looks like the end, except that the terminal says when it hung up.
        val fd = alloc<pollfd>()
        fd.fd = terminal
        fd.events = POLLIN.convert()
        poll(fd.ptr, 1u, 0)
        val came = fd.revents.toInt()
        if (came and POLLIN == 0 && came != 0) -1 else 0
    }

    override fun write(bytes: ByteArray, offset: Int): Int =
        bytes.usePinned { platform.posix.write(terminal, it.addressOf(offset), (bytes.size - offset).convert()) }.toInt().coerceAtLeast(0)

    override fun resize(columns: Int, rows: Int) = memScoped {
        val size = alloc<winsize>()
        size.ws_row = rows.convert()
        size.ws_col = columns.convert()
        size.ws_xpixel = 0u
        size.ws_ypixel = 0u
        ioctl(terminal, TIOCSWINSZ.convert(), size.ptr)
        Unit
    }

    override fun wake() {
        // Any byte does; a pipe that is full wakes as well.
        byteArrayOf(1).usePinned { platform.posix.write(waker, it.addressOf(0), 1u) }
    }

    override fun close() {
        for (fd in listOf(terminal, woken, waker)) platform.posix.close(fd)
    }

    override fun exitCode(): Int? {
        status?.let { return it }
        return memScoped {
            val said = alloc<IntVar>()
            if (waitpid(pid, said.ptr, WNOHANG) == pid) PtyShell.exitCodeOf(said.value).also { status = it } else null
        }
    }

    private companion object {
        // Linux's TIOCGPTN, a macro that the bindings leave out.
        const val TERMINAL_NUMBER = 0x80045430u

        // SETSID is younger than the sysroot's headers, not than any system the editor runs on.
        const val SETSIGDEF = 0x04
        const val SETSIGMASK = 0x08
        const val SETSID = 0x80
    }
}
