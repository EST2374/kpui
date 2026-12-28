package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SecretsHost
import dev.kpui.SecretsUnavailableException
import kotlin.coroutines.CoroutineContext
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker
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
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.withContext
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_adddup2
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.O_WRONLY
import platform.posix.SIGPIPE
import platform.posix.SIG_BLOCK
import platform.posix.SIG_SETMASK
import platform.posix.X_OK
import platform.posix.__environ
import platform.posix.access
import platform.posix.close
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getenv
import platform.posix.getpwuid
import platform.posix.getuid
import platform.posix.mkdir
import platform.posix.pid_tVar
import platform.posix.pipe
import platform.posix.pthread_sigmask
import platform.posix.read
import platform.posix.sigaddset
import platform.posix.sigemptyset
import platform.posix.sigset_t
import platform.posix.sigtimedwait
import platform.posix.timespec
import platform.posix.waitpid
import platform.posix.write

// As the JVM's DesktopStorage.configFolder has it; Java's user.home is the account's folder too.
internal actual fun configHome(): String =
    getenv("XDG_CONFIG_HOME")?.toKString()?.takeIf { it.isNotEmpty() } ?: "${userHome()}/.config"

private fun userHome(): String =
    getenv("HOME")?.toKString()?.takeIf { it.isNotEmpty() } ?: getpwuid(getuid())?.pointed?.pw_dir?.toKString() ?: "/"

// 448 is 0700, which the base directory specification asks of a folder a program makes there.
internal actual fun makeFolder(path: String) {
    mkdir(path, 448u)
}

@ExperimentalKpuiApi
internal actual fun keyringSecrets(app: String): SecretsHost? = SecretServiceSecrets(app)

/**
 * Keeps [dev.kpui.Secrets] in the Secret Service of a Linux desktop (GNOME Keyring, KWallet and
 * KeePassXC answer it), which the user's login unlocks. It talks to it through `secret-tool`
 * (libsecret's, in most distributions' `libsecret-tools` or `libsecret` package), as the JVM's
 * host of the same name does, rather than by linking libsecret: the program then starts on a
 * machine without it, and builds without its headers. Without the tool the host is not
 * [available]. Each secret is an item labelled "app: key" with the attributes `kpui-app` and
 * `kpui-key`, so the keyring's own program shows and removes it, and the JVM's build of the
 * program finds it. The secret goes to `secret-tool` on its input, never on its command line.
 *
 * A call waits on a thread of its own, which ends with it: the keyring may ask the user, and
 * that can take a minute.
 */
@ExperimentalKpuiApi
class SecretServiceSecrets internal constructor(
    val app: String,
    private val environment: Map<String, String>,
    // A test's stand-in for secret-tool.
    private val program: String? = null,
) : SecretsHost {
    /** The secrets of the program [app] in the user's keyring. */
    constructor(app: String) : this(app, emptyMap())

    private val tool: String? by lazy {
        program ?: getenv("PATH")?.toKString().orEmpty().split(':')
            .map { "${it.ifEmpty { "." }}/secret-tool" }
            .firstOrNull { access(it, X_OK) == 0 }
    }

    override val available: Boolean get() = tool != null

    override suspend fun read(key: String): String? {
        val result = run(listOf("lookup", "kpui-app", app, "kpui-key", key), input = null, withErrors = false)
        return if (result.code == 0) result.output else null
    }

    override suspend fun write(key: String, value: String) {
        val result = run(listOf("store", "--label=$app: $key", "kpui-app", app, "kpui-key", key), input = value, withErrors = true)
        if (result.code != 0) throw SecretsUnavailableException("The Secret Service refused: ${result.output.trim()}")
    }

    override suspend fun delete(key: String) {
        run(listOf("clear", "kpui-app", app, "kpui-key", key), input = null, withErrors = false)
    }

    private suspend fun run(arguments: List<String>, input: String?, withErrors: Boolean): ToolResult {
        val tool = tool ?: throw SecretsUnavailableException("No secret-tool on this machine: install libsecret's tools")
        // Variables of its own go through env(1), which sets them and runs the tool.
        val command = if (environment.isEmpty()) listOf(tool) + arguments
        else listOf("/usr/bin/env") + environment.map { (name, value) -> "$name=$value" } + tool + arguments
        val thread = OwnThread("kpui-secrets")
        try {
            return withContext(thread) { runAndWait(command, input?.encodeToByteArray(), withErrors) }
                ?: throw SecretsUnavailableException("Could not start secret-tool")
        } finally {
            thread.end()
        }
    }
}

/**
 * Starts [command], gives it [input] and returns what it printed and how it ended, or null if it
 * cannot be started. With [withErrors] what it printed includes its complaints; without, they
 * are dropped. One pipe is read, so a program that prints much cannot stall on the other.
 */
private fun runAndWait(command: List<String>, input: ByteArray?, withErrors: Boolean): ToolResult? = memScoped {
    val toChild = newPipe() ?: return null
    val fromChild = newPipe() ?: run { close(toChild[0]); close(toChild[1]); return null }
    // Only the copies the child gets as 0, 1 and 2 survive its exec; a program started on
    // another thread meanwhile does not inherit these.
    for (fd in toChild + fromChild) fcntl(fd, F_SETFD, FD_CLOEXEC)
    val actions = alloc<posix_spawn_file_actions_t>()
    posix_spawn_file_actions_init(actions.ptr)
    posix_spawn_file_actions_adddup2(actions.ptr, toChild[0], 0)
    posix_spawn_file_actions_adddup2(actions.ptr, fromChild[1], 1)
    if (withErrors) posix_spawn_file_actions_adddup2(actions.ptr, fromChild[1], 2)
    else posix_spawn_file_actions_addopen(actions.ptr, 2, "/dev/null", O_WRONLY, 0u)
    val words = allocArrayOf(command.map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
    val child = alloc<pid_tVar>()
    val started = posix_spawn(child.ptr, command.first(), actions.ptr, null, words, __environ) == 0
    posix_spawn_file_actions_destroy(actions.ptr)
    close(toChild[0])
    close(fromChild[1])
    if (!started) {
        close(toChild[1])
        close(fromChild[0])
        return null
    }
    if (input != null && input.isNotEmpty()) writeAll(toChild[1], input)
    close(toChild[1])
    var output = ByteArray(0)
    val buffer = ByteArray(4096)
    while (true) {
        val count = buffer.usePinned { read(fromChild[0], it.addressOf(0), buffer.size.convert()) }.toInt()
        if (count < 0 && errno == EINTR) continue
        if (count <= 0) break
        output += buffer.copyOf(count)
    }
    close(fromChild[0])
    val status = alloc<IntVar>()
    while (waitpid(child.value, status.ptr, 0) < 0) if (errno != EINTR) return null
    // An exit's code is the status' second byte; a program a signal ended counts as failed.
    val code = if (status.value and 0x7f == 0) status.value shr 8 and 0xff else -1
    ToolResult(code, output.decodeToString())
}

private class ToolResult(val code: Int, val output: String)

private fun newPipe(): IntArray? = memScoped {
    val fds = allocArray<IntVar>(2)
    if (pipe(fds) == 0) intArrayOf(fds[0], fds[1]) else null
}

// A program that ended without reading makes the write raise SIGPIPE, which ends a process by
// default. The signal is held back on this thread and taken off again, so the write just fails
// and the program's own handling of the signal stays as it is.
private fun writeAll(fd: Int, bytes: ByteArray) = memScoped {
    val pipeSignal = alloc<sigset_t>()
    sigemptyset(pipeSignal.ptr)
    sigaddset(pipeSignal.ptr, SIGPIPE)
    val before = alloc<sigset_t>()
    pthread_sigmask(SIG_BLOCK, pipeSignal.ptr, before.ptr)
    var at = 0
    while (at < bytes.size) {
        val count = bytes.usePinned { write(fd, it.addressOf(at), (bytes.size - at).convert()) }.toInt()
        if (count < 0 && errno == EINTR) continue
        if (count <= 0) break
        at += count
    }
    val atOnce = alloc<timespec>()
    atOnce.tv_sec = 0
    atOnce.tv_nsec = 0
    sigtimedwait(pipeSignal.ptr, null, atOnce.ptr)
    pthread_sigmask(SIG_SETMASK, before.ptr, null)
}

/**
 * A thread for one piece of work that blocks. Not `Dispatchers.IO`: on Kotlin/Native each of its
 * threads wakes ten times a second from then on, in a program that may sit still all day.
 */
@OptIn(ObsoleteWorkersApi::class)
private class OwnThread(name: String) : CoroutineDispatcher() {
    // Kotlin's workers are what kotlinx.coroutines builds its threads on, too; there is no newer way to start one.
    private val worker = Worker.start(name = name)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        worker.executeAfter(0L) { block.run() }
    }

    /** Ends the thread once it has done what it was given. */
    fun end() {
        worker.requestTermination(processScheduledJobs = true)
    }
}
