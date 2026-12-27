package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * IntelliJ's line and selection commands on the model: duplicate, delete, move and join lines,
 * case, comments and Ctrl+W. Texts carry their selections as in [DocumentTest]: `|` is a
 * caret, `«` the anchor of a selection that runs forward to the next `|`.
 */
class LineCommandsTest {
    private fun doc(marked: String): Document {
        val text = StringBuilder()
        val selections = ArrayList<Selection>()
        var anchor = -1
        for (c in marked) {
            when (c) {
                '«' -> anchor = text.length
                '|' -> {
                    selections.add(if (anchor >= 0) Selection(anchor, text.length) else Selection(text.length))
                    anchor = -1
                }
                else -> text.append(c)
            }
        }
        val document = Document(Rope.of(text), clock = { 0L })
        document.select(selections[0].anchor, selections[0].head)
        for (sel in selections.drop(1)) document.addSelection(sel.anchor, sel.head)
        return document
    }

    private fun Document.marked(): String {
        val text = rope.toString()
        val out = StringBuilder()
        for (i in 0..text.length) {
            for (sel in selections) {
                if (sel.isEmpty && sel.head == i) out.append('|')
                else if (!sel.isEmpty && sel.start == i) out.append('«')
                else if (!sel.isEmpty && sel.end == i) out.append('|')
            }
            if (i < text.length) out.append(text[i])
        }
        return out.toString()
    }

    private fun check(before: String, after: String, operation: Document.() -> Unit) {
        val document = doc(before)
        document.operation()
        assertEquals(after, document.marked())
        // Each command is one step for undo.
        document.undo()
        assertEquals(doc(before).rope.toString(), document.rope.toString(), "undo")
    }

    @Test
    fun duplicateCopiesTheLineOrTheSelection() {
        check("a\nb|c\nd", "a\nbc\nb|c\nd") { duplicate() }
        check("last|", "last\nlast|") { duplicate() }
        check("x «ab| y", "x ab«ab| y") { duplicate() }
        check("o|ne\nt|wo", "one\no|ne\ntwo\nt|wo") { duplicate() }
    }

    @Test
    fun deleteLinesKeepsTheColumnOnTheNextLine() {
        check("one\nt|wo\nthree", "one\nt|hree") { deleteLines() }
        check("one\ntwo\nth|ree", "one\ntw|o") { deleteLines() }
        check("«one\ntwo\n|three", "|three") { deleteLines() }
        check("on|ly", "|") { deleteLines() }
        check("a|\nb\nc|", "b|") { deleteLines() }
    }

    @Test
    fun moveLinesSwapsWithTheNeighbourAndCarriesTheSelection() {
        check("one\nt|wo\nthree", "t|wo\none\nthree") { moveLines(up = true) }
        check("one\nt|wo\nthree", "one\nthree\nt|wo") { moveLines(up = false) }
        check("a\n«b\nc\n|d", "«b\nc\n|a\nd") { moveLines(up = true) }
        check("a|\nb\nc|\nd", "b\na|\nd\nc|") { moveLines(up = false) }
        val top = doc("t|op\nx")
        top.moveLines(up = true)
        assertEquals("t|op\nx", top.marked(), "the first line stays")
    }

    @Test
    fun joinLinesDropsTheIndentationBetween() {
        check("val x =|\n    42\nnext", "val x =| 42\nnext") { joinLines() }
        check("call(|\n    a\n)", "call(|a\n)") { joinLines() }
        check("«a\n  b\n  c|\nd", "«a b c|\nd") { joinLines() }
        check("f(x\n)|", "f(x\n)|") { joinLines() }
    }

    @Test
    fun toggleCaseTurnsTheWordOrTheSelection() {
        check("val na|me = 1", "val NA|ME = 1") { toggleCase() }
        check("«ABC| d", "«abc| d") { toggleCase() }
        check("«aBc| d", "«ABC| d") { toggleCase() }
    }

    @Test
    fun lineCommentsGoOnAndOffAtTheFirstColumn() {
        check("    v|al x = 1\nnext", "//    val x = 1\nnext|") { toggleLineComment("//") }
        check("//    v|al x = 1\nnext", "    val x = 1\nnext|") { toggleLineComment("//") }
        check("    // n|ote\nx", "    note\nx|") { toggleLineComment("//") }
        check("«a\n\nb\n|c", "«//a\n//\n//b\n|c") { toggleLineComment("//") }
        check("«//a\n\n//b|", "«a\n\nb|") { toggleLineComment("//") }
        check("«//a\nb|", "«////a\n//b|") { toggleLineComment("//") }
        check("x {\n    f(1)\n//    se|cond()\n}", "x {\n    f(1)\n    second()\n}|") { toggleLineComment("//") }
    }

    @Test
    fun blockCommentsWrapAndUnwrapTheSelection() {
        check("x «a + b| y", "x «/*a + b*/| y") { toggleBlockComment("/*", "*/") }
        check("x «/*a + b*/| y", "x «a + b| y") { toggleBlockComment("/*", "*/") }
        check("f(|)", "f(/*|*/)") { toggleBlockComment("/*", "*/") }
    }

    private fun grow(marked: String, highlighter: Boolean = true): String {
        val document = doc(marked)
        val rope = document.rope
        val lines = if (highlighter) Highlighter(rope, KotlinTokenizer) else null
        val sel = document.primary
        val range = ExtendSelection.grow(rope, sel.start, sel.end, lines) ?: return "null"
        document.select(range.first, range.second)
        return document.marked()
    }

    @Test
    fun extendSelectionGrowsStepByStep() {
        val code = "fun f() {\n    call(\"te|xt\", other)\n}"
        val steps = ArrayList<String>()
        var now = code
        repeat(9) {
            now = grow(now)
            steps.add(now)
        }
        assertEquals(
            listOf(
                "fun f() {\n    call(\"«text|\", other)\n}",
                "fun f() {\n    call(«\"text\"|, other)\n}",
                "fun f() {\n    call(«\"text\", other|)\n}",
                "fun f() {\n    call«(\"text\", other)|\n}",
                "fun f() {\n    «call(\"text\", other)|\n}",
                "fun f() {\n«    call(\"text\", other)|\n}",
                "fun f() {«\n    call(\"text\", other)\n|}",
                "fun f() «{\n    call(\"text\", other)\n}|",
                "«fun f() {\n    call(\"text\", other)\n}|",
            ),
            steps,
        )
        assertEquals("null", grow(steps.last()))
    }

    @Test
    fun extendSelectionSkipsBracketsInStrings() {
        assertEquals("f(«\"(\", x|)", grow("f(\"(\", |x)").let { grow(it) })
    }

    @Test
    fun extendSelectionWithoutAHighlighterStillFindsBrackets() {
        assertEquals("a[«b|]", grow("a[b|]", highlighter = false))
        assertEquals("a«[b]|", grow("a[«b|]", highlighter = false))
        assertNull(ExtendSelection.grow(Rope.of("ab"), 0, 2))
    }

    private fun after(marked: String, command: Document.() -> Unit): String = doc(marked).apply(command).marked()

    @Test
    fun startNewLineLeavesTheLineAndIndentsTheNewOne() {
        assertEquals("fun f() {\n    val a = 1\n    |\n}", after("fun f() {\n    val a| = 1\n}") { startNewLine() })
        // After an opening bracket one level more; below the last line of a selection.
        assertEquals("fun f() {\n    |\n}", after("fun |f() {\n}") { startNewLine() })
        assertEquals("a\nb\n|\nc", after("«a\nb|\nc") { startNewLine() })
        // Every caret, and one step for undo.
        val two = doc("  a|\n  b|")
        two.startNewLine()
        assertEquals("  a\n  |\n  b\n  |", two.marked())
        two.undo()
        assertEquals("  a\n  b", two.rope.toString())
    }

    @Test
    fun startNewLineAboveAndSplitLine() {
        assertEquals("x\n    |\n    val a = 1", after("x\n    val a| = 1") { startNewLineAbove() })
        assertEquals("|\nfirst", after("fi|rst") { startNewLineAbove() })
        // The caret stays; the rest goes to a line of its own with the line's indentation.
        assertEquals("    val a =|\n    1", after("    val a =| 1") { splitLine() })
    }

    @Test
    fun newLinesEndAsTheFilesLinesDo() {
        // A file from Windows: every command that makes a line ends it with "\r\n" too.
        val crlf = "class A\r\n{\r\n    int x|;\r\n}\r\n"
        check(crlf, "class A\r\n{\r\n    int x;\r\n    |\r\n}\r\n") { startNewLine() }
        check(crlf, "class A\r\n{\r\n    |\r\n    int x;\r\n}\r\n") { startNewLineAbove() }
        check(crlf, "class A\r\n{\r\n    int x|\r\n    ;\r\n}\r\n") { splitLine() }
        check(crlf, "class A\r\n{\r\n    int x\r\n    |;\r\n}\r\n") { newline() }
        check("void f() {|}\r\n", "void f() {\r\n    |\r\n}\r\n") { newline() }
        check(crlf, "class A\r\n{\r\n    int x;\r\n    int x|;\r\n}\r\n") { duplicate() }
        check(crlf, "class A\r\n    int x|;\r\n{\r\n}\r\n") { moveLines(up = true) }
        check(crlf, "class A\r\n{\r\n}\r\n    int x|;\r\n") { moveLines(up = false) }
        check(crlf, "class A\r\n{\r\n    int xa\r\nb|;\r\n}\r\n") { paste("a\nb") }
        // And with "\n" alone where the file has that.
        check("a|\nb\n", "a\n|\nb\n") { startNewLine() }
    }

    @Test
    fun theLineKeysInOddPlaces() {
        check("|first\nsecond\n", "first\n|\nsecond\n") { startNewLine() }
        check("|first\nsecond\n", "|\nfirst\nsecond\n") { startNewLineAbove() }
        // The last line, without a line break after it.
        check("first\nla|st", "first\nlast\n|") { startNewLine() }
        check("first\nla|st", "first\n|\nlast") { startNewLineAbove() }
        check("|", "\n|") { startNewLine() }
        // Below the last line of a selection, above its first.
        check("a\n    b«c\n    de|f\ng\n", "a\n    bc\n    def\n    |\ng\n") { startNewLine() }
        check("a\n    b«c\n    de|f\ng\n", "a\n    |\n    bc\n    def\ng\n") { startNewLineAbove() }
        // Several levels of indentation, with tabs.
        val tabs = doc("class A {\n\tfun f() {\n\t\tx|y\n\t}\n}\n").also { it.indentUnit = "\t" }
        tabs.startNewLine()
        assertEquals("class A {\n\tfun f() {\n\t\txy\n\t\t|\n\t}\n}\n", tabs.marked())
    }

    @Test
    fun aFoldedBlockIsOneLineForTheLineKeys() {
        val text = "fun f() {\n    a\n    b\n}\nnext\n"
        fun folded(caret: Int): Document {
            val document = Document(Rope.of(text), clock = { 0L })
            document.fold(Fold(text.indexOf('{') + 1, text.indexOf('}')))
            document.setCaret(caret)
            return document
        }
        // The row shows `fun f() {...}`: a new line below it comes after the block, which stays folded.
        for (caret in listOf(0, text.indexOf('{') + 1, text.indexOf('}') + 1)) {
            val below = folded(caret)
            below.startNewLine()
            assertEquals("fun f() {\n    a\n    b\n}\n\nnext\n", below.rope.toString(), "caret at $caret")
            assertEquals(text.indexOf('}') + 2, below.primary.head)
            assertEquals(1, below.folds.size, "still folded")
            val above = folded(caret)
            above.startNewLineAbove()
            assertEquals("\n" + text, above.rope.toString(), "caret at $caret")
            assertEquals(0, above.primary.head)
            assertEquals(1, above.folds.size, "still folded")
        }
    }

    @Test
    fun linesOfAFileFromWindowsKeepTheirBreaks() {
        check("val x =|\r\n    42\r\nnext", "val x =| 42\r\nnext") { joinLines() }
        check("one\r\ntw|o", "on|e") { deleteLines() }
        check("one\r\ntw|o", "one|") { cut() }
        // The two breaks change places with nothing: each stays where it is.
        check("«a\r\n|b\nc", "b\r\n«a\n|c") { moveLines(up = false) }
        check("a\r\n«b\n|c", "«b\r\n|a\nc") { moveLines(up = true) }
    }

    @Test
    fun blankLinesBetweenJoinedOnesGo() {
        check("«a\n    \n  b|", "«a b|") { joinLines() }
        check("«a\n\n\nb\nc|", "«a b c|") { joinLines() }
        check("«call(\n\n    a|", "«call(a|") { joinLines() }
        check("«\n\na|", "«a|") { joinLines() }
    }

    @Test
    fun caretsOnTheLastLinesCutThemAll() {
        check("a\nb|\nc|", "a|") { assertEquals("b\nc\n", cut()) }
        check("|\n|", "|") { cut() }
    }
}
