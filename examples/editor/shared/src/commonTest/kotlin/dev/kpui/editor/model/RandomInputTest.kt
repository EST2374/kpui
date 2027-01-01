package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Does with a document whatever comes to a random number, and checks after each step what has to
 * hold always. A failure names its seed and the steps before it, so that it can be done again.
 */
class RandomInputTest {
    private val pieces = listOf(
        "a", " ", "(", ")", "{", "}", "[", "]", "\"", "'", "`", ".", ",", "<", ">", "/", "*", "#", "- ", "\t", "\n", "\r\n",
        "val x = 1", "if (a) {\n    b()\n}", "/* one\ntwo */", "\"\"\"\n", "\${", "日本語", "😀", "e\u0301", "    ", "a long line of words that goes on",
    )
    private val names = listOf("a.kt", "a.java", "a.py", "a.rs", "a.go", "a.ts", "a.html", "a.css", "a.md", "a.json", "a.yaml", "a.c", "a.cs", "a.sh", "a.sql", "a.adoc", "a.txt")

    private class Steps(val random: Random, val doc: Document, val tokenizer: Tokenizer, val pieces: List<String>) {
        val done = ArrayList<String>()
        // Between two characters: the halves of an emoji and of a line break from Windows are none.
        fun offset(): Int = random.nextInt(doc.rope.length + 1).let { at ->
            val halves = at > 0 && at < doc.rope.length && (doc.rope[at].isLowSurrogate() || doc.rope[at - 1] == '\r' && doc.rope[at] == '\n')
            if (halves) at - 1 else at
        }

        fun row() = random.nextInt(doc.rowCount)

        fun next() {
            val piece = pieces.random(random)
            val width = random.nextInt(4) * 13
            val motion = Motion.entries.random(random)
            val flag = random.nextBoolean()
            val a = offset()
            val b = offset()
            val near = offset().coerceIn(a, a + 12).let { if (it == a + 12) a else it }
            val steps: List<Pair<String, () -> Unit>> = listOf(
                "type ${piece.encoded()}" to { doc.type(piece) },
                "type ${piece.encoded()} " to { doc.type(piece) },
                "paste ${piece.encoded()}" to { doc.paste(piece) },
                "backspace" to { doc.backspace() },
                "deleteForward" to { doc.deleteForward() },
                "deleteWordLeft" to { doc.deleteWordLeft() },
                "deleteWordRight" to { doc.deleteWordRight() },
                "newline" to { doc.newline(tokenizer) },
                "startNewLine" to { doc.startNewLine(tokenizer) },
                "startNewLineAbove" to { doc.startNewLineAbove() },
                "splitLine" to { doc.splitLine() },
                "indent" to { doc.indent() },
                "outdent" to { doc.outdent() },
                "duplicate" to { doc.duplicate() },
                "deleteLines" to { doc.deleteLines() },
                "moveLines $flag" to { doc.moveLines(flag) },
                "joinLines" to { doc.joinLines() },
                "toggleCase" to { doc.toggleCase() },
                "toggleLineComment" to { doc.toggleLineComment("//") },
                "toggleLineComment <" to { doc.toggleLineComment("<!--", "-->") },
                "toggleBlockComment" to { doc.toggleBlockComment("/*", "*/") },
                "move $motion $flag" to { doc.move(motion, flag, 3) },
                "move $motion" to { doc.move(motion) },
                "setCaret $a" to { doc.setCaret(a, flag) },
                "select $a $near" to { doc.select(a, near) },
                "addSelection $b $a" to { doc.addSelection(b, if (flag) b else a) },
                "row columns" to { doc.selectColumns(row(), random.nextInt(30), row(), random.nextInt(30)) },
                "selectWord $a" to { doc.selectWord(a) },
                "selectNextOccurrence" to { doc.selectNextOccurrence() },
                "addCaretBelow" to { doc.addCaretBelow() },
                "addCaretAbove" to { doc.addCaretAbove() },
                "singleSelection" to { doc.singleSelection() },
                "cut" to { doc.cut() },
                "undo" to { doc.undo() },
                "redo" to { doc.redo() },
                "compose" to { doc.setComposition(piece.trim('\r', '\n')) },
                "commit" to { doc.commitComposition(piece) },
                "cancel" to { doc.cancelComposition() },
                "deleteAround" to { doc.deleteAround(random.nextInt(4), random.nextInt(4)) },
                "wrap $width" to { doc.wrapWidth = width },
                "bookmark" to { doc.toggleBookmark(doc.rope.lineOf(a)) },
                "breakpoint" to { doc.toggleBreakpoint(doc.rope.lineOf(a)) },
                "unfoldAll" to { doc.unfoldAll() },
                "fold" to { Folding.all(doc.rope, Highlighter(doc.rope, tokenizer)).let { if (it.isNotEmpty()) doc.fold(it.random(random)) } },
                "saved $flag" to { doc.markSaved(flag) },
            )
            val (name, step) = steps.random(random)
            done += name
            step()
        }

        private fun String.encoded() = replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    }

    private fun round(seed: Int) {
        val random = Random(seed)
        // Some of the files are from Windows, and stay so.
        val windows = random.nextInt(3) == 0
        val pieces = if (windows) pieces.map { it.replace("\r", "").replace("\n", "\r\n") } else pieces
        val lineBreak = if (windows) "\r\n" else "\n"
        val first = List(random.nextInt(40)) { pieces.random(random) }.joinToString("") { if (random.nextInt(4) == 0) it + lineBreak else it }
        val doc = Document(first)
        val tokenizer = Tokenizer.forFile(names.random(random))
        if (windows) doc.firstLineBreak = lineBreak
        doc.tabSize = 1 + random.nextInt(8)
        val kept = Highlighter(doc.rope, tokenizer)
        doc.onTextChange = { rope, from -> kept.edited(rope, from) }
        var told: String? = null
        doc.onEdit = { before, edits ->
            // What a language server is told gives the text it is about.
            told = edits?.let { list -> StringBuilder(before.toString()).also { for (edit in list.asReversed()) it.setRange(edit.start, edit.end, edit.text) }.toString() }
        }
        val steps = Steps(random, doc, tokenizer, pieces)
        try {
            repeat(40) {
                told = null
                steps.next()
                told?.let { assertEquals(doc.rope.toString(), it, "what was told of the change") }
                check(doc, kept, tokenizer)
                if (windows) assertTrue("\r" !in doc.rope.toString().replace("\r\n", "") && "\n" !in doc.rope.toString().replace("\r\n", ""), "breaks of Windows")
            }
            // The history goes back to the first text and forth to the last one, also read from a file.
            val last = doc.rope.toString()
            val again = Document(last)
            doc.unfoldAll()
            assertTrue(again.restoreHistory(doc.encodeHistory()), "history was read")
            for (one in listOf(doc, again)) {
                while (one.canRedo) one.redo()
                val newest = one.rope.toString()
                while (one.canUndo) one.undo()
                assertEquals(first, one.rope.toString(), "all undone")
                while (one.canRedo) one.redo()
                assertEquals(newest, one.rope.toString(), "all done again")
            }
        } catch (wrong: Throwable) {
            fail("Seed $seed, ${tokenizer::class.simpleName}, tab ${doc.tabSize}, wrap ${doc.wrapWidth}: ${wrong.message}\nafter ${steps.done}\non ${doc.selections}\n${first.replace("\r", "\\r")}", wrong)
        }
    }

    private fun check(doc: Document, kept: Highlighter, tokenizer: Tokenizer) {
        val rope = doc.rope
        val text = rope.toString()
        assertEquals(text.length, rope.length)
        assertEquals(text.count { it == '\n' } + 1, rope.lineCount)
        assertTrue(doc.primaryIndex in doc.selections.indices, "primary")
        var end = -1
        for (one in doc.selections) {
            assertTrue(one.start in 0..text.length && one.end <= text.length, "selection in the text")
            assertTrue(one.start >= end, "selections in order")
            end = one.end
            for (fold in doc.folds) assertTrue(one.head <= fold.start || one.head >= fold.end, "caret inside a fold")
        }
        for (fold in doc.folds) assertTrue(fold.start < fold.end && fold.end <= text.length, "fold in the text")
        for (mark in doc.bookmarks + doc.breakpoints) assertTrue(mark in 0 until rope.lineCount, "mark in the text")
        // Rows follow each other, and each place is found again from its row and column.
        var before = -1
        for (row in 0 until doc.rowCount) {
            val start = doc.rowStart(row)
            assertTrue(start > before, "rows in order")
            before = start
            assertEquals(row, doc.rowOf(start), "row of its start")
        }
        for (one in doc.selections) assertEquals(one.head, doc.offsetAtRowColumn(doc.rowOf(one.head), doc.rowColumn(one.head)), "caret by row and column")
        // What was kept of the colours is what the text gives anew.
        val fresh = Highlighter(rope, tokenizer)
        val old = Tokens()
        val new = Tokens()
        for (line in 0 until rope.lineCount) {
            kept.tokens(line, old)
            fresh.tokens(line, new)
            assertEquals(List(new.count) { Triple(new.start(it), new.end(it), new.kind(it)) }, List(old.count) { Triple(old.start(it), old.end(it), old.kind(it)) }, "colours of line $line")
        }
    }

    @Test
    fun whateverIsDoneTheDocumentStaysWhole() {
        for (seed in 0 until 150) round(seed)
    }
}
