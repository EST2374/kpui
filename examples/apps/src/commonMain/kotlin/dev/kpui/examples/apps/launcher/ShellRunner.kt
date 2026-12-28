package dev.kpui.examples.apps.launcher

import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

/**
 * Runs commands with the program [shell], which takes them after `-c` as every POSIX shell does,
 * in the folder [home]. It may do what this app may and no more, and there is nobody to answer a
 * command that asks for something: its input is empty.
 */
class ShellRunner(private val shell: String, private val home: File, private val temp: File? = null) : CommandRunner {
    override fun run(command: String): Flow<CommandEvent> = callbackFlow {
        home.mkdirs()
        val process = ProcessBuilder(shell, "-c", command).directory(home).redirectErrorStream(true).apply {
            environment()["HOME"] = home.path
            environment()["TERM"] = "dumb"
            if (temp != null) environment()["TMPDIR"] = temp.path
        }.start()
        process.outputStream.close()
        thread(isDaemon = true, name = "kpui-command") {
            try {
                // Closed as soon as nobody listens: what the shell started and left behind ends
                // when it writes the next time.
                InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                    val chars = CharArray(CHUNK)
                    while (true) {
                        var count = reader.read(chars)
                        if (count < 0) break
                        while (count < CHUNK && reader.ready()) {
                            val more = reader.read(chars, count, CHUNK - count)
                            if (more < 0) break
                            count += more
                        }
                        if (trySendBlocking(CommandEvent.Output(String(chars, 0, count))).isClosed) return@thread
                    }
                }
                trySendBlocking(CommandEvent.Ended(process.waitFor()))
            } catch (_: IOException) {
                // Ended from here while it was read.
            } finally {
                close()
            }
        }
        awaitClose { process.destroy() }
    }.buffer(1).flowOn(Dispatchers.IO)

    private companion object {
        const val CHUNK = 1 shl 15
    }
}
