package dev.kpui.editor.model.debug

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** [JvmDebugger] with a real JVM that runs [Debuggee]. */
class JvmDebuggerTest {
    private val source = File("src/desktopTest/kotlin/dev/kpui/editor/model/debug/Debuggee.kt").readLines()
    private val file = DebugFile("Debuggee.kt", "dev.kpui.editor.model.debug")

    private fun line(name: String): Int = source.indexOfFirst { it.endsWith("// $name") }.also { assertTrue(it >= 0, name) }

    private class Session(val debugger: JvmDebugger, val output: StringBuilder, private val scope: CoroutineScope) {
        private var changed = CompletableDeferred<Unit>()

        init {
            debugger.onChange = { changed.complete(Unit) }
        }

        suspend fun until(state: DebugState) = withTimeout(20_000) {
            while (debugger.state != state) {
                changed.await()
                changed = CompletableDeferred()
            }
        }

        /** Where the program is held after [go]: the line, from 0. */
        suspend fun stopAfter(go: suspend () -> Unit): Int {
            go()
            // A stop that was waiting is there at once.
            until(DebugState.Paused)
            return debugger.frames.first().line
        }
    }

    private fun debug(vararg stops: String, arguments: List<String> = emptyList(), test: suspend Session.() -> Unit) = runBlocking {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(
            listOf(java, "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:0", "-cp", System.getProperty("java.class.path"), Debuggee::class.java.name) + arguments,
        ).redirectErrorStream(true).start()
        try {
            val lines = process.inputStream.bufferedReader()
            // A JVM with options from its surroundings says so first.
            val port = generateSequence { lines.readLine() }.first { it.startsWith("Listening for transport") }.substringAfterLast(' ').toInt()
            val output = StringBuilder()
            Thread { runCatching { lines.forEachLine { synchronized(output) { output.appendLine(it) } } } }.apply { isDaemon = true }.start()
            val link = assertNotNull(SocketLinks.connect(port))
            val debugger = JvmDebugger(link)
            val session = Session(debugger, output, this)
            val run = launch { assertTrue(debugger.run(mapOf(file to stops.map { line(it) }.toSet()))) }
            session.test()
            debugger.leave()
            run.join()
        } finally {
            process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun stopsAtALineAndGoesOnToTheNext() = debug("first", "after add") {
        until(DebugState.Paused)
        assertEquals(line("first"), debugger.frames.first().line)
        assertEquals("main", debugger.frames.first().function)
        assertEquals(file, debugger.frames.first().file)
        assertEquals("main", debugger.thread?.name)
        assertEquals("", output.toString())
        assertEquals(setOf(line("first"), line("after add")), debugger.bound[file])
        assertEquals(line("after add"), stopAfter { debugger.resume() })
        assertEquals("42", debugger.variables(debugger.frames.first()).first { it.name == "sum" }.text)
        debugger.resume()
        until(DebugState.Ended)
        assertTrue("done" in output.toString(), output.toString())
    }

    @Test
    fun steps() = debug("before add") {
        until(DebugState.Paused)
        assertEquals(line("in add"), stopAfter { debugger.step(DebugStep.Into) })
        assertEquals(listOf("add", "main"), debugger.frames.map { it.function })
        assertEquals(line("add's end"), stopAfter { debugger.step(DebugStep.Over) })
        assertEquals(line("before add"), stopAfter { debugger.step(DebugStep.Out) })
        assertEquals(line("after add"), stopAfter { debugger.step(DebugStep.Over) })
        // Into nothing but Java is over it.
        assertEquals(line("after add") + 1, stopAfter { debugger.step(DebugStep.Into) })
    }

    @Test
    fun aLoopStopsEachTimeACallOverLinesOnce() = debug("in loop", "call over lines") {
        until(DebugState.Paused)
        val seen = ArrayList<String>()
        repeat(3) {
            assertEquals(line("in loop"), debugger.frames.first().line)
            seen += debugger.variables(debugger.frames.first()).joinToString()
            stopAfter { debugger.resume() }
        }
        assertTrue("i = 2" in seen[2] && "total = 1" in seen[2], seen[2])
        assertEquals(line("call over lines"), debugger.frames.first().line)
        debugger.resume()
        until(DebugState.Ended)
    }

    @Test
    fun lambdasAndInlineFunctions() = debug("in lambda", "calls twice", "inline first") {
        until(DebugState.Paused)
        assertEquals(line("in lambda"), debugger.frames.first().line)
        assertEquals("\"a\"", debugger.variables(debugger.frames.first()).first { it.name == "each" }.text)
        assertEquals(line("in lambda"), stopAfter { debugger.resume() })
        assertEquals(line("calls twice"), stopAfter { debugger.resume() })
        // Its code is a copy inside main, and still the line that was asked for.
        assertEquals(line("inline first"), stopAfter { debugger.resume() })
        debugger.stopAt(mapOf(file to setOf(line("calls twice"))))
        debugger.leave()
        until(DebugState.Ended)
    }

    @Test
    fun overAnInlineFunction() = debug("calls twice") {
        until(DebugState.Paused)
        val lines = ArrayList<Int>()
        repeat(4) { if (line("after twice") !in lines) lines += stopAfter { debugger.step(DebugStep.Over) } }
        assertTrue(line("after twice") in lines, lines.toString())
        assertFalse(line("inline first") in lines, lines.toString())
    }

    @Test
    fun showsValues() = debug("values") {
        until(DebugState.Paused)
        val shown = debugger.variables(debugger.frames.first()).associateBy { it.name }
        assertEquals("null", shown.getValue("nothing").text)
        assertEquals("\"two\\nlines\"", shown.getValue("text").text)
        assertEquals("'k'", shown.getValue("letter").text)
        assertEquals("0.5", shown.getValue("half").text)
        assertEquals("Debuggee.Point", shown.getValue("point").text)
        assertEquals("Tea(name=Sencha, minutes=2, kind=Green)", shown.getValue("tea").text)
        assertEquals("[1, 2, 3], size 3", shown.getValue("numbers").text)
        assertEquals("ArrayList, size 250", shown.getValue("many").text)
        assertEquals("42", shown.getValue("boxed").text)
        assertEquals(listOf("x = 3", "y = 4"), debugger.inside(shown.getValue("point")).map { it.toString() })
        assertEquals(listOf("name = \"Sencha\"", "minutes = 2", "kind = Green"), debugger.inside(shown.getValue("tea")).map { it.toString() })
        assertEquals(listOf("\"one\" = 1", "\"two\" = 2"), debugger.inside(shown.getValue("byName")).map { it.toString() })
        val some = debugger.inside(shown.getValue("many"))
        assertEquals(101, some.size)
        assertEquals("150 more", some.last().text)
        assertEquals("100 = 200", debugger.inside(some.last()).first().toString())
    }

    @Test
    fun anObjectThatTakesItsTimeHoldsNothingUp() = debug("slow", "after slow") {
        until(DebugState.Paused)
        val shown = debugger.variables(debugger.frames.first()).associateBy { it.name }
        assertEquals("Debuggee.Slow", shown.getValue("lazybones").text)
        // Its thread still works for the debugger; once that is done it goes on by itself.
        assertEquals(line("after slow"), stopAfter { debugger.resume() })
        debugger.resume()
        until(DebugState.Ended)
        assertTrue("done" in output.toString(), output.toString())
    }

    @Test
    fun threadsPausesAndLinesOnTheWay() = debug("in thread", arguments = listOf("forever")) {
        until(DebugState.Paused)
        assertEquals("other", debugger.thread?.name)
        debugger.look(debugger.threads.first { it.name == "main" })
        assertTrue(debugger.frames.any { it.function == "main" && it.isOwn }, debugger.frames.toString())
        debugger.resume()
        until(DebugState.Running)
        delay(4_000)
        debugger.pause()
        assertEquals(DebugState.Paused, debugger.state)
        assertEquals("main", debugger.thread?.name)
        assertEquals(line("forever"), debugger.frames.first { it.isOwn }.line)
        debugger.resume()
        assertEquals(DebugState.Running, debugger.state)
        assertEquals(line("forever"), stopAfter { debugger.stopAt(mapOf(file to setOf(line("forever")))) })
        debugger.stopAt(emptyMap())
        debugger.resume()
        delay(300)
        assertEquals(DebugState.Running, debugger.state)
    }
}
