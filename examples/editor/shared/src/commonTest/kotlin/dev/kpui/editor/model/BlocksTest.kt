package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlocksTest {
    private class File(name: String, text: String) {
        val rope = Rope.of(text.trimIndent())
        val lines = Highlighter(rope, Tokenizer.forFile(name))

        // The text with [folds] folded away, as the editor shows it.
        fun shown(folds: List<Fold>): String {
            val text = StringBuilder(rope.toString())
            for (fold in folds.sortedByDescending { it.start }) text.replace(fold)
            return text.toString()
        }

        private fun StringBuilder.replace(fold: Fold) {
            val rest = substring(fold.end)
            setLength(fold.start)
            append("...").append(rest)
        }

        fun at(line: Int): String? = Blocks.at(rope, lines, line)?.let { "${rope.line(line).substring(0, it.start - rope.lineStart(line))}...${rope.substring(it.end, rope.lineEnd(rope.lineOf(it.end)))}" }

        fun opening(): List<Int> {
            val tokens = Tokens()
            return (0 until rope.lineCount).filter { Blocks.opens(rope, lines, it, lines.tokens(it, tokens), tokens) }
        }
    }

    private val page = File(
        "page.html",
        """
        <!DOCTYPE html>
        <html>
          <!-- one
               comment -->
          <head><title>a (b</title></head>
          <body class="x">
            <ul>
              <li>one
              <li>two
            </ul>
            <img
              src="a.png"
              alt="b">
            <p>text <b>more</b>
            </p>
            <script>
              function a() {
                return "<div>"
              }
            </script>
          </body>
        </html>
        """,
    )

    @Test
    fun elementsFold() {
        assertEquals("<html>...</html>", page.at(1))
        assertEquals("  <!--...-->", page.at(2))
        assertNull(page.at(4))
        assertEquals("  <body class=\"x\">...</body>", page.at(5))
        assertEquals("    <ul>...</ul>", page.at(6))
        assertNull(page.at(7), "a li without an end")
        assertEquals("    <img...>", page.at(10))
        assertEquals("    <p>...</p>", page.at(13))
        assertEquals("    <script>...</script>", page.at(15))
        assertEquals("      function a() {...}", page.at(16))
        assertEquals(listOf(1, 2, 5, 6, 7, 8, 10, 13, 15, 16), page.opening())
        assertEquals(
            listOf(1, 2, 5, 6, 10, 13, 15, 16),
            Blocks.all(page.rope, page.lines).map { page.rope.lineOf(it.start) },
        )
    }

    @Test
    fun attributesOverSeveralLinesFoldWithTheirElement() {
        val xml = File("a.xml", "<View\n  a=\"1\"\n  b=\"2\"/>\n<Box\n  a=\"1\">\n  <b/>\n</Box>\n")
        assertEquals("<View.../>", xml.at(0))
        assertEquals("<Box...</Box>", xml.at(3))
        val tsx = File("a.tsx", "return (\n  <Box a={() => {\n    b()\n  }}>\n    <Row>\n      c\n    </Row>\n  </Box>\n)")
        assertEquals("return (...)", tsx.at(0))
        assertEquals("  <Box a={() => {...}}>", tsx.at(1), "the code in a value folds on its own")
        assertEquals("    <Row>...</Row>", tsx.at(4))
    }

    private val python = File(
        "a.py",
        """
        import os

        class A:
            '''
        a text
            '''
            def f(self):
                if a:
                    return 1

        # a comment
                return 2

            x = [
                1,
            ]

        y = 1
        """,
    )

    @Test
    fun linesFurtherInFoldInPython() {
        assertEquals("class A:...", python.at(2))
        assertEquals("    '''...", python.at(3), "a text over several lines")
        assertEquals("    def f(self):...", python.at(6))
        assertEquals("    x = [...]", python.at(13))
        assertNull(python.at(0))
        assertNull(python.at(11))
        assertEquals("import os\n\nclass A:...\n\ny = 1", python.shown(listOf(Blocks.at(python.rope, python.lines, 2)!!)))
        assertEquals(listOf(2, 3, 6, 7, 13), Blocks.all(python.rope, python.lines).map { python.rope.lineOf(it.start) })
    }

    @Test
    fun yamlFoldsByItsNamesAndLists() {
        val yaml = File("a.yml", "on:\n  push:\n    branches: [main]\njobs:\n- name: a\n  run: |\n    echo\n\n    # no comment\n    b\n- name: b\nend: 1")
        assertEquals("on:...", yaml.at(0))
        assertEquals("jobs:...", yaml.at(3))
        assertEquals("- name: a...", yaml.at(4))
        assertEquals("  run: |...", yaml.at(5))
        assertEquals("on:...\njobs:...\nend: 1", yaml.shown(listOf(0, 3).map { Blocks.at(yaml.rope, yaml.lines, it)!! }))
        assertNull(yaml.at(10))
    }

    @Test
    fun foldingAgainTakesTheBlockAround() {
        fun outwards(file: File, piece: String): List<Int> {
            val offset = file.rope.toString().indexOf(piece)
            val folded = ArrayList<Fold>()
            while (folded.size < 20) folded += Blocks.around(file.rope, file.lines, offset, folded) ?: break
            return folded.map { file.rope.lineOf(it.start) }
        }
        assertEquals(listOf(7, 6, 2), outwards(python, "return 1"))
        assertEquals(listOf(16, 15, 5, 1), outwards(page, "return \""))
        assertEquals(listOf(2, 1, 0), outwards(File("A.kt", "class A {\n  fun a() {\n    if (b) {\n      c()\n    }\n  }\n}"), "c()"))
        assertEquals(listOf(1, 0), outwards(File("a.yml", "a:\n- b: 1\n  c: 2"), "c: 2"))
    }

    @Test
    fun codeStaysAsItWas() {
        val kotlin = File("A.kt", "import a.B\nimport a.C\n\nfun a() {\n    b(\n        1,\n    )\n}")
        assertEquals(Folding.all(kotlin.rope, kotlin.lines), Blocks.all(kotlin.rope, kotlin.lines))
        assertEquals(listOf(0, 3, 4), kotlin.opening())
        assertFalse(File("a.txt", "a\n  b").opening().isNotEmpty(), "prose does not fold")
    }

    @Test
    fun noFileTakesLong() {
        // Tags that nothing closes, ends of nothing, and lines that go ever deeper.
        val open = File("a.xml", "<a>\n".repeat(5_000) + "</b>\n".repeat(5_000))
        assertTrue(Blocks.all(open.rope, open.lines).isEmpty())
        val stairs = File("a.py", (0 until 400).joinToString("\n") { " ".repeat(it) + "if a:" })
        assertEquals(399, Blocks.all(stairs.rope, stairs.lines).size)
    }

    private val notes = File(
        "README.md",
        """
        # Kpui
        A framework.

        ## Build
        ```sh
        # no heading
        ./gradlew run
        ```

        ### On Linux
        Install it.

        ## Empty
        ## License
        MIT
          and more

        """,
    )

    @Test
    fun aHeadingFoldsWhatIsBelowIt() {
        assertEquals("# Kpui...", notes.at(0))
        assertEquals("## Build...", notes.at(3))
        assertEquals("### On Linux...", notes.at(9))
        assertNull(notes.at(5))
        assertNull(notes.at(12), "nothing is below it")
        assertEquals("## License...", notes.at(13))
        assertEquals("```sh...", notes.at(4))
        assertEquals(listOf(0, 3, 4, 9, 13), notes.opening())
        fun fold(line: Int) = Blocks.at(notes.rope, notes.lines, line)!!
        assertEquals("# Kpui\nA framework.\n\n## Build...\n\n## Empty\n## License...\n", notes.shown(listOf(fold(3), fold(13))))
        assertEquals(listOf(fold(0), fold(3), fold(4), fold(9), fold(13)), Blocks.all(notes.rope, notes.lines))
        // Outwards from a line of code: all of it, its section, and the one around that.
        val offset = notes.rope.lineStart(6)
        val folded = ArrayList<Fold>()
        for (line in listOf(4, 3, 0)) folded += Blocks.around(notes.rope, notes.lines, offset, folded).also { assertEquals(fold(line), it) }!!
        assertNull(Blocks.around(notes.rope, notes.lines, offset, folded))
    }

    @Test
    fun asciiDocHasSectionsToo() {
        val file = File("a.adoc", "= Title\n\n== One\ntext\n----\n== code\n----\n\n== Two\n====\nexample\n====\n")
        assertEquals("== One...", file.at(2))
        assertNull(file.at(5))
        assertEquals(listOf(0, 2, 4, 8), file.opening())
    }

    @Test
    fun aTagWithoutItsEndFoldsNothing() {
        val rope = Rope.of("<a\n<a>\n</a>\n</a>\n<b\n</b>")
        val lines = Highlighter(rope, Tokenizer.forFile("a.xml"))
        for (line in 0 until rope.lineCount) Blocks.at(rope, lines, line)?.let { assertTrue(it.start in 0..it.end && it.end <= rope.length) }
    }
}
