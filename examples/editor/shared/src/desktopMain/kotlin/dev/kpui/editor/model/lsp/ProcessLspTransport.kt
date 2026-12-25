package dev.kpui.editor.model.lsp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * A language server as a process on this machine, speaking over its standard input and output
 * with [ContentLengthFraming], started in [directory] with [environment] added to this
 * program's. Its error output goes to [log] line by line (servers write their logs there).
 * Closing stops the process; so does the JVM ending.
 */
class ProcessLspTransport(
    command: List<String>,
    directory: File,
    environment: Map<String, String> = emptyMap(),
    private val log: (String) -> Unit = {},
) : LspTransport {
    private val process: Process = ProcessBuilder(command).directory(directory).also { it.environment().putAll(environment) }.start()
    private val input = process.inputStream
    private val output = process.outputStream
    private val messages = Channel<String>(Channel.UNLIMITED)
    private val words = LastWords()
    private val writeLock = Any()
    private val stopOnExit = Thread { process.destroy() }

    init {
        Runtime.getRuntime().addShutdownHook(stopOnExit)
        // Blocking reads on threads of their own, so that a server that writes a lot of logs
        // never waits for the editor.
        Thread({
            val decoder = ContentLengthFraming.Decoder()
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    for (message in decoder.feed(buffer, 0, count)) messages.trySend(message)
                }
            } catch (closed: IOException) {
                // The process ended.
            } catch (malformed: IllegalArgumentException) {
                // It writes something else here than messages.
            } finally {
                words.stray = decoder.rest()
                messages.close()
            }
        }, "lsp-out ${command.first()}").apply { isDaemon = true }.start()
        Thread({
            try {
                process.errorStream.bufferedReader().forEachLine {
                    words.add(it)
                    log(it)
                }
            } catch (closed: IOException) {
                // The process ended.
            } finally {
                words.end()
            }
        }, "lsp-err ${command.first()}").apply { isDaemon = true }.start()
    }

    override suspend fun send(message: String) {
        val bytes = ContentLengthFraming.frame(message)
        withContext(Dispatchers.IO) {
            synchronized(writeLock) {
                output.write(bytes)
                output.flush()
            }
        }
    }

    override suspend fun receive(): String? = messages.receiveCatching().getOrNull()

    override suspend fun lastWords(): String? = words.text()

    override fun close() {
        messages.close()
        runCatching { output.close() }
        process.destroy()
        runCatching { Runtime.getRuntime().removeShutdownHook(stopOnExit) }
    }

    companion object {
        private val USUAL_FOLDERS = ServerCommand.usualFolders.map { File(System.getProperty("user.home"), it).path }

        /**
         * The full path of [program] on the `PATH`, or in one of [ServerCommand.usualFolders];
         * `null` when it is not installed.
         */
        fun find(program: String): File? {
            val names = if (File.separatorChar == '\\') listOf("$program.exe", "$program.cmd", "$program.bat", program) else listOf(program)
            for (folder in System.getenv("PATH").orEmpty().split(File.pathSeparatorChar) + USUAL_FOLDERS) {
                if (folder.isEmpty()) continue
                for (name in names) {
                    val file = File(folder, name)
                    if (file.isFile && file.canExecute()) return file
                }
            }
            return null
        }

        /**
         * A server started from [command] (its first word looked up on the `PATH`) in the
         * project's folder; the spec's connect gives `null` when the program is not installed.
         */
        fun spec(
            name: String,
            languages: Map<String, String>,
            command: List<String>,
            log: (String) -> Unit = {},
            environment: Map<String, String> = emptyMap(),
            help: String? = null,
        ): LanguageServerSpec = spec(ServerCommand(name, languages, command, environment, help), log)

        /** [server] as a [LanguageServerSpec] that starts it as a process, when it or one of its others is installed. */
        fun spec(server: ServerCommand, log: (String) -> Unit = {}): LanguageServerSpec =
            LanguageServerSpec(server.name, server.languages, server.help, { root -> server.options(root) { File(it).list().orEmpty().toList() } }, server.isExtra) { root ->
                val command = server.installed(
                    find = { name -> (find(name) ?: File(name).takeIf { it.isFile && it.canExecute() })?.path },
                    exists = { File(it).exists() },
                    resolve = { File(it).canonicalPath.replace('\\', '/') },
                )
                command?.let { ProcessLspTransport(it, File(root), server.environment, log) }
            }

        /** The servers the editor looks for ([ServerCommand.defaults]), each used only when installed. */
        fun defaults(log: (String) -> Unit = {}): List<LanguageServerSpec> = ServerCommand.defaults.map { spec(it, log) }
    }
}
