package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class PosixLspTransportTest {
    @Test
    fun messagesGoThroughTheProcess() = runBlocking {
        // cat sends back what it is given, framing included.
        val transport = PosixLspTransport(listOf(PosixLspTransport.find("cat")!!), "/")
        transport.send("""{"jsonrpc":"2.0","method":"initialized","params":{"text":"Grüße"}}""")
        transport.send("""{"jsonrpc":"2.0","id":1,"method":"shutdown"}""")
        withTimeout(5000) {
            assertEquals("""{"jsonrpc":"2.0","method":"initialized","params":{"text":"Grüße"}}""", transport.receive())
            assertEquals("""{"jsonrpc":"2.0","id":1,"method":"shutdown"}""", transport.receive())
        }
        transport.close()
        assertNull(withTimeout(5000) { transport.receive() })
    }

    @Test
    fun theServerRunsInTheProjectsFolderAndLogsItsErrorOutput() = runBlocking {
        val lines = Channel<String>(Channel.UNLIMITED)
        val script = "echo started >&2; printf 'Content-Length: %d\\r\\n\\r\\n%s' \${#PWD} \"\$PWD\""
        val transport = PosixLspTransport(listOf("/bin/sh", "-c", script), "/tmp") { lines.trySend(it) }
        withTimeout(5000) {
            assertEquals("/tmp", transport.receive())
            assertEquals("started", lines.receive())
            // The process ended: the connection ends with it.
            assertNull(transport.receive())
        }
        transport.close()
    }

    @Test
    fun findLooksOnThePath() {
        assertNotNull(PosixLspTransport.find("sh"))
        assertNull(PosixLspTransport.find("kpui-no-such-language-server"))
    }
}
