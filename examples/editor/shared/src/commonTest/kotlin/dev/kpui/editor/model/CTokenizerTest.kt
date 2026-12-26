package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CTokenizerTest {
    private val tokens = Tokens()

    /** The non-space tokens of [line] as "kind:text", and the state the line ends in. */
    private fun scan(line: String, state: Int = CTokenizer.NORMAL): Pair<List<String>, Int> {
        val end = CTokenizer.tokenize(line, state, tokens)
        val parts = (0 until tokens.count)
            .filter { tokens.kind(it) != TokenKind.Whitespace }
            .map { "${tokens.kind(it)}:${line.substring(tokens.start(it), tokens.end(it))}" }
        return parts to end
    }

    @Test
    fun aRawStringIsOneStringOnItsLineAndOverSeveral() {
        // Looking for its end once overflowed the stack: the tokenizer's own helper called itself.
        val (parts, end) = scan("auto raw = R\"(std::map \"x\")\"; int n;")
        assertEquals(listOf("Keyword:auto", "Identifier:raw", "Operator:=", "String:R\"(std::map \"x\")\"", "Punctuation:;", "Keyword:int", "Identifier:n", "Punctuation:;"), parts)
        assertEquals(CTokenizer.NORMAL, end)

        val (open, inside) = scan("const char *sql = R\"(SELECT *")
        assertEquals("String:R\"(SELECT *", open.last())
        assertEquals(CTokenizer.RAW_STRING, inside)
        val (middle, still) = scan("  FROM \"t\"", inside)
        assertEquals(listOf("String:  FROM \"t\""), middle)
        assertEquals(CTokenizer.RAW_STRING, still)
        val (close, after) = scan("  WHERE x)\"; return 0;", still)
        assertEquals(listOf("String:  WHERE x)\"", "Punctuation:;", "Keyword:return", "Number:0", "Punctuation:;"), close)
        assertEquals(CTokenizer.NORMAL, after)
    }

    @Test
    fun anIncludeIsADirectiveWithItsHeaderAsAString() {
        val (parts, end) = scan("#include <vector> // for vector")
        assertEquals(listOf("Annotation:#include", "String:<vector>", "Comment:// for vector"), parts)
        assertEquals(CTokenizer.NORMAL, end)
    }
}
