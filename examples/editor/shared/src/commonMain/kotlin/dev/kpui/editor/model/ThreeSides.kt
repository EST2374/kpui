package dev.kpui.editor.model

/**
 * The two sides of a merge with what is made of them in the middle, line by line beside each
 * other: [mine] and [theirs] are the file as each side has it, [result] what the merge has now.
 * In the place of a conflict that is not solved yet the result has what stood there before, if
 * that is known. A row has a line of each, or none where another one has more to say there.
 */
class ThreeSides private constructor(
    val mine: Rope, val result: Rope, val theirs: Rope,
    /** Where the three are not the same, from the top. */
    val blocks: List<Block>,
    private val lines: IntArray,
) {
    /**
     * A run of rows, [firstRow] up to [toRow], where [mine] or [theirs] is other than the result.
     * [conflict] is the number of the conflict that is to be solved here, `-1` for none.
     */
    class Block(val firstRow: Int, val toRow: Int, val conflict: Int, val mine: Boolean, val theirs: Boolean)

    /** How many rows there are. */
    val size: Int get() = lines.size / 3

    /** The line of [mine] in the row [row], or `-1`. */
    fun mineAt(row: Int): Int = lines[row * 3]

    /** The line of [result] in the row [row], or `-1`. */
    fun resultAt(row: Int): Int = lines[row * 3 + 1]

    /** The line of [theirs] in the row [row], or `-1`. */
    fun theirsAt(row: Int): Int = lines[row * 3 + 2]

    /** The block that the row [row] is in, or `null` where all three are the same. */
    fun blockAt(row: Int): Block? = blocks.binarySearch { if (it.toRow <= row) -1 else if (it.firstRow > row) 1 else 0 }.let { blocks.getOrNull(it) }

    // The lines from up to to of the result, and those in their place on the side of a change; or a conflict.
    private class Span(val from: Int, val to: Int, val side: Int, val longer: Int, val conflict: Int = -1)

    companion object {
        /**
         * Lays the sides beside [text], the file as it is with the marks of [conflicts], in
         * whose place [before] stood ([Conflict.before]).
         */
        fun of(text: String, conflicts: List<Conflict>, before: List<BeforeConflict?>, mine: Rope, theirs: Rope): ThreeSides {
            val spans = ArrayList<Span>()
            val middle = StringBuilder(text.length)
            var taken = 0
            var line = 0
            fun add(part: String) {
                middle.append(part)
                line += part.count { it == '\n' }
            }
            for ((index, conflict) in conflicts.withIndex()) {
                add(text.substring(taken, conflict.start).replace("\r\n", "\n"))
                val from = line
                val was = before.getOrNull(index)?.toString().orEmpty()
                // The last line of a file may end without a break, and more may come after it here.
                add(if (was.isEmpty() || was.endsWith('\n')) was else was + "\n")
                spans += Span(from, line, -1, 0, index)
                taken = conflict.end
            }
            add(text.substring(taken).replace("\r\n", "\n"))
            val result = middle.toString()
            for ((side, other) in listOf(mine, theirs).withIndex()) {
                var longer = 0
                for (change in lineChanges(result, other.toString())) {
                    val from = change.fromLine - longer
                    val to = from + change.old.lineTotal()
                    val more = change.toLine - change.fromLine - (to - from)
                    spans += Span(from, to, side, more)
                    longer += more
                }
            }
            spans.sortWith(compareBy({ it.from }, { it.to }))
            return lay(Rope.of(result), mine, theirs, spans)
        }

        // Two changes are one place where they share lines, or where both only put some in. What touches
        // a conflict and only puts something in, or took all out, is a part of it.
        private fun Span.meets(from: Int, to: Int, hasConflict: Boolean): Boolean =
            this.from < to || this.from == to && (this.from == this.to || from == to) && (from == this.to || hasConflict || conflict >= 0)

        private fun lay(result: Rope, mine: Rope, theirs: Rope, spans: List<Span>): ThreeSides {
            val rows = IntRows(result.lineCount + 64)
            val blocks = ArrayList<Block>()
            // How many lines each side has more than the result, down to where the rows are.
            val longer = IntArray(2)
            var line = 0
            fun same(to: Int) {
                while (line < to) {
                    rows.add(line + longer[0], line, line + longer[1])
                    line++
                }
            }
            var at = 0
            while (at < spans.size) {
                val from = spans[at].from
                var to = spans[at].to
                same(from)
                val first = rows.size
                var conflict = -1
                val starts = intArrayOf(from + longer[0], from + longer[1])
                val changed = BooleanArray(2)
                while (at < spans.size && spans[at].meets(from, to, conflict >= 0)) {
                    val span = spans[at++]
                    to = maxOf(to, span.to)
                    if (span.conflict >= 0 && conflict < 0) conflict = span.conflict
                    if (span.side >= 0) {
                        longer[span.side] += span.longer
                        changed[span.side] = true
                    }
                }
                val counts = intArrayOf(to + longer[0] - starts[0], to - from, to + longer[1] - starts[1])
                for (row in 0 until counts.max()) {
                    rows.add(if (row < counts[0]) starts[0] + row else -1, if (row < counts[1]) from + row else -1, if (row < counts[2]) starts[1] + row else -1)
                }
                line = to
                blocks += Block(first, rows.size, conflict, changed[0], changed[1])
            }
            same(result.toString().lineTotal())
            return ThreeSides(mine, result, theirs, blocks, rows.toArray())
        }
    }

    private class IntRows(rows: Int) {
        private var lines = IntArray(rows * 3)
        var size = 0
            private set

        fun add(mine: Int, result: Int, theirs: Int) {
            if (size * 3 == lines.size) lines = lines.copyOf(lines.size * 2)
            lines[size * 3] = mine
            lines[size * 3 + 1] = result
            lines[size * 3 + 2] = theirs
            size++
        }

        fun toArray(): IntArray = lines.copyOf(size * 3)
    }
}
