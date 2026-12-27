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
        // Those hundred, and what the next one starts in.
        assertEquals(101, highlighter.knownLines)
        highlighter.tokens(9_999, tokens)
        assertEquals(10_000, highlighter.knownLines)
    }

    @Test
    fun textWithoutALanguageReadsOnlyTheLineAskedFor() {
        val lines = Highlighter(Rope.of("a b\n".repeat(1000)), PlainTokenizer)
        assertEquals("a b", lines.tokens(900, Tokens()))
        assertEquals(1, lines.knownLines)
    }

    @Test
    fun readingLineByLineTokenizesEachLineOnce() {
        var read = 0
        val counting = object : Tokenizer by KotlinTokenizer {
            override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
                read++
                return KotlinTokenizer.tokenize(line, state, out)
            }
        }
        val rope = Rope.of("val a = 1 /* one\n".repeat(3) + "*/".repeat(3) + " val b = 2")
        val highlighter = Highlighter(rope, counting)
        val all = (0 until rope.lineCount).map { kinds(highlighter, it) }
        assertEquals(rope.lineCount, read)
        assertEquals(rope.lineCount, highlighter.knownLines)
        // The same as when each line is asked for alone, after an edit too.
        assertEquals(all, (0 until rope.lineCount).map { kinds(Highlighter(rope, KotlinTokenizer), it) })
        highlighter.edited(rope.replace(0, 5, "// a"), 0)
        assertEquals(listOf(TokenKind.Comment), kinds(highlighter, 0))
        assertEquals(TokenKind.Keyword, kinds(highlighter, 1).first())
    }

    @Test
    fun codeWithoutItsCommentsKeepsEveryPlace() {
        val text = "\uFEFFval a = \"{\" // é\r\n/* one\r\n\r\ntwo */ val b\n\nend"
        val code = Imports.blank(Rope.of(text), KotlinTokenizer) { it == TokenKind.Comment || it == TokenKind.String }
        assertEquals("\uFEFFval a =         \r\n      \r\n\r\n       val b\n\nend", code)
        assertEquals("", Imports.blank(Rope.Empty, KotlinTokenizer) { true })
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
