package dev.kpui.editor.model.debug

import dev.kpui.editor.model.ImportLanguage
import dev.kpui.editor.model.Imports
import dev.kpui.editor.model.Rope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    private fun debug(vararg stops: String, arguments: List<String> = emptyList(), attach: suspend (StringBuilder) -> Unit = {}, isRunning: Boolean = false, over: CoroutineScope.(ByteLink) -> ByteLink = { it }, test: suspend Session.() -> Unit) = runBlocking {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(
            listOf(java, "-agentlib:jdwp=transport=dt_socket,server=y,suspend=${if (isRunning) "n" else "y"},address=127.0.0.1:0", "-cp", System.getProperty("java.class.path"), Debuggee::class.java.name) + arguments,
        ).redirectErrorStream(true).start()
        try {
            val lines = process.inputStream.bufferedReader()
            // A JVM with options from its surroundings says so first.
            val port = generateSequence { lines.readLine() }.first { it.startsWith("Listening for transport") }.substringAfterLast(' ').toInt()
            val output = StringBuilder()
            Thread { runCatching { lines.forEachLine { synchronized(output) { output.appendLine(it) } } } }.apply { isDaemon = true }.start()
            attach(output)
            val link = assertNotNull(SocketLinks.connect(port))
            val debugger = JvmDebugger(over(link))
            debugger.importsOf = { Imports.read(Rope.of(source.joinToString("\n")), ImportLanguage.Kotlin) }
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

    /** A program that takes its time to answer that an object is not needed any more, which it is told before it goes on. */
    private class SlowToForget(private val link: ByteLink, private val scope: CoroutineScope) : ByteLink by link {
        override suspend fun send(bytes: ByteArray) {
            val isForget = bytes.size > 10 && bytes[8].toInt() == 0 && bytes[9].toInt() == 9 && bytes[10].toInt() == 8
            if (!isForget) return link.send(bytes)
            scope.launch {
                delay(800)
                link.send(bytes)
            }
        }
    }

    @Test
    fun aMethodThatEndsWhileTheProgramGoesOnHidesNoStop() = debug("slow", over = { SlowToForget(it, this) }) {
        debugger.stopAtExceptions(true)
        until(DebugState.Paused)
        worth("after.toString()")
        val asked = System.nanoTime()
        debugger.variables(debugger.frames.first())
        // The object's method takes 2.5 seconds, and so ends in the middle of this.
        delay(2_200 - (System.nanoTime() - asked) / 1_000_000)
        assertEquals(line("thrown"), stopAfter { debugger.resume() })
        assertEquals("IllegalStateException: no tea", debugger.note)
        // It is held, and stays so.
        delay(1_000)
        assertEquals(DebugState.Paused, debugger.state)
        assertFalse("caught" in output.toString(), output.toString())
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

    private suspend fun Session.worth(text: String): String = debugger.evaluate(text, debugger.frames.first()).text

    private suspend fun Session.problem(text: String): String = assertFailsWith<ExpressionProblem>(text) { worth(text) }.message

    @Test
    fun evaluatesWhatTheProgramKnows() = debug("cups") {
        until(DebugState.Paused)
        for ((text, value) in listOf(
            "cup.content" to "\"Tea\"",
            "cup.content.length" to "3",
            "cup.label" to "\"a cup of Tea\"",
            "cup.secret" to "7",
            "cup.isFull && !cups.isEmpty()" to "true",
            "cup.drink(2) + 1" to "3",
            "cup.sips" to "2",
            "cup.drink(Kind.Green)" to "\"green\"",
            "Kind.Black.ordinal" to "1",
            "Debuggee.Kind.Black.name" to "\"Black\"",
            "cups.size" to "2",
            "cups[1].content" to "\"Milk\"",
            "cups.get(1).content == \"Milk\"" to "true",
            "cup in cups" to "true",
            "cups.first() === cup" to "true",
            "cups.last().content" to "\"Milk\"",
            "sizes[2] * sizes.size" to "9",
            "sizes.sum()" to "6",
            "prices[\"Tea\"]" to "2.5",
            "prices[\"Tea\"] > 2" to "true",
            "prices.keys.contains(\"Tea\")" to "true",
            "prices.values.size" to "1",
            "prices.entries.size" to "1",
            "Kind.Green.name" to "\"Green\"",
            "counted" to "7",
            "text ?: \"none\"" to "\"none\"",
            "text?.length == null" to "true",
            "cup.content.uppercase()" to "\"TEA\"",
            "cup.content.substring(1)" to "\"ea\"",
            "cup.content.startsWith(\"T\")" to "true",
            "\"cup: \" + cup.sips + 'x'" to "\"cup: 2x\"",
            "add(20, 22)" to "42",
            "MOST + 1" to "10",
            "washed" to "0",
            "Cup(\"Water\").content" to "\"Water\"",
            "new Cup(\"Water\").drink(3)" to "3",
            "cup is Cup" to "true",
            "cup is String" to "false",
            "cups is List" to "true",
            "Math.max(2, 3)" to "3",
            "Integer.MAX_VALUE" to "2147483647",
            "Math.max(counted, 2.5)" to "7.0",
            "counted.toDouble() / 2" to "3.5",
            "7.hashCode()" to "7",
            "Optional.of(cup).isPresent" to "true",
            "Year.of(2024).isLeap" to "true",
            "8.doubled" to "16",
            "8.isBig" to "false",
            "listOf(1, 2, counted).last()" to "7",
            "String.format(\"%s of %d\", cup.content, 3)" to "\"Tea of 3\"",
            "Color.Red.name" to "\"Red\"",
            "sizes.joinToString()" to "\"1, 2, 3\"",
            "sizes.joinToString(\"-\", \"<\")" to "\"<1-2-3\"",
            "cup.pour()" to "\"Tea into a cup, 2\"",
            "cup.pour(\"a pot\")" to "\"Tea into a pot, 2\"",
            "\"a,b\".split(\",\").size" to "2",
            "\"12\".toInt() + 1" to "13",
        )) assertEquals(value, worth(text), text)
        assertEquals("ArrayList, size 2", debugger.evaluate("cups", debugger.frames.first()).text)
        assertEquals(listOf("content = \"Tea\"", "isFull = true", "sips = 2", "secret = 7"), debugger.inside(debugger.evaluate("cup", debugger.frames.first())).map { it.toString() })
        assertEquals("spill() throws IllegalStateException: all over the table", problem("cup.spill()"))
        assertEquals("Debuggee.Cup has no wash() with no arguments", problem("cup.wash()"))
        assertEquals("Debuggee.Cup has no drink() with such an argument", problem("cup.drink(true)"))
        assertEquals("There is no element 3, the size is 3", problem("sizes[3]"))
        assertEquals("kettle is not known here", problem("kettle"))
        assertEquals("Debuggee.Cup has no handle", problem("cup.handle"))
        // Without its brackets a function is not called.
        assertEquals("ArrayList has no clear", problem("cups.clear"))
        // The place is as it was: the program goes on, and what was found out is not lost.
        assertEquals(line("cups after"), stopAfter { debugger.step(DebugStep.Over) })
        assertEquals("2", worth("cup.sips"))
    }

    @Test
    fun changesValues() = debug("cups", "cups after") {
        until(DebugState.Paused)
        worth("text = \"hot\"")
        worth("counted = 12")
        worth("ratio = 3")
        worth("washed = 4")
        worth("sizes[0] = 8")
        worth("prices[\"Milk\"] = 1.5")
        worth("cup.sips = cup.sips + 5")
        worth("cups[1] = cup")
        assertEquals("5", worth("cups[1].sips"))
        assertEquals("true is no int", problem("counted = true"))
        assertEquals("12", debugger.variables(debugger.frames.first()).first { it.name == "counted" }.text)
        assertEquals(line("cups after"), stopAfter { debugger.resume() })
        debugger.resume()
        until(DebugState.Ended)
        assertTrue("text is hot, counted is 12, ratio is 3.0, washed is 4, sizes are [8, 2, 3], prices are {" in output, output.toString())
        assertTrue("Milk=1.5" in output, output.toString())
    }

    @Test
    fun whatIsAroundIsKnown() = debug("in spoon", "in extension") {
        until(DebugState.Paused)
        assertEquals("\"Tea\"", worth("content"))
        assertEquals("4", worth("turns"))
        assertEquals("\"a cup of Tea\"", worth("label"))
        assertEquals("1", worth("drink(1)"))
        assertEquals("\"Tea 6\"", worth("stir(3)"))
        assertEquals("\"Tea 6\"", worth("this.stir(3)"))
        assertEquals("9", worth("MOST"))
        // The call that called it has other variables.
        val caller = debugger.frames[1]
        assertEquals("7", debugger.evaluate("counted", caller).text)
        assertEquals(line("in extension"), stopAfter { debugger.resume() })
        assertEquals("\"TEA!\"", worth("loud + end"))
        assertEquals("\"Tea\"", worth("content"))
        assertEquals("\"Tea\"", worth("this.content"))
    }

    @Test
    fun aConditionDecidesWhetherItStops() = debug("in loop", "in lambda") {
        // The first stop came before the conditions.
        until(DebugState.Paused)
        debugger.conditions = mapOf(file to mapOf(line("in loop") to "i == 2 && add(i, 1) == 3", line("in lambda") to "each.length > nothing"))
        assertEquals(line("in loop"), stopAfter { debugger.resume() })
        assertEquals("2", worth("i"))
        assertEquals(null, debugger.note)
        assertEquals(line("in lambda"), stopAfter { debugger.resume() })
        assertEquals("“each.length > nothing” cannot be checked: nothing is not known here", debugger.note)
        debugger.conditions = mapOf(file to mapOf(line("in lambda") to "each == \"z\""))
        debugger.resume()
        until(DebugState.Ended)
        assertEquals(null, debugger.note)
        assertTrue("done" in output.toString(), output.toString())
    }

    @Test
    fun theProgramIsToldThatTheDebuggerGoes() = runBlocking {
        java.net.ServerSocket(0).use { server ->
            val link = assertNotNull(SocketLinks.connect(server.localPort))
            server.accept().use { other ->
                other.soTimeout = 10_000
                val input = java.io.DataInputStream(other.getInputStream())
                val debugger = JvmDebugger(link)
                val run = launch { debugger.run(emptyMap()) }
                val hello = ByteArray(14)
                withContext(Dispatchers.IO) { input.readFully(hello) }
                other.getOutputStream().write(hello)
                fun next() = ByteArray(input.readInt() - 4).also { input.readFully(it) }.takeLast(2)
                // It asks for the widths of the ids and hears nothing.
                assertEquals(listOf<Byte>(1, 7), withContext(Dispatchers.IO) { next() })
                debugger.leave()
                run.join()
                // No breakpoints, on, goodbye.
                assertEquals(listOf(listOf<Byte>(15, 3), listOf<Byte>(1, 9), listOf<Byte>(1, 6)), withContext(Dispatchers.IO) { List(3) { next() } })
                assertEquals(-1, withContext(Dispatchers.IO) { input.read() })
            }
        }
    }

    @Test
    fun aProgramThatRunsAlreadyStopsAndGoesOnAlone() {
        lateinit var said: StringBuilder
        debug("forever", arguments = listOf("forever"), isRunning = true, attach = {
            said = it
            while ("and on" !in it) delay(20)
            delay(300)
        }) {
            until(DebugState.Paused)
            assertEquals(line("forever"), debugger.frames.first().line)
            assertEquals("1", worth("args.size"))
            assertTrue("Listening" !in said)
        }
    }

    @Test
    fun aStepStopsWhateverTheConditionSays() = debug("before add") {
        until(DebugState.Paused)
        debugger.stopAt(mapOf(file to setOf(line("after add"))))
        debugger.conditions = mapOf(file to mapOf(line("after add") to "sum == 1"))
        assertEquals(line("after add"), stopAfter { debugger.step(DebugStep.Over) })
        assertEquals("42", worth("sum"))
    }

    @Test
    fun stopsWhereAnExceptionEndsTheProgram() = debug(arguments = listOf("fail")) {
        until(DebugState.Paused)
        assertEquals("IllegalStateException: no way out", debugger.note)
        assertEquals(line("thrown"), debugger.frames.first().line)
        val shown = debugger.variables(debugger.frames.first())
        assertEquals("exception", shown.first().name)
        assertEquals("\"no way out\"", worth("exception.message"))
        assertEquals("\"way out\"", worth("why"))
        debugger.resume()
        until(DebugState.Ended)
        assertTrue("caught no tea" in output, output.toString())
    }

    @Test
    fun stopsAtCaughtExceptionsWhereAsked() = debug("first") {
        until(DebugState.Paused)
        debugger.stopAtExceptions(true)
        assertEquals(line("thrown"), stopAfter { debugger.resume() })
        assertEquals("IllegalStateException: no tea", debugger.note)
        // To the `catch`, and into it.
        assertEquals(line("caught") - 1, stopAfter { debugger.step(DebugStep.Over) })
        assertEquals(line("caught"), stopAfter { debugger.step(DebugStep.Over) })
        assertEquals(null, debugger.note)
        assertEquals("\"no tea\"", worth("expected.message"))
        // Thrown deep in Java, and through the program's own line.
        stopAfter { debugger.resume() }
        assertEquals(line("caught") + 3, debugger.frames.first { it.isOwn }.line)
        assertEquals("NumberFormatException: For input string: \"x\"", debugger.note)
        debugger.stopAtExceptions(false)
        debugger.resume()
        until(DebugState.Ended)
    }
}
