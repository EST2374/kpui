package dev.kpui.editor.model.lsp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * A language server as a process on this machine, speaking over its standard input and output
 * with [ContentLengthFraming]. Its error output goes to [log] line by line (servers write their
 * logs there). Closing stops the process; so does the JVM ending.
 */
class ProcessLspTransport(command: List<String>, directory: File, private val log: (String) -> Unit = {}) : LspTransport {
    private val process: Process = ProcessBuilder(command).directory(directory).start()
    private val input = process.inputStream
    private val output = process.outputStream
    private val messages = Channel<String>(Channel.UNLIMITED)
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
            } finally {
                messages.close()
            }
        }, "lsp-out ${command.first()}").apply { isDaemon = true }.start()
        Thread({
            try {
                process.errorStream.bufferedReader().forEachLine(log)
            } catch (closed: IOException) {
                // The process ended.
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

    override fun close() {
        messages.close()
        runCatching { output.close() }
        process.destroy()
        runCatching { Runtime.getRuntime().removeShutdownHook(stopOnExit) }
    }

    companion object {
        /** The full path of [program] on the `PATH`, or `null` when it is not installed. */
        fun find(program: String): File? {
            val names = if (File.separatorChar == '\\') listOf("$program.exe", "$program.cmd", "$program.bat", program) else listOf(program)
            for (folder in System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)) {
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
        fun spec(name: String, languages: Map<String, String>, command: List<String>, log: (String) -> Unit = {}): LanguageServerSpec =
            LanguageServerSpec(name, languages) { root ->
                val program = find(command.first()) ?: File(command.first()).takeIf { it.isFile && it.canExecute() }
                program?.let { ProcessLspTransport(listOf(it.path) + command.drop(1), File(root), log) }
            }

        /**
         * The servers the desktop editor looks for: JetBrains' Kotlin language server
         * (`kotlin-lsp`, from github.com/Kotlin/kotlin-lsp) for Kotlin, clangd for C and C++.
         * Each is used only when installed.
         */
        fun defaults(log: (String) -> Unit = {}): List<LanguageServerSpec> = listOf(
            spec("Kotlin LSP", mapOf(".kt" to "kotlin", ".kts" to "kotlin"), listOf("kotlin-lsp", "--stdio"), log),
            spec("clangd", mapOf(".c" to "c", ".h" to "c", ".cpp" to "cpp", ".cc" to "cpp", ".hpp" to "cpp"), listOf("clangd"), log),
        )
    }
}
