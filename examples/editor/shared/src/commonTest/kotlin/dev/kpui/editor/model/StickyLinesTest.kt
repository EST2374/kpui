package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class StickyLinesTest {
    private fun of(name: String, text: String): Pair<Rope, StickyLines> {
        val rope = Rope.of(text.trimIndent())
        return rope to StickyLines.of(rope, Highlighter(rope, Tokenizer.forFile(name)))
    }

    private fun Pair<Rope, StickyLines>.above(top: Float, limit: Int = 5): List<String> {
        val out = IntArray(limit)
        val size = second.at(top, out) { it.coerceAtMost(first.lineCount) }
        return out.take(size).map { first.line(it).trim() }
    }

    private val shop = of(
        "Shop.kt",
        """
        import a.b
        import a.c

        /**
         * A shop.
         */
        class Shop {
            val name = "Tea"

            fun total(
                first: Int,
                second: Int,
            ): Int {
                if (first > 0) {
                    println(first)
                    println(second)
                }
                return first
            }
        }

        val end = 1
        """,
    )

    @Test
    fun whatALineIsInStaysAboveIt() {
        assertEquals(emptyList(), shop.above(0f))
        assertEquals(emptyList(), shop.above(4f), "a comment says nothing")
        assertEquals(emptyList(), shop.above(6f))
        // The class's line is cut off already, or gone.
        assertEquals(listOf("class Shop {"), shop.above(6.5f))
        assertEquals(listOf("class Shop {"), shop.above(7f))
        // The line that stays covers one more, which is the function's.
        assertEquals(listOf("class Shop {"), shop.above(8f))
        assertEquals(listOf("class Shop {", "fun total("), shop.above(8.5f))
        assertEquals(listOf("class Shop {", "fun total("), shop.above(11f))
        assertEquals(listOf("class Shop {", "fun total(", "if (first > 0) {"), shop.above(12f))
    }

    @Test
    fun aLineGoesWithTheEndOfItsBlock() {
        // The bracket that closes the `if` is where its line would be.
        assertEquals(listOf("class Shop {", "fun total("), shop.above(14f))
        assertEquals(listOf("class Shop {", "fun total("), shop.above(16f))
        assertEquals(listOf("class Shop {"), shop.above(17f))
        assertEquals(emptyList(), shop.above(19f))
        assertEquals(emptyList(), shop.above(21f))
    }

    @Test
    fun theOutermostStayWhereThereIsRoomForFew() {
        assertEquals(listOf("class Shop {"), shop.above(12.5f, limit = 1))
        assertEquals(emptyList(), shop.above(12.5f, limit = 0))
        assertEquals(3, shop.second.around(14, 5))
        assertEquals(2, shop.second.around(14, 2))
        assertEquals(0, shop.second.around(6, 5))
    }

    @Test
    fun aBracketOnItsOwnLineBelongsToTheStatementAboveIt() {
        val file = of("Shop.cs", "class Shop\n{\n    int Total(int a)\n    {\n        return a;\n        // more\n        // more\n    }\n}\n")
        assertEquals(listOf("class Shop", "int Total(int a)"), file.above(3f))
        val base = of("A.kt", "class Shop :\n    Base(),\n    Named {\n    val a = 1\n    val b = 2\n    val c = 3\n}\n")
        assertEquals(listOf("class Shop :"), base.above(3f))
        val other = of("A.kt", "fun f() {\n    if (a) {\n        b()\n    } else {\n        c()\n        d()\n        e()\n    }\n}\n")
        assertEquals(listOf("fun f() {", "} else {"), other.above(3.5f))
    }

    @Test
    fun otherLanguagesHaveBlocksToo() {
        val python = of("a.py", "class Shop:\n    def total(self):\n        a = 1\n        b = 2\n        c = 3\n        return a\n")
        assertEquals(listOf("class Shop:", "def total(self):"), python.above(2f))
        val notes = of("a.md", "# Tea\ntext\n## Green\none\ntwo\nthree\nfour\n")
        assertEquals(listOf("# Tea", "## Green"), notes.above(2.5f))
        val page = of("a.html", "<body>\n  <p>\n    a\n    b\n    c\n    d\n  </p>\n</body>\n")
        assertEquals(listOf("<body>", "<p>"), page.above(2f))
    }

    @Test
    fun foldedRowsCountAsOne() {
        // Lines 1 to 40 are one row.
        val rope = Rope.of("fun f() {\n" + "    g()\n".repeat(60) + "}\n")
        val lines = StickyLines.of(rope, Highlighter(rope, Tokenizer.forFile("a.kt")))
        val out = IntArray(5)
        assertEquals(1, lines.at(2f, out) { if (it <= 1) it else (it + 39).coerceAtMost(rope.lineCount) })
        assertEquals(0, lines.at(22f, out) { if (it <= 1) it else (it + 39).coerceAtMost(rope.lineCount) })
    }
}
