package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a language server answers where it is not what the protocol says: another version of it, a server with a bug. */
class WrongAnswersTest {
    private val text = "fun main() {\n    println(\"Hello\")\n}\n"

    private fun edit(startLine: Int, start: Int, endLine: Int, end: Int, new: String) =
        TextEdit(LspRange(LspPosition(startLine, start), LspPosition(endLine, end)), new)

    @Test
    fun aPercentSignThatIsNoCodeIsItself() {
        // It was read as a number all the same, and the list of problems failed with the file's name.
        assertEquals("/work/100%/A.kt", FileUris.pathOf("file:///work/100%/A.kt"))
        assertEquals("/work/a%zzb", FileUris.pathOf("file:///work/a%zzb"))
        assertEquals("/work/a%+1b", FileUris.pathOf("file:///work/a%+1b"))
        assertEquals("/work/a%4", FileUris.pathOf("file:///work/a%4"))
        assertEquals("/work/%", FileUris.pathOf("file:///work/%25"))
        assertEquals("/work/a b", FileUris.pathOf("file:///work/a%20b"))
        assertEquals("/work/Aé", FileUris.pathOf("file:///work/%41%c3%A9"))
    }

    @Test
    fun aRangeThatEndsBeforeItStartsIsReadTheOtherWayRound() {
        val rope = Rope.of(text)
        assertEquals(4 until 8, rope.offsetsOf(LspRange(LspPosition(0, 8), LspPosition(0, 4))))
        assertEquals(4 until 17, rope.offsetsOf(LspRange(LspPosition(1, 4), LspPosition(0, 4))))
        assertEquals(text.replace("main", "start"), applyEdits(text, listOf(edit(0, 8, 0, 4, "start"))))
        // Taking it out of the text failed, with the completion or the rename that brought it.
        val document = Document(text)
        document.applyEdits(listOf(edit(0, 8, 0, 4, "start"), edit(2, 0, 1, 4, "")))
        assertEquals("fun start() {\n    }\n", document.rope.toString())
        document.undo()
        assertEquals(text, document.rope.toString())
    }

    @Test
    fun colouringOfLinesThatCannotBeIsLeftOut() {
        val base = Tokens().also { it.add(0, 12, TokenKind.Identifier) }
        fun shown(vararg data: Any?): String {
            val tokens = SemanticTokens.decode(listOf(*data), listOf("function", "class"))
            tokens.overlay(0, base, Tokens())
            return (0..2).joinToString(" ") { tokens.describe(it) } + " " + tokens.count
        }
        assertEquals("[Function@4..8] [] [Type@0..3] 2", shown(0, 4, 4, 0, 0, 2, 0, 3, 1, 0))
        // A token before the first line or two thousand million lines on: the lines' index was made as long as that, or shorter than nothing.
        assertEquals("[] [] [] 0", shown(-5, 4, 4, 0, 0))
        assertEquals("[Function@4..8] [] [] 1", shown(0, 4, 4, 0, 0, 2_000_000_000, 0, 3, 1, 0))
        assertEquals("[Function@4..8] [] [] 1", shown(0, 4, 4, 0, 0, Int.MAX_VALUE, 0, 3, 1, 0, Int.MAX_VALUE, 0, 3, 1, 0))
        assertEquals("[Function@4..8] [] [] 1", shown(0, 4, 4, 0, 0, 1e99, 0, 3, 1, 0))
        // Back to a line before: not in the text's order, which the index counts on.
        assertEquals("[] [] [Function@4..8] 1", shown(2, 4, 4, 0, 0, -1, 0, 3, 1, 0))
        // A column before the line's start, a length past all numbers.
        assertEquals("[] [] [] 0", shown(0, -4, 4, 0, 0, 0, 2, Int.MAX_VALUE, 1, 0))
        assertEquals("[Function@4..8] [] [] 1", shown(0, 4, 4, 0, 0, "1", null, 3, 9, 0, 0, 0))
    }

    @Test
    fun aParametersPlaceIsWithinItsSignature() {
        fun places(from: Any?, to: Any?): String = SignatureHelp.from(
            mapOf("signatures" to listOf(mapOf("label" to "twice(n: Int)", "parameters" to listOf(mapOf("label" to listOf(from, to)))))),
        )!!.signatures.single().parameters.single().toString()
        assertEquals("6..11", places(6, 12))
        // Cut out of the label as they came, these failed while the signature was drawn.
        assertEquals("0..11", places(-3, 12))
        assertEquals("6..12", places(6, 400))
        assertEquals(true, IntRange(13, 12).toString() == places(Int.MAX_VALUE, Int.MIN_VALUE))
        assertEquals("6..5", places(6, 2))
    }
}
