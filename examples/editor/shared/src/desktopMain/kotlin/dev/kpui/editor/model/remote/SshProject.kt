package dev.kpui.editor.model.remote

import dev.kpui.editor.model.GitAnswer
import dev.kpui.editor.model.GitCall
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.debug.ByteLink
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ProcessLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A project on another machine, reached with this machine's own `ssh` program, as Zed and
 * VS Code open remote folders but without a program of the editor's on the other side: the
 * files go over SFTP ([SshFs]), and `git`, the language [servers] and the terminal ([shells])
 * are started there by `ssh`, so the code is read, built and run where it lies.
 *
 * `ssh` signs in as it does in a terminal, with the user's keys, agent and `~/.ssh/config`;
 * the editor types no password, and a machine it has not met before has to be met in a terminal
 * first. [root] is the project's folder there, [file] a file to open in it where the address
 * named one, and [machine] what was found there.
 */
class SshProject private constructor(
    val address: SshAddress, val root: String, val file: String?, val fs: SshFs, val machine: SshMachine,
    val servers: List<LanguageServerSpec>, private val session: SshSession, private val work: CoroutineScope,
) : AutoCloseable {
    /** The terminal of the project: the user's shell on the other machine, in terminals that [local] starts here. */
    fun shells(local: Shells): Shells = SshShells(local, System.getProperty("user.home"), machine.shell) { remote -> session.command(remote = remote, terminal = true) }

    /** Ends the connection to the files; language servers and terminals end with their own. */
    override fun close() {
        fs.close()
        work.cancel()
    }

    companion object {
        /**
         * Connects to [address] and looks at what is there: throws a [RemoteException] that says
         * why where it cannot. Of [commands] the project gets the language servers that are
         * installed on that machine; their error output goes to [log]. [options] are more
         * words for every `ssh` that is started, as `-F` with a settings file.
         */
        suspend fun open(
            address: SshAddress, commands: List<ServerCommand> = ServerCommand.defaults, log: (String) -> Unit = {}, options: List<String> = emptyList(),
        ): SshProject {
            val session = SshSession(address, options)
            // Off the UI thread, whoever asks: answers are taken while the window waits for one.
            val work = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                // The files first: that signs in, and what follows shares the connection.
                var first: Sftp? = session.sftp(work)
                val names = commands.flatMap { server -> (listOf(server.command) + server.others).map { it.first() } } + "git"
                val asked = session.run(SshMachine.script(names))
                val machine = SshMachine.parse(asked.printed.decodeToString())
                    ?: throw RemoteException(ShellWords.reason(asked.complaints, address) ?: "${address.host} did not say what it has: is there a sh?")
                val fs = SshFs(work, if ("git" in machine.programs) { call -> session.git(call, machine) } else null) {
                    first?.also { first = null } ?: session.sftp(work)
                }
                val real = fs.realPath(address.path ?: ".")
                val isFolder = fs.isFolder(real) ?: throw RemoteException("There is no $real on ${address.host}")
                val root = if (isFolder) real else SshFs.parent(real) ?: "/"
                val servers = commands.mapNotNull { server ->
                    val command = machine.installed(server) ?: return@mapNotNull null
                    val options = { at: String -> server.options(at) { folder -> namesIn(fs, folder) } }
                    LanguageServerSpec(server.name, server.languages, server.help, options, server.isExtra) { at ->
                        val variables = server.environment.entries.joinToString("") { "${it.key}=${ShellWords.quoted(it.value)} " }
                        val script = machine.withPath("cd -- ${ShellWords.quoted(at)} && ${variables}exec ${ShellWords.line(command)}")
                        try {
                            ProcessLspTransport(session.command(remote = ShellWords.forAnyShell(script)), File(System.getProperty("user.home")), session.environment, log)
                        } catch (missing: IOException) {
                            null
                        }
                    }
                }
                return SshProject(address, root, real.takeUnless { isFolder }, fs, machine, servers, session, work)
            } catch (failure: Throwable) {
                work.cancel()
                throw failure
            }
        }

        // What a server's settings ask about a folder, which they do without waiting: a short look, or nothing.
        private fun namesIn(fs: SshFs, folder: String): List<String> = runBlocking {
            withTimeoutOrNull(2_000) {
                try {
                    fs.list(folder).map { it.name }
                } catch (missing: RemoteException) {
                    null
                }
            }.orEmpty()
        }
    }
}

/** How `ssh` is started for [address], and what the editor has it do: the files' connection, single commands, `git`. */
internal class SshSession(private val address: SshAddress, private val options: List<String> = emptyList(), private val shared: String? = sharedSocket()) {
    // Where the desktop has a window that asks for a password or about a new machine, ssh may use it.
    private val askable = System.getenv("SSH_ASKPASS") != null

    /** What every `ssh` gets beside this program's environment. */
    val environment: Map<String, String> = if (askable) mapOf("SSH_ASKPASS_REQUIRE" to "prefer") else emptyMap()

    /** The words of an `ssh` for a [remote] command line, a [subsystem], or a [terminal]; see [SshAddress.command]. */
    fun command(remote: String? = null, subsystem: String? = null, terminal: Boolean = false): List<String> {
        val words = address.command(remote, subsystem, terminal, shared, askable)
        return listOf(words.first()) + options + words.drop(1)
    }

    private fun start(command: List<String>): Process = try {
        ProcessBuilder(command).also { it.environment() += environment }.start()
    } catch (missing: IOException) {
        throw RemoteException("There is no ssh program on this machine: ${missing.message}")
    }

    /** A new connection to the machine's files, signed in and greeted. */
    suspend fun sftp(scope: CoroutineScope): Sftp = withContext(Dispatchers.IO) {
        val process = start(command(subsystem = "sftp"))
        val complaints = Complaints(process.errorStream)
        val link = ProcessLink(process)
        val sftp = Sftp(link, scope)
        try {
            sftp.start {
                // Its last words come as it ends, and may still be on their way here when it has
                // ended; one that goes on has said what it had to.
                val said = withContext(Dispatchers.IO) { complaints.text(wait = process.waitFor(2, TimeUnit.SECONDS)) }
                ShellWords.reason(said, address)
            }
        } catch (failure: Throwable) {
            link.close()
            throw failure
        }
        sftp
    }

    /** What a run of a script ended with: its [exit] code, what it [printed], and the [complaints] of it and of `ssh`. */
    class Ran(val exit: Int, val printed: ByteArray, val complaints: String)

    /** Runs [script], written for `sh`, on the machine, with [input] to read; one that is [long] goes there as what `sh` reads, and can read nothing itself. */
    suspend fun run(script: String, input: ByteArray? = null, long: Boolean = false): Ran = withContext(Dispatchers.IO) {
        val process = start(command(remote = if (long) "exec sh" else ShellWords.forAnyShell(script)))
        try {
            val complaints = Complaints(process.errorStream)
            // Written beside the reading: a program may print before it has read everything.
            val writing = thread(isDaemon = true, name = "ssh-in") {
                try {
                    process.outputStream.use { out -> (if (long) script.encodeToByteArray() else input)?.let { out.write(it) } }
                } catch (closed: IOException) {
                    // It ended without reading all of it.
                }
            }
            val printed = process.inputStream.readBytes()
            val exit = process.waitFor()
            writing.join()
            Ran(exit, printed, complaints.text(wait = true))
        } finally {
            process.destroy()
        }
    }

    /** One run of `git` on the machine; `null` where it is not installed there. */
    suspend fun git(call: GitCall, machine: SshMachine): GitAnswer? {
        val variables = call.environment.entries.joinToString("") { "${it.key}=${ShellWords.quoted(it.value)} " }
        val script = machine.withPath("${variables}exec git ${ShellWords.line(call.arguments)}" + if (call.complaints) " 2>&1" else " 2>/dev/null")
        // A command line carries only so much; what is longer goes as input, where nothing else has to.
        val long = script.length > LONGEST_LINE
        if (long && call.input != null) return GitAnswer(false, "That is more than one command over SSH carries")
        val ran = run(script, call.input?.encodeToByteArray(), long)
        return when {
            ran.exit == NOT_FOUND -> null
            ran.exit == SSH_FAILED && ran.printed.isEmpty() && ran.complaints.isNotBlank() ->
                GitAnswer(false, ShellWords.reason(ran.complaints, address) ?: ran.complaints.trim())
            else -> GitAnswer(ran.exit == 0, ran.printed)
        }
    }

    // What ssh writes for people, collected as it comes.
    private class Complaints(stream: InputStream) {
        private val bytes = ByteArrayOutputStream()
        private val reading = thread(isDaemon = true, name = "ssh-err") {
            val buffer = ByteArray(4096)
            try {
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    synchronized(bytes) { bytes.write(buffer, 0, count) }
                }
            } catch (closed: IOException) {
                // The process ended.
            }
        }

        fun text(wait: Boolean = false): String {
            if (wait) reading.join(1_000)
            return synchronized(bytes) { bytes.toString(Charsets.UTF_8) }
        }
    }

    // The input and output of a process as a link for bytes.
    private class ProcessLink(private val process: Process) : ByteLink {
        private val input = process.inputStream
        private val output = process.outputStream
        private val buffer = ByteArray(64 * 1024)

        override suspend fun send(bytes: ByteArray) = withContext(Dispatchers.IO) {
            output.write(bytes)
            output.flush()
        }

        override suspend fun receive(): ByteArray? = withContext(Dispatchers.IO) {
            val count = try {
                input.read(buffer)
            } catch (closed: IOException) {
                -1
            }
            if (count < 0) null else buffer.copyOf(count)
        }

        override fun close() {
            process.destroy()
        }

        override fun close(last: ByteArray) {
            try {
                output.write(last)
                output.flush()
            } catch (closed: IOException) {
                // Gone already.
            }
            close()
        }
    }

    companion object {
        private const val NOT_FOUND = 127
        private const val SSH_FAILED = 255
        private const val LONGEST_LINE = 100_000

        /**
         * Where the socket goes over which all of the editor's `ssh` to one machine share a
         * connection (`%C` is ssh's own name for the machine, user and port): a folder that is
         * the user's alone. `null` where there is none, or on Windows, whose ssh cannot share.
         */
        fun sharedSocket(): String? {
            if (File.separatorChar == '\\') return null
            val folder = System.getenv("XDG_RUNTIME_DIR")?.let(::File)?.takeIf { it.isDirectory && it.canWrite() }
                ?: File(System.getProperty("user.home"), ".ssh").takeIf { it.isDirectory && it.canWrite() }
                ?: return null
            // ssh reads the option's value as words.
            return File(folder, "kpui-editor-%C").path.takeUnless { path -> path.any { it.isWhitespace() } }
        }
    }
}
