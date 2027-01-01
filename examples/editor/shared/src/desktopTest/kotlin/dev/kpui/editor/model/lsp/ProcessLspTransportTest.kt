package dev.kpui.editor.model.lsp

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a server's process leaves behind when it stops, as `PosixLspTransportTest` checks it for the native editor. */
class ProcessLspTransportTest {
    private fun run(script: String) = ProcessLspTransport(listOf("/bin/sh", "-c", script), File("/tmp"))

    @Test
    fun aServerThatStopsLeavesItsLastLines() = runBlocking {
        if (!File("/bin/sh").exists()) return@runBlocking
        val expired = run("echo starting >&2; echo; echo 'This build has expired.' >&2; printf 'Get a new one' >&2; exit 7")
        withTimeout(5000) {
            assertNull(expired.receive())
            assertEquals("starting\nThis build has expired.\nGet a new one", expired.lastWords())
            // Not a language server at all: what it printed is as good a reason.
            val other = run("printf 'Usage: tool\\r\\n\\r\\nfile\\n'")
            assertNull(other.receive())
            assertEquals("Usage: tool\nfile", other.lastWords())
            // Something it started keeps the output open: that is not waited for.
            val held = run("echo gone >&2; exec 1>&-; sleep 3")
            assertNull(held.receive())
            assertEquals("gone", held.lastWords())
            for (transport in listOf(expired, other, held)) transport.close()
        }
    }

    @Test
    fun whatAProgramGoesOnToPrintIsKept() = runBlocking {
        if (!File("/bin/sh").exists()) return@runBlocking
        // The blank line ends what could be a message's header: the rest comes when that was read.
        val other = run("printf 'Usage: tool\\r\\n\\r\\n'; sleep 0.3; echo file")
        withTimeout(5000) {
            assertNull(other.receive())
            assertEquals("Usage: tool\nfile", other.lastWords())
        }
        other.close()
    }
}
