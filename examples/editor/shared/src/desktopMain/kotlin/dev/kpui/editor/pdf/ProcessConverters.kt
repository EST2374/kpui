package dev.kpui.editor.pdf

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** [Converters] that starts the programs on the `PATH`. */
object ProcessConverters : Converters {
    private const val PATIENCE = 30_000L

    override suspend fun run(program: String, arguments: List<String>, input: ByteArray, complaints: Boolean): Printed? = withContext(Dispatchers.IO) {
        val builder = ProcessBuilder(listOf(program) + arguments)
        if (complaints) builder.redirectErrorStream(true) else builder.redirectError(ProcessBuilder.Redirect.DISCARD)
        val process = try {
            builder.start()
        } catch (missing: IOException) {
            return@withContext null
        }
        withTimeoutOrNull(PATIENCE) {
            coroutineScope {
                // Reading cannot be cancelled, but it ends with the program: for one that takes
                // too long, and for a page that nobody looks at any more.
                val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        process.destroyForcibly()
                    }
                }
                // Beside the reading, since a program may print before it has read everything.
                launch {
                    try {
                        process.outputStream.use { it.write(input) }
                    } catch (ended: IOException) {
                        // It knows enough already.
                    }
                }
                val bytes = try {
                    process.inputStream.readBytes()
                } catch (ended: IOException) {
                    ByteArray(0)
                }
                val isFine = process.waitFor(PATIENCE, TimeUnit.MILLISECONDS) && process.exitValue() == 0
                guard.cancel()
                Printed(isFine, bytes)
            }
        } ?: Printed(false, ByteArray(0))
    }
}
