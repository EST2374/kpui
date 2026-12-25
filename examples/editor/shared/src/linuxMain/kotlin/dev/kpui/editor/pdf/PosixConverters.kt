package dev.kpui.editor.pdf

import dev.kpui.editor.model.PosixProjectFs
import dev.kpui.editor.model.lsp.PosixLspTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** [Converters] that starts the programs on the `PATH`, for the native editor. */
object PosixConverters : Converters {
    override suspend fun run(program: String, arguments: List<String>, input: ByteArray, complaints: Boolean): Printed? = withContext(Dispatchers.IO) {
        val path = PosixLspTransport.find(program) ?: return@withContext null
        // Waiting for a program cannot be given up from here; coreutils ends one that takes too long.
        val guard = PosixLspTransport.find("timeout")
        if (guard == null) PosixProjectFs.printed(path, arguments, input, complaints)
        else PosixProjectFs.printed(guard, listOf("30", path) + arguments, input, complaints)
    }
}
