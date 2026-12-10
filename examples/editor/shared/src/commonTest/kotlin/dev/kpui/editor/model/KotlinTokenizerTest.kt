package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinTokenizerTest {
    private val tokens = Tokens()

    /** The non-space tokens of [line] as "kind:text", and the state the line ends in. */
    private fun scan(line: String, state: Int = KotlinTokenizer.NORMAL): Pair<List<String>, Int> {
        val end = KotlinTokenizer.tokenize(line, state, tokens)
        val parts = (0 until tokens.count)
            .filter { tokens.kind(it) != TokenKind.Whitespace }
            .map { "${tokens.kind(it)}:${line.substring(tokens.start(it), tokens.end(it))}" }
        return parts to end
    }

    @Test
    fun declarationsCallsAndTypes() {
        val (parts, end) = scan("private fun open(path: String): Int = load(path).size")
        assertEquals(
            listOf(
                "Keyword:private", "Keyword:fun", "Function:open", "Punctuation:(", "Identifier:path",
                "Operator::", "Type:String", "Punctuation:)", "Operator::", "Type:Int", "Operator:=",
                "Function:load", "Punctuation:(", "Identifier:path", "Punctuation:)", "Operator:.",
                "Identifier:size",
            ),
            parts,
        )
        assertEquals(KotlinTokenizer.NORMAL, end)
    }

    @Test
    fun tokensCoverTheWholeLine() {
        val line = "\tval x = 1 // done  "
        KotlinTokenizer.tokenize(line, KotlinTokenizer.NORMAL, tokens)
        var at = 0
        for (i in 0 until tokens.count) {
            assertEquals(at, tokens.start(i))
            at = tokens.end(i)
        }
        assertEquals(line.length, at)
    }

    @Test
    fun numbersAnnotationsAndComments() {
        assertEquals(
            listOf("Annotation:@JvmStatic", "Keyword:val", "Identifier:a", "Operator:=", "Number:0x1F",
                "Operator:+", "Number:1_000L", "Operator:+", "Number:2.5e-3f", "Comment:// why"),
            scan("@JvmStatic val a = 0x1F + 1_000L + 2.5e-3f // why").first,
        )
    }

    @Test
    fun stringsWithTemplatesAndEscapes() {
        assertEquals(
            listOf("Identifier:s", "Operator:=", "String:\"a ", "Template:\$name", "String: ",
                "Template:\${x + 1}", "String: ", "Template:\\n", "String:\"", "Punctuation:;",
                "String:'\\''"),
            scan("s = \"a \$name \${x + 1} \\n\"; '\\''").first,
        )
    }

    @Test
    fun blockCommentsNestAndCarryOver() {
        val (first, inside) = scan("val a = 1 /* starts /* nested */")
        assertEquals("Comment:/* starts /* nested */", first.last())
        assertEquals(1, inside)
        val (second, after) = scan("still comment */ val b", inside)
        assertEquals(listOf("Comment:still comment */", "Keyword:val", "Identifier:b"), second)
        assertEquals(KotlinTokenizer.NORMAL, after)
    }

    @Test
    fun rawStringsSpanLines() {
        val (first, state) = scan("val t = \"\"\"first")
        assertEquals(listOf("Keyword:val", "Identifier:t", "Operator:=", "String:\"\"\"first"), first)
        assertEquals(KotlinTokenizer.RAW_STRING, state)
        val (middle, stillInside) = scan("  // not a comment \$x", state)
        assertEquals(listOf("String:  // not a comment ", "Template:\$x"), middle.map { it })
        assertEquals(KotlinTokenizer.RAW_STRING, stillInside)
        val (last, done) = scan("end\"\"\".trim()", state)
        assertEquals(listOf("String:end\"\"\"", "Operator:.", "Function:trim", "Punctuation:()"), last)
        assertEquals(KotlinTokenizer.NORMAL, done)
    }
}
