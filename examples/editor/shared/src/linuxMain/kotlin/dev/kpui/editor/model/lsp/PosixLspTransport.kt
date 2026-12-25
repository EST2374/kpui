package dev.kpui.editor.model.lsp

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
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_OK
import platform.posix.F_SETFD
import platform.posix.SIGPIPE
import platform.posix.SIGTERM
import platform.posix.SIG_IGN
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.X_OK
import platform.posix.__environ
import platform.posix.access
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.free
import platform.posix.getenv
import platform.posix.kill
import platform.posix.opendir
import platform.posix.pipe
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.signal
import platform.posix.stat
import platform.posix.strerror
import platform.posix.waitpid

/**
 * A language server as a process on this machine, for the native editor (roadmap E4), as
 * `ProcessLspTransport` is on the JVM: it speaks over the process's standard input and output
 * with [ContentLengthFraming], and its error output goes to [log] line by line. The process runs
 * in [directory], with [environment] added to the editor's own. Closing stops it; when the editor ends without closing, the server sees its
 * input end and stops by itself.
 */
@OptIn(ExperimentalForeignApi::class)
class PosixLspTransport(
    command: List<String>,
    directory: String,
    environment: Map<String, String> = emptyMap(),
    private val log: (String) -> Unit = {},
) : LspTransport {
    private val pid: Int
    private val input: Int
    private val messages = Channel<String>(Channel.UNLIMITED)
    private val words = LastWords()
    private val writing = Mutex()
    @Volatile private var closed = false

    init {
        // A server that is gone makes writing to its input raise SIGPIPE, which ends a program
        // by default; the JVM ignores it, and so does the editor: the write fails instead.
        signal(SIGPIPE, SIG_IGN)
        val toServer = newPipe()
        val fromServer = newPipe()
        val errors = newPipe()
        // Only the copies the child gets as 0, 1 and 2 survive its exec (dup2 drops the flag);
        // servers started later do not inherit this one's pipes.
        for (fd in toServer + fromServer + errors) fcntl(fd, F_SETFD, FD_CLOEXEC)
        pid = memScoped {
            val actions = alloc<posix_spawn_file_actions_t>()
            posix_spawn_file_actions_init(actions.ptr)
            posix_spawn_file_actions_adddup2(actions.ptr, toServer[0], 0)
            posix_spawn_file_actions_adddup2(actions.ptr, fromServer[1], 1)
            posix_spawn_file_actions_adddup2(actions.ptr, errors[1], 2)
            // posix_spawn has no working directory before glibc 2.29's addchdir_np, which
            // Kotlin/Native's sysroot lacks: the shell changes to it and replaces itself with
            // the server. The folder and the command are arguments, never parsed as shell code.
            // Variables of its own go through env(1), which sets them and runs the command.
            val arguments = if (environment.isEmpty()) {
                listOf("/bin/sh", "-c", "cd -- \"\$0\" && exec \"\$@\"", directory) + command
            } else {
                listOf("/bin/sh", "-c", "cd -- \"\$0\" && exec env \"\$@\"", directory) +
                    environment.map { (name, value) -> "$name=$value" } + command
            }
            val argv = allocArrayOf(arguments.map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
            val child = alloc<IntVar>()
            val result = posix_spawn(child.ptr, "/bin/sh", actions.ptr, null, argv, __environ)
            posix_spawn_file_actions_destroy(actions.ptr)
            platform.posix.close(toServer[0])
            platform.posix.close(fromServer[1])
            platform.posix.close(errors[1])
            if (result != 0) {
                platform.posix.close(toServer[1])
                platform.posix.close(fromServer[0])
                platform.posix.close(errors[0])
                throw IllegalStateException("Cannot start ${command.first()}: ${strerror(result)?.toKString()}")
            }
            child.value
        }
        input = toServer[1]
        // Blocking reads on threads of their own, so that a server that writes a lot of logs
        // never waits for the editor. Each reader closes its end once the process has ended.
        val readers = CoroutineScope(Dispatchers.IO)
        readers.launch {
            val decoder = ContentLengthFraming.Decoder()
            try {
                readAll(fromServer[0]) { bytes, count -> for (message in decoder.feed(bytes, 0, count)) messages.trySend(message) }
            } catch (malformed: IllegalArgumentException) {
                // It writes something else here than messages.
            } finally {
                platform.posix.close(fromServer[0])
                words.stray = decoder.rest()
                messages.close()
                // Collects the process, so that it does not stay behind as a zombie.
                waitpid(pid, null, 0)
            }
        }
        readers.launch {
            var line = ByteArray(1024)
            var size = 0
            readAll(errors[0]) { bytes, count ->
                for (i in 0 until count) {
                    val byte = bytes[i]
                    if (byte == '\n'.code.toByte()) {
                        said(line.decodeToString(0, size))
                        size = 0
                    } else {
                        if (size == line.size) line = line.copyOf(size * 2)
                        line[size++] = byte
                    }
                }
            }
            if (size > 0) said(line.decodeToString(0, size))
            words.end()
            platform.posix.close(errors[0])
        }
    }

    override suspend fun send(message: String) {
        val bytes = ContentLengthFraming.frame(message)
        writing.withLock {
            withContext(Dispatchers.IO) {
                if (closed) throw IllegalStateException("The language server's connection is closed")
                var written = 0
                while (written < bytes.size) {
                    val count = bytes.usePinned { platform.posix.write(input, it.addressOf(written), (bytes.size - written).convert()) }
                    if (count < 0L) {
                        if (errno == EINTR) continue
                        throw IllegalStateException("The language server stopped: ${strerror(errno)?.toKString()}")
                    }
                    written += count.toInt()
                }
            }
        }
    }

    private fun said(line: String) {
        words.add(line)
        log(line)
    }

    override suspend fun receive(): String? = messages.receiveCatching().getOrNull()

    override suspend fun lastWords(): String? = words.text()

    override fun close() {
        if (closed) return
        closed = true
        messages.close()
        kill(pid, SIGTERM)
        platform.posix.close(input)
    }

    companion object {
        /**
         * The full path of [program] on the `PATH`, or in `~/.dotnet/tools` or `~/.local/bin`
         * (or [program] itself when it is a path); `null` when it is not installed.
         */
        fun find(program: String): String? {
            if ('/' in program) return program.takeIf { isProgram(it) }
            val path = getenv("PATH")?.toKString().orEmpty()
            val home = getenv("HOME")?.toKString()
            val usual = if (home.isNullOrEmpty()) emptyList() else ServerCommand.usualFolders.map { "$home/$it" }
            for (folder in path.split(':') + usual) {
                if (folder.isEmpty()) continue
                val candidate = "$folder/$program"
                if (isProgram(candidate)) return candidate
            }
            return null
        }

        /**
         * [server] started in the project's folder, its first word looked up on the `PATH`;
         * the spec's connect gives `null` when the program is not installed.
         */
        fun spec(server: ServerCommand, log: (String) -> Unit = {}): LanguageServerSpec =
            LanguageServerSpec(server.name, server.languages, server.help, { root -> server.options(root, ::namesIn) }, server.isExtra) { root ->
                val command = server.installed(::find, exists = { access(it, F_OK) == 0 }, resolve = ::resolved)
                command?.let { PosixLspTransport(it, root, server.environment, log) }
            }

        /** The servers the editor looks for ([ServerCommand.defaults]), each used only when installed. */
        fun defaults(log: (String) -> Unit = {}): List<LanguageServerSpec> = ServerCommand.defaults.map { spec(it, log) }

        // The file that [path] leads to when it is a link, as those in npm's folder of programs are.
        private fun resolved(path: String): String {
            val real = realpath(path, null) ?: return path
            return try {
                real.toKString()
            } finally {
                free(real)
            }
        }

        private fun namesIn(folder: String): List<String> {
            val dir = opendir(folder) ?: return emptyList()
            try {
                return generateSequence { readdir(dir)?.pointed?.d_name?.toKString() }.filter { it != "." && it != ".." }.toList()
            } finally {
                closedir(dir)
            }
        }

        private fun isProgram(path: String): Boolean = memScoped {
            val info = alloc<stat>()
            stat(path, info.ptr) == 0 && (info.st_mode.toInt() and S_IFMT) == S_IFREG && access(path, X_OK) == 0
        }

        private fun newPipe(): IntArray = memScoped {
            val fds = allocArray<IntVar>(2)
            check(pipe(fds) == 0) { "No pipe: ${strerror(errno)?.toKString()}" }
            intArrayOf(fds[0], fds[1])
        }

        // Reads [fd] until its end, handing each piece to [take].
        private inline fun readAll(fd: Int, take: (ByteArray, Int) -> Unit) {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = buffer.usePinned { platform.posix.read(fd, it.addressOf(0), buffer.size.convert()) }
                if (count < 0L && errno == EINTR) continue
                if (count <= 0L) return
                take(buffer, count.toInt())
            }
        }
    }
}
