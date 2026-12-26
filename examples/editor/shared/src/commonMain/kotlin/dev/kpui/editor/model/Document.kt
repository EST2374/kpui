package dev.kpui.editor.model

import dev.kpui.editor.model.debug.Breakpoint
import kotlin.math.max
import kotlin.math.min
import kotlin.time.TimeSource

/**
 * A text being edited: its [rope], one or more [selections], and the history that undo and redo
 * walk. Every editing command of the editor is an operation here (typing, deleting, moving
 * carets, indenting, the clipboard, an input method's composition), so the desktop drives it
 * from keys and the mouse, the phone from touch (EM1), and the tests call it directly.
 *
 * Each operation applies to every selection at once: with three carets, typing types three
 * times. The selections are kept sorted and never overlap; one of them is the [primary], the
 * one added last, which the view keeps in sight.
 *
 * The rope is immutable, so the history keeps the ropes before and after each change rather
 * than inverse edits: they share all but the changed paths, and undo is as cheap as an edit.
 * Typing and deleting group into one step while they go on in one place, as in an IDE.
 *
 * [clock] gives milliseconds, for grouping; tests pass their own.
 */
class Document(text: Rope = Rope.Empty, private val clock: () -> Long = monotonicMillis) {
    /** A document of [text]. */
    constructor(text: String) : this(Rope.of(text))

    /** The text. */
    var rope: Rope = text
        private set

    /** The selections, sorted by their start, never overlapping and never empty. */
    var selections: List<Selection> = listOf(Selection(0))
        private set

    /** Which of [selections] is the primary one. */
    var primaryIndex: Int = 0
        private set

    /** The selection added last, which the view scrolls to. */
    val primary: Selection get() = selections[primaryIndex]

    /** Columns per tab stop, for moving up and down past tabs and for Tab without a selection. */
    var tabSize: Int = 4

    /** What one level of indentation is: Tab inserts it, Enter after `{` adds it. */
    var indentUnit: String = "    "

    /** Whether typing an opening bracket or a quote adds the closing one, and typing that skips it. */
    var autoClose: Boolean = true

    /** How long a pause ends a group of typing or deleting, so that undo takes it back separately. */
    var groupMillis: Long = 1000

    /** Counts every change of the text or the selections; a view compares it to know it is stale. */
    var version: Int = 0
        private set

    /**
     * Called after each change of the text with the new rope and the first line that changed,
     * so that a [Highlighter] forgets only what follows.
     */
    var onTextChange: ((rope: Rope, fromLine: Int) -> Unit)? = null

    /**
     * Called with each change of the text, before [onTextChange]: the text [before] it, and the
     * [edits] made in that text (sorted, not overlapping, in its offsets), or `null` when the
     * whole text was put in place at once (opening, undo, redo). A language server is told
     * about changes from it (see `LspDocument`).
     */
    var onEdit: ((before: Rope, edits: List<Edit>?) -> Unit)? = null

    /** Called with each change of the text as [onEdit] is, for who shows the same text in another place ([Excerpts]). */
    var alsoOnEdit: ((before: Rope, edits: List<Edit>?) -> Unit)? = null

    private fun tellEdit(before: Rope, edits: List<Edit>?) {
        onEdit?.invoke(before, edits)
        alsoOnEdit?.invoke(before, edits)
    }

    /**
     * What else is to change when the one selection makes [edit], somewhere beside it, or `null`
     * for nothing: the name in an element's end when the one in its start does. Both are one
     * step to undo.
     */
    var goesWith: ((edit: Edit) -> Edit?)? = null

    /** What of the text no edit changes, or `null` for nothing; see [Excerpts]. */
    var fixed: FixedText? = null

    /** Every text that undo and redo may bring back. */
    internal fun textsKept(): List<Rope> = buildList {
        for (step in undoStack) { add(step.before); add(step.after) }
        for (step in redoStack) { add(step.before); add(step.after) }
        if (composing != null) add(composeBefore)
    }

    private var saved: Rope = text
    private val undoStack = ArrayList<Transaction>()
    private val redoStack = ArrayList<Transaction>()

    /** Whether the text differs from what it was when it was opened or last [markSaved]. */
    val isModified: Boolean get() = rope !== saved

    /** Whether there is something to undo. */
    val canUndo: Boolean get() = undoStack.isNotEmpty() || composing != null

    /** Whether there is something to redo. */
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /**
     * Where the primary caret was after the last change of the text, for IntelliJ's last edit
     * location (Ctrl+Shift+Backspace); -1 before the first change.
     */
    var lastEditOffset: Int = -1
        private set

    /** When the change of [lastEditOffset] was made, in the milliseconds of the clock. */
    var lastEditTime: Long = Long.MIN_VALUE
        private set

    /** Replaces the whole text, as opening a file does: the caret goes to the start and the history is cleared. */
    fun setText(text: Rope) {
        composing = null
        val before = rope
        rope = text
        saved = text
        folds = emptyList()
        bookmarks = emptyList()
        breakpoints = emptyList()
        selections = listOf(Selection(0))
        primaryIndex = 0
        undoStack.clear()
        redoStack.clear()
        version++
        tellEdit(before, null)
        onTextChange?.invoke(rope, 0)
    }

    /**
     * Tells that the text was written out as it is now: [isModified] is `false` until the next
     * change. With [composing] an input method goes on with the word it is in the middle of,
     * which a save that nobody asked for must not end.
     */
    fun markSaved(composing: Boolean = false) {
        if (!composing) finishComposition()
        saved = rope
        version++
    }

    /** The selected text of [selection]. */
    fun textOf(selection: Selection): String = rope.substring(selection.start, selection.end)

    // -----------------------------------------------------------------------------------------
    // Typing and deleting
    // -----------------------------------------------------------------------------------------

    /**
     * Types [text] at every caret, replacing what is selected. With [autoClose], a single
     * opening bracket or quote also adds its partner (or wraps a selection in the pair), and a
     * closing one that is already next to the caret is stepped over instead of typed again.
     */
    fun type(text: String) {
        finishComposition()
        if (text.isEmpty()) return
        if (autoClose && text.length == 1 && typePair(text[0])) return
        replaceSelections(Group.Typing) { Replacement(it.start, it.end, text) }
    }

    private fun typePair(c: Char): Boolean {
        // Typing the closing character that is already there moves over it, for every caret or for none.
        if (c in CLOSERS && selections.all { it.isEmpty && it.head < rope.length && rope[it.head] == c }) {
            putSelections(selections.map { Selection(it.head + 1) }, primaryIndex)
            return true
        }
        val closer = PAIRS[c] ?: return false
        val quote = c == closer
        replaceSelections(Group.Typing) { sel ->
            when {
                !sel.isEmpty -> Replacement(sel.start, sel.end, "$c${textOf(sel)}$closer", anchorInText = 1, headInText = 1 + sel.end - sel.start)
                pairFits(sel.head, quote) -> Replacement(sel.head, sel.head, "$c$closer", anchorInText = 1)
                else -> Replacement(sel.head, sel.head, c.toString())
            }
        }
        return true
    }

    // A pair is added where it cannot be the start of something longer: before a space, a
    // closer or the end of the line; a quote also not right after a word ("it's").
    private fun pairFits(at: Int, quote: Boolean): Boolean {
        val next = if (at < rope.length) rope[at] else '\n'
        val nextFits = next == ' ' || next == '\t' || next == '\n' || next == '\r' || next in ")]}" || next == ',' || next == ';'
        return nextFits && (!quote || !isWordChar(rope.getOrSpace(at - 1)))
    }

    /**
     * Deletes what is selected, or the character before each caret. Between a pair that
     * [autoClose] added, both go; in the indentation, back to the previous tab stop.
     */
    fun backspace() {
        finishComposition()
        replaceSelections(Group.Deleting) { sel ->
            val h = sel.head
            when {
                !sel.isEmpty -> Replacement(sel.start, sel.end, "")
                h == 0 -> null
                autoClose && h < rope.length && PAIRS[rope[h - 1]] == rope[h] -> Replacement(h - 1, h + 1, "")
                else -> {
                    val lineStart = rope.lineStart(rope.lineOf(h))
                    val width = indentWidth
                    if (indentUnit.all { it == ' ' } && h - lineStart > 0 && (lineStart until h).all { rope[it] == ' ' }) {
                        val column = h - lineStart
                        Replacement(lineStart + (column - 1) / width * width, h, "")
                    } else {
                        Replacement(previousStop(h), h, "")
                    }
                }
            }
        }
    }

    /** Deletes what is selected, or the character after each caret. */
    fun deleteForward() {
        finishComposition()
        replaceSelections(Group.Deleting) { sel ->
            when {
                !sel.isEmpty -> Replacement(sel.start, sel.end, "")
                sel.head == rope.length -> null
                else -> Replacement(sel.head, nextStop(sel.head), "")
            }
        }
    }

    /** Deletes what is selected, or back to the start of the word before each caret. */
    fun deleteWordLeft() {
        finishComposition()
        replaceSelections(Group.None) { sel ->
            if (!sel.isEmpty) Replacement(sel.start, sel.end, "") else Replacement(wordLeft(sel.head), sel.head, "")
        }
    }

    /** Deletes what is selected, or on to the end of the word after each caret. */
    fun deleteWordRight() {
        finishComposition()
        replaceSelections(Group.None) { sel ->
            if (!sel.isEmpty) Replacement(sel.start, sel.end, "") else Replacement(sel.head, wordRight(sel.head), "")
        }
    }

    /**
     * Starts a new line at every caret, indented like the line it was on, and one level deeper
     * after an opening bracket. Between a pair of brackets the closing one goes to a line of its
     * own, so that `{|}` becomes a block with the caret inside. Where the [language]'s blocks
     * begin otherwise (`if x:`, `<div>`), it tells.
     */
    fun newline(language: Tokenizer = PlainTokenizer) {
        finishComposition()
        val br = lineBreak
        replaceSelections(Group.None) { sel ->
            val line = rope.lineOf(sel.start)
            val lineStart = rope.lineStart(line)
            val lineEnd = rope.lineEnd(line)
            var indentEnd = lineStart
            while (indentEnd < min(sel.start, lineEnd) && rope[indentEnd].let { it == ' ' || it == '\t' }) indentEnd++
            val indent = rope.substring(lineStart, indentEnd)
            var before = sel.start
            while (before > lineStart && rope[before - 1].let { it == ' ' || it == '\t' }) before--
            val opener = if (before > lineStart) rope[before - 1] else ' '
            val closer = if (opener in BRACKET_OPENERS) PAIRS[opener] else null
            val endOfLine = rope.lineEnd(rope.lineOf(sel.end))
            var after = sel.end
            while (after < endOfLine && rope[after].let { it == ' ' || it == '\t' }) after++
            val next = if (after < rope.length) rope[after] else ' '
            val opens = closer != null || language.opensBlock(rope.substring(lineStart, before))
            when {
                closer != null && next == closer || opens && language.closesBlock(rope.substring(after, endOfLine)) -> {
                    val inner = "$br$indent$indentUnit"
                    Replacement(sel.start, after, "$inner$br$indent", anchorInText = inner.length)
                }
                opens -> Replacement(sel.start, after, "$br$indent$indentUnit")
                else -> Replacement(sel.start, after, "$br$indent")
            }
        }
    }

    /**
     * Shift+Enter, IntelliJ's Start New Line: a line below each caret's line (below the last
     * line of a selection), indented as that line and one level more after an opening bracket,
     * with the caret on it; the line it leaves stays as it was. A line that shows a folded
     * block ends where the block does: the new line comes below what the row shows, and the
     * block stays folded. [language] is that of [newline].
     */
    fun startNewLine(language: Tokenizer = PlainTokenizer) {
        finishComposition()
        val br = lineBreak
        replaceSelections(Group.None) { sel ->
            val segments = foldedSegments(rope.lineOf(sel.end))
            val end = if (segments == null) rope.lineEnd(rope.lineOf(sel.end)) else segments[segments.size - 1]
            Replacement(end, end, br + indentAfter(rope.lineOf(end), language))
        }
    }

    /**
     * Ctrl+Alt+Enter, Start New Line Before Current: a line above each caret's line, indented as
     * it, with the caret on it.
     */
    fun startNewLineAbove() {
        finishComposition()
        val br = lineBreak
        replaceSelections(Group.None) { sel ->
            // Above what the row shows: a folded block's first line, with the caret after its end.
            val line = rope.lineOf(sel.start).let { if (folds.isEmpty()) it else rows.lineAt(rows.rowOf(it)) }
            val start = rope.lineStart(line)
            val indent = indentOfLine(line)
            Replacement(start, start, "$indent$br", anchorInText = indent.length)
        }
    }

    /**
     * Ctrl+Enter, Split Line: breaks the line at each caret as Enter does, but the caret stays
     * at the end of the first part.
     */
    fun splitLine() {
        finishComposition()
        val br = lineBreak
        replaceSelections(Group.None) { sel ->
            var after = sel.end
            val lineEnd = rope.lineEnd(rope.lineOf(sel.end))
            while (after < lineEnd && rope[after].let { it == ' ' || it == '\t' }) after++
            Replacement(sel.start, after, br + indentOfLine(rope.lineOf(sel.start)), anchorInText = 0)
        }
    }

    /** What ends the first line of a text that has one only; others go on as they are. */
    var firstLineBreak: String? = null

    // How the file ends its lines: a new line in a file from Windows ends as the others do.
    private val lineBreak: String get() = firstLineBreak?.takeIf { rope.lineCount < 2 } ?: Generate.lineBreakOf(rope)

    // The spaces and tabs [line] starts with.
    private fun indentOfLine(line: Int): String {
        val start = rope.lineStart(line)
        val end = rope.lineEnd(line)
        var at = start
        while (at < end && rope[at].let { it == ' ' || it == '\t' }) at++
        return rope.substring(start, at)
    }

    // The indentation of a line that follows [line]: its own, one level more after an opener.
    private fun indentAfter(line: Int, language: Tokenizer): String {
        var last = rope.lineEnd(line) - 1
        val start = rope.lineStart(line)
        while (last >= start && rope[last].let { it == ' ' || it == '\t' }) last--
        val indent = indentOfLine(line)
        val opens = last >= start && (rope[last] in BRACKET_OPENERS || language.opensBlock(rope.substring(start, last + 1)))
        return if (opens) indent + indentUnit else indent
    }

    /**
     * Tab: with only carets, inserts spaces up to the next level (or [indentUnit] if that is
     * a tab); with a selection, indents every line it touches by one level.
     */
    fun indent() {
        finishComposition()
        if (selections.all { it.isEmpty }) {
            replaceSelections(Group.None) { sel ->
                val text = if (indentUnit == "\t") "\t" else " ".repeat(indentWidth - columnOf(sel.head) % indentWidth)
                Replacement(sel.head, sel.head, text)
            }
            return
        }
        changeLines { line ->
            val start = rope.lineStart(line)
            if (rope.lineEnd(line) == start) null else Edit(start, start, indentUnit)
        }
    }

    /** Shift+Tab: removes one level of indentation from every line a selection or caret is on. */
    fun outdent() {
        finishComposition()
        changeLines { line ->
            val start = rope.lineStart(line)
            val end = rope.lineEnd(line)
            when {
                start < end && rope[start] == '\t' -> Edit(start, start + 1, "")
                else -> {
                    var stop = start
                    while (stop < end && stop - start < indentWidth && rope[stop] == ' ') stop++
                    if (stop == start) null else Edit(start, stop, "")
                }
            }
        }
    }

    // Applies one edit per line that a selection touches, and moves the selections with them.
    private fun changeLines(edit: (Int) -> Edit?) {
        val lines = HashSet<Int>()
        for (sel in selections) {
            val first = rope.lineOf(sel.start)
            var last = rope.lineOf(sel.end)
            // A selection that ends at the start of a line does not take that line along.
            if (last > first && rope.lineStart(last) == sel.end) last--
            for (line in first..last) lines.add(line)
        }
        changeRanges(lines) { listOfNotNull(edit(it)) }
    }

    // As changeLines, with any number of edits for each of [lines], in the order of the text.
    private fun changeRanges(lines: Collection<Int>, change: (Int) -> List<Edit>) {
        val edits = lines.sorted().flatMap(change)
        if (edits.isEmpty()) return
        // The start of a selection that begins a line stays there, so the whole line stays selected.
        val after = selections.map { sel ->
            fun map(offset: Int) = mapThrough(offset, edits, stickLeft = !sel.isEmpty && offset == sel.start)
            Selection(map(sel.anchor), map(sel.head))
        }
        commit(edits, after, primaryIndex, Group.None)
    }

    // -----------------------------------------------------------------------------------------
    // Whole lines, as IntelliJ edits them
    // -----------------------------------------------------------------------------------------

    /**
     * Ctrl+D: a caret's line is copied below it and the caret moves into the copy, in the same
     * column; a selection is copied right after itself and the copy is selected.
     */
    fun duplicate() {
        finishComposition()
        val br = lineBreak
        replaceSelections(Group.None) { sel ->
            if (sel.isEmpty) {
                val line = rope.lineOf(sel.head)
                val start = rope.lineStart(line)
                val end = rope.lineEnd(line)
                val copy = br + rope.substring(start, end)
                Replacement(end, end, copy, anchorInText = br.length + sel.head - start)
            } else {
                val copy = textOf(sel)
                if (sel.isReversed) Replacement(sel.end, sel.end, copy, anchorInText = copy.length, headInText = 0)
                else Replacement(sel.end, sel.end, copy, anchorInText = 0, headInText = copy.length)
            }
        }
    }

    /**
     * Ctrl+Y: deletes every line a selection or caret is on. Each caret goes to the line that
     * takes the place of the deleted ones, in the column it had.
     */
    fun deleteLines() {
        finishComposition()
        val blocks = lineBlocks()
        val edits = removal(blocks)
        val after = selections.map { sel ->
            val line = rope.lineOf(sel.start)
            val (first, last) = blocks.first { line >= it.first && line <= it.second }
            val goal = if (sel.goalColumn >= 0) sel.goalColumn else columnOf(sel.head)
            val next = when {
                last + 1 < rope.lineCount -> last + 1
                first > 0 -> first - 1
                else -> -1
            }
            if (next < 0) Selection(0) else Selection(mapThrough(offsetAtColumn(next, goal), edits), goalColumn = goal)
        }
        commit(edits, after, primaryIndex, Group.None)
    }

    /**
     * Alt+Shift+Up and Down: swaps the lines a selection or caret is on with the line above
     * ([up]) or below, carrying the selections along. Nothing moves when a block would leave
     * the text.
     */
    fun moveLines(up: Boolean) {
        finishComposition()
        val blocks = lineBlocks()
        if (up && blocks.first().first == 0) return
        if (!up && blocks.last().second == rope.lineCount - 1) return
        val edits = ArrayList<Edit>(blocks.size)
        val shifts = IntArray(blocks.size)
        // Where a selection that takes the break after its block ends then: behind the break the block has now.
        val ends = IntArray(blocks.size)
        for ((index, block) in blocks.withIndex()) {
            val (first, last) = block
            val lines = rope.substring(rope.lineStart(first), rope.lineEnd(last))
            // The break between the two stays the one it is, whatever the file's others are.
            val upper = if (up) first - 1 else last
            val br = rope.substring(rope.lineEnd(upper), rope.lineStart(upper + 1))
            if (up) {
                val other = rope.line(first - 1)
                edits.add(Edit(rope.lineStart(first - 1), rope.lineEnd(last), lines + br + other))
                shifts[index] = -(other.length + br.length)
                ends[index] = rope.lineStart(first - 1) + lines.length + br.length
            } else {
                val other = rope.line(last + 1)
                edits.add(Edit(rope.lineStart(first), rope.lineEnd(last + 1), other + br + lines))
                shifts[index] = other.length + br.length
                ends[index] = if (last + 2 < rope.lineCount) rope.lineStart(last + 2) else rope.length
            }
        }
        // Every edit keeps the length of what it replaces, so a selection moves only with its block.
        val after = selections.map { sel ->
            val line = rope.lineOf(sel.start)
            val block = blocks.indexOfFirst { line >= it.first && line <= it.second }
            fun map(offset: Int) = if (offset > rope.lineEnd(blocks[block].second)) ends[block] else offset + shifts[block]
            Selection(map(sel.anchor), map(sel.head), sel.goalColumn)
        }
        if (reachesFixed(edits)) return
        commit(edits, after, primaryIndex, Group.None)
    }

    /**
     * Ctrl+Shift+J: joins a caret's line with the next one, or the lines a selection covers,
     * dropping the indentation of the joined lines and leaving one space between the parts
     * (none after an opening bracket or before a closing one, a dot, a comma or a semicolon).
     * A caret goes to where its line was joined.
     */
    fun joinLines() {
        finishComposition()
        val joinSet = HashSet<Int>()
        for (sel in selections) {
            val first = rope.lineOf(sel.start)
            var last = rope.lineOf(sel.end)
            if (last > first && rope.lineStart(last) == sel.end) last--
            val until = if (last == first) first + 1 else last
            for (line in first until minOf(until, rope.lineCount - 1)) joinSet.add(line)
        }
        if (joinSet.isEmpty()) return
        val joins = joinSet.sorted()
        val edits = ArrayList<Edit>(joins.size)
        for (line in joins) {
            var from = rope.lineStart(line)
            var start = rope.lineEnd(line)
            while (start > from && rope[start - 1].let { it == ' ' || it == '\t' }) start--
            var next = rope.lineStart(line + 1)
            val nextEnd = rope.lineEnd(line + 1)
            while (next < nextEnd && rope[next].let { it == ' ' || it == '\t' }) next++
            // Over a blank line in between, what is before it and what is after it come together.
            val previous = edits.lastOrNull()
            if (previous != null && previous.end >= start) {
                edits.removeAt(edits.size - 1)
                start = previous.start
                from = rope.lineStart(rope.lineOf(start))
            }
            // No space inside brackets or before what ends a call or a statement.
            val glue = if (start == from || next == nextEnd || rope[start - 1] in "([{" || rope[next] in ")]}.,;") "" else " "
            edits.add(Edit(start, next, glue))
        }
        if (reachesFixed(edits)) return
        val after = selections.map { sel ->
            if (!sel.isEmpty) {
                Selection(mapThrough(sel.anchor, edits), mapThrough(sel.head, edits))
            } else {
                val line = rope.lineOf(sel.head)
                val join = edits.firstOrNull { it.start <= rope.lineEnd(line) && it.end > rope.lineEnd(line) }
                Selection(mapThrough(join?.start ?: sel.head, edits, stickLeft = true))
            }
        }
        commit(edits, after, primaryIndex, Group.None)
    }

    /**
     * Ctrl+Shift+U: what is selected, or the word at a caret, turns upper case, or lower case if
     * it has no lower-case letter.
     */
    fun toggleCase() {
        finishComposition()
        replaceSelections(Group.None) { sel ->
            val (start, end) = if (sel.isEmpty) wordAt(sel.head) else sel.start to sel.end
            if (start == end) return@replaceSelections null
            val text = rope.substring(start, end)
            val changed = if (text.any { it.isLowerCase() }) text.uppercase() else text.lowercase()
            Replacement(
                start, end, changed,
                anchorInText = (sel.anchor - start).coerceAtMost(changed.length),
                headInText = (sel.head - start).coerceAtMost(changed.length),
            )
        }
    }

    /**
     * Ctrl+/: comments out the lines a selection or caret is on with [prefix] at their first
     * column, as IntelliJ does for Kotlin, or takes the comment away when every line that is
     * not blank has one. A single caret then moves to the next line, so that pressing again
     * goes on down.
     */
    fun toggleLineComment(prefix: String) {
        finishComposition()
        val lines = ArrayList<Int>()
        for ((first, last) in lineBlocks()) for (line in first..last) lines.add(line)
        val commented = lines.filter { rope.lineEnd(it) > indentEnd(it) }.let { filled ->
            filled.isNotEmpty() && filled.all { rope.substring(indentEnd(it), rope.lineEnd(it)).startsWith(prefix) }
        }
        val single = selections.size == 1 && primary.isEmpty
        changeLines { line ->
            val start = rope.lineStart(line)
            if (!commented) return@changeLines Edit(start, start, prefix)
            val at = indentEnd(line)
            val end = rope.lineEnd(line)
            if (!rope.substring(at, end).startsWith(prefix)) return@changeLines null
            var stop = at + prefix.length
            // "// note" loses its space too; "//    code" commented at the first column keeps its indentation.
            if (stop < end && rope[stop] == ' ' && (stop + 1 >= end || rope[stop + 1] != ' ' && rope[stop + 1] != '\t')) stop++
            Edit(at, stop, "")
        }
        if (single && rope.lineOf(primary.head) + 1 < rope.lineCount) move(Motion.Down)
    }

    /**
     * Ctrl+/ in a language whose comments have an end as well (`<!--`, `-->`): puts [open] and
     * [close] around each line, or takes them away when every line that is not blank has them.
     * A line with a [close] in it stays as it is, for that would end the comment too early.
     */
    fun toggleLineComment(open: String, close: String) {
        finishComposition()
        val lines = ArrayList<Int>()
        for ((first, last) in lineBlocks()) for (line in first..last) lines.add(line)
        fun code(line: Int) = rope.substring(indentEnd(line), rope.lineEnd(line)).trimEnd()
        val commented = lines.map(::code).filter { it.isNotEmpty() }.let { filled ->
            filled.isNotEmpty() && filled.all { it.length >= open.length + close.length && it.startsWith(open) && it.indexOf(close, open.length) == it.length - close.length }
        }
        val single = selections.size == 1 && primary.isEmpty
        // Two edits for a line, so that the carets in it keep their place.
        changeRanges(lines) { line ->
            val at = indentEnd(line)
            val text = code(line)
            val end = at + text.length
            when {
                text.isEmpty() -> emptyList()
                !commented -> if (close in text) emptyList() else listOf(Edit(at, at, "$open "), Edit(end, end, " $close"))
                else -> {
                    val inner = text.substring(open.length, text.length - close.length)
                    val before = if (inner.startsWith(' ')) 1 else 0
                    val after = if (inner.length > before && inner.endsWith(' ')) 1 else 0
                    listOf(Edit(at, at + open.length + before, ""), Edit(end - close.length - after, end, ""))
                }
            }
        }
        if (single && rope.lineOf(primary.head) + 1 < rope.lineCount) move(Motion.Down)
    }

    /**
     * Ctrl+Shift+/: puts [open] and [close] around every selection, or takes them away from a
     * selection that starts and ends with them; at a caret, inserts both with the caret between.
     */
    fun toggleBlockComment(open: String, close: String) {
        finishComposition()
        replaceSelections(Group.None) { sel ->
            if (sel.isEmpty) return@replaceSelections Replacement(sel.head, sel.head, open + close, anchorInText = open.length)
            val text = textOf(sel)
            val inner = text.trim()
            val lead = text.length - text.trimStart().length
            if (inner.length >= open.length + close.length && inner.startsWith(open) && inner.endsWith(close)) {
                val start = sel.start + lead
                val end = start + inner.length
                val body = inner.substring(open.length, inner.length - close.length)
                Replacement(start, end, body, anchorInText = 0, headInText = body.length)
            } else {
                val wrapped = open + text + close
                Replacement(sel.start, sel.end, wrapped, anchorInText = 0, headInText = wrapped.length)
            }
        }
    }

    // The blocks of whole lines the selections are on, as first and last line, sorted, with
    // touching or overlapping ones merged. A selection that ends at the start of a line does
    // not take that line along.
    private fun lineBlocks(): List<Pair<Int, Int>> {
        val blocks = ArrayList<Pair<Int, Int>>()
        for (sel in selections) {
            val first = rope.lineOf(sel.start)
            var last = rope.lineOf(sel.end)
            if (last > first && rope.lineStart(last) == sel.end) last--
            val previous = blocks.lastOrNull()
            if (previous != null && first <= previous.second + 1) blocks[blocks.size - 1] = previous.first to maxOf(previous.second, last)
            else blocks.add(first to last)
        }
        return blocks
    }

    // Takes the lines of [blocks] out, each with the break after it. The last line has none: the one before it goes.
    private fun removal(blocks: List<Pair<Int, Int>>): List<Edit> = blocks.map { (first, last) ->
        when {
            last + 1 < rope.lineCount -> Edit(rope.lineStart(first), rope.lineStart(last + 1), "")
            first > 0 -> Edit(rope.lineEnd(first - 1), rope.length, "")
            else -> Edit(0, rope.length, "")
        }
    }

    // Where the indentation of [line] ends.
    private fun indentEnd(line: Int): Int {
        val end = rope.lineEnd(line)
        var at = rope.lineStart(line)
        while (at < end && rope[at].let { it == ' ' || it == '\t' }) at++
        return at
    }

    // -----------------------------------------------------------------------------------------
    // Moving carets and selecting
    // -----------------------------------------------------------------------------------------

    /**
     * Moves every caret by [motion]; with [extend] (Shift held) its selection grows or shrinks
     * instead of collapsing. [pageLines] is how far PageUp and PageDown go.
     */
    fun move(motion: Motion, extend: Boolean = false, pageLines: Int = 20) {
        finishComposition()
        val moved = selections.map { sel ->
            if (!extend && !sel.isEmpty && motion == Motion.Left) return@map Selection(sel.start)
            if (!extend && !sel.isEmpty && motion == Motion.Right) return@map Selection(sel.end)
            val h = sel.head
            var goal = -1
            val target = when (motion) {
                Motion.Left -> previousStop(h)
                Motion.Right -> nextStop(h)
                Motion.WordLeft -> wordLeft(h)
                Motion.WordRight -> wordRight(h)
                // Of the row first; again, of the line.
                Motion.LineStart -> rowOf(h).let { if (beginsLine(it) || h == rowStart(it)) smartLineStart(h) else rowStart(it) }
                Motion.LineEnd -> rowOf(h).let { row ->
                    val end = if (goesOn(row)) previousStop(rowEnd(row)) else h
                    if (end > h) end else rope.lineEnd(rope.lineOf(h))
                }
                Motion.DocumentStart -> 0
                Motion.DocumentEnd -> rope.length
                Motion.Up, Motion.Down, Motion.PageUp, Motion.PageDown -> {
                    goal = if (sel.goalColumn >= 0) sel.goalColumn else rowColumn(h)
                    val lines = when (motion) {
                        Motion.Up -> -1
                        Motion.Down -> 1
                        Motion.PageUp -> -pageLines
                        else -> pageLines
                    }
                    // Folded lines are rows of their own no more: the caret steps over them.
                    val row = rowOf(h) + lines
                    when {
                        row < 0 -> 0
                        row >= rowCount -> rope.length
                        else -> offsetAtRowColumn(row, goal)
                    }
                }
            }.let { if (folds.isEmpty()) it else outOfFolds(it, forward = it > h) }
            if (extend) Selection(sel.anchor, target, goal) else Selection(target, target, goal)
        }
        putSelections(moved, primaryIndex)
    }

    /** One caret at [offset]; with [extend], the primary selection reaches from its anchor to there. */
    fun setCaret(offset: Int, extend: Boolean = false) {
        finishComposition()
        val at = offset.coerceIn(0, rope.length)
        putSelections(listOf(if (extend) Selection(primary.anchor, at) else Selection(at)), 0)
    }

    /** One selection from [anchor] to [head]. */
    fun select(anchor: Int, head: Int) {
        finishComposition()
        putSelections(listOf(Selection(anchor.coerceIn(0, rope.length), head.coerceIn(0, rope.length))), 0)
    }

    /** Adds a selection from [anchor] to [head] (a caret when they are equal) and makes it the primary. */
    fun addSelection(anchor: Int, head: Int = anchor) {
        finishComposition()
        val added = Selection(anchor.coerceIn(0, rope.length), head.coerceIn(0, rope.length))
        putSelections(selections + added, selections.size)
    }

    /** Moves the primary selection's head to [offset], as dragging does; the others stay. */
    fun extendPrimary(anchor: Int, head: Int) {
        finishComposition()
        val list = selections.toMutableList()
        list[primaryIndex] = Selection(anchor.coerceIn(0, rope.length), head.coerceIn(0, rope.length))
        putSelections(list, primaryIndex)
    }

    /**
     * Selects the rectangle between two corners, in each row that reaches into it the columns
     * ([rowText]) from the left edge to the right one, as dragging with Alt held does. The keys
     * then work in all of them. The one in [toRow] is the primary, or that of the row nearest to it.
     */
    fun selectColumns(fromRow: Int, fromColumn: Int, toRow: Int, toColumn: Int) {
        finishComposition()
        val left = min(fromColumn, toColumn)
        val rows = min(fromRow, toRow).coerceAtLeast(0)..max(fromRow, toRow).coerceAtMost(rowCount - 1)
        val list = ArrayList<Selection>()
        for (row in rows) {
            // A line that ends before the rectangle has nothing in it.
            if (rowColumn(offsetAtRowColumn(row, Int.MAX_VALUE)) < left) continue
            list += Selection(offsetAtRowColumn(row, fromColumn), offsetAtRowColumn(row, toColumn))
        }
        // All of them end before it: then the caret is where the pointer is.
        if (list.isEmpty()) list += offsetAtRowColumn(toRow, toColumn).let { Selection(it, it) }
        putSelections(list, if (toRow < fromRow) 0 else list.size - 1)
    }

    /** Selects everything. */
    fun selectAll() {
        finishComposition()
        putSelections(listOf(Selection(0, rope.length)), 0)
    }

    /** Selects the word at [offset] (or the run of spaces or punctuation there), as a double click does. */
    fun selectWord(offset: Int) {
        val (start, end) = wordAt(offset)
        select(start, end)
    }

    /** Selects line [line] with its line break, as a triple click does. */
    fun selectLine(line: Int) {
        val start = rope.lineStart(line)
        val end = if (line + 1 < rope.lineCount) rope.lineStart(line + 1) else rope.length
        select(start, end)
    }

    /** The start and end of the word at [offset], as [selectWord] selects it. */
    fun wordAt(offset: Int): Pair<Int, Int> {
        val at = offset.coerceIn(0, rope.length)
        val line = rope.lineOf(at)
        val lineStart = rope.lineStart(line)
        val lineEnd = rope.lineEnd(line)
        if (lineStart == lineEnd) return at to at
        // Prefer the word the caret touches: after it at the end of a word.
        val probe = if (at == lineEnd || (at > lineStart && classOf(rope[at]) != WORD && classOf(rope[at - 1]) == WORD)) at - 1 else at
        val kind = classOf(rope[probe])
        var start = probe
        var end = probe + 1
        while (start > lineStart && classOf(rope[start - 1]) == kind) start--
        while (end < lineEnd && classOf(rope[end]) == kind) end++
        return start to end
    }

    /** Back to the primary selection alone, as Escape does with several carets. */
    fun singleSelection() {
        finishComposition()
        putSelections(listOf(primary), 0)
    }

    /** Adds a caret on the line above the topmost one, in the same column. */
    fun addCaretAbove() = addCaretVertically(-1)

    /** Adds a caret on the line below the lowest one, in the same column. */
    fun addCaretBelow() = addCaretVertically(1)

    private fun addCaretVertically(direction: Int) {
        finishComposition()
        val from = if (direction < 0) selections.first() else selections.last()
        val line = rope.lineOf(from.head) + direction
        if (line < 0 || line >= rope.lineCount) return
        val goal = if (from.goalColumn >= 0) from.goalColumn else columnOf(from.head)
        val at = offsetAtColumn(line, goal)
        putSelections(selections + Selection(at, at, goal), selections.size)
    }

    /**
     * Selects the word at the caret; with a word selected, adds a selection at its next
     * occurrence (after the last selection, wrapping around), so that it can be edited in all
     * places at once.
     */
    fun selectNextOccurrence() {
        finishComposition()
        val p = primary
        if (p.isEmpty) {
            val (start, end) = wordAt(p.head)
            if (start == end) return
            val list = selections.toMutableList()
            list[primaryIndex] = Selection(start, end)
            putSelections(list, primaryIndex)
            return
        }
        val needle = textOf(p)
        val text = rope.toString()
        val taken = selections.mapTo(HashSet()) { it.start }
        var index = text.indexOf(needle, selections.last().end)
        while (index >= 0 && index in taken) index = text.indexOf(needle, index + 1)
        if (index < 0) {
            index = text.indexOf(needle)
            while (index >= 0 && index in taken) index = text.indexOf(needle, index + 1)
        }
        if (index < 0) return
        putSelections(selections + Selection(index, index + needle.length), selections.size)
    }

    /**
     * Puts [list] in place of the selections, with the one at [primary] primary; overlapping ones
     * are merged. For a command that works out new selections itself, such as Ctrl+W.
     */
    fun setSelections(list: List<Selection>, primary: Int) {
        finishComposition()
        if (list.isEmpty()) return
        putSelections(list, primary.coerceIn(0, list.size - 1))
    }

    /** Puts a selection on every [range], the first one primary; nothing happens for an empty list. */
    fun selectRanges(ranges: List<IntRange>) {
        finishComposition()
        if (ranges.isEmpty()) return
        putSelections(ranges.map { Selection(it.first, it.last + 1) }, 0)
    }

    // -----------------------------------------------------------------------------------------
    // Clipboard
    // -----------------------------------------------------------------------------------------

    // What copy put on the clipboard when it took whole lines: pasted back, it goes above the line.
    private var copiedLines: String? = null

    /**
     * The text to put on the clipboard: what is selected, one selection per line. With only
     * carets, their whole lines, as an IDE copies, and pasting that inserts lines above the caret.
     */
    fun copy(): String {
        finishComposition()
        if (selections.all { it.isEmpty }) {
            val lines = selections.map { rope.lineOf(it.head) }.distinct()
            val text = lines.joinToString("") { rope.line(it) + "\n" }
            copiedLines = text
            return text
        }
        copiedLines = null
        return selections.filter { !it.isEmpty }.joinToString("\n") { textOf(it) }
    }

    /** [copy], then deletes what was copied: the selections, or the carets' lines. */
    fun cut(): String {
        val text = copy()
        if (selections.all { it.isEmpty }) {
            val edits = removal(lineBlocks())
            val after = selections.map { Selection(mapThrough(rope.lineStart(rope.lineOf(it.head)), edits, stickLeft = true)) }
            commit(edits, after, primaryIndex, Group.None)
        } else {
            replaceSelections(Group.None) { if (it.isEmpty) null else Replacement(it.start, it.end, "") }
        }
        return text
    }

    /**
     * Inserts [text] at every caret. A text of as many lines as there are carets gives each
     * caret one line, so that cutting from several carets and pasting at as many puts every
     * piece back. Lines that [copy] took whole go above the carets' lines.
     */
    fun paste(text: String) {
        finishComposition()
        val clean = text.replace("\r\n", "\n")
        if (clean.isEmpty()) return
        // What is pasted ends its lines as the file does.
        val br = lineBreak
        val own = if (br == "\n") clean else clean.replace("\n", br)
        if (clean == copiedLines && selections.all { it.isEmpty }) {
            replaceSelections(Group.None) { sel ->
                val start = rope.lineStart(rope.lineOf(sel.head))
                Replacement(start, start, own, anchorInText = own.length + sel.head - start)
            }
            return
        }
        val pieces = clean.split('\n')
        if (selections.size > 1 && pieces.size == selections.size) {
            var index = 0
            replaceSelections(Group.None) { sel -> Replacement(sel.start, sel.end, pieces[index++]) }
        } else {
            replaceSelections(Group.None) { Replacement(it.start, it.end, own) }
        }
    }

    /**
     * Replaces each of [ranges] (sorted, not overlapping) with the text at the same index of
     * [texts], as one step for undo; the selections move with the text around them.
     */
    fun replaceRanges(ranges: List<IntRange>, texts: List<String>) {
        finishComposition()
        require(ranges.size == texts.size) { "${ranges.size} ranges but ${texts.size} texts" }
        val edits = ranges.mapIndexed { i, r -> Edit(r.first, r.last + 1, texts[i]) }
        val after = selections.map { Selection(mapThrough(it.anchor, edits), mapThrough(it.head, edits)) }
        commit(edits, after, primaryIndex, Group.None)
    }

    /**
     * Like [replaceRanges], for edits that belong to the last change and came a moment after it,
     * as the import of a name that was completed: one step of undo takes both back, and what
     * was typed in between.
     */
    fun addToLastStep(ranges: List<IntRange>, texts: List<String>) {
        val steps = undoStack.size
        replaceRanges(ranges, texts)
        joinLastStep(steps)
    }

    /**
     * Makes the edit at the same index of [edits], which starts at the caret, for each caret, or
     * nothing where it is `null`, as a step of its own, so that who does not want it takes back
     * that alone. The carets stay in front of what is added, or go [behind] it.
     */
    fun addAtCarets(edits: List<Edit?>, behind: Boolean) {
        val made = edits.filterNotNull()
        if (made.isEmpty()) return
        var moved = 0
        val after = selections.zip(edits).map { (sel, edit) ->
            val at = sel.head + moved
            if (edit != null) moved += edit.text.length - (edit.end - edit.start)
            Selection(if (behind && edit != null) at + edit.text.length else at)
        }
        commit(made, after, primaryIndex, Group.None)
    }

    /**
     * Makes [edits] (sorted, not overlapping) that saving the file brings, as spaces taken from
     * the ends of lines: they belong to the last change for undo, a caret in front of them stays
     * there, and [lastEditOffset] is still where the user was.
     */
    fun tidy(edits: List<Edit>) {
        finishComposition()
        val steps = undoStack.size
        val place = lastEditOffset
        val time = lastEditTime
        val after = selections.map { Selection(mapThrough(it.anchor, edits, stickLeft = true), mapThrough(it.head, edits, stickLeft = true)) }
        commit(edits, after, primaryIndex, Group.None)
        joinLastStep(steps)
        lastEditOffset = if (place < 0) place else mapThrough(place, edits, stickLeft = true)
        lastEditTime = time
    }

    // Makes the step that was just added to [steps] others one with the last of them.
    private fun joinLastStep(steps: Int) {
        if (steps == 0 || undoStack.size != steps + 1) return
        val added = undoStack.removeAt(steps)
        val step = undoStack[steps - 1]
        step.after = added.after
        step.afterSelections = added.afterSelections
        step.afterPrimary = added.afterPrimary
        step.time = added.time
        step.fromOffset = min(step.fromOffset, added.fromOffset)
    }

    /**
     * Makes [edits] (sorted, not overlapping), which another program made to the file: the text
     * counts as saved, one step of undo brings back what was here, and the selections move with
     * the text around them. It is no edit of the user's: [lastEditOffset] stays where it was.
     */
    fun takeOver(edits: List<Edit>) {
        val place = lastEditOffset
        val time = lastEditTime
        editBeside(edits, Group.None)
        lastEditOffset = if (place < 0) place else mapThrough(place, edits)
        lastEditTime = time
        markSaved()
    }

    /**
     * Makes [edits] (sorted, not overlapping) that the user made to this text in another place
     * where it is shown ([Excerpts]): the selections move with the text around them, and what is
     * typed there without a pause is one step of undo here as well.
     */
    fun editFromElsewhere(edits: List<Edit>) = editBeside(edits, Group.Elsewhere)

    private fun editBeside(edits: List<Edit>, group: Group) {
        finishComposition()
        val after = selections.map { Selection(mapThrough(it.anchor, edits), mapThrough(it.head, edits)) }
        commit(edits, after, primaryIndex, group)
    }

    // -----------------------------------------------------------------------------------------
    // Undo and redo
    // -----------------------------------------------------------------------------------------

    /** Takes back the last change, or group of typing, and puts the selections back as they were. */
    fun undo() {
        finishComposition()
        val step = undoStack.removeLastOrNull() ?: return
        redoStack.add(step)
        restore(step.before, step.beforeSelections, step.beforePrimary, step.fromOffset)
    }

    /** Does again what [undo] took back. */
    fun redo() {
        finishComposition()
        val step = redoStack.removeLastOrNull() ?: return
        undoStack.add(step)
        restore(step.after, step.afterSelections, step.afterPrimary, step.fromOffset)
    }

    private fun restore(text: Rope, selections: List<Selection>, primary: Int, fromOffset: Int) {
        val before = rope
        rope = text
        moveMarks(before, null)
        this.selections = selections
        primaryIndex = primary
        openFoldsAtSelections()
        version++
        tellEdit(before, null)
        onTextChange?.invoke(rope, rope.lineOf(min(fromOffset, rope.length)))
    }

    /** Forgets everything undo and redo could do. */
    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    /**
     * What undo and redo can do, as text that [restoreHistory] reads back: for keeping it while
     * the process is gone, as Android ends a program in the background. Each step is kept as
     * the one stretch of text it changed, before and after, so the text is not in it; the
     * steps nearest the present are kept up to two million characters of changed text. Ends a
     * composition, as saving does.
     */
    fun encodeHistory(): String {
        finishComposition()
        // The steps as a chain of texts: undo's from the oldest up to now, then redo's.
        val back = ArrayList<Transaction>()
        var at = rope
        for (i in undoStack.indices.reversed()) {
            val step = undoStack[i]
            if (step.after !== at) break
            back.add(step)
            at = step.before
        }
        val forward = ArrayList<Transaction>()
        at = rope
        for (i in redoStack.indices.reversed()) {
            val step = redoStack[i]
            if (step.before !== at) break
            forward.add(step)
            at = step.after
        }
        val out = HistoryWriter()
        val kept = ArrayList<String>()
        var budget = HISTORY_CHARACTERS
        fun take(steps: List<Transaction>): Int {
            var count = 0
            for (step in steps) {
                val ends = step.before.sharedEnds(step.after)
                val start = (ends ushr 32).toInt()
                val suffix = ends.toInt()
                val removed = step.before.substring(start, step.before.length - suffix)
                val inserted = step.after.substring(start, step.after.length - suffix)
                budget -= removed.length + inserted.length
                if (budget < 0) break
                val one = HistoryWriter()
                one.number(step.group.ordinal).number(step.fromOffset).number(start).text(removed).text(inserted)
                one.selections(step.beforeSelections, step.beforePrimary).selections(step.afterSelections, step.afterPrimary)
                kept.add(one.toString())
                count++
            }
            return count
        }
        val undoCount = take(back)
        val redoCount = take(forward)
        out.text(HISTORY_FORMAT).number(rope.length).number(rope.toString().hashCode()).number(undoCount).number(redoCount)
        val builder = StringBuilder(out.toString())
        for (step in kept) builder.append(step)
        return builder.toString()
    }

    /**
     * Puts back the history that [encodeHistory] wrote, if it was written for the text as it is
     * now; returns whether it did. Text that changed meanwhile (the file was edited elsewhere)
     * leaves the history as it is.
     */
    fun restoreHistory(encoded: String): Boolean {
        val read = HistoryReader(encoded)
        val steps = try {
            if (read.text() != HISTORY_FORMAT) return false
            if (read.number() != rope.length || read.number() != rope.toString().hashCode()) return false
            val undoCount = read.number()
            val redoCount = read.number()
            val back = ArrayList<Transaction>(undoCount)
            var at = rope
            repeat(undoCount) {
                val step = read.step(after = at, forward = false) ?: return false
                back.add(step)
                at = step.before
            }
            val forward = ArrayList<Transaction>(redoCount)
            at = rope
            repeat(redoCount) {
                val step = read.step(before = at, forward = true) ?: return false
                forward.add(step)
                at = step.after
            }
            back to forward
        } catch (malformed: IllegalArgumentException) {
            return false
        } catch (malformed: IndexOutOfBoundsException) {
            return false
        }
        finishComposition()
        undoStack.clear()
        redoStack.clear()
        undoStack.addAll(steps.first.asReversed())
        redoStack.addAll(steps.second.asReversed())
        version++
        return true
    }

    private class HistoryWriter {
        private val out = StringBuilder()

        fun number(value: Int) = apply { out.append(value).append(' ') }

        fun text(value: String) = apply { out.append(value.length).append(':').append(value) }

        fun selections(list: List<Selection>, primary: Int) = apply {
            number(primary).number(list.size)
            for (sel in list) number(sel.anchor).number(sel.head)
        }

        override fun toString(): String = out.toString()
    }

    private inner class HistoryReader(private val text: String) {
        private var at = 0

        fun number(): Int {
            val end = text.indexOf(' ', at)
            require(end > at) { "No number at $at" }
            return text.substring(at, end).toInt().also { at = end + 1 }
        }

        fun text(): String {
            val colon = text.indexOf(':', at)
            require(colon > at) { "No text at $at" }
            val length = text.substring(at, colon).toInt()
            return text.substring(colon + 1, colon + 1 + length).also { at = colon + 1 + length }
        }

        private fun selections(length: Int): Pair<List<Selection>, Int> {
            val primary = number()
            val count = number()
            require(count in 1..1_000_000) { "$count selections" }
            val list = List(count) { Selection(number().coerceIn(0, length), number().coerceIn(0, length)) }
            return list to primary.coerceIn(0, count - 1)
        }

        // One step, made from the text on its known side ([after] going back, [before] going
        // forward); `null` if the text there is not what the step says it changed.
        fun step(before: Rope? = null, after: Rope? = null, forward: Boolean): Transaction? {
            val group = Group.entries.getOrNull(number()) ?: return null
            val from = number()
            val start = number()
            val removed = text()
            val inserted = text()
            val known = if (forward) before!! else after!!
            val there = if (forward) removed else inserted
            if (start < 0 || start + there.length > known.length || known.substring(start, start + there.length) != there) return null
            val old = if (forward) known else known.replace(start, start + inserted.length, removed)
            val new = if (forward) known.replace(start, start + removed.length, inserted) else known
            val (beforeSelections, beforePrimary) = selections(old.length)
            val (afterSelections, afterPrimary) = selections(new.length)
            // Long ago, so that typing after a restart starts a step of its own.
            return Transaction(old, beforeSelections, beforePrimary, new, afterSelections, afterPrimary, group, Long.MIN_VALUE / 2, from)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Input method composition
    // -----------------------------------------------------------------------------------------

    // Where the composed text is, one range per caret, while an input method composes.
    private var composing: IntArray? = null
    private var composeBefore: Rope = Rope.Empty
    private var composeBeforeSelections: List<Selection> = emptyList()
    private var composeBeforePrimary = 0

    /** Whether an input method is composing text. */
    val isComposing: Boolean get() = composing != null

    /**
     * Where the composed text is, as start and end pairs, one per caret, for the view to
     * underline; `null` while nothing is being composed.
     */
    val compositionRanges: IntArray? get() = composing?.copyOf()

    /**
     * Shows what an input method composes at every caret, in place of what was selected:
     * [text] goes into the document (so that it is laid out and highlighted with the rest)
     * but not into the history, until [commitComposition]. [cursor] is the input method's caret
     * in [text].
     */
    fun setComposition(text: String, cursor: Int = text.length) {
        if (composing == null && reachesFixed(selections.map { Edit(it.start, it.end, "x") })) {
            // What is selected goes as far as it may, and the word is composed there.
            commit(selections.map { Edit(it.start, it.end, "") }, selections, primaryIndex, Group.None)
            if (reachesFixed(selections.map { Edit(it.start, it.end, "x") })) return
        }
        val ranges = composing ?: run {
            composeBefore = rope
            composeBeforeSelections = selections
            composeBeforePrimary = primaryIndex
            IntArray(selections.size * 2).also { r ->
                selections.forEachIndexed { i, sel -> r[2 * i] = sel.start; r[2 * i + 1] = sel.end }
            }
        }
        val edits = ArrayList<Edit>(ranges.size / 2)
        val after = ArrayList<Selection>(ranges.size / 2)
        val next = IntArray(ranges.size)
        var delta = 0
        for (i in 0 until ranges.size / 2) {
            val start = ranges[2 * i]
            val end = ranges[2 * i + 1]
            edits.add(Edit(start, end, text))
            val newStart = start + delta
            next[2 * i] = newStart
            next[2 * i + 1] = newStart + text.length
            after.add(Selection(newStart + cursor.coerceIn(0, text.length)))
            delta += text.length - (end - start)
        }
        val before = rope
        rope = applyEdits(rope, edits)
        selections = after
        composing = next
        moveMarks(before, edits)
        version++
        tellEdit(before, edits)
        onTextChange?.invoke(rope, rope.lineOf(edits[0].start))
    }

    /** Ends the composition with [text] in its place, as one step of typing in the history. */
    fun commitComposition(text: String) {
        setComposition(text)
        finishComposition()
    }

    /** Ends the composition and takes out what it showed, as if it had never begun. */
    fun cancelComposition() {
        val ranges = composing ?: return
        composing = null
        val before = rope
        rope = composeBefore
        selections = composeBeforeSelections
        primaryIndex = composeBeforePrimary
        moveMarks(before, null)
        version++
        tellEdit(before, null)
        onTextChange?.invoke(rope, rope.lineOf(min(ranges[0], rope.length)))
    }

    /**
     * Makes the text from [start] to [end] what is composed, without changing it, as Android's
     * keyboards do with the word at the caret to offer others for it; returns that text. Only
     * one caret stays: the primary's if it is inside the range, else one at its end. An empty
     * range only ends what was composed.
     */
    fun composeRange(start: Int, end: Int): String {
        finishComposition()
        val from = min(start, end).coerceIn(0, rope.length)
        val to = max(start, end).coerceIn(0, rope.length)
        if (from == to) return ""
        val caret = primary.head
        putSelections(listOf(Selection(if (caret in from..to) caret else to)), 0)
        composeBefore = rope
        composeBeforeSelections = selections
        composeBeforePrimary = primaryIndex
        composing = intArrayOf(from, to)
        return rope.substring(from, to)
    }

    /**
     * Deletes [before] characters before each selection and [after] after it, or around what is
     * composed there while an input method composes; the selections and the composition stay.
     * Android's keyboards delete this way (`deleteSurroundingText`). Outside a composition it is
     * a step of deleting in the history.
     */
    fun deleteAround(before: Int, after: Int) {
        val ranges = composing
        val edits = ArrayList<Edit>(selections.size * 2)
        var lastEnd = 0
        for (i in selections.indices) {
            val start = if (ranges != null && 2 * i + 1 < ranges.size) ranges[2 * i] else selections[i].start
            val end = if (ranges != null && 2 * i + 1 < ranges.size) ranges[2 * i + 1] else selections[i].end
            val nextStart = if (i + 1 < selections.size) {
                if (ranges != null && 2 * i + 3 < ranges.size) ranges[2 * i + 2] else selections[i + 1].start
            } else {
                rope.length
            }
            // A keyboard counts an emoji's halves, and does not know of the two characters of a break from Windows.
            val from = max(lastEnd, start - before.coerceAtLeast(0)).let { if (isInsidePair(it)) it - 1 else it }
            val to = min(nextStart, end + after.coerceAtLeast(0)).let { if (isInsidePair(it)) it + 1 else it }
            if (from < start) edits.add(Edit(from, start, ""))
            if (to > end) edits.add(Edit(end, to, ""))
            lastEnd = max(end, to)
        }
        fixed?.allowed(rope, edits)?.let { allowed ->
            if (allowed !== edits) {
                edits.clear()
                edits.addAll(allowed)
            }
        }
        if (edits.isEmpty()) return
        val moved = selections.map { Selection(mapThrough(it.anchor, edits), mapThrough(it.head, edits)) }
        if (ranges == null) {
            commit(edits, moved, primaryIndex, Group.Deleting)
            return
        }
        val beforeRope = rope
        rope = applyEdits(rope, edits)
        composing = IntArray(ranges.size) { mapThrough(ranges[it], edits) }
        selections = moved
        moveMarks(beforeRope, edits)
        version++
        tellEdit(beforeRope, edits)
        onTextChange?.invoke(rope, rope.lineOf(edits[0].start))
    }

    // Keeps what was composed, as a step of the history; every other operation starts with it.
    private fun finishComposition() {
        val ranges = composing ?: return
        composing = null
        if (rope === composeBefore) return
        record(composeBefore, composeBeforeSelections, composeBeforePrimary, Group.Typing, ranges[0])
    }

    // -----------------------------------------------------------------------------------------
    // Folding
    // -----------------------------------------------------------------------------------------

    /**
     * The folded stretches (IntelliJ's code folding), in the order of the text; nested ones
     * stay folded inside an outer one. An edit that touches one, or a caret or selection end
     * put inside one, unfolds it; edits elsewhere move them along.
     */
    var folds: List<Fold> = emptyList()
        private set

    private var rowsFor: Rope? = null
    private var rowsOfFolds: List<Fold>? = null
    private var foldRows: FoldRows? = null

    /** How the lines fall into rows with [folds] hiding some of them. */
    val rows: FoldRows
        get() {
            val kept = foldRows
            if (kept != null && rowsFor === rope && rowsOfFolds === folds) return kept
            return FoldRows(rope, folds).also { foldRows = it; rowsFor = rope; rowsOfFolds = folds }
        }

    /**
     * How many columns a row has at most: a longer line goes on in the rows below its first, as with
     * IntelliJ's soft wrap; 0 for lines of any length.
     */
    var wrapWidth: Int = 0
        set(value) {
            if (value == field) return
            field = value
            wrapRows = null
        }

    private var wrapRows: WrapRows? = null
    private var wrapsRope: Rope? = null
    private var wrapsFolds: List<Fold>? = null

    // How the lines fall into rows where long ones are broken, or null while none are.
    private val wraps: WrapRows?
        get() {
            if (wrapWidth <= 0 || rope.length > WrapRows.LONGEST_TEXT) return null
            val kept = wrapRows
            if (kept != null && wrapsRope === rope && wrapsFolds === folds && kept.tab == tabSize) return kept
            return WrapRows(rope, if (folds.isEmpty()) null else rows, wrapWidth, tabSize, kept).also { wrapRows = it; wrapsRope = rope; wrapsFolds = folds }
        }

    /** Whether each row is a line, with nothing folded and no line broken. */
    val rowsAreLines: Boolean get() = folds.isEmpty() && wraps == null

    /** How many rows the editor shows: the lines, less the ones folded away, and more for those that are broken. */
    val rowCount: Int get() = wraps?.count ?: if (folds.isEmpty()) rope.lineCount else rows.count

    /** The row that shows [offset]; where a line is broken, the one that begins there. */
    fun rowOf(offset: Int): Int {
        val at = offset.coerceIn(0, rope.length)
        wraps?.let { return it.rowOf(at) }
        val line = rope.lineOf(at)
        return if (folds.isEmpty()) line else rows.rowOf(line)
    }

    /** The line that [row] begins in. */
    fun lineAtRow(row: Int): Int {
        val wraps = wraps ?: return if (folds.isEmpty()) row else rows.lineAt(row)
        return rope.lineOf(wraps.startOf(row))
    }

    /** The last line that [row] shows or that is folded away in it. */
    fun lastLineAtRow(row: Int): Int = if (rowsAreLines) row else rope.lineOf(rowEnd(row))

    /** Where the text of [row] begins. */
    fun rowStart(row: Int): Int = wraps?.startOf(row) ?: rope.lineStart(lineAtRow(row))

    // Where it ends: at the line's end, or where the next row goes on.
    private fun rowEnd(row: Int): Int = rowSegments(row)?.last() ?: rope.lineEnd(lineAtRow(row))

    /** Whether [row] begins with a line, not in the middle of one. */
    fun beginsLine(row: Int): Boolean = wraps == null || rowStart(row).let { it == rope.lineStart(rope.lineOf(it)) }

    /** Whether the line that [row] ends in goes on in the next one. */
    fun goesOn(row: Int): Boolean = wraps?.goesOn(row) == true

    /** By how many columns [row] stands in to go on with a line as far in as it begins; 0 for the row it begins in. */
    fun rowIndent(row: Int): Int = wraps?.indentOf(row) ?: 0

    /** The pieces of text a row shows, see [FoldRows.segments]; null for a plain line in one row. */
    fun rowSegments(row: Int): IntArray? = (wraps ?: return if (folds.isEmpty()) null else rows.segments(row)).segments(row)

    /** The pieces of text that show of [line] and of what is folded away behind it, in however many rows; null where nothing is. */
    fun foldedSegments(line: Int): IntArray? = if (folds.isEmpty()) null else rows.segments(rows.rowOf(line))

    /** What [row] shows, tabs as spaces, with [Folding.PLACEHOLDER] for each fold in it. */
    fun rowText(row: Int): String {
        val segments = rowSegments(row)
        val out = StringBuilder()
        if (segments == null) {
            val line = lineAtRow(row)
            expandInto(rope.lineStart(line), rope.lineEnd(line), 0, out)
            return out.toString()
        }
        var column = rowIndent(row)
        repeat(column) { out.append(' ') }
        var i = 0
        while (i < segments.size) {
            column = expandInto(segments[i], segments[i + 1], column, out)
            i += 2
            if (i < segments.size) {
                out.append(Folding.PLACEHOLDER)
                column += Folding.PLACEHOLDER.length
            }
        }
        return out.toString()
    }

    /** The column of [offset] in the text of its row ([rowText]); inside a fold, its placeholder's start. */
    fun rowColumn(offset: Int): Int {
        return if (rowsAreLines) columnOf(offset) else rowColumn(rowOf(offset), offset)
    }

    /** The column of [offset] in [row], also at its end, where [rowOf] is the row that the line goes on in. */
    fun rowColumn(row: Int, offset: Int): Int {
        val segments = rowSegments(row) ?: return columnOf(offset)
        var column = rowIndent(row)
        var i = 0
        while (i < segments.size) {
            val start = segments[i]
            val end = segments[i + 1]
            if (offset <= end || i + 2 >= segments.size) return columnAfter(start, min(max(offset, start), end), column)
            column = columnAfter(start, end, column)
            i += 2
            if (offset < segments[i]) return column
            column += Folding.PLACEHOLDER.length
        }
        return column
    }

    /** The offset in [row] nearest to [column] of its [rowText]; on a placeholder, the side of it nearer to [column]. */
    fun offsetAtRowColumn(row: Int, column: Int): Int {
        val segments = rowSegments(row) ?: return offsetAtColumn(lineAtRow(row), column)
        var col = rowIndent(row)
        var i = 0
        while (i < segments.size) {
            var at = segments[i]
            val end = segments[i + 1]
            while (at < end) {
                // A sign of two characters is two columns wide, as in [columnOf].
                val behind = min(nextStop(at), end)
                val next = if (rope[at] == '\t') (col / tabSize + 1) * tabSize else col + behind - at
                if (next > column) return if (column - col > next - column) behind else at
                col = next
                at = behind
            }
            i += 2
            // The end of a row is the beginning of the next where the line goes on.
            if (i >= segments.size) return if (goesOn(row)) previousStop(end) else end
            val past = col + Folding.PLACEHOLDER.length
            if (column < past) return if (column - col <= (past - col) / 2) end else segments[i]
            col = past
        }
        return rope.length
    }

    /** The fold whose placeholder covers [column] of [row], or null. */
    fun foldAtRowColumn(row: Int, column: Int): Fold? {
        val segments = rowSegments(row) ?: return null
        var col = rowIndent(row)
        var i = 0
        while (i + 2 < segments.size) {
            col = columnAfter(segments[i], segments[i + 1], col)
            if (column >= col && column < col + Folding.PLACEHOLDER.length) return rows.outer.firstOrNull { it.start == segments[i + 1] }
            col += Folding.PLACEHOLDER.length
            i += 2
        }
        return null
    }

    /** Folds [region]: carets and selection ends inside it go to its start. */
    fun fold(region: Fold): Boolean = fold(listOf(region))

    /** Folds every one of [regions], as [fold] does one. */
    fun fold(regions: List<Fold>): Boolean {
        finishComposition()
        val valid = regions.filter { it.start in 0..it.end && it.end <= rope.length && rope.lineOf(it.start) < rope.lineOf(it.end) && it !in folds }
        if (valid.isEmpty()) return false
        val next = (folds + valid).sortedWith(compareBy({ it.start }, { -it.end }))
        val moved = selections.map { sel ->
            fun out(p: Int): Int {
                for (f in valid) if (p > f.start && p < f.end) return f.start
                return p
            }
            Selection(out(sel.anchor), out(sel.head))
        }
        folds = next
        putSelections(moved, primaryIndex)
        return true
    }

    /** Unfolds the outermost fold that [offset] is in or at either side of; whether there was one. */
    fun unfoldAt(offset: Int): Boolean {
        val shown = rows.outer.lastOrNull { it.start <= offset && offset <= it.end } ?: return false
        return unfold(shown)
    }

    /** Unfolds [region]; whether it was folded. */
    fun unfold(region: Fold): Boolean {
        if (region !in folds) return false
        folds = folds - region
        version++
        return true
    }

    /** Unfolds everything. */
    fun unfoldAll(): Boolean {
        if (folds.isEmpty()) return false
        folds = emptyList()
        version++
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Bookmarks
    // -----------------------------------------------------------------------------------------

    /** The marked lines (IntelliJ's F11), sorted; they go along with what is written before them. */
    var bookmarks: List<Int> = emptyList()
        private set

    /** Marks [line], or takes its mark away. */
    fun toggleBookmark(line: Int) {
        if (line !in 0 until rope.lineCount) return
        bookmarks = if (line in bookmarks) bookmarks - line else (bookmarks + line).sorted()
        version++
    }

    /** Marks the lines that [marks] mean in this text and no others; one that is gone keeps its number. */
    fun setBookmarks(marks: List<Bookmark>) {
        bookmarks = linesOf(marks, rope)
        version++
    }

    /** The lines at which a program that is debugged stops, sorted; they go along like the [bookmarks]. */
    var breakpoints: List<Int> = emptyList()
        private set

    /** What has to be true for a program to stop, by line, for those [breakpoints] that ask for something. */
    var breakpointConditions: Map<Int, String> = emptyMap()
        private set

    /** Has a program stop at [line], or no more. */
    fun toggleBreakpoint(line: Int) {
        if (line !in 0 until rope.lineCount) return
        breakpoints = if (line in breakpoints) breakpoints - line else (breakpoints + line).sorted()
        breakpointConditions = breakpointConditions - line
        version++
    }

    /** Has a program stop at [line] where [condition] is true, or whenever it comes there if that is blank. */
    fun setBreakpoint(line: Int, condition: String) {
        if (line !in 0 until rope.lineCount) return
        if (line !in breakpoints) breakpoints = (breakpoints + line).sorted()
        // The session keeps it in a line of its own, parted by tabs.
        val said = condition.replace(Regex("[\\t\\n\\r]+"), " ").trim()
        breakpointConditions = if (said.isEmpty()) breakpointConditions - line else breakpointConditions + (line to said)
        version++
    }

    /** Has a program stop at the lines that [all] mean in this text and at no others, as [setBookmarks] marks them. */
    fun setBreakpoints(all: List<Breakpoint>) {
        breakpoints = linesOf(all.map { it.mark }, rope)
        breakpointConditions = all.filter { it.condition.isNotEmpty() }.associate { linesOf(listOf(it.mark), rope).single() to it.condition }
        version++
    }

    // What belongs to places in the text goes along with a change made in [before].
    private fun moveMarks(before: Rope, edits: List<Edit>?) {
        moveFolds(before, edits)
        if (bookmarks.isNotEmpty()) bookmarks = moveLines(bookmarks, before, rope, edits)
        if (breakpointConditions.isNotEmpty()) {
            val moved = HashMap<Int, String>()
            for ((line, condition) in breakpointConditions) moveLines(listOf(line), before, rope, edits).firstOrNull()?.let { moved[it] = condition }
            breakpointConditions = moved
        }
        if (breakpoints.isNotEmpty()) breakpoints = moveLines(breakpoints, before, rope, edits)
    }

    // Moves the folds along with [edits] made in [before] (null: the text was replaced at once,
    // as undo does, and the change is where the two texts differ); a fold that an edit touches
    // unfolds.
    private fun moveFolds(before: Rope, edits: List<Edit>?) {
        if (folds.isEmpty()) return
        val starts: IntArray
        val ends: IntArray
        val lengths: IntArray
        if (edits != null) {
            starts = IntArray(edits.size) { edits[it].start }
            ends = IntArray(edits.size) { edits[it].end }
            lengths = IntArray(edits.size) { edits[it].text.length }
        } else {
            val shared = before.sharedEnds(rope)
            val prefix = (shared ushr 32).toInt()
            val suffix = (shared and 0xFFFFFFFFL).toInt()
            starts = intArrayOf(prefix)
            ends = intArrayOf(before.length - suffix)
            lengths = intArrayOf(rope.length - suffix - prefix)
        }
        val kept = ArrayList<Fold>(folds.size)
        for (f in folds) {
            var delta = 0
            var touched = false
            for (i in starts.indices) {
                if (starts[i] <= f.end && ends[i] >= f.start) { touched = true; break }
                if (ends[i] < f.start) delta += lengths[i] - (ends[i] - starts[i])
            }
            if (touched) continue
            val moved = Fold(f.start + delta, f.end + delta)
            if (moved.end <= rope.length && rope.lineOf(moved.start) < rope.lineOf(moved.end)) kept.add(moved)
        }
        folds = kept
    }

    // A caret or a selection end inside a fold unfolds it, as moving there in IntelliJ does.
    private fun openFoldsAtSelections() {
        if (folds.isEmpty()) return
        val open = folds.filter { f -> selections.any { (it.anchor > f.start && it.anchor < f.end) || (it.head > f.start && it.head < f.end) } }
        if (open.isNotEmpty()) folds = folds - open.toSet()
    }

    // Where a motion that ended at [offset] stops: not inside a fold, but past it the way it went.
    private fun outOfFolds(offset: Int, forward: Boolean): Int {
        val f = rows.around(offset) ?: return offset
        return if (forward) f.end else f.start
    }

    // Appends the text from [start] to [end] with tabs as spaces, from [column]; the column after it.
    private fun expandInto(start: Int, end: Int, column: Int, out: StringBuilder): Int {
        var col = column
        for (i in start until end) {
            val c = rope[i]
            if (c == '\t') {
                val spaces = tabSize - col % tabSize
                repeat(spaces) { out.append(' ') }
                col += spaces
            } else {
                out.append(c)
                col++
            }
        }
        return col
    }

    private fun columnAfter(start: Int, end: Int, column: Int): Int {
        var col = column
        for (i in start until end) col = if (rope[i] == '\t') (col / tabSize + 1) * tabSize else col + 1
        return col
    }

    // -----------------------------------------------------------------------------------------
    // Positions
    // -----------------------------------------------------------------------------------------

    /** The column of [offset] in its line, with tabs taken to the next stop. */
    fun columnOf(offset: Int): Int {
        val start = rope.lineStart(rope.lineOf(offset))
        var column = 0
        for (i in start until offset) column = if (rope[i] == '\t') (column / tabSize + 1) * tabSize else column + 1
        return column
    }

    /** The offset in line [line] that is nearest to [column], or the line's end if it is shorter. */
    fun offsetAtColumn(line: Int, column: Int): Int {
        val start = rope.lineStart(line)
        val end = rope.lineEnd(line)
        var at = start
        var col = 0
        while (at < end) {
            val behind = nextStop(at)
            // A sign of two characters is two columns wide, as in [columnOf].
            val next = if (rope[at] == '\t') (col / tabSize + 1) * tabSize else col + behind - at
            // Past the middle of a tab or a character, the caret goes after it.
            if (next > column) return if (column - col > next - column) behind else at
            col = next
            at = behind
        }
        return end
    }

    private val indentWidth: Int get() = if (indentUnit == "\t") tabSize else max(1, indentUnit.length)

    // The caret stop before [offset]: a surrogate pair and a "\r\n" are one step.
    private fun previousStop(offset: Int): Int {
        if (offset <= 0) return 0
        return if (isInsidePair(offset - 1)) offset - 2 else offset - 1
    }

    private fun nextStop(offset: Int): Int {
        if (offset >= rope.length) return rope.length
        return if (isInsidePair(offset + 1)) offset + 2 else offset + 1
    }

    // Whether [offset] is between the halves of an emoji or of a line break from Windows, where nothing may end.
    private fun isInsidePair(offset: Int): Boolean {
        if (offset <= 0 || offset >= rope.length) return false
        val a = rope[offset - 1]
        val b = rope[offset]
        return a.isHighSurrogate() && b.isLowSurrogate() || a == '\r' && b == '\n'
    }

    private fun wordRight(offset: Int): Int {
        if (offset >= rope.length) return rope.length
        val lineEnd = rope.lineEnd(rope.lineOf(offset))
        if (offset >= lineEnd) return nextStop(offset)
        var at = offset
        while (at < lineEnd && classOf(rope[at]) == SPACE) at++
        if (at == lineEnd) return at
        val kind = classOf(rope[at])
        while (at < lineEnd && classOf(rope[at]) == kind) at++
        return at
    }

    private fun wordLeft(offset: Int): Int {
        if (offset <= 0) return 0
        val lineStart = rope.lineStart(rope.lineOf(offset))
        if (offset == lineStart) return previousStop(offset)
        var at = offset
        while (at > lineStart && classOf(rope[at - 1]) == SPACE) at--
        if (at == lineStart) return at
        val kind = classOf(rope[at - 1])
        while (at > lineStart && classOf(rope[at - 1]) == kind) at--
        return at
    }

    private fun smartLineStart(offset: Int): Int {
        val line = rope.lineOf(offset)
        val start = rope.lineStart(line)
        val end = rope.lineEnd(line)
        var text = start
        while (text < end && classOf(rope[text]) == SPACE) text++
        return if (offset == text) start else text
    }

    // -----------------------------------------------------------------------------------------
    // Applying changes
    // -----------------------------------------------------------------------------------------

    private class Replacement(
        val start: Int,
        val end: Int,
        val text: String,
        val anchorInText: Int = text.length,
        val headInText: Int = anchorInText,
    )

    // Replaces something at every selection: [change] says what for each, null for nothing.
    private fun replaceSelections(group: Group, change: (Selection) -> Replacement?) {
        val edits = ArrayList<Edit>(selections.size)
        val after = ArrayList<Selection>(selections.size)
        var delta = 0
        var lastEnd = 0
        for (sel in selections) {
            val r = change(sel)
            if (r == null) {
                after.add(Selection(sel.anchor + delta, sel.head + delta))
                continue
            }
            // Two carets next to each other can reach for the same character: it goes once.
            val start = max(r.start, lastEnd)
            val end = max(r.end, start)
            edits.add(Edit(start, end, r.text))
            val newStart = start + delta
            after.add(Selection(newStart + r.anchorInText, newStart + r.headInText))
            delta += r.text.length - (end - start)
            lastEnd = end
        }
        val other = edits.singleOrNull()?.takeIf { selections.size == 1 }?.let { goesWith?.invoke(it) }
        if (other != null && other.end < edits[0].start) {
            val moved = other.text.length - (other.end - other.start)
            edits.add(0, other)
            after[0] = Selection(after[0].anchor + moved, after[0].head + moved)
        } else if (other != null && other.start > edits[0].end) {
            edits.add(other)
        }
        commit(edits, after, primaryIndex, group)
    }

    // Applies [edits] (sorted, not overlapping, in the current text), puts [after] in place
    // (offsets in the new text) and records the step.
    private fun commit(edits: List<Edit>, after: List<Selection>, primary: Int, group: Group) {
        val wanted = edits.filter { it.start != it.end || it.text.isNotEmpty() }
        val changes = fixed?.allowed(rope, wanted) ?: wanted
        if (changes !== wanted) {
            if (changes.isEmpty()) return
            commit(changes, selections.map { caretAfter(it, changes) }, primary, group)
            return
        }
        if (changes.isEmpty()) {
            putSelections(after, primary)
            return
        }
        val before = rope
        val beforeSelections = selections
        val beforePrimary = primaryIndex
        rope = applyEdits(rope, changes)
        moveMarks(before, changes)
        putSelections(after, primary)
        lastEditOffset = selections[primaryIndex].head
        lastEditTime = clock()
        record(before, beforeSelections, beforePrimary, group, changes[0].start)
        tellEdit(before, changes)
        onTextChange?.invoke(rope, rope.lineOf(changes[0].start))
    }

    private fun reachesFixed(edits: List<Edit>): Boolean = fixed?.let { it.allowed(rope, edits) !== edits } ?: false

    // Where a selection is after [edits], which are not all that was to be done to it: a caret behind what was written there.
    private fun caretAfter(selection: Selection, edits: List<Edit>): Selection {
        val first = edits.firstOrNull { it.end >= selection.start && it.start <= selection.end }
            ?: return Selection(mapThrough(selection.anchor, edits), mapThrough(selection.head, edits))
        return Selection(mapThrough(first.start, edits, stickLeft = true) + first.text.length)
    }

    private fun record(before: Rope, beforeSelections: List<Selection>, beforePrimary: Int, group: Group, from: Int) {
        redoStack.clear()
        val now = clock()
        val top = undoStack.lastOrNull()
        // Typing on where the last typing stopped, soon after it, adds to that step.
        if (group != Group.None && top != null && top.group == group && now - top.time <= groupMillis &&
            top.after === before && top.afterSelections == beforeSelections
        ) {
            top.after = rope
            top.afterSelections = selections
            top.afterPrimary = primaryIndex
            top.time = now
            top.fromOffset = min(top.fromOffset, from)
            return
        }
        undoStack.add(Transaction(before, beforeSelections, beforePrimary, rope, selections, primaryIndex, group, now, from))
        if (undoStack.size > MAX_HISTORY) undoStack.removeAt(0)
    }

    // Sorts, clamps and merges [list] into [selections]; the primary follows its selection.
    private fun putSelections(list: List<Selection>, primary: Int) {
        val length = rope.length
        val order = list.indices.sortedWith(compareBy({ min(list[it].anchor, list[it].head) }, { max(list[it].anchor, list[it].head) }))
        val merged = ArrayList<Selection>(list.size)
        var newPrimary = 0
        for (index in order) {
            val raw = list[index]
            val sel = Selection(raw.anchor.coerceIn(0, length), raw.head.coerceIn(0, length), raw.goalColumn)
            val last = merged.lastOrNull()
            if (last != null && (sel.start < last.end || sel.start == last.start || (sel.start == last.end && (sel.isEmpty || last.isEmpty)))) {
                val start = min(last.start, sel.start)
                val end = max(last.end, sel.end)
                val joined = if (last.isReversed) Selection(end, start) else Selection(start, end, if (start == end) last.goalColumn else -1)
                merged[merged.size - 1] = joined
                if (index == primary) newPrimary = merged.size - 1
            } else {
                merged.add(sel)
                if (index == primary) newPrimary = merged.size - 1
            }
        }
        selections = merged.ifEmpty { listOf(Selection(0)) }
        primaryIndex = newPrimary.coerceIn(0, selections.size - 1)
        openFoldsAtSelections()
        version++
    }

    private enum class Group { None, Typing, Deleting, Elsewhere }

    private class Transaction(
        val before: Rope,
        val beforeSelections: List<Selection>,
        val beforePrimary: Int,
        var after: Rope,
        var afterSelections: List<Selection>,
        var afterPrimary: Int,
        val group: Group,
        var time: Long,
        var fromOffset: Int,
    )

    private companion object {
        const val MAX_HISTORY = 1000
        const val HISTORY_FORMAT = "kpui-history-1"
        const val HISTORY_CHARACTERS = 2_000_000
        const val SPACE = 0
        const val PUNCTUATION = 1
        const val WORD = 2
        const val BREAK = 3
        val PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"', '\'' to '\'')
        const val BRACKET_OPENERS = "([{"
        const val CLOSERS = ")]}\"'"
        private val start = TimeSource.Monotonic.markNow()
        val monotonicMillis: () -> Long = { start.elapsedNow().inWholeMilliseconds }

        fun classOf(c: Char): Int = when {
            c == ' ' || c == '\t' -> SPACE
            c == '\n' || c == '\r' -> BREAK
            isWordChar(c) -> WORD
            else -> PUNCTUATION
        }

        fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c.isSurrogate()
    }
}

/** [this] with [edits] applied; they are sorted, do not overlap and refer to this rope's offsets. */
internal fun applyEdits(rope: Rope, edits: List<Edit>): Rope {
    var result = rope
    for (i in edits.indices.reversed()) {
        val e = edits[i]
        result = result.delete(e.start, e.end).insert(e.start, e.text)
    }
    return result
}

/**
 * Where [offset] ends up after [edits]. A position inside a replaced range stays inside the new
 * text; one exactly where text is inserted goes after it, or stays before it with [stickLeft].
 */
internal fun mapThrough(offset: Int, edits: List<Edit>, stickLeft: Boolean = false): Int {
    var delta = 0
    for (e in edits) {
        if (e.start > offset) break
        val change = e.text.length - (e.end - e.start)
        if (e.start == e.end) {
            if (e.start < offset || !stickLeft) delta += change
        } else if (e.end <= offset) {
            delta += change
        } else if (e.start < offset) {
            return e.start + delta + min(offset - e.start, e.text.length)
        } else {
            break
        }
    }
    return offset + delta
}

private fun Rope.getOrSpace(index: Int): Char = if (index in 0 until length) this[index] else ' '
