package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
    fun theServerGetsItsOwnVariables() = runBlocking {
        val script = "printf 'Content-Length: %d\\r\\n\\r\\n%s' \${#KPUI_TEST_VALUE} \"\$KPUI_TEST_VALUE\""
        val environment = mapOf("KPUI_TEST_VALUE" to "with space; \$HOME")
        val transport = PosixLspTransport(listOf("/bin/sh", "-c", script), "/tmp", environment)
        withTimeout(5000) {
            // Passed as it is: neither split at the space nor expanded by a shell.
            assertEquals("with space; \$HOME", transport.receive())
        }
        transport.close()
    }

    @Test
    fun aSpecTakesTheFirstServerThatIsThere() = runBlocking {
        // "cat" is there, and the names in the root folder are read for the settings.
        val server = ServerCommand("Any", mapOf(".x" to "x"), listOf("no-such-server"), others = listOf(listOf("cat", "-u")), options = { root, namesIn -> ServerOptions(mapOf("names" to namesIn(root))) })
        val spec = PosixLspTransport.spec(server)
        assertNotNull(spec.connect("/")).close()
        val names = spec.options("/").settings["names"] as List<*>
        assertTrue("tmp" in names && "." !in names, names.toString())
        assertEquals(emptyList<String>(), spec.options("/no/such/folder").settings["names"])
        assertNull(PosixLspTransport.spec(ServerCommand("None", mapOf(".x" to "x"), listOf("no-such-server"))).connect("/"))
    }

    @Test
    fun aServerThatStopsLeavesItsLastLines() = runBlocking {
        fun run(script: String) = PosixLspTransport(listOf("/bin/sh", "-c", script), "/tmp")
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
        // The blank line ends what could be a message's header: the rest comes when that was read.
        val other = PosixLspTransport(listOf("/bin/sh", "-c", "printf 'Usage: tool\\r\\n\\r\\n'; sleep 0.3; echo file"), "/tmp")
        withTimeout(5000) {
            assertNull(other.receive())
            assertEquals("Usage: tool\nfile", other.lastWords())
        }
        other.close()
    }

    @Test
    fun findLooksOnThePath() {
        assertNotNull(PosixLspTransport.find("sh"))
        assertNull(PosixLspTransport.find("kpui-no-such-language-server"))
    }
}
