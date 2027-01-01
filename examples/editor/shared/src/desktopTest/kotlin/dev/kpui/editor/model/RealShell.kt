package dev.kpui.editor.model

import java.io.File
import kotlin.test.assertEquals

/**
 * Runs [command] with `sh` in [folder] and gives what it says; it has to succeed. On Windows it is the
 * one of Git. The command goes there in a file: in an argument Windows would lose its quotation marks.
 */
internal fun sh(folder: File, command: String): String {
    val script = File.createTempFile("kpui-sh", ".sh")
    try {
        script.writeText(command)
        val process = ProcessBuilder("sh", script.invariantSeparatorsPath).directory(folder).redirectErrorStream(true).start()
        process.outputStream.close()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "$command: $said")
        return said
    } finally {
        script.delete()
    }
}
