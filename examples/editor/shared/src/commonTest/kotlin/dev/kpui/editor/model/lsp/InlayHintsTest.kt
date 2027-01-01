package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Rope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InlayHintsTest {
    private val code = "val x = add(1, name)\nadd(true, f\"b\")\nadd(-2, is)\n"
    private val rope = Rope.of(code)

    private fun hint(line: Int, character: Int, label: Any?, kind: Int?) =
        mapOf("position" to mapOf("line" to line, "character" to character), "label" to label, "kind" to kind)

    private val hints = InlayHints.from(
        listOf(
            hint(0, 12, "a:", 2), hint(0, 15, "b:", 2), hint(0, 5, listOf(mapOf("value" to ": "), mapOf("value" to "Int")), 1),
            hint(1, 4, "a:", 2), hint(1, 10, "b:", 2), hint(2, 4, "a:", 2), hint(2, 8, "b:", 2), hint(2, 1, " ", 1), hint(9, 0, "far:", 2),
        ),
        rope,
    )

    @Test
    fun namesOfParametersStandBeforeLiteralsOnly() {
        assertEquals("[5:: Int, 12:a:, 25:a:, 31:b:, 41:a:]", hints.toString())
        assertFalse(hints.isLeading(0))
        assertTrue(hints.isLeading(1))
        assertEquals(1, hints.indexFrom(6))
        assertEquals(0, hints.indexFrom(5))
        assertEquals(hints.count, hints.indexFrom(60))
        assertEquals(InlayHints.Empty, InlayHints.from(null, rope))
    }

    @Test
    fun hintsMoveWithTheText() {
        // Typed behind the name: its type goes along. Typed at the value: the parameter's name stays before it.
        assertEquals("[6:: Int, 13:a:, 26:a:, 32:b:, 42:a:]", hints.shifted(listOf(Edit(5, 5, "y"))).toString())
        assertEquals("[5:: Int, 12:a:, 26:a:, 32:b:, 42:a:]", hints.shifted(listOf(Edit(12, 12, "4"))).toString())
        // Two places at once, and one that is taken away with its hint.
        assertEquals("[7:: Int, 14:a:, 28:b:]".replace("28:b:", "26:a:, 32:b:, 42:a:"), hints.shifted(listOf(Edit(0, 0, "//"), Edit(20, 21, ""))).toString())
        assertEquals("[5:: Int, 20:a:, 26:b:, 36:a:]", hints.shifted(listOf(Edit(10, 15, ""))).toString())
        assertEquals("[]", hints.shifted(listOf(Edit(0, code.length, ""))).toString())
        // What is written over right after a hint leaves it; what ends at it moves it.
        assertEquals("[3:: Int, 10:a:, 23:a:, 29:b:, 39:a:]", hints.shifted(listOf(Edit(3, 5, ""))).toString())
        assertEquals("[5:: Int, 12:a:, 25:a:, 31:b:, 41:a:]", hints.shifted(listOf(Edit(12, 13, "2"))).toString())
    }

    @Test
    fun aLongTypeIsCut() {
        val long = InlayHints.from(listOf(hint(0, 5, ": " + "List<".repeat(20), 1)), rope)
        assertEquals(40, long.label(0).length)
        assertTrue(long.label(0).endsWith("…"))
    }
}
