package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** Reformat Code without a server: indentation by brackets, spaces at line ends, comments and strings. */
class ReformatTest {
    private fun reformat(text: String, fromLine: Int = 0, toLine: Int = Int.MAX_VALUE): String {
        val document = Document(Rope.of(text), clock = { 0L })
        val highlighter = Highlighter(document.rope, KotlinTokenizer)
        val (ranges, texts) = Reformat.edits(document.rope, highlighter, "    ", fromLine, minOf(toLine, document.rope.lineCount - 1))
        document.replaceRanges(ranges, texts)
        return document.rope.toString()
    }

    @Test
    fun indentsByBracketsAndTrimsLineEnds() {
        val messy = """
            |class Box(
            |val size: Int,
            |  ) {
            |      fun grow(by: Int): Int {
            |  val list = listOf(
            |1,
            |   2)
            |return size + by
            |}
            |
            |}
        """.trimMargin()
        val tidy = """
            |class Box(
            |    val size: Int,
            |) {
            |    fun grow(by: Int): Int {
            |        val list = listOf(
            |            1,
            |            2)
            |        return size + by
            |    }
            |
            |}
        """.trimMargin()
        assertEquals(tidy, reformat(messy))
        // Tidy code stays as it is.
        assertEquals(tidy, reformat(tidy))
    }

    @Test
    fun continuationLinesGetOneLevelMore() {
        val messy = """
            |fun f(xs: List<Int>): List<Int> {
            |return xs
            |.filter { it > 0 }
            |            .map { it * 2 }
            |?: emptyList()
            |}
        """.trimMargin()
        assertEquals(
            """
            |fun f(xs: List<Int>): List<Int> {
            |    return xs
            |        .filter { it > 0 }
            |        .map { it * 2 }
            |        ?: emptyList()
            |}
            """.trimMargin(),
            reformat(messy),
        )
    }

    @Test
    fun bracketsInStringsAndCommentsDoNotCount() {
        val messy = """
            |fun f() {
            |val a = "{ (["
            |// } not a closer
            |      val b = 1
            |}
        """.trimMargin()
        assertEquals(
            """
            |fun f() {
            |    val a = "{ (["
            |    // } not a closer
            |    val b = 1
            |}
            """.trimMargin(),
            reformat(messy),
        )
    }

    @Test
    fun blockCommentsLineUpTheirStars() {
        val messy = """
            |class A {
            |/**
            |* Says hello.
            |      */
            |fun hi() = 1
            |}
        """.trimMargin()
        assertEquals(
            """
            |class A {
            |    /**
            |     * Says hello.
            |     */
            |    fun hi() = 1
            |}
            """.trimMargin(),
            reformat(messy),
        )
    }

    @Test
    fun multilineStringsAreLeftAlone() {
        val text = "fun f() {\nval s = \"\"\"\n  keep   \n{ here\n\"\"\"\n}"
        assertEquals("fun f() {\n    val s = \"\"\"\n  keep   \n{ here\n\"\"\"\n}", reformat(text))
    }

    @Test
    fun onlyTheGivenLinesChange() {
        val messy = "fun f() {\nval a = 1\nval b = 2\n}"
        assertEquals("fun f() {\nval a = 1\n    val b = 2\n}", reformat(messy, fromLine = 2, toLine = 2))
    }

    @Test
    fun undoTakesAReformatBackInOneStep() {
        val document = Document(Rope.of("fun f() {\nval a = 1\n}"), clock = { 0L })
        val (ranges, texts) = Reformat.edits(document.rope, Highlighter(document.rope, KotlinTokenizer), "    ")
        document.replaceRanges(ranges, texts)
        assertEquals("fun f() {\n    val a = 1\n}", document.rope.toString())
        document.undo()
        assertEquals("fun f() {\nval a = 1\n}", document.rope.toString())
    }

    @Test
    fun bracketsThatOnlyOpenAreIndentedAHundredDeepAtMost() {
        val lines = reformat("{\n".repeat(300) + "a").lines()
        assertEquals("    ".repeat(99) + "{", lines[99])
        assertEquals("    ".repeat(100) + "{", lines[100])
        assertEquals("    ".repeat(100) + "{", lines[250])
        assertEquals("    ".repeat(100) + "a", lines[300])
    }
}
