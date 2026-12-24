package dev.kpui.editor.desktop

import dev.kpui.editor.model.PtyCalls
import dev.kpui.editor.model.PtyShell
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/**
 * The user's shell at a pseudo-terminal on Linux, for the editor on the JVM: Java starts
 * processes at pipes only, where a shell shows no prompt and `vim` no page, so the C library
 * is called directly. The native program has the same in `PosixShells`.
 */
object LinuxShells : Shells {
    private val shell: String = System.getenv("SHELL")?.takeIf { File(it).canExecute() } ?: "/bin/sh"

    override val name: String = shell.substringAfterLast('/')

    /** Whether they can be started here. */
    val available: Boolean = System.getProperty("os.name") == "Linux"

    override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell =
        withContext(Dispatchers.IO) { PtyShell(LinuxPty(PtyShell.command(folder, shell, command), columns, rows)) }
}

/** [command] started at a new pseudo-terminal, with the editor's environment. */
internal class LinuxPty(command: List<String>, columns: Int, rows: Int) : PtyCalls {
    override val dispatcher: CoroutineDispatcher get() = Dispatchers.IO

    private val memory: Arena = Arena.ofShared()

    // The editor's side of the terminal, and a pipe that ends a wait.
    private val terminal: Int
    private val woken: Int
    private val waker: Int
    private val pid: Int

    // Two struct pollfd: an int, and what is waited for and what came as shorts.
    private val polled = memory.allocate(16, 4)
    private val chunk = memory.allocate(CHUNK)
    private var status: Int? = null

    init {
        val open = ArrayList<Int>()
        try {
            terminal = (C.openTerminal.invoke(O_RDWR or O_NOCTTY or O_NONBLOCK or O_CLOEXEC) as Int).orFail("open a terminal").also { open += it }
            (C.grant.invoke(terminal) as Int).orFail("open a terminal")
            (C.unlock.invoke(terminal) as Int).orFail("open a terminal")
            val name = memory.allocate(128)
            if (C.nameOf.invoke(terminal, name, 128L) as Int != 0) throw IOException("Could not open a terminal")
            val pipe = memory.allocate(8, 4)
            (C.pipe.invoke(pipe, O_NONBLOCK or O_CLOEXEC) as Int).orFail("open a pipe")
            woken = pipe.get(INT, 0).also { open += it }
            waker = pipe.get(INT, 4).also { open += it }
            resize(columns, rows)
            pid = spawn(command, name)
        } catch (failure: Throwable) {
            for (fd in open) C.close.invoke(fd) as Int
            memory.close()
            throw failure
        }
        polled.set(INT, 0, terminal)
        polled.set(INT, 8, woken)
        polled.set(SHORT, 12, POLLIN)
    }

    private fun Int.orFail(what: String): Int = if (this < 0) throw IOException("Could not $what") else this

    private fun spawn(command: List<String>, terminalName: MemorySegment): Int = Arena.ofConfined().use { arena ->
        // Larger than glibc's and musl's posix_spawnattr_t, posix_spawn_file_actions_t and sigset_t.
        val attributes = arena.allocate(1024, 16)
        val actions = arena.allocate(1024, 16)
        val signals = arena.allocate(256, 16)
        C.attributesInit.invoke(attributes) as Int
        C.actionsInit.invoke(actions) as Int
        try {
            // A session of its own, whose terminal becomes the first one it opens; and every
            // signal as a program expects it, whatever the JVM does with it.
            C.setFlags.invoke(attributes, (SETSID or SETSIGDEF or SETSIGMASK).toShort()) as Int
            C.emptySet.invoke(signals) as Int
            C.setMask.invoke(attributes, signals) as Int
            C.fillSet.invoke(signals) as Int
            C.setDefault.invoke(attributes, signals) as Int
            C.addOpen.invoke(actions, 0, terminalName, O_RDWR, 0) as Int
            C.addDup.invoke(actions, 0, 1) as Int
            C.addDup.invoke(actions, 0, 2) as Int
            // The editor's own files and connections are none of the shell's. From glibc 2.34 on.
            C.addCloseFrom?.invoke(actions, 3)
            val started = arena.allocate(4, 4)
            val environment = System.getenv().map { (name, value) -> "$name=$value" }
            val path = arena.allocateFrom(command.first())
            val failed = C.spawn.invoke(started, path, actions, attributes, strings(arena, command), strings(arena, environment)) as Int
            if (failed != 0) throw IOException("Could not start ${command.last()}")
            started.get(INT, 0)
        } finally {
            C.actionsDestroy.invoke(actions) as Int
            C.attributesDestroy.invoke(attributes) as Int
        }
    }

    private fun strings(arena: Arena, values: List<String>): MemorySegment {
        val array = arena.allocate(ValueLayout.ADDRESS, values.size + 1L)
        values.forEachIndexed { index, value -> array.setAtIndex(ValueLayout.ADDRESS, index.toLong(), arena.allocateFrom(value)) }
        return array
    }

    override fun wait(writing: Boolean): Int {
        polled.set(SHORT, 4, if (writing) (POLLIN.toInt() or POLLOUT.toInt()).toShort() else POLLIN)
        polled.set(SHORT, 6, 0)
        polled.set(SHORT, 14, 0)
        // A signal ends it early, with nothing to report.
        if (C.poll.invoke(polled, 2L, -1) as Int <= 0) return 0
        if (polled.get(SHORT, 14).toInt() != 0) while (C.read.invoke(woken, chunk, CHUNK) as Long > 0) Unit
        val came = polled.get(SHORT, 6).toInt()
        val writable = came and POLLOUT.toInt() != 0
        return (if (came and POLLOUT.toInt().inv() != 0) PtyCalls.READ else 0) or (if (writable) PtyCalls.WRITE else 0)
    }

    override fun read(buffer: ByteArray, offset: Int): Int {
        val count = (C.read.invoke(terminal, chunk, minOf(CHUNK, (buffer.size - offset).toLong())) as Long).toInt()
        if (count > 0) {
            MemorySegment.copy(chunk, ValueLayout.JAVA_BYTE, 0, buffer, offset, count)
            return count
        }
        // Nothing for now looks like the end, except that the terminal says when it hung up.
        polled.set(SHORT, 4, POLLIN)
        polled.set(SHORT, 6, 0)
        C.poll.invoke(polled, 1L, 0) as Int
        val came = polled.get(SHORT, 6).toInt()
        return if (came and POLLIN.toInt() == 0 && came != 0) -1 else 0
    }

    override fun write(bytes: ByteArray, offset: Int): Int {
        val count = minOf(CHUNK.toInt(), bytes.size - offset)
        MemorySegment.copy(bytes, offset, chunk, ValueLayout.JAVA_BYTE, 0, count)
        return (C.write.invoke(terminal, chunk, count.toLong()) as Long).toInt().coerceAtLeast(0)
    }

    override fun resize(columns: Int, rows: Int) {
        // struct winsize: rows, columns, and the size in pixels, which nobody asks for.
        chunk.set(SHORT, 0, rows.toShort())
        chunk.set(SHORT, 2, columns.toShort())
        chunk.set(ValueLayout.JAVA_INT, 4, 0)
        C.control.invoke(terminal, TIOCSWINSZ, chunk) as Int
    }

    override fun wake() {
        // Any byte does; a pipe that is full wakes as well.
        C.write.invoke(waker, WAKE, 1L) as Long
    }

    override fun close() {
        for (fd in listOf(terminal, woken, waker)) C.close.invoke(fd) as Int
        memory.close()
    }

    override fun exitCode(): Int? {
        status?.let { return it }
        return Arena.ofConfined().use { arena ->
            val said = arena.allocate(4, 4)
            if (C.waitFor.invoke(pid, said, WNOHANG) as Int == pid) PtyShell.exitCodeOf(said.get(INT, 0)).also { status = it } else null
        }
    }

    private companion object {
        val INT: ValueLayout.OfInt = ValueLayout.JAVA_INT
        val SHORT: ValueLayout.OfShort = ValueLayout.JAVA_SHORT
        val WAKE: MemorySegment = Arena.global().allocate(1)
        const val CHUNK = 8192L

        // Linux's numbers, the same on x86-64 and 64-bit ARM.
        const val O_RDWR = 2
        const val O_NOCTTY = 0x100
        const val O_NONBLOCK = 0x800
        const val O_CLOEXEC = 0x80000
        const val TIOCSWINSZ = 0x5414L
        const val POLLIN: Short = 1
        const val POLLOUT: Short = 4
        const val SETSIGDEF = 0x04
        const val SETSIGMASK = 0x08
        const val SETSID = 0x80
        const val WNOHANG = 1
    }
}

/** The functions of the C library that a pseudo-terminal takes. */
private object C {
    private val linker = Linker.nativeLinker()
    private val int = ValueLayout.JAVA_INT
    private val long = ValueLayout.JAVA_LONG
    private val short = ValueLayout.JAVA_SHORT
    private val pointer = ValueLayout.ADDRESS

    private fun find(name: String, result: MemoryLayout, vararg arguments: MemoryLayout): MethodHandle? =
        linker.defaultLookup().find(name).map { linker.downcallHandle(it, FunctionDescriptor.of(result, *arguments)) }.orElse(null)

    private fun function(name: String, result: MemoryLayout, vararg arguments: MemoryLayout): MethodHandle =
        find(name, result, *arguments) ?: throw IOException("This system has no $name")

    val openTerminal = function("posix_openpt", int, int)
    val grant = function("grantpt", int, int)
    val unlock = function("unlockpt", int, int)
    val nameOf = function("ptsname_r", int, int, pointer, long)
    val pipe = function("pipe2", int, pointer, int)
    val poll = function("poll", int, pointer, long, int)
    val read = function("read", long, int, pointer, long)
    val write = function("write", long, int, pointer, long)
    val close = function("close", int, int)
    val waitFor = function("waitpid", int, int, pointer, int)

    // int ioctl(int, unsigned long, ...): what comes after the dots is passed another way on some machines.
    val control: MethodHandle = linker.downcallHandle(
        linker.defaultLookup().find("ioctl").orElseThrow { IOException("This system has no ioctl") },
        FunctionDescriptor.of(int, int, long, pointer), Linker.Option.firstVariadicArg(2),
    )

    val attributesInit = function("posix_spawnattr_init", int, pointer)
    val attributesDestroy = function("posix_spawnattr_destroy", int, pointer)
    val setFlags = function("posix_spawnattr_setflags", int, pointer, short)
    val setMask = function("posix_spawnattr_setsigmask", int, pointer, pointer)
    val setDefault = function("posix_spawnattr_setsigdefault", int, pointer, pointer)
    val emptySet = function("sigemptyset", int, pointer)
    val fillSet = function("sigfillset", int, pointer)
    val actionsInit = function("posix_spawn_file_actions_init", int, pointer)
    val actionsDestroy = function("posix_spawn_file_actions_destroy", int, pointer)
    val addOpen = function("posix_spawn_file_actions_addopen", int, pointer, int, pointer, int, int)
    val addDup = function("posix_spawn_file_actions_adddup2", int, pointer, int, int)
    val addCloseFrom = find("posix_spawn_file_actions_addclosefrom_np", int, pointer, int)
    val spawn = function("posix_spawn", int, pointer, pointer, pointer, pointer, pointer, pointer)
}
