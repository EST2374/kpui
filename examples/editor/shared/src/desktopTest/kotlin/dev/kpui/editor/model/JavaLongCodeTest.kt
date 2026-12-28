package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Java files nobody writes, but that can be in a project: generated or cut off. With the
 * desktop's tests, since what is told here is how long the JVM takes and how deep its stack is.
 */
class JavaLongCodeTest {
    private fun quick(what: String, work: () -> Unit) {
        val took = measureTime(work)
        assertTrue(took < 5.seconds, "$what took $took")
    }

    @Test
    fun oneThingRepeatedWithoutEndIsReadAtOnce() {
        quick("modifiers") { JavaCode.classes(Rope.of("class A {\n    ${"public ".repeat(20_000)}int a;\n    A() { }\n}")) }
        quick("modifiers of a class") { JavaCode.classes(Rope.of("public ".repeat(20_000) + "class A { int a; }")) }
        quick("brackets of a field") { JavaCode.classes(Rope.of("class A {\n    int a${"[]".repeat(20_000)};\n}")) }
        quick("brackets of a parameter") { JavaCode.classes(Rope.of("class A {\n    A(int a${"[] ".repeat(20_000)}) { }\n}")) }
        quick("a long name") { JavaCode.classes(Rope.of("class A {\n    void ${"a".repeat(100_000)}-(int a) { }\n}")) }
        quick("classes nothing opens") { JavaCode.classes(Rope.of("class A ".repeat(20_000))) }
        quick("classes nothing closes") { JavaCode.classes(Rope.of("class A {\n".repeat(10_000))) }
        quick("generics nothing closes") { JavaCode.classes(Rope.of("class A<".repeat(10_000))) }
        quick("annotations") { JavaCode.classes(Rope.of("class A {\n${"@B(".repeat(20_000)}\n int a; }")) }
        quick("spaces") { JavaCode.classes(Rope.of("class A extends${" ".repeat(100_000)}{\n${" ".repeat(100_000)}int a; }")) }
        quick("fields") { assertEquals(20_000, JavaCode.classes(Rope.of("class A {\n${"    int a = 1;\n".repeat(20_000)}}")).single().members.size) }
        quick("a statement of names") { JavaCode.classes(Rope.of("class A {\n${"a, ".repeat(50_000)}\n}")) }
    }

    @Test
    fun whatAnyoneWritesIsReadAsBefore() {
        val shape = JavaCode.classes(Rope.of("class A {\n    int[] [] grid [ ][] = null, b;\n    A (int a[]) { }\n    void  put_ (int a) { }\n}")).single()
        assertEquals(listOf("int[] [][][] grid", "int[] [] b"), shape.members.map { "${it.type} ${it.name}" })
        assertEquals(listOf(listOf(CsParameter("int[]", "a"))), shape.constructors)
        assertEquals(setOf("put_"), shape.methods)
    }

    @Test
    fun aLineOfOneSignIsColouredAtOnce() {
        val tokens = Tokens()
        for (piece in listOf("@", "@interface ", "\"", "'", "\"\"\"", "\\", "a.", "a<", "A<B,", "(", "/", "/*", "0x", "1.", "1_", "record ", "a (", "non-", "::")) {
            quick("line of $piece") { JavaTokenizer.tokenize(piece.repeat(200_000 / piece.length), JavaTokenizer.NORMAL, tokens) }
        }
    }

    @Test
    fun aFileOfOnePieceIsScannedForNamesAndImportsAtOnce() {
        for (piece in listOf("public ", "import a.B;\n", "import ", "class A {\n", "@A ", "a, ", "a.b.", "\n", "enum ", "record A(")) {
            val rope = Rope.of("package p;\n" + piece.repeat(100_000 / piece.length))
            quick("symbols of ${piece.trim()}") { ImportSymbols.scan("/p/A.java", rope) }
            quick("missing of ${piece.trim()}") { Imports.missing(rope, ImportLanguage.Java, { emptyList() }) }
            quick("outline of ${piece.trim()}") { Outline.of(rope, JavaTokenizer) }
        }
    }
}
