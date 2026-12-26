package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The editing operations of stage E1 on the model alone. Texts are written with their
 * selections in them: `|` is a caret (a selection's head), `«` the anchor of a selection that
 * runs forward to the next `|`, and `»` the anchor of one that runs back to the `|` before it.
 */
class DocumentTest {
    private var now = 0L

    private fun doc(marked: String): Document {
        val text = StringBuilder()
        val selections = ArrayList<Selection>()
        var anchor = -1
        var lastCaret = -1
        for (c in marked) {
            when (c) {
                '«' -> anchor = text.length
                '|' -> {
                    if (anchor >= 0) {
                        selections.add(Selection(anchor, text.length))
                        anchor = -1
                    } else {
                        selections.add(Selection(text.length))
                        lastCaret = selections.size - 1
                    }
                }
                '»' -> selections[lastCaret] = Selection(text.length, selections[lastCaret].head)
                else -> text.append(c)
            }
        }
        val document = Document(Rope.of(text), clock = { now })
        if (selections.isNotEmpty()) {
            document.select(selections[0].anchor, selections[0].head)
            for (sel in selections.drop(1)) document.addSelection(sel.anchor, sel.head)
        }
        return document
    }

    private fun Document.marked(): String {
        val text = rope.toString()
        val out = StringBuilder()
        for (i in 0..text.length) {
            for (sel in selections) {
                if (sel.isEmpty && sel.head == i) out.append('|')
                else if (!sel.isEmpty && sel.anchor == i) out.append(if (sel.isReversed) '»' else '«')
                else if (!sel.isEmpty && sel.head == i) out.append('|')
            }
            if (i < text.length) out.append(text[i])
        }
        return out.toString()
    }

    private fun check(before: String, after: String, operation: Document.() -> Unit) {
        val document = doc(before)
        document.operation()
        assertEquals(after, document.marked())
    }

    @Test
    fun theNotationReadsBack() {
        for (text in listOf("a|b", "«ab|c", "a|bc»", "|a|b|", "x«y|z«w|")) assertEquals(text, doc(text).marked())
    }

    @Test
    fun typingReplacesTheSelectionAtEveryCaret() {
        check("va|", "val|") { type("l") }
        check("«old| x", "new| x") { type("new") }
        check("a|\nb|\nc|", "a;|\nb;|\nc;|") { type(";") }
    }

    @Test
    fun bracketsAndQuotesComeInPairs() {
        check("f|", "f(|)") { type("(") }
        check("f(|)", "f()|") { type(")") }
        check("«x|", "(«x|)") { type("(") }
        check("|abc", "(|abc") { type("(") }
        check("x = |", "x = \"|\"") { type("\"") }
        check("it|s", "it'|s") { type("'") }
        check("don|", "don'|") { type("'") }
        check("f(|)", "f|") { backspace() }
        val plain = doc("f|")
        plain.autoClose = false
        plain.type("(")
        assertEquals("f(|", plain.marked())
    }

    @Test
    fun backspaceAndDeleteTakeCharactersSurrogatesAndIndentation() {
        check("ab|c", "a|c") { backspace() }
        check("ab|c", "ab|") { deleteForward() }
        check("|abc", "|abc") { backspace() }
        check("a😀|b", "a|b") { backspace() }
        check("a|😀b", "a|b") { deleteForward() }
        check("        |x", "    |x") { backspace() }
        check("      |x", "    |x") { backspace() }
        check("a\r\n|b", "a|b") { backspace() }
        check("a|b|c", "|c") { backspace() }
        check("foo bar|", "foo |") { deleteWordLeft() }
        check("|foo bar", "| bar") { deleteWordRight() }
    }

    @Test
    fun enterKeepsTheIndentationAndOpensBlocks() {
        check("    val x = 1|", "    val x = 1\n    |") { newline() }
        check("fun f() {|", "fun f() {\n    |") { newline() }
        check("fun f() {|}", "fun f() {\n    |\n}") { newline() }
        check("    call(|)", "    call(\n        |\n    )") { newline() }
        check("  |  x", "  \n  |x") { newline() }
    }

    @Test
    fun tabIndentsToTheNextStopOrIndentsLines() {
        check("ab|", "ab  |") { indent() }
        check("«a\nb|\nc", "«    a\n    b|\nc") { indent() }
        check("«a\nb\n|c", "«    a\n    b\n|c") { indent() }
        check("    «a\n  b|", "«a\nb|") { outdent() }
        check("\tx|", "x|") { outdent() }
    }

    @Test
    fun movingByCharacterWordAndLine() {
        check("ab|c", "a|bc") { move(Motion.Left) }
        check("«ab|c", "|abc") { move(Motion.Left) }
        check("«ab|c", "ab|c") { move(Motion.Right) }
        check("a|bc", "a«b|c") { move(Motion.Right, extend = true) }
        check("foo.bar|", "foo.|bar") { move(Motion.WordLeft) }
        check("|  foo bar", "  foo| bar") { move(Motion.WordRight) }
        check("a|\nb", "a\n|b") { move(Motion.WordRight) }
        check("    va|l", "    |val") { move(Motion.LineStart) }
        check("    |val", "|    val") { move(Motion.LineStart) }
        check("a|bc\nd", "abc|\nd") { move(Motion.LineEnd) }
        check("a|b", "|ab") { move(Motion.DocumentStart) }
        check("a|b", "a«b|") { move(Motion.DocumentEnd, extend = true) }
        check("ab|c", "|ab»c") { move(Motion.LineStart, extend = true) }
    }

    @Test
    fun upAndDownKeepTheGoalColumn() {
        val document = doc("abcdef|\nab\nabcdefgh")
        document.move(Motion.Down)
        assertEquals("abcdef\nab|\nabcdefgh", document.marked())
        document.move(Motion.Down)
        assertEquals("abcdef\nab\nabcdef|gh", document.marked())
        document.move(Motion.Up)
        document.move(Motion.Up)
        assertEquals("abcdef|\nab\nabcdefgh", document.marked())
        document.move(Motion.Up)
        assertEquals("|abcdef\nab\nabcdefgh", document.marked())
        check("x\n\tab|", "x|\n\tab") { move(Motion.Up) }
        check("abcdef|\n\tx", "abcdef\n\tx|") { move(Motion.Down) }
        check("a|\nb\nc\nd", "a\nb\nc|\nd") { move(Motion.PageDown, pageLines = 2) }
    }

    @Test
    fun selectionsMergeWhenTheyMeet() {
        check("a|b|c", "|abc") { move(Motion.DocumentStart) }
        check("ab|c|", "ab«c|") { move(Motion.Left, extend = true); move(Motion.Right, extend = true); move(Motion.Right, extend = true) }
        val document = doc("«abc|")
        document.addSelection(1, 2)
        assertEquals(1, document.selections.size)
    }

    @Test
    fun wordsLinesAndEverything() {
        check("val na|me = 1", "val «name| = 1") { selectWord(primary.head) }
        check("val name| = 1", "val «name| = 1") { selectWord(primary.head) }
        check("a\nb|c\nd", "a\n«bc\n|d") { selectLine(1) }
        check("a|b", "«ab|") { selectAll() }
        check("a|b\nc|d", "ab\nc|d") { singleSelection() }
    }

    @Test
    fun caretsAboveAndBelowAndNextOccurrences() {
        check("ab|c\nabc\na", "ab|c\nab|c\na") { addCaretBelow() }
        check("ab|c\nabc\na", "ab|c\nab|c\na|") { addCaretBelow(); addCaretBelow() }
        check("abc\nab|c", "ab|c\nab|c") { addCaretAbove() }
        check("val x = x|", "val x = «x|") { selectNextOccurrence() }
        check("val x = «x|", "val «x| = «x|") { selectNextOccurrence() }
        check("foo foo foo", "«foo| foo foo") { selectNextOccurrence() }
        val document = doc("«foo| foo foo")
        document.selectNextOccurrence()
        document.selectNextOccurrence()
        document.type("bar")
        assertEquals("bar| bar| bar|", document.marked())
    }

    @Test
    fun copyCutAndPaste() {
        val document = doc("one «two| three")
        assertEquals("two", document.copy())
        assertEquals("two", document.cut())
        assertEquals("one | three", document.marked())
        document.paste("2")
        assertEquals("one 2| three", document.marked())

        // A caret alone copies its line, and that goes back above the line it is pasted on.
        val lines = doc("a\nb|\nc")
        assertEquals("b\n", lines.copy())
        lines.move(Motion.Down)
        lines.paste("b\n")
        assertEquals("a\nb\nb\nc|", lines.marked())
        val cut = doc("a\nb|\nc")
        assertEquals("b\n", cut.cut())
        assertEquals("a\n|c", cut.marked())
        val last = doc("a\nb|")
        last.cut()
        assertEquals("a|", last.marked())

        // As many lines as carets: one each.
        check("x|\ny|\nz|", "x1|\ny2|\nz3|") { paste("1\n2\n3") }
        check("x|\ny|", "x1\n2\n3|\ny1\n2\n3|") { paste("1\r\n2\r\n3") }
    }

    @Test
    fun undoTakesBackGroupsAndRestoresSelections() {
        val document = doc("|")
        document.type("a")
        now += 100
        document.type("b")
        now += 100
        document.type("c")
        assertEquals("abc|", document.marked())
        document.undo()
        assertEquals("|", document.marked())
        document.redo()
        assertEquals("abc|", document.marked())

        // A pause, a move of the caret and a change of kind each start a new step.
        now += 5000
        document.type("d")
        document.move(Motion.Left)
        document.type("x")
        document.backspace()
        assertEquals("abc|d", document.marked())
        document.undo()
        assertEquals("abcx|d", document.marked())
        document.undo()
        assertEquals("abc|d", document.marked())
        document.undo()
        assertEquals("abc|", document.marked())
        assertTrue(document.canRedo)
        document.type("!")
        assertFalse(document.canRedo)
    }

    @Test
    fun undoBringsBackSeveralCaretsAndTheModifiedFlag() {
        val document = doc("a|\nb|")
        assertFalse(document.isModified)
        document.newline()
        assertTrue(document.isModified)
        document.undo()
        assertEquals("a|\nb|", document.marked())
        assertFalse(document.isModified)
        document.redo()
        document.markSaved()
        assertFalse(document.isModified)
    }

    @Test
    fun theHighlighterHearsFromTheFirstChangedLine() {
        val document = doc("a\nb\nc|")
        var from = -1
        document.onTextChange = { _, line -> from = line }
        document.type("x")
        assertEquals(2, from)
        document.setCaret(0)
        document.type("y")
        assertEquals(0, from)
        document.undo()
        assertEquals(0, from)
    }

    @Test
    fun compositionShowsInTheTextAndCommitsAsOneStep() {
        val document = doc("x|y")
        document.setComposition("k")
        document.setComposition("か")
        assertEquals("xか|y", document.marked())
        assertTrue(document.isComposing)
        assertEquals(listOf(1, 2), document.compositionRanges!!.toList())
        document.setComposition("かん", cursor = 1)
        assertEquals("xか|んy", document.marked())
        document.commitComposition("漢")
        assertEquals("x漢|y", document.marked())
        assertFalse(document.isComposing)
        document.undo()
        assertEquals("x|y", document.marked())

        val cancelled = doc("«ab|")
        cancelled.setComposition("に")
        assertEquals("に|", cancelled.marked())
        cancelled.cancelComposition()
        assertEquals("«ab|", cancelled.marked())
        assertFalse(cancelled.canUndo)

        // Moving the caret keeps what was composed.
        val moved = doc("a|")
        moved.setComposition("b")
        moved.move(Motion.Left)
        assertEquals("a|b", moved.marked())
        moved.undo()
        assertEquals("a|", moved.marked())

        val several = doc("a|\nb|")
        several.setComposition("ü")
        assertEquals("aü|\nbü|", several.marked())
    }

    @Test
    fun aKeyboardComposesAWordAgainAndDeletesAroundTheCaret() {
        // The word at the caret becomes the composition without changing, then another replaces it.
        val document = doc("val gre|eting = 1")
        assertEquals("greeting", document.composeRange(4, 12))
        assertEquals("val gre|eting = 1", document.marked(), "the caret stays inside")
        assertEquals(listOf(4, 12), document.compositionRanges!!.toList())
        document.commitComposition("message")
        assertEquals("val message| = 1", document.marked())
        document.undo()
        assertEquals("val gre|eting = 1", document.marked(), "one step")
        assertEquals("", document.composeRange(3, 3), "an empty range composes nothing")
        assertFalse(document.isComposing)

        // Deleting around: at every caret, a step of the history; the selection stays.
        check("ab|cd\nef|gh", "a|d\ne|h") { deleteAround(1, 1) }
        check("ab«cd|ef", "a«cd|f") { deleteAround(1, 1) }
        check("|ab", "|b") { deleteAround(5, 1) }
        check("a|b|c", "|") { deleteAround(1, 1) }

        // Around a composition, which stays and goes on.
        val composing = doc("ab|")
        composing.setComposition("xy")
        composing.deleteAround(1, 0)
        assertEquals("axy|", composing.marked())
        assertEquals(listOf(1, 3), composing.compositionRanges!!.toList())
        composing.commitComposition("z")
        assertEquals("az|", composing.marked())
    }

    @Test
    fun columnsCountTabsToTheirStop() {
        val document = doc("\tab|")
        assertEquals(6, document.columnOf(document.primary.head))
        assertEquals(1, document.offsetAtColumn(0, 4))
        assertEquals(1, document.offsetAtColumn(0, 3))
        assertEquals(0, document.offsetAtColumn(0, 1))
    }

    @Test
    fun mappingOffsetsThroughEdits() {
        val edits = listOf(Edit(2, 2, "xx"), Edit(5, 8, "y"))
        assertEquals(1, mapThrough(1, edits))
        assertEquals(4, mapThrough(2, edits))
        assertEquals(2, mapThrough(2, edits, stickLeft = true))
        assertEquals(7, mapThrough(5, edits))
        assertEquals(8, mapThrough(6, edits))
        assertEquals(8, mapThrough(8, edits))
        assertEquals(10, mapThrough(10, edits))
    }

    @Test
    fun bracketsFindTheirPartner() {
        val rope = Rope.of("f(a[1], \"(\") { x }")
        // Counted blindly, the bracket in the string takes the closing one.
        assertNull(Brackets.match(rope, 2))
        assertEquals(11 to 9, Brackets.match(rope, 12))
        assertEquals(3 to 5, Brackets.match(rope, 3))
        assertNull(Brackets.match(rope, 7))
        val highlighter = Highlighter(rope, KotlinTokenizer)
        assertEquals(1 to 11, Brackets.match(rope, 2, highlighter))
        assertEquals(11 to 1, Brackets.match(rope, 12, highlighter))
        assertNull(Brackets.match(rope, 10, highlighter))
        assertEquals(8 to 14, Brackets.match(Rope.of("fun f() {\n  x\n}"), 9))
    }

    @Test
    fun findAndReplace() {
        val document = doc("|Foo foo food")
        assertEquals(3, Search.findAll(document.rope, SearchQuery("foo")).size)
        assertEquals(2, Search.findAll(document.rope, SearchQuery("foo", matchCase = true)).size)
        assertEquals(2, Search.findAll(document.rope, SearchQuery("foo", wholeWord = true)).size)
        assertEquals(listOf(8..11), Search.findAll(document.rope, SearchQuery("fo+d", regex = true)))
        assertTrue(Search.findAll(document.rope, SearchQuery("(", regex = true)).isEmpty())
        assertTrue(Search.findAll(document.rope, SearchQuery("(")).isEmpty())

        assertTrue(Search.findNext(document, SearchQuery("foo")))
        assertEquals("«Foo| foo food", document.marked())
        Search.findNext(document, SearchQuery("foo"))
        assertEquals("Foo «foo| food", document.marked())
        Search.findNext(document, SearchQuery("foo"), forward = false)
        assertEquals("«Foo| foo food", document.marked())

        assertTrue(Search.replaceNext(document, SearchQuery("foo"), "bar"))
        assertEquals("bar «foo| food", document.marked())
        assertEquals(2, Search.replaceAll(document, SearchQuery("fo(o)", regex = true), "b$1"))
        assertEquals("bar bo bod", document.rope.toString())
        document.undo()
        assertEquals("bar foo food", document.rope.toString())

        val all = doc("|a b a")
        assertEquals(2, Search.selectAll(all, SearchQuery("a")))
        assertEquals("«a| b «a|", all.marked())
    }

    @Test
    fun theHistoryOutlivesTheDocument() {
        val document = doc("fun main() {|}")
        document.type("\n")
        now += 5000
        document.type("println(1)")
        now += 5000
        document.selectAll()
        document.type("gone")
        now += 5000
        document.undo()
        val encoded = document.encodeHistory()
        assertFalse("println" in encoded.substringBefore("println(1)"), "the text itself is not in it")

        // The process ended; the file is read again as it was saved.
        val again = doc("|" + document.rope.toString())
        assertTrue(again.restoreHistory(encoded))
        assertTrue(again.canUndo && again.canRedo)
        again.redo()
        assertEquals("gone|", again.marked())
        again.undo()
        assertEquals("«fun main() {\nprintln(1)}|", again.marked(), "the selection comes back too")
        again.undo()
        assertEquals("fun main() {\n|}", again.marked())
        again.undo()
        assertEquals("fun main() {|}", again.marked())
        assertFalse(again.canUndo)
        // Typing after the restart is a step of its own, not a part of the last one restored.
        again.redo()
        again.type("x")
        again.undo()
        assertEquals("fun main() {\n|}", again.marked())
    }

    @Test
    fun aHistoryForAnotherTextIsLeftOut() {
        val document = doc("a|")
        document.type("b")
        val encoded = document.encodeHistory()
        val changed = doc("abc|")
        assertFalse(changed.restoreHistory(encoded), "the file was changed elsewhere")
        assertFalse(changed.canUndo)
        assertFalse(doc("ab|").restoreHistory("kpui-history-1" + "garbage"))
        assertFalse(doc("ab|").restoreHistory(encoded.dropLast(3)))
    }

    @Test
    fun aHistoryOfSeveralCaretsComesBackWithThem() {
        val document = doc("one|\ntwo|\nthree|")
        document.type("!")
        val again = doc("|" + document.rope.toString())
        assertTrue(again.restoreHistory(document.encodeHistory()))
        again.undo()
        assertEquals("one|\ntwo|\nthree|", again.marked())
        again.redo()
        assertEquals("one!|\ntwo!|\nthree!|", again.marked())
    }

    @Test
    fun aLargeTextKeepsItsHistoryWithoutWritingTheText() {
        val text = (1..20_000).joinToString("\n") { "val line$it = $it" }
        val document = Document(Rope.of(text), clock = { now })
        for (i in 0 until 300) {
            document.setCaret(i * 300)
            document.type("x")
            now += 5000
        }
        val encoded = document.encodeHistory()
        assertTrue(encoded.length < 30_000, "${encoded.length} characters")
        val again = Document(Rope.of(document.rope.toString()), clock = { now })
        assertTrue(again.restoreHistory(encoded))
        repeat(300) { again.undo() }
        assertEquals(text, again.rope.toString())
    }

    @Test
    fun columnsAreSelectedFromCornerToCorner() {
        check("|abcd\nefgh\n\nijkl", "a«bc|d\ne«fg|h\n\ni«jk|l") { selectColumns(0, 1, 3, 3) }
        // The other way round the carets are on the left, and the upper one is the first.
        check("|abcd\nefgh", "a|bc»d\ne|fg»h") {
            selectColumns(1, 3, 0, 1)
            assertEquals(0, primaryIndex)
        }
        // A line that reaches into them has what is there; behind its end stands nothing.
        check("|abcd\nef\ng", "a«bcd|\ne«f|\ng|") { selectColumns(0, 1, 2, 9) }
        check("|a\nb", "a\nb|") { selectColumns(0, 5, 1, 7) }
        // A tab is as wide as it shows.
        check("|\tab\n    cd", "\t«ab|\n    «cd|") { selectColumns(0, 4, 1, 6) }
    }

    @Test
    fun aKeyboardThatDeletesHalvesGetsTheWhole() {
        check("a😀|b", "a|b") { deleteAround(1, 0) }
        check("a|😀b", "a|b") { deleteAround(0, 1) }
        check("a\r\n|b", "a|b") { deleteAround(1, 0) }
    }
}
