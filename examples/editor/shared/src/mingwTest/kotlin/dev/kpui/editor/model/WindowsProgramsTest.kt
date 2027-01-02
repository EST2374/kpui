package dev.kpui.editor.model

import dev.kpui.editor.model.lsp.WindowsLspTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Programs on Windows: language servers, the terminal and the browser. */
class WindowsProgramsTest {
    private val powershell = assertNotNull(WindowsPrograms.find("powershell"))

    @Test
    fun wordsAreWrittenAsTheCRuntimeReadsThem() {
        assertEquals("a \"b c\" \"\" \"d\\\"e\" f\\ g\\h", WindowsPrograms.commandLine(listOf("a", "b c", "", "d\"e", "f\\", "g\\h")))
        assertEquals("cmd.exe /d /s /c \"\"C:\\x y\\run.cmd\" \"a & b\" \"c\\\\\"\"", WindowsPrograms.commandLine(listOf("C:\\x y\\run.cmd", "a & b", "c\\")))
        // A batch file reads % even within quotes: refused rather than changed.
        assertFailsWith<IllegalArgumentException> { WindowsPrograms.commandLine(listOf("run.bat", "%PATH%")) }
    }

    @Test
    fun findLooksOnThePathWithItsEndings() {
        assertTrue(WindowsPrograms.find("cmd")!!.endsWith("cmd.exe", ignoreCase = true))
        assertNull(WindowsPrograms.find("kpui-no-such-language-server"))
    }

    @Test
    fun messagesGoThroughTheProcess() = runBlocking {
        // PowerShell sends back what it is given, framing included.
        val transport = WindowsLspTransport(
            listOf(powershell, "-NoProfile", "-Command", "[Console]::OpenStandardInput().CopyTo([Console]::OpenStandardOutput())"), "C:/",
        )
        transport.send("""{"jsonrpc":"2.0","method":"initialized","params":{"text":"Grüße"}}""")
        transport.send("""{"jsonrpc":"2.0","id":1,"method":"shutdown"}""")
        withTimeout(20_000) {
            assertEquals("""{"jsonrpc":"2.0","method":"initialized","params":{"text":"Grüße"}}""", transport.receive())
            assertEquals("""{"jsonrpc":"2.0","id":1,"method":"shutdown"}""", transport.receive())
        }
        transport.close()
        assertNull(withTimeout(5000) { transport.receive() })
    }

    // The folder and a variable of its own, written back as a message; its error output logged.
    private fun answering(value: String) =
        "[Console]::Error.WriteLine('started'); \$b = [Text.Encoding]::UTF8.GetBytes($value); \$o = [Console]::OpenStandardOutput(); " +
            "\$n = [string][char]13 + [char]10; \$h = [Text.Encoding]::ASCII.GetBytes('Content-Length: ' + \$b.Length + \$n + \$n); \$o.Write(\$h, 0, \$h.Length); \$o.Write(\$b, 0, \$b.Length); \$o.Flush()"

    @Test
    fun theServerRunsInTheProjectsFolderAndLogsItsErrorOutput() = runBlocking {
        val lines = Channel<String>(Channel.UNLIMITED)
        val transport = WindowsLspTransport(listOf(powershell, "-NoProfile", "-Command", answering("(Get-Location).Path")), "C:/Windows") { lines.trySend(it) }
        withTimeout(20_000) {
            assertEquals("C:\\Windows", transport.receive())
            assertEquals("started", lines.receive())
            // The process ended: the connection ends with it.
            assertNull(transport.receive())
        }
        transport.close()
    }

    @Test
    fun theServerGetsItsOwnVariables() = runBlocking {
        val environment = mapOf("KPUI_TEST_VALUE" to "with space; \"quotes\" and %PATH%")
        val transport = WindowsLspTransport(listOf(powershell, "-NoProfile", "-Command", answering("\$env:KPUI_TEST_VALUE")), "C:/", environment)
        withTimeout(20_000) {
            // Passed as it is: neither split nor expanded.
            assertEquals("with space; \"quotes\" and %PATH%", transport.receive())
        }
        transport.close()
    }

    @Test
    fun aShellRunsAtAPseudoConsole() = runBlocking {
        if (!WindowsShells.available) return@runBlocking println("no pseudo-console: skipped")
        assertTrue(WindowsShells.name.isNotEmpty(), "name '${WindowsShells.name}'")
        // What a command prints until it ends, and its code.
        suspend fun printed(command: List<String>, columns: Int = 80, rows: Int = 24): Pair<String, Int> {
            val out = StringBuilder()
            val code = withTimeout(30_000) { PtyShell(Told(WindowsPty(command, "C:/Windows", columns, rows))).run { out.append(it.decodeToString()) } }
            return out.toString() to code
        }
        // A console of the size asked for, in the folder asked for, and the exit code.
        val (sized, code) = printed(
            listOf(powershell, "-NoProfile", "-Command", "Write-Host (\$Host.UI.RawUI.WindowSize.Width, \$Host.UI.RawUI.WindowSize.Height, (Get-Location).Path -join ' '); exit 7"),
            100, 30,
        )
        assertTrue("100 30 C:\\Windows" in sized, sized)
        assertEquals(7, code)

println("DIAG TEST before: // A lot of output: all o")
        // A lot of output: all of it, in order, to its end. A pseudo-console is a screen that
        // sends what it shows, so lines that scroll past between two of its frames need not be
        // sent at all: on a busy machine (the whole suite, 2026-12-26) one in the middle was
        // missing, which 23 runs of this alone never lost. What comes is in order, the last
        // line comes, and most of them do.
        val (many, manyCode) = printed(listOf("cmd.exe", "/d", "/c", "for /L %i in (1,1,5000) do @echo line%i."))
        val lines = Regex("line(\\d+)\\.").findAll(many).map { it.groupValues[1].toInt() }.toList()
        assertEquals(0, manyCode)
        assertEquals(5000, lines.lastOrNull(), "the last line")
        assertEquals(lines.sorted(), lines, "in order")
        assertTrue(lines.size > 4000, "${lines.size} lines of 5000")
        println("WINDOWS pseudo-console: ${lines.distinct().size} of 5000 lines")

println("DIAG TEST before: // Typed at, made larger")
        // Typed at, made larger, and hung up on.
        coroutineScope {
            val shell = PtyShell(Told(WindowsPty(listOf(WindowsPrograms.find("pwsh") ?: powershell, "-NoLogo"), "C:/Windows", 80, 24)))
            val out = StringBuilder()
            val running = async { shell.run { out.append(it.decodeToString()) } }
            suspend fun until(text: String) = withTimeout(30_000) { while (text !in out) delay(5) }
            shell.send("echo ('re' + 'ady')\r".encodeToByteArray())
            until("ready")
println("DIAG TEST before: shell.resize(120, 40)")
            shell.resize(120, 40)
            shell.send("echo ('' + \$Host.UI.RawUI.WindowSize.Width + 'x' + \$Host.UI.RawUI.WindowSize.Height)\r".encodeToByteArray())
            until("120x40")
println("DIAG TEST before: // More than one write ta")
            // More than one write takes, in one paste.
            shell.send(("\$t = '" + "x".repeat(99_999) + "'; echo ('' + \$t.Length + ' long')\r").encodeToByteArray())
            until("99999 long")
println("DIAG TEST before: shell.hangUp()")
            shell.hangUp()
            // Ended with the console, whatever code Windows gives for that.
            withTimeout(30_000) { running.await() }
        }
        Unit
    }

    @Test
    fun onlyWebAddressesReachTheBrowserAsTheyAre() = runBlocking {
        val opened = Channel<String>(Channel.UNLIMITED)
        val own = WindowsBrowser.opener
        WindowsBrowser.opener = { opened.trySend(it) }
        try {
            WindowsBrowser.open("C:\\Windows\\System32\\calc.exe")
            WindowsBrowser.open("https://example.org/a b?q=1&r=\"2\"")
            assertEquals("https://example.org/a b?q=1&r=\"2\"", withTimeout(5000) { opened.receive() })
            assertTrue(opened.tryReceive().isFailure, "the program was not opened")
        } finally {
            WindowsBrowser.opener = own
        }
    }
}

// Says what is asked of a terminal and when it answers.
private class Told(private val pty: PtyCalls) : PtyCalls by pty {
    private val began = kotlin.time.TimeSource.Monotonic.markNow()
    private var said = 0
    private fun <T> told(what: String, block: () -> T): T {
        val first = said++ < 300 || what == "close"
        if (first) println("DIAG ${began.elapsedNow()} $what ...")
        return block().also { if (first) println("DIAG ${began.elapsedNow()} $what -> $it") }
    }
    override fun wait(writing: Boolean) = told("wait $writing") { pty.wait(writing) }
    override fun read(buffer: ByteArray, offset: Int) = told("read") { pty.read(buffer, offset) }
    override fun write(bytes: ByteArray, offset: Int) = told("write ${bytes.size - offset}") { pty.write(bytes, offset) }
    override fun close() = told("close") { pty.close() }
}
