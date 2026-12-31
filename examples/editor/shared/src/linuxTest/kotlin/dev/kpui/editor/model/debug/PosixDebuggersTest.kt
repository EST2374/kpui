package dev.kpui.editor.model.debug

import dev.kpui.editor.model.PosixProjectFs
import dev.kpui.editor.model.lsp.PosixLspTransport
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.refTo
import kotlinx.cinterop.toKString
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import platform.posix.getpid
import platform.posix.mkdtemp
import platform.posix.system
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The debuggers for what is no JVM's, over [PosixLinks] and with real programs: that the native
 * editor reaches them. What they do there is in `OtherDebuggersTest`. A language without its
 * tools is left out.
 */
@OptIn(ExperimentalForeignApi::class)
class PosixDebuggersTest {
    private val folder = "/tmp/kpui-debug-XXXXXX".encodeToByteArray().plus(0).let { mkdtemp(it.refTo(0))!!.toKString() }

    private val files = PosixProjectFs

    // Not the editor's own, so that the tests on the JVM can run at the same time.
    private val port = 5100 + getpid() % 800

    @AfterTest
    fun clean() {
        // A program that no debugger reached waits on, and its command names the port, not the folder.
        // One shell each, and brackets: pkill would end the shell that calls it, whose command holds
        // these words too, before that shell came to the rest.
        system("pkill -f '127.0.0.1[:]$port'")
        system("pkill -f 'kpui-debug[-]${folder.substringAfterLast('-')}'")
        system("rm -rf '$folder'")
    }

    private fun debug(name: String, source: String, command: String, evaluated: String) = runBlocking {
        files.write("$folder/$name", source)
        val start = DebugCommands.of(command)!!
        val own = start.command.replace("127.0.0.1:${DebugCommands.PORT}", "127.0.0.1:$port")
        files.write("$folder/start.sh", "cd '$folder'\n$own\n")
        // The shell makes the file of what the program says, but not before this test first reads it.
        files.write("$folder/output.txt", "")
        system("sh '$folder/start.sh' > '$folder/output.txt' 2>&1 &")
        val begin = TimeSource.Monotonic.markNow()
        suspend fun until(what: String, done: suspend () -> Boolean) {
            while (!done()) {
                assertTrue(begin.elapsedNow() < 25.seconds, "$what: " + files.read("$folder/output.txt"))
                delay(20)
            }
        }
        // gdb looks for its program by itself, once.
        if (start.kind == DebugKind.Native) until("gdbserver") { "Listening" in files.read("$folder/output.txt") }
        var debugger: Debugger? = null
        until("the program") { start.kind.connect(PosixLinks, port) { true }.also { debugger = it } != null }
        val line = source.lines().indexOfFirst { "add" in it }
        val run = async { debugger!!.run(mapOf(DebugFile(name, "", "$folder/$name") to setOf(line))) }
        until("the breakpoint") { debugger!!.state == DebugState.Paused }
        assertEquals(line, debugger!!.frames[0].line)
        assertEquals("4", debugger!!.evaluate(evaluated, debugger!!.frames[0]).text)
        debugger!!.stopAt(emptyMap())
        debugger!!.resume()
        assertTrue(run.await())
        until("the end") { "Total: 12" in files.read("$folder/output.txt") }
    }

    @Test
    fun python() {
        if (system("python3 -c 'import debugpy' > /dev/null 2>&1") != 0) return
        debug("shop.py", "out = 0\nfor price in (3, 9):\n    out += price  # add\nprint('Total:', out)\n", "python3 shop.py", "price + 1")
    }

    @Test
    fun javaScript() {
        if (PosixLspTransport.find("node") == null) return
        debug("shop.js", "let out = 0;\nfor (const price of [3, 9]) {\n  out += price; // add\n}\nconsole.log('Total:', out);\n", "node shop.js", "price + 1")
    }

    @Test
    fun c() {
        if (listOf("gdb", "gdbserver", "cc").any { PosixLspTransport.find(it) == null }) return
        debug(
            "shop.c",
            "#include <stdio.h>\nint main(void) {\n    int prices[] = {3, 9}, out = 0;\n    for (int i = 0; i < 2; i++) {\n        out += prices[i]; // add\n    }\n    printf(\"Total: %d\\n\", out);\n    return 0;\n}\n",
            "out=.; cc -g shop.c -o \"\$out/run\" && \"\$out/run\"", "prices[i] + 1",
        )
    }
}
