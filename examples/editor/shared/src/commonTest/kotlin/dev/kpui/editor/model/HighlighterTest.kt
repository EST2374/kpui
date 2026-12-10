package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HighlighterTest {
    private val tokens = Tokens()

    private fun kinds(highlighter: Highlighter, line: Int): List<TokenKind> {
        highlighter.tokens(line, tokens)
        return (0 until tokens.count).map { tokens.kind(it) }.filter { it != TokenKind.Whitespace }
    }

    @Test
    fun aLineKnowsTheCommentItStartsIn() {
        val rope = Rope.of("val a = 1\n/* one\ntwo\n*/ val b = 2")
        val highlighter = Highlighter(rope, KotlinTokenizer)
        assertEquals(listOf(TokenKind.Comment), kinds(highlighter, 2))
        assertEquals(TokenKind.Keyword, kinds(highlighter, 3)[1])
    }

    @Test
    fun onlyTheLinesUpToTheOneAskedForAreTokenized() {
        val rope = Rope.of((0 until 10_000).joinToString("\n") { "val x$it = $it" })
        val highlighter = Highlighter(rope, KotlinTokenizer)
        highlighter.tokens(99, tokens)
        assertEquals(100, highlighter.knownLines)
        highlighter.tokens(9_999, tokens)
        assertEquals(10_000, highlighter.knownLines)
    }

    @Test
    fun anEditForgetsOnlyTheStatesAfterIt() {
        var rope = Rope.of((0 until 1_000).joinToString("\n") { "val x$it = $it" })
        val highlighter = Highlighter(rope, KotlinTokenizer)
        highlighter.stateAt(999)
        // Opening a comment on line 500 turns every line after it into comment.
        rope = rope.insert(rope.lineStart(500), "/* ")
        highlighter.edited(rope, 500)
        assertTrue(highlighter.knownLines <= 501)
        assertEquals(listOf(TokenKind.Keyword, TokenKind.Identifier, TokenKind.Operator, TokenKind.Number), kinds(highlighter, 499))
        assertEquals(listOf(TokenKind.Comment), kinds(highlighter, 800))
        assertEquals(1, highlighter.stateAt(999))
    }
}
