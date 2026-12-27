package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lines nobody writes, but that a file can have: the arrows beside the code must not end the editor or hold it up. */
class RunPlacesLongLinesTest {
    private fun places(name: String, text: String): List<String> {
        val rope = Rope.of(text)
        val lines = Highlighter(rope, Tokenizer.forFile(name))
        return (0 until rope.lineCount).mapNotNull { RunPlaces.at(name, rope, lines, it) }
            .map { "${it.line + 1} ${it.kind} ${(listOf(it.inPackage).filter(String::isNotEmpty) + it.classes + it.name).joinToString("/")}" }
    }

    @Test
    fun wordsWithoutEndBeforeADeclarationAreNone() {
        val words = "public ".repeat(20_000)
        assertEquals(emptyList(), places("App.kt", "${words}fun main() {}\n"))
        assertEquals(emptyList(), places("App.kt", "${words}class ATest {\n    @Test\n    fun one() {}\n}\n").filter { it.startsWith("1 ") })
        assertEquals(emptyList(), places("App.java", "class App {\n    ${words}void main(String[] a) {}\n}\n"))
        assertEquals(emptyList(), places("App.cs", "class App {\n    ${words}static void Main() {}\n}\n"))
        assertEquals(emptyList(), places("ATest.cs", "class ATest {\n    [Fact]\n    ${words}void One() {}\n}\n").filter { it.startsWith("3 ") })
        // No declaration then, so a statement like any other, which C# runs.
        assertEquals(listOf("1 Program Program.cs"), places("Program.cs", "${words}class A {}\n"))
        assertEquals(emptyList(), places("ATest.kt", "@${"a.".repeat(20_000)}Test\nfun one() {}\n"))
        // As many as anyone writes are read.
        assertEquals(listOf("1 Program App.kt"), places("App.kt", "${"public ".repeat(16)}fun main() {}\n"))
        assertEquals(listOf("1 TestClass ATest", "2 Test ATest/one"), places("ATest.kt", "class ATest {\n    @org.junit.jupiter.api.Test fun one() {}\n}\n"))
        assertEquals(listOf("1 TestClass ATest", "2 Test ATest/sorts"), places("ATest.kt", "class ATest {\n    @Test fun <T> sorts() {}\n}\n"))
    }

    private fun isTest(attributes: String): Boolean = places("ATest.cs", "class ATest {\n    $attributes\n    public void One() {}\n}\n").contains("3 Test ATest/One")

    @Test
    fun theAttributesOfATestAreStillTold() {
        for (line in listOf(
            "[Fact]", "[ Fact ]", "[FactAttribute]", "[Theory, InlineData(1)]", "[Trait(\"a\", \"b\"), Fact]", "[Trait(\"a)\", \"b\"), Theory(Skip = \"x\")]",
            "[TestCase(1, 2)]", "[TestCaseSource(nameof(Cases))]", "[Category(\"a\") , Test]", "[A(b), c), Fact]", "[A, B.C, DataTestMethod]", "[Obsolete] [TestMethod]",
            "[A([B(), Fact]", "[A(), (), Fact]",
        )) assertTrue(isTest(line), line)
        for (line in listOf(
            "[Facts]", "[Xunit.Fact]", "[MyFact]", "[A(\"]\"), Fact]", "[Trait(\"a\", \"b\")]", "[A] Fact]", "[A(), , Fact]", "[A() Fact]", "[A(b) c, Fact]", "[Fact", "[, Fact]", "[A(), ) Fact]",
        )) assertEquals(false, isTest(line), line)
        assertTrue(isTest("[" + "A(), ".repeat(500) + "Fact]"))
    }
}
