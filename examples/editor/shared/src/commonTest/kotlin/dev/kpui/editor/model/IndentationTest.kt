package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IndentationTest {
    private fun of(text: String) = Indentation.of(Rope.of(text))

    @Test
    fun aFileTellsItsOwn() {
        assertEquals("  ", of("a:\n  b:\n    - c\n\n  d: 1\n"))
        assertEquals("    ", of("class A {\n    fun b() {\n        c()\n    }\n}\n"))
        assertEquals("\t", of("class A {\n\tint b;\n\n\tint c() {\n\t\treturn b;\n\t}\n}\n"))
        assertEquals("   ", of("1. a\n   b\n2. c\n   d\n"))
    }

    @Test
    fun whatIsLinedUpOrGoesOnDoesNotMislead() {
        // The stars of a comment stand one space in, and a line that goes on is two levels in.
        assertEquals("    ", of("/**\n * a\n * b\n */\nclass A {\n    val a = b\n            .c()\n    fun d() {\n        e()\n    }\n}\n"))
        // Tabs with a comment lined up by spaces.
        assertEquals("\t", of("a {\n\tb {\n\t\tc\n\t}\n}\n/*\n   d\n */\n"))
    }

    @Test
    fun aFlatFileTellsNothing() {
        assertNull(of(""))
        assertNull(of("a\nb\n   \n"))
        assertNull(of("/*\n * a\n */"))
    }

    @Test
    fun tabGoesToTheNextLevel() {
        val document = Document("ab")
        document.indentUnit = "  "
        document.setCaret(1)
        document.indent()
        assertEquals("a b", document.rope.toString())
        document.setCaret(0)
        document.indent()
        assertEquals("  a b", document.rope.toString())
    }
}
