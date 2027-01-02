package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.WindowsPrograms
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.windows.CloseHandle
import platform.windows.HANDLE
import platform.windows.TerminateProcess
import platform.windows.WaitForSingleObject
import platform.windows.INFINITE
import kotlin.concurrent.Volatile

/**
 * A language server as a process on Windows, for the native editor (roadmap E4), as
 * `PosixLspTransport` is on Linux: it speaks over the process's standard input and output with
 * [ContentLengthFraming], and its error output goes to [log] line by line. The process runs in
 * [directory], with [environment] added to the editor's own. Closing ends it; when the editor
 * ends without closing, the server sees its input end and stops by itself.
 */
@OptIn(ExperimentalForeignApi::class)
class WindowsLspTransport(
    command: List<String>,
    directory: String,
    environment: Map<String, String> = emptyMap(),
    private val log: (String) -> Unit = {},
) : LspTransport {
    private val process: HANDLE
    private val input: HANDLE
    private val messages = Channel<String>(Channel.UNLIMITED)
    private val words = LastWords()
    private val writing = Mutex()
    @Volatile private var closed = false

    init {
        val (serverReads, toServer) = WindowsPrograms.pipe()
        val (fromServer, serverWrites) = WindowsPrograms.pipe()
        val (errors, serverComplains) = WindowsPrograms.pipe()
        process = try {
            WindowsPrograms.start(command, directory, environment, serverReads, serverWrites, serverComplains)
        } catch (failure: Exception) {
            for (handle in listOf(toServer, fromServer, errors)) CloseHandle(handle)
            throw failure
        } finally {
            // The server holds its own copies now.
            for (handle in listOf(serverReads, serverWrites, serverComplains)) CloseHandle(handle)
        }
        input = toServer
        // Blocking reads on threads of their own, so that a server that writes a lot of logs
        // never waits for the editor.
        val readers = CoroutineScope(Dispatchers.IO)
        readers.launch {
            val decoder = ContentLengthFraming.Decoder()
            try {
                WindowsPrograms.readAll(fromServer) { bytes, count -> for (message in decoder.feed(bytes, 0, count)) messages.trySend(message) }
            } catch (malformed: IllegalArgumentException) {
                // It writes something else here than messages.
                CloseHandle(fromServer)
            } finally {
                words.stray = decoder.rest()
                messages.close()
            }
        }
        readers.launch {
            var line = ByteArray(1024)
            var size = 0
            WindowsPrograms.readAll(errors) { bytes, count ->
                for (i in 0 until count) {
                    val byte = bytes[i]
                    if (byte == '\n'.code.toByte()) {
                        said(line.decodeToString(0, size).removeSuffix("\r"))
                        size = 0
                    } else {
                        if (size == line.size) line = line.copyOf(size * 2)
                        line[size++] = byte
                    }
                }
            }
            if (size > 0) said(line.decodeToString(0, size).removeSuffix("\r"))
            words.end()
        }
        readers.launch {
            WaitForSingleObject(process, INFINITE)
            CloseHandle(process)
        }
    }

    override suspend fun send(message: String) {
        val bytes = ContentLengthFraming.frame(message)
        writing.withLock {
            withContext(Dispatchers.IO) {
                if (closed) throw IllegalStateException("The language server's connection is closed")
                if (!WindowsPrograms.writeAll(input, bytes)) throw IllegalStateException("The language server stopped")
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
        TerminateProcess(process, 1u)
        CloseHandle(input)
    }

    companion object {
        /** The full path of [program] as Windows finds it ([WindowsPrograms.find]); `null` when it is not installed. */
        fun find(program: String): String? = WindowsPrograms.find(program)

        /**
         * [server] started in the project's folder, its first word looked up on the `PATH`;
         * the spec's connect gives `null` when the program is not installed.
         */
        fun spec(server: ServerCommand, log: (String) -> Unit = {}): LanguageServerSpec =
            LanguageServerSpec(server.name, server.languages, server.help) { root ->
                find(server.command.first())?.let { WindowsLspTransport(listOf(it) + server.command.drop(1), root, server.environment, log) }
            }

        /** The servers the editor looks for ([ServerCommand.defaults]), each used only when installed. */
        fun defaults(log: (String) -> Unit = {}): List<LanguageServerSpec> = ServerCommand.defaults.map { spec(it, log) }
    }
}
