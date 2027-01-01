package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * How long the arrows beside the code take for lines of one piece without end. With the desktop's
 * tests: a browser ends a test of this size after its two seconds whatever the code does.
 */
class RunPlacesTimeTest {
    private fun places(name: String, text: String): List<String> {
        val rope = Rope.of(text)
        val lines = Highlighter(rope, Tokenizer.forFile(name))
        return (0 until rope.lineCount).mapNotNull { RunPlaces.at(name, rope, lines, it) }
            .map { "${it.line + 1} ${it.kind} ${(listOf(it.inPackage).filter(String::isNotEmpty) + it.classes + it.name).joinToString("/")}" }
    }

    @Test
    fun aLineOfFunctionsWithoutNamesIsReadAtOnce() {
        val took = measureTime { assertEquals(emptyList(), places("ATest.kt", "@Test\n${"fun <".repeat(30_000)}\n")) }
        assertTrue(took < 5.seconds, "took $took")
    }

    private fun isTest(attributes: String): Boolean = places("ATest.cs", "class ATest {\n    $attributes\n    public void One() {}\n}\n").contains("3 Test ATest/One")

    @Test
    fun aLineOfThousandsOfAttributesIsReadAtOnce() {
        for (piece in listOf("A(), ", "[A(), ", "A(", "A(),", "[", "A, ", "A() , ")) {
            val line = "[" + piece.repeat(40_000 / piece.length)
            val took = measureTime {
                assertEquals(false, isTest(line), piece)
                assertEquals(false, isTest("$line B]"), piece)
            }
            assertTrue(took < 5.seconds, "$piece took $took")
        }
    }
}
