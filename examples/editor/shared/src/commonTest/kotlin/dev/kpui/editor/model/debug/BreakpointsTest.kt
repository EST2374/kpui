package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Bookmark
import dev.kpui.editor.model.Document
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Tokenizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where the debugger can stop, how a program is started for it, and what is written behind the lines. */
class BreakpointsTest {
    private fun lineFor(name: String, text: String, line: Int): Int? {
        val rope = Rope.of(text.trimIndent())
        return Breakpoints.lineFor(name, rope, Highlighter(rope, Tokenizer.forFile(name)), line)
    }

    @Test
    fun aBreakpointGoesToTheNextLineThatDoesSomething() {
        val kotlin = """
            package a

            import b.C

            /** Says it. */
            @Test
            private fun say(what: String) {
                // now
                println(what)
                if (what == "") {
                    return
                }
            }

            fun one() = 1
        """
        for (line in 0..8) assertEquals(8, lineFor("a.kt", kotlin, line), "line $line")
        // An `if` with a block does something, and so does a function on one line.
        assertEquals(9, lineFor("a.kt", kotlin, 9))
        assertEquals(14, lineFor("a.kt", kotlin, 13))
        assertEquals(14, lineFor("a.kt", kotlin, 14))
    }

    @Test
    fun javasMethodsAreHeadsToo() {
        val java = """
            package a;

            public class A {
                @Override
                public static <T> List<T> all(int count) throws IOException {
                    for (int i = 0; i < count; i++) {
                        add(i);
                    }
                    if (count > 1) {
                        return null;
                    } else if (count > 0) {
                        add(1);
                    }
                }
            }
        """
        assertEquals(5, lineFor("A.java", java, 0))
        assertEquals(5, lineFor("A.java", java, 4))
        assertEquals(8, lineFor("A.java", java, 8))
        assertEquals(10, lineFor("A.java", java, 10))
    }

    @Test
    fun whereNothingRunsThereIsNone() {
        assertNull(lineFor("a.kt", "package a\n// nothing\n", 0))
        assertTrue(Breakpoints.areIn("A.java"))
        for (other in listOf("a.py", "a.c", "a.cpp", "a.h", "a.js", "a.ts")) assertTrue(Breakpoints.areIn(other), other)
        for (none in listOf("a.md", "a.tsx", "Makefile", "py")) assertFalse(Breakpoints.areIn(none), none)
        // An import is a line like any other where the program is read from the top.
        assertEquals(1, lineFor("a.py", "# a\nimport os\n", 0))
        assertEquals(DebugFile("a.py", "", "/x/a.py"), Breakpoints.fileOf("/x/a.py", Rope.of("")))
        assertEquals(DebugFile("a.kt", "x.y"), Breakpoints.fileOf("a.kt", Rope.of("// a\npackage x.y\n")))
    }

    @Test
    fun breakpointsGoAlongWithTheText() {
        val document = Document(Rope.of("a\nb\nc\n"))
        document.toggleBreakpoint(1)
        document.toggleBreakpoint(2)
        document.select(0, 0)
        document.type("new\n")
        assertEquals(listOf(2, 3), document.breakpoints)
        document.toggleBreakpoint(2)
        assertEquals(listOf(3), document.breakpoints)
        document.toggleBreakpoint(99)
        assertEquals(listOf(3), document.breakpoints)
    }

    @Test
    fun aConditionGoesAlongWithItsBreakpoint() {
        val document = Document(Rope.of("a\nb\nc\n"))
        document.setBreakpoint(1, " i > 2\t&& text == \"a  b\" ")
        document.toggleBreakpoint(2)
        assertEquals(mapOf(1 to "i > 2 && text == \"a  b\""), document.breakpointConditions)
        document.select(0, 0)
        document.type("new\n")
        assertEquals(listOf(2, 3), document.breakpoints)
        assertEquals(setOf(2), document.breakpointConditions.keys)
        document.undo()
        assertEquals(setOf(1), document.breakpointConditions.keys)

        // Found again in a text that has a line more meanwhile.
        val later = Document(Rope.of("a\nmore\nb\nc\n"))
        later.setBreakpoints(listOf(Breakpoint(Bookmark(1, "b"), "i > 2"), Breakpoint(Bookmark(2, "c"))))
        assertEquals(listOf(2, 3), later.breakpoints)
        assertEquals(mapOf(2 to "i > 2"), later.breakpointConditions)
        later.setBreakpoint(2, "  ")
        assertEquals(listOf(2, 3), later.breakpoints)
        assertEquals(emptyMap(), later.breakpointConditions)
        // With the breakpoint its condition is gone: set again it stops every time.
        later.setBreakpoint(3, "c")
        later.toggleBreakpoint(3)
        later.toggleBreakpoint(3)
        assertEquals(emptyMap(), later.breakpointConditions)
    }

    @Test
    fun programsWaitForTheDebugger() {
        assertEquals("./gradlew :app:run --debug-jvm", commandFor("./gradlew :app:run"))
        assertEquals("./gradlew test --tests 'a.B' --debug-jvm", commandFor("./gradlew test --tests 'a.B'"))
        assertEquals("mvn -q test -Dtest=A -Dmaven.surefire.debug", commandFor("mvn -q test -Dtest=A"))
        assertTrue(commandFor("mvn -q compile exec:java -Dexec.mainClass=a.B")!!.startsWith("MAVEN_OPTS=\"\$MAVEN_OPTS -agentlib:jdwp="))
        assertEquals("FOO=1 java -agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:5005 -cp x a.B", commandFor("FOO=1 java -cp x a.B"))
        // Compiled first: what Java makes in memory does not name its variables.
        assertTrue("javac -g" in commandFor("java A.java one")!!)
        for (other in listOf("cargo run", "python3 -c 'x'", "python3", "./gradlew :a:linuxX64Test", "./gradlew :a:wasmJsBrowserTest", "npm test", "")) assertNull(DebugCommands.of(other), other)
    }

    private fun commandFor(command: String): String? = DebugCommands.of(command)?.command

    @Test
    fun otherLanguagesWaitToo() {
        fun of(command: String) = DebugCommands.of(command)!!
        val python = of("python3 a.py one 'two  three'")
        assertEquals(DebugKind.Python, python.kind)
        assertTrue(python.command.endsWith("; python3 -Xfrozen_modules=off -m debugpy --listen 127.0.0.1:5005 --wait-for-client a.py one 'two  three'"), python.command)
        // Nothing would say why else.
        assertTrue("python3 -c 'import debugpy'" in python.command && "pip install debugpy" in python.command)
        assertTrue(of("FOO=1 ../.venv/bin/python -u -W ignore -m shop.main x").command.endsWith("; FOO=1 ../.venv/bin/python -Xfrozen_modules=off -u -W ignore -m debugpy --listen 127.0.0.1:5005 --wait-for-client -m shop.main x"))
        assertEquals(DebugStart("FOO=1 node --inspect-brk=127.0.0.1:5005 src/node.js node", DebugKind.Node), of("FOO=1 node src/node.js node"))
        val alone = of("out=\$(mktemp -d); trap 'rm -rf \"\$out\"' EXIT; cc -Wall -g a.c -o \"\$out/run\" -lm && \"\$out/run\"")
        assertEquals(DebugKind.Native, alone.kind)
        assertTrue(alone.command.endsWith("-lm && gdbserver --once 127.0.0.1:5005 \"\$out/run\""), alone.command)
        assertTrue(of("cmake -S . -B build && cmake --build build --target shop && ./build/shop").command
            .endsWith("cmake -S . -B build -DCMAKE_BUILD_TYPE=Debug && cmake --build build --target shop && gdbserver --once 127.0.0.1:5005 ./build/shop"))
    }

    @Test
    fun theCodeThatIsHeldBeginsAtItsHead() {
        val rope = Rope.of("import os\n\ndef total(items):\n    out = 0\n    for i in items:\n        out += i\n    return out\n\nitems = [1]\nif items:\n    print(total(items))\n")
        val python = Tokenizer.forFile("a.py")
        assertEquals(2, InlineValues.firstLine(rope, python, "total", 5))
        assertEquals(2, InlineValues.firstLine(rope, python, "Shop.total", 5))
        // Not into the function above it, which has variables of its own.
        assertEquals(7, InlineValues.firstLine(rope, python, "<module>", 10))
    }

    @Test
    fun whatTheVariablesAreStandsBehindTheirLines() {
        val rope = Rope.of("fun add(a: Int, b: Int): Int {\n    val sum = a + b\n    // a\n    println(\"a\" + x.b + a())\n    return sum\n}\n")
        val beside = InlineValues.beside(rope, Highlighter(rope, Tokenizer.forFile("a.kt")), 0, 4, mapOf("a" to "1", "b" to "2", "sum" to "3"))
        assertEquals(mapOf(0 to "a = 1   b = 2", 1 to "sum = 3   a = 1   b = 2", 4 to "sum = 3"), beside)
    }

    @Test
    fun functionsAndClassesAreCalledAsInTheSource() {
        assertEquals("main, lambda", JvmDebugger.readable("main\$lambda\$0", "a.MainKt"))
        assertEquals("add", JvmDebugger.readable("add-impl", "a.Tea"))
        assertEquals("invoke", JvmDebugger.readable("invoke", "java.lang.invoke.LambdaForm\$MH.0x00007f", isLibrary = true))
        assertEquals("LambdaForm.MH", JvmDebugger.readableClass("java.lang.invoke.LambdaForm\$MH.0x00007f8af40a4800"))
        assertEquals("Outer.Inner", JvmDebugger.readableClass("a.b.Outer\$Inner\$1"))
    }
}
