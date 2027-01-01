package dev.kpui.editor.model.debug

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Debugs a real program in each language that is no JVM's, with the tools that are installed;
 * a language without its tools is left out. The programs are the same: a list of things, their
 * total, and an error at the end.
 */
class OtherDebuggersTest {
    private val folder = createTempDirectory("shop é").toFile().canonicalFile
    private var program: Process? = null

    @AfterTest
    fun reset() {
        program?.descendants()?.forEach { it.destroyForcibly() }
        program?.destroyForcibly()?.waitFor()
        folder.deleteRecursively()
    }

    private fun has(vararg command: String): Boolean = try {
        ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
    } catch (missing: java.io.IOException) {
        false
    }

    private inner class Shop(val name: String, val source: String) {
        val file = File(folder, name).also { it.writeText(source) }
        val asFile = DebugFile(name, "", file.invariantSeparatorsPath)
        fun line(mark: String): Int = source.lines().indexOfFirst { it.endsWith(mark) }.also { assertTrue(it >= 0, mark) }
    }

    private suspend fun until(what: String, millis: Long = 20_000, done: () -> Boolean) {
        val end = System.nanoTime() + millis * 1_000_000
        while (!done()) {
            assertTrue(System.nanoTime() < end, "waited in vain: $what")
            delay(5)
        }
    }

    private fun debug(shop: Shop, command: String, lines: Set<Int>, condition: Map<Int, String> = emptyMap(), work: suspend CoroutineScope.(Debugger) -> Unit) = runBlocking {
        val start = DebugCommands.of(command)!!
        val output = File(folder, "output.txt")
        val process = ProcessBuilder("sh", "-c", start.command).directory(folder).redirectErrorStream(true).redirectOutput(output).start()
        program = process
        var debugger: Debugger? = null
        val end = System.nanoTime() + 20_000_000_000
        while (debugger == null) {
            assertTrue(process.isAlive && System.nanoTime() < end, output.readText())
            debugger = start.kind.connect(DesktopLinks, DebugCommands.PORT) { it.startsWith(folder.invariantSeparatorsPath) } ?: run { delay(50); null }
        }
        debugger.conditions = mapOf(shop.asFile to condition)
        val run = async { debugger.run(mapOf(shop.asFile to lines)) }
        work(debugger)
        // A program that is held once more than the test expects would wait for good.
        assertTrue(withTimeoutOrNull(30_000) { run.await() } == true, "it does not end, ${debugger.state} in line ${debugger.frames.firstOrNull()?.line}: " + output.readText())
        assertEquals(DebugState.Ended, debugger.state)
        assertTrue(process.waitFor(10, TimeUnit.SECONDS), "it goes on: " + output.readText())
        assertTrue("Total: 12" in output.readText(), output.readText())
    }

    // What is the same everywhere: [loop] is the line that adds up, [names] what is known there.
    private suspend fun goesThrough(debugger: Debugger, shop: Shop, item: String) {
        until("the breakpoint") { debugger.state == DebugState.Paused }
        val loop = shop.line("add")
        assertEquals(loop, debugger.frames[0].line)
        assertEquals(shop.asFile, debugger.frames[0].file)
        assertTrue(debugger.frames[0].isOwn && "total" in debugger.frames[0].function, debugger.frames[0].function)
        assertEquals(shop.line("call"), debugger.frames[1].line)
        assertEquals(mapOf(shop.asFile to setOf(loop)), debugger.bound.filterValues { it.isNotEmpty() })
        val at = debugger.frames[0]
        val variables = debugger.variables(at)
        assertEquals("0", variables.single { it.name == "out" }.text)
        assertEquals("4", debugger.evaluate("$item.price + 1", at).text)
        assertEquals("nothing", assertFailsWith<ExpressionProblem> { debugger.evaluate("nothing", at) }.message!!.let { if ("nothing" in it && '\n' !in it) "nothing" else it })
        // The call above has other variables.
        assertTrue(debugger.variables(debugger.frames[1]).none { it.name == "out" })

        // Two steps on it is the next thing's turn.
        debugger.step(DebugStep.Over)
        until("the step") { debugger.state == DebugState.Paused }
        assertEquals("3", debugger.evaluate("out", debugger.frames[0]).text)
        debugger.resume()
        until("the second round") { debugger.state == DebugState.Paused && debugger.frames.firstOrNull()?.line == loop }
        assertEquals("9", debugger.evaluate("$item.price", debugger.frames[0]).text)
        debugger.step(DebugStep.Out)
        until("the way out") { debugger.state == DebugState.Paused && debugger.frames.firstOrNull()?.line != loop }
        assertEquals(shop.line("call"), debugger.frames[0].line)
    }

    private val python = Shop(
        "shop.py",
        """
        class Item:
            def __init__(self, name, price):
                self.name = name
                self.price = price

        def total(items):
            out = 0
            for item in items:
                out += item.price  # add
            return out

        many = list(range(250))
        items = [Item("tea", 3), Item("cup", 9)]
        print("Total:", total(items))  # call
        try:
            int("x")  # caught
        except ValueError:
            pass
        {}["gone"]  # thrown
        """.trimIndent() + "\n",
    )

    @Test
    fun python() {
        if (!has("python3", "-c", "import debugpy")) return
        debug(python, "python3 shop.py", setOf(python.line("add"))) { debugger ->
            goesThrough(debugger, python, "item")
            val module = debugger.variables(debugger.frames[0])
            assertTrue(module.none { "variables" in it.name }, module.toString())
            val things = debugger.inside(module.single { it.name == "items" })
            assertEquals("<Item>", things.first().text)
            val tea = debugger.inside(things.first())
            assertEquals(listOf("name" to "'tea'", "price" to "3"), tea.map { it.name to it.text })
            // A change is made, and what it is now comes back.
            assertEquals("5", debugger.evaluate("items[0].price = 5", debugger.frames[0]).text)
            assertEquals("5", debugger.inside(things.first()).last().text)
            debugger.evaluate("items[0].price = 3", debugger.frames[0])
            debugger.stopAt(emptyMap())
            debugger.resume()
            until("what nothing catches") { debugger.state == DebugState.Paused }
            assertEquals(python.line("thrown"), debugger.frames[0].line)
            assertTrue("KeyError" in debugger.note!! && "gone" in debugger.note!!, debugger.note)
            debugger.resume()
        }
    }

    @Test
    fun pythonStopsByAConditionAndAtEveryException() {
        if (!has("python3", "-c", "import debugpy")) return
        val add = python.line("add")
        debug(python, "python3 shop.py", setOf(add), mapOf(add to "item.name == 'cup'")) { debugger ->
            debugger.stopAtExceptions(true)
            until("the cup") { debugger.state == DebugState.Paused }
            assertEquals("3", debugger.evaluate("out", debugger.frames[0]).text)
            debugger.resume()
            until("what is caught") { debugger.state == DebugState.Paused }
            assertEquals(python.line("caught"), debugger.frames[0].line)
            debugger.stopAtExceptions(false)
            debugger.resume()
            until("what is not") { debugger.state == DebugState.Paused }
            debugger.resume()
        }
    }

    @Test
    fun pythonIsHeldByTheButton() {
        if (!has("python3", "-c", "import debugpy")) return
        val shop = Shop("shop.py", "import time\ngo = True\nwhile go:\n    time.sleep(0.01)\nprint('Total: 12')\n")
        debug(shop, "python3 shop.py", emptySet()) { debugger ->
            until("the start") { debugger.state == DebugState.Running }
            delay(200)
            debugger.pause()
            until("the pause") { debugger.state == DebugState.Paused }
            assertTrue(debugger.frames[0].line in 2..3)
            debugger.evaluate("go = False", debugger.frames[0])
            debugger.resume()
        }
    }

    private val node = """
        class Item {
          constructor(name, price) { this.name = name; this.price = price; }
          get worth() { return this.price * 2; }
        }

        function total(items) {
          let out = 0;
          for (const item of items) {
            out += item.price; // add
          }
          return out;
        }

        const many = Array.from({ length: 250 }, (_, i) => i);
        const prices = new Map([["tea", 3], ["cup", { now: 9 }]]);
        const items = [new Item("tea", 3), new Item("cup", 9)];
        console.log("Total:", total(items)); // call
        try {
          null.x; // caught
        } catch {}
        throw new Error("no more tea"); // thrown
    """.trimIndent() + "\n"

    private suspend fun goesThroughNode(debugger: Debugger, shop: Shop) {
        goesThrough(debugger, shop, "item")
        val at = debugger.frames[0]
        val module = debugger.variables(at).associateBy { it.name }
        assertEquals("[Item, Item]", module.getValue("items").text)
        assertTrue("require" !in module)
        val tea = debugger.inside(module.getValue("items")).first()
        assertEquals("Item {name: \"tea\", price: 3}", tea.text)
        assertEquals(listOf("name" to "\"tea\"", "price" to "3"), debugger.inside(tea).map { it.name to it.text })
        assertEquals(listOf("\"tea\"" to "3", "\"cup\"" to "{now: 9}"), debugger.inside(module.getValue("prices")).map { it.name to it.text })
        // A long list comes piece by piece.
        val first = debugger.inside(module.getValue("many"))
        assertEquals(101, first.size)
        assertEquals("150 more", first.last().text)
        val third = debugger.inside(debugger.inside(first.last()).last())
        assertEquals("200" to "249", third.first().name to third.last().text)
        assertEquals("5", debugger.evaluate("items[0].price = 5", at).text)
        debugger.evaluate("items[0].price = 3", at)
        debugger.stopAt(emptyMap())
        debugger.resume()
        until("what nothing catches") { debugger.state == DebugState.Paused }
        assertEquals(shop.line("thrown"), debugger.frames[0].line)
        assertEquals("Error: no more tea", debugger.note)
        debugger.resume()
    }

    @Test
    fun javaScript() {
        if (!has("node", "--version")) return
        val shop = Shop("shop.js", node)
        debug(shop, "node shop.js", setOf(shop.line("add"))) { goesThroughNode(it, shop) }
    }

    @Test
    fun javaScriptModulesAndConditions() {
        if (!has("node", "--version")) return
        val shop = Shop("shop.mjs", node)
        val add = shop.line("add")
        debug(shop, "node shop.mjs", setOf(add), mapOf(add to "item.name === 'cup'")) { debugger ->
            debugger.stopAtExceptions(true)
            until("the cup") { debugger.state == DebugState.Paused }
            assertEquals("3", debugger.evaluate("out", debugger.frames[0]).text)
            debugger.resume()
            until("what is caught") { debugger.state == DebugState.Paused }
            assertEquals(shop.line("caught"), debugger.frames[0].line)
            // Node loads a module inside a function of its own that waits for it: an error there never
            // counts as uncaught, so only "every exception" stops at the last one.
            debugger.resume()
            until("what is not") { debugger.state == DebugState.Paused }
            assertEquals(shop.line("thrown"), debugger.frames[0].line)
            debugger.resume()
        }
    }

    @Test
    fun typeScript() {
        // Only from this version on does Node run it by itself.
        if (!has("node", "-e", "const [a, b] = process.versions.node.split('.').map(Number); process.exit(a > 22 || a == 22 && b >= 18 ? 0 : 1)")) return
        val shop = Shop("shop.ts", node.replace("(name, price) {", "(name: string, price: number) {").replace("class Item {", "class Item { name: string; price: number;").replace("(items) {", "(items: Item[]): number {"))
        debug(shop, "node shop.ts", setOf(shop.line("add"))) { goesThroughNode(it, shop) }
    }

    private val c = """
        #include <stdio.h>
        struct item { const char *name; int price; };

        static int total(struct item *items, int count) {
            int out = 0;
            for (struct item *item = items; item < items + count; item++) {
                out += item->price; // add
            }
            return out;
        }

        int main(void) {
            int many[250] = {1, 2, 3};
            struct item items[] = {{"tea", 3}, {"cup", 9}};
            int all = total(items, 2); // call
            printf("Total: %d\n", all + many[249]);
            fflush(stdout);
            int *nowhere = 0;
            return *nowhere; // thrown
        }
    """.trimIndent() + "\n"

    @Test
    fun c() {
        // The editor starts programs in its terminal, which Windows does not have yet. There the gdb of
        // MinGW attached to its gdbserver and never held the program (the runner's, 2026-12-31): somebody
        // with a Windows machine has to see whether it knows the program's lines.
        assumeTrue(File.separatorChar == '/')
        if (!has("gdb", "--version") || !has("gdbserver", "--version") || !has("cc", "--version")) return
        val shop = Shop("shop.c", c)
        debug(shop, "out=$(mktemp -d); trap 'rm -rf \"\$out\"' EXIT; cc -Wall -g shop.c -o \"\$out/run\" -lm && \"\$out/run\"", setOf(shop.line("add"))) { debugger ->
            goesThrough(debugger, shop, "(*item)")
            val at = debugger.frames[0]
            val main = debugger.variables(at).associateBy { it.name }
            val items = debugger.inside(main.getValue("items"))
            assertEquals("3", debugger.inside(items.first()).single { it.name == "price" }.text)
            val first = debugger.inside(main.getValue("many"))
            assertEquals("150 more", first.last().text)
            assertEquals(50, debugger.inside(debugger.inside(first.last()).last()).size)
            assertEquals("5", debugger.evaluate("items[0].price = 5", at).text)
            debugger.stopAt(emptyMap())
            debugger.resume()
            until("the crash") { debugger.state == DebugState.Paused }
            assertEquals(shop.line("thrown"), debugger.frames[0].line)
            assertTrue("SIGSEGV" in debugger.note.orEmpty(), debugger.note)
            debugger.resume()
        }
    }
}
