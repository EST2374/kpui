package dev.kpui.editor.desktop

import dev.kpui.editor.model.PtyShell
import dev.kpui.editor.model.checkShells
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinuxShellsTest {
    @Test
    fun aRealShellRunsAtATerminal() = runBlocking {
        if (!LinuxShells.available) return@runBlocking
        val files = openFiles()
        assertTrue(LinuxShells.name.isNotEmpty())
        checkShells("/usr/lib") { command, columns, rows -> PtyShell(LinuxPty(command, columns, rows)) }
        assertEquals(files, openFiles(), "every terminal was closed")
    }

    // The terminals and pipes this process has open.
    private fun openFiles(): Int = File("/proc/self/fd").listFiles().orEmpty().count { file ->
        val opened = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrDefault("")
        opened.startsWith("pipe:") || opened.contains("ptmx")
    }
}
