package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.signal
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
class PosixShellsTest {
    @Test
    fun aRealShellRunsAtATerminal() = runBlocking {
        // As the editor does once a language server runs.
        signal(SIGPIPE, SIG_IGN)
        assertTrue(PosixShells.name.isNotEmpty())
        checkShells("/usr/lib") { command, columns, rows -> PtyShell(PosixPty(command, columns, rows)) }
    }
}
