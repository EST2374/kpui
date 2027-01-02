package dev.kpui.examples.platform

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** [Programs] on the desktop's JVM. */
object JavaPrograms : Programs {
    override fun variable(name: String): String? = System.getenv(name)?.takeIf { it.isNotEmpty() }

    override fun run(command: List<String>): String? = try {
        val printed = File.createTempFile("kpui-", ".txt")
        try {
            // Into a file, since a pipe is full after some pages, and waits for the last of its writers.
            val process = ProcessBuilder(command).redirectOutput(printed).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process.outputStream.close()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else {
                printed.readText().takeIf { process.exitValue() == 0 }
            }
        } finally {
            printed.delete()
        }
    } catch (_: java.io.IOException) {
        null
    }
}

/** A [HeldFile] on the JVM. Throws an [IOException] when [file] cannot be made, as in a folder that is not there. */
class JavaHeldFile(file: File) : HeldFile {
    private val held = RandomAccessFile(file, "rw").also {
        try {
            it.channel.lock()
        } catch (e: java.io.IOException) {
            it.close()
            throw e
        }
    }

    override fun read(): String {
        val bytes = ByteArray(held.length().toInt())
        held.seek(0)
        held.readFully(bytes)
        return bytes.decodeToString()
    }

    override fun write(text: String) {
        held.setLength(0)
        held.write(text.encodeToByteArray())
    }

    override fun close() = held.close()
}
