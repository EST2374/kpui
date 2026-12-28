package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SurroundTest {
    // The text with "[" and "]" around what is selected taken out, and the two places.
    private fun marked(text: String): Triple<Rope, Int, Int> {
        val from = text.indexOf('[')
        val to = text.indexOf(']') - 1
        return Triple(Rope.of(text.replace("[", "").replace("]", "")), from, to)
    }

    private fun lines(text: String, tokenizer: Tokenizer = KotlinTokenizer): IntRange? {
        val (rope, from, to) = marked(text)
        return SurroundWith.lines(rope, from, to, Highlighter(rope, tokenizer))
    }

    // The text around what was selected, "|" where the caret ends and "<" ">" around each stop.
    private fun surrounded(text: String, name: String, tokenizer: Tokenizer = KotlinTokenizer, unit: String = "    "): String {
        val (rope, from, to) = marked(text)
        val highlighter = Highlighter(rope, tokenizer)
        val with = SurroundWith.of(tokenizer).single { it.name == name }
        val made = SurroundWith.surround(highlighter, SurroundWith.lines(rope, from, to, highlighter)!!, with, unit)
        val out = StringBuilder(rope.toString())
        for (edit in made.edits.asReversed()) {
            assertEquals(edit.start, edit.end, "the lines themselves stay")
            out.insert(edit.start, edit.text)
        }
        val marks = made.stops.flatMap { listOf(it.first to "<", it.last + 1 to ">") } + (made.caret to "|")
        for ((at, mark) in marks.withIndex().sortedWith(compareByDescending<IndexedValue<Pair<Int, String>>> { it.value.first }.thenByDescending { it.index }).map { it.value }) out.insert(at, mark)
        return out.toString()
    }

    @Test
    fun takesWholeLinesAndWhatBelongsToThem() {
        assertEquals(1..1, lines("fun f() {\n    a[]()\n    b()\n}\n"))
        assertEquals(1..2, lines("fun f() {\n    a[()\n    b()\n]}\n"), "up to the start of a line is without it")
        assertEquals(1..2, lines("fun f() {\n[    a()\n    b()\n\n]}\n"), "nor are empty lines at the end meant")
        assertNull(lines("a()\n  []\nb()\n"))
        val loop = "fun f() {\n    for (x in xs) {\n        a(x)\n    }\n    if (y) {\n        b()\n    } else {\n        c()\n    }\n}\n"
        assertEquals(1..3, lines(loop.replace("for (x", "for ([]x")))
        assertEquals(1..5 - 2, lines(loop.replace("a(x)\n    }", "a(x)\n    [}]")), "from its last line as well")
        assertEquals(4..8, lines(loop.replace("} else", "}[] else")))
        assertEquals(1..8, lines(loop.replace("a(x)", "[a(x)").replace("c()", "c()]")))
        // Brackets in a string and in a comment are none, and one without a partner is let be.
        assertEquals(1..1, lines("fun f() {\n    a[](\"{\") // (\n    b()\n}\n"))
        assertEquals(0..0, lines("a[] {\nb\n"))
        assertEquals(1..1, lines("a\n[}]\nb\n"))
    }

    @Test
    fun putsKotlinAroundThem() {
        assertEquals(
            "fun f() {\n    if (<>) {\n        a()\n\n        b()\n    }|\n    c()\n}\n",
            surrounded("fun f() {\n    [a()\n\n    b()]\n    c()\n}\n", "if"),
        )
        assertEquals("try {\n    a()\n} catch (e: <Exception>) {\n    |\n}", surrounded("a[]()", "try / catch"))
        assertEquals("for (<item> in <items>) {\n    a()\n}|\n", surrounded("[a()]\n", "for"))
        assertEquals("\tif (<>) {\n\t\ta()\n\t} else {\n\t\t|\n\t}\n", surrounded("\t[a()]\n", "if / else", unit = "\t"))
        // A stop after the lines moves with them.
        assertEquals("try {\n    a()\n    b()\n} catch (e: <Exception>) {\n    <>\n} finally {\n    |\n}", surrounded("[a()\nb()]", "try / catch / finally"))
    }

    @Test
    fun aStringOverSeveralLinesKeepsItsText() {
        assertEquals(
            "if (<>) {\n    val a = \"\"\"\n  one\n  \${two}\n    \"\"\"\n    /*\n     * b\n     */\n}|",
            surrounded("[val a = \"\"\"\n  one\n  \${two}\n    \"\"\"\n/*\n * b\n */]", "if").replace("\n\"\"\"", "\n    \"\"\""),
        )
    }

    @Test
    fun inPythonALineComesWithItsBlock() {
        val code = "def f():\n    if a:\n        b()\n\n        c()\n    elif d:\n        e(1,\n  2)\n    # why\n    g()\n"
        fun at(what: String) = lines(code.replace(what, "$what[]"), PythonTokenizer)
        assertEquals(1..7, at("if a:"))
        assertEquals(2..2, at("b()"))
        assertEquals(6..7, at("e(1,"))
        assertEquals(1..7, at("elif d:"), "a clause comes with all of it")
        assertEquals(null, at("# why"), "a comment alone is no block")
        assertEquals(9..9, at("g()"))
        assertEquals(1..9, lines(code.replace("c()", "[c()").replace("g()", "g()]"), PythonTokenizer), "from the inside to the outside")
        assertEquals(0..2, lines("@a[]\ndef b():\n    c()\nd()\n", PythonTokenizer))
        assertEquals(0..2, lines("@a\ndef b():[]\n    c()\nd()\n", PythonTokenizer))
        assertEquals(
            "try:\n    a = \"\"\"\n  b\n\"\"\"\n    # why\n    if c:\n        d()\nexcept <Exception> as error:\n    |\ne()\n",
            surrounded("[a = \"\"\"\n  b\n\"\"\"\n# why\nif c:]\n    d()\ne()\n", "try / except", PythonTokenizer),
        )
    }

    @Test
    fun theOtherLanguagesAndTheirBraces() {
        assertEquals("    using (<>)\r\n    {\r\n        A();\r\n    }|\r\n}\r\n", surrounded("    [A();]\r\n}\r\n", "using", CSharpTokenizer))
        assertEquals("do {\n    a();\n} while (<>);|", surrounded("[a();]", "do / while", JavaTokenizer))
        assertEquals("if (<>) {\n    a();\n#ifdef X\n    b();\n#endif\n}|", surrounded("[a();\n#ifdef X\nb();\n#endif]", "if", CTokenizer))
        assertEquals("if let <Some(value)> = <option> {\n    a();\n}|", surrounded("[a();]", "if let", RustTokenizer))
        assertEquals("\tfor <_, item> := range <items> {\n\t\ta()\n\t}|\n", surrounded("\t[a()]\n", "for range", GoTokenizer, unit = "\t"))
        assertEquals("for (const <item> of <items>) {\n    a();\n}|", surrounded("[a();]", "for each", ScriptTokenizer.TypeScript))
        assertTrue(SurroundWith.of(PlainTokenizer).isEmpty())
        // Each of them stands around the lines, with its brackets in pairs.
        val all = listOf(KotlinTokenizer, JavaTokenizer, CSharpTokenizer, CTokenizer, ScriptTokenizer.JavaScript, RustTokenizer, GoTokenizer, PythonTokenizer)
        for (tokenizer in all) for (with in SurroundWith.of(tokenizer)) {
            val made = surrounded("[a()]", with.name, tokenizer)
            assertTrue(("\n    a()\n" in made || tokenizer == PythonTokenizer && made.endsWith(":\n    a()|")) && made.count { it == '|' } == 1 + with.body.count { it == '|' }, "${with.name}: $made")
            assertEquals(made.count { it in "([{" }, made.count { it in ")]}" }, with.name)
        }
    }
}
