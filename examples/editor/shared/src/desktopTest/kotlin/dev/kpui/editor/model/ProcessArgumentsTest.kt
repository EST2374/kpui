package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ProcessArgumentsTest {
    // How a Windows program's C library reads one argument that is in quotation marks.
    private fun read(line: String): String {
        val out = StringBuilder()
        var quoted = false
        var at = 0
        while (at < line.length) {
            var backslashes = 0
            while (at < line.length && line[at] == '\\') { backslashes++; at++ }
            if (at < line.length && line[at] == '"') {
                repeat(backslashes / 2) { out.append('\\') }
                if (backslashes % 2 == 1) out.append('"') else quoted = !quoted
                at++
            } else {
                repeat(backslashes) { out.append('\\') }
                if (at < line.length) out.append(line[at++])
            }
        }
        assertEquals(false, quoted, line)
        return out.toString()
    }

    @Test
    fun quotationMarksArriveOnWindows() {
        val message = "--message=First\n\nWith \"quotes\", C:\\folder\\ and \\\"both\\\" ü"
        val given = ProcessArguments.of(listOf("commit", "--quiet", "a b", message, "\""), isWindows = true)
        assertEquals(listOf("commit", "--quiet", "a b"), given.take(3), "Java sees to these")
        assertEquals("\"--message=First\n\nWith \\\"quotes\\\", C:\\folder\\ and \\\\\\\"both\\\\\\\" ü\"", given[3])
        assertEquals(message, read(given[3]))
        assertEquals("\"", read(given[4]))
    }

    @Test
    fun elsewhereEachArrivesAsItIs() {
        val arguments = listOf("commit", "--message=Say \"hi\"")
        assertEquals(arguments, ProcessArguments.of(arguments, isWindows = false))
    }
}
