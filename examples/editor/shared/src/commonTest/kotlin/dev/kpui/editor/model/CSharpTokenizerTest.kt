package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class CSharpTokenizerTest {
    private val tokens = Tokens()

    /** The non-space tokens of [line] as "kind:text", and the state the line ends in. */
    private fun scan(line: String, state: Int = CSharpTokenizer.NORMAL): Pair<List<String>, Int> {
        val end = CSharpTokenizer.tokenize(line, state, tokens)
        val parts = (0 until tokens.count)
            .filter { tokens.kind(it) != TokenKind.Whitespace }
            .map { "${tokens.kind(it)}:${line.substring(tokens.start(it), tokens.end(it))}" }
        return parts to end
    }

    @Test
    fun declarationsCallsAndTypes() {
        val (parts, end) = scan("public static int Sum(List<int> xs) => xs.Where(x => x > 0).Sum();")
        assertEquals(
            listOf(
                "Keyword:public", "Keyword:static", "Keyword:int", "Function:Sum", "Punctuation:(",
                "Type:List", "Operator:<", "Keyword:int", "Operator:>", "Identifier:xs", "Punctuation:)",
                "Operator:=>", "Identifier:xs", "Operator:.", "Function:Where", "Punctuation:(",
                "Identifier:x", "Operator:=>", "Identifier:x", "Operator:>", "Number:0", "Punctuation:)",
                "Operator:.", "Function:Sum", "Punctuation:();",
            ),
            parts,
        )
        assertEquals(CSharpTokenizer.NORMAL, end)
    }

    @Test
    fun genericCallsAreCalls() {
        val (parts, _) = scan("var m = Math.Max<int>(a, 2.5m);")
        assertEquals("Function:Max", parts[5])
        assertEquals("Number:2.5m", parts.first { it.startsWith("Number") })
        assertEquals("Keyword:var", parts[0])
    }

    @Test
    fun stringsEscapesAndInterpolation() {
        val (parts, _) = scan("""Console.WriteLine(${'$'}"Hi {name}, {{x}} is {n + 1}\n");""")
        assertEquals(
            listOf(
                "Type:Console", "Operator:.", "Function:WriteLine", "Punctuation:(",
                "String:\$\"Hi ", "Template:{name}", "String:, {{x}} is ", "Template:{n + 1}\\n", "String:\"",
                "Punctuation:);",
            ),
            parts,
        )
        val (chars, _) = scan("""char c = '\'';""")
        assertEquals("String:'\\''", chars.first { it.startsWith("String") })
    }

    @Test
    fun verbatimAndRawStringsGoOnOverLines() {
        val (first, inside) = scan("""var path = @"C:\temp\""")
        assertEquals(CSharpTokenizer.VERBATIM, inside)
        assertEquals("String:@\"C:\\temp\\", first.last())
        val (second, after) = scan("""more "" quotes"; int x;""", inside)
        assertEquals("String:more \"\" quotes\"", second.first())
        assertEquals("Keyword:int", second[2])
        assertEquals(CSharpTokenizer.NORMAL, after)

        val (_, raw) = scan("var json = \"\"\"")
        val (middle, still) = scan("  { \"a\": 1 }", raw)
        assertEquals(raw, still)
        assertEquals(listOf("String:  { \"a\": 1 }"), middle, "the spaces are part of the string")
        val (last, done) = scan("  \"\"\";", still)
        assertEquals(listOf("String:  \"\"\"", "Punctuation:;"), last)
        assertEquals(CSharpTokenizer.NORMAL, done)
    }

    @Test
    fun commentsAndPreprocessorLines() {
        val (line, state) = scan("int x; /* starts")
        assertEquals("Comment:/* starts", line.last())
        assertEquals(CSharpTokenizer.BLOCK_COMMENT, state)
        val (next, end) = scan("ends */ x++; // done", state)
        assertEquals(listOf("Comment:ends */", "Identifier:x", "Operator:++", "Punctuation:;", "Comment:// done"), next)
        assertEquals(CSharpTokenizer.NORMAL, end)
        assertEquals(listOf("Annotation:#region Helpers"), scan("    #region Helpers").first)
        assertEquals(listOf("Comment:/// <summary>Adds.</summary>"), scan("/// <summary>Adds.</summary>").first)
    }

    @Test
    fun keywordsAsNamesAndTheFileExtension() {
        assertEquals(listOf("Identifier:@class", "Operator:=", "Number:1", "Punctuation:;"), scan("@class = 1;").first)
        assertSame(CSharpTokenizer, Tokenizer.forFile("Program.cs"))
        assertSame(KotlinTokenizer, Tokenizer.forFile("Main.kt"))
    }
}
