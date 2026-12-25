package dev.kpui.editor.model

/** What stays of a [Conflict]. */
enum class ConflictSide {
    /** The lines of the branch that is checked out. */
    Mine,

    /** The lines of the branch that comes in. */
    Theirs,

    /** Both, in the order they stand in. */
    Both,
}

/** What stood in the place of a [Conflict] before: the lines [from] up to [to] of [text], none where both sides put something new there. */
class BeforeConflict(val text: Rope, val from: Int, val to: Int) {
    /** Whether nothing stood there. */
    val isEmpty: Boolean get() = from >= to

    override fun toString(): String = if (isEmpty) "" else text.substring(text.lineStart(from), if (to < text.lineCount) text.lineStart(to) else text.length)
}

/**
 * A place where a merge found other lines on both sides, as Git marks it in the file: the lines
 * [fromLine] up to [toLine] with the marks, the characters [start] up to [end]. The lines after
 * the first mark are mine, those after [middleLine] theirs, and between [baseLine], where Git was
 * asked to write that too (`-1` where not), and the middle stands what both changed. [mine] and
 * [theirs] are what the marks call the two: a branch, "HEAD", or a commit.
 *
 * In a rebase ([isRebased]) Git has the two the other way round, since it stands on the other branch
 * and takes in one of my commits after another: mine are the lines after the middle then.
 */
class Conflict internal constructor(
    val fromLine: Int, val toLine: Int, val baseLine: Int, val middleLine: Int,
    val start: Int, val end: Int, firstName: String, secondName: String,
    private val firstText: String, private val secondText: String, val isRebased: Boolean = false,
    internal val baseText: String? = null,
) {
    val mine: String = if (isRebased) secondName else firstName
    val theirs: String = if (isRebased) firstName else secondName

    /** The text that [side] leaves in the place of all of it. */
    fun keep(side: ConflictSide): String = when (side) {
        ConflictSide.Both -> firstText + secondText
        else -> if ((side == ConflictSide.Mine) != isRebased) firstText else secondText
    }

    /** Whose the line [line] is; `null` for a mark, for what both changed, and outside of it. */
    fun sideOf(line: Int): ConflictSide? = when {
        line <= fromLine || line >= toLine - 1 || line == middleLine -> null
        line > middleLine -> if (isRebased) ConflictSide.Mine else ConflictSide.Theirs
        baseLine < 0 || line < baseLine -> if (isRebased) ConflictSide.Theirs else ConflictSide.Mine
        else -> null
    }

    companion object {
        /**
         * What stood in the place of each of [conflicts], which are all of those in [text], before
         * both sides changed it, in their order. The marks say it where Git wrote it between them;
         * else it is found in [base], the file as it was before the two sides went apart (with plain
         * line breaks), by what became of its lines on each side. `null` where neither is known.
         */
        fun before(text: String, conflicts: List<Conflict>, base: Rope?): List<BeforeConflict?> {
            if (conflicts.isEmpty()) return emptyList()
            if (base == null || conflicts.all { it.baseText != null }) return conflicts.map { it.marked() }
            val old = base.toString()
            val mine = placesIn(old, text, conflicts, ConflictSide.Mine)
            val theirs = placesIn(old, text, conflicts, ConflictSide.Theirs)
            return List(conflicts.size) {
                conflicts[it].marked() ?: BeforeConflict(base, minOf(mine[it].first, theirs[it].first), maxOf(mine[it].second, theirs[it].second))
            }
        }

        private fun Conflict.marked(): BeforeConflict? = baseText?.replace("\r\n", "\n")?.let { BeforeConflict(Rope.of(it), 0, it.lineTotal()) }

        // From which line of old up to which one each conflict's lines of one side come from.
        private fun placesIn(old: String, text: String, conflicts: List<Conflict>, side: ConflictSide): List<Pair<Int, Int>> {
            // The file as if that side had been kept everywhere, and where its lines are in that.
            val kept = StringBuilder(text.length)
            val froms = IntArray(conflicts.size)
            val tos = IntArray(conflicts.size)
            var taken = 0
            var line = 0
            for ((index, conflict) in conflicts.withIndex()) {
                line += text.countBreaks(taken, conflict.start)
                kept.append(text, taken, conflict.start)
                val lines = conflict.keep(side)
                kept.append(lines)
                froms[index] = line
                tos[index] = line + lines.lineTotal()
                line += lines.countBreaks(0, lines.length)
                taken = conflict.end
            }
            kept.append(text, taken, text.length)
            val changes = lineChanges(old, kept.toString().replace("\r\n", "\n"))
            return List(conflicts.size) { index ->
                val from = froms[index]
                val to = tos[index]
                // How much longer the changes so far made the text, and what those at the conflict had there before.
                var longer = 0
                var first = 0
                var last = -1
                var reached = -1
                for (change in changes) {
                    if (change.fromLine > to) break
                    val start = change.fromLine - longer
                    val end = start + change.old.lineTotal()
                    if (change.toLine >= from) {
                        // The conflict may begin above the first change or in the middle of it.
                        if (last < 0) first = minOf(start, from - longer)
                        last = end
                        reached = change.toLine
                    }
                    longer = change.toLine - end
                }
                if (last < 0) from - longer to to - longer
                else first to if (reached >= to) last else to - longer
            }
        }

        private fun String.countBreaks(from: Int, to: Int): Int {
            var count = 0
            for (at in from until to) if (this[at] == '\n') count++
            return count
        }

        /** The conflicts in [text], from the top, of a merge or a rebase ([isRebased]); marks that do not belong together are text. */
        fun allIn(text: String, isRebased: Boolean = false): List<Conflict> {
            var at = markAt(text, "<<<<<<<", 0)
            if (at < 0) return emptyList()
            val out = ArrayList<Conflict>()
            var line = 0
            var counted = 0
            while (at >= 0) {
                while (counted < at) if (text[counted++] == '\n') line++
                val found = read(text, at, line, isRebased)
                if (found != null) out += found
                at = markAt(text, "<<<<<<<", found?.end ?: (at + 1))
            }
            return out
        }

        // The conflict whose first mark is at [start], or null where another begins or the text ends before it does.
        private fun read(text: String, start: Int, fromLine: Int, isRebased: Boolean): Conflict? {
            var line = fromLine
            var at = start
            var base = -1
            var baseLine = -1
            var middle = -1
            var middleLine = -1
            while (true) {
                val next = after(text, at)
                if (line > fromLine) when {
                    isMark(text, at, "<<<<<<<") -> return null
                    isMark(text, at, "|||||||") && middle < 0 && base < 0 -> {
                        base = at
                        baseLine = line
                    }
                    isMark(text, at, "=======") && middle < 0 -> {
                        middle = at
                        middleLine = line
                    }
                    isMark(text, at, ">>>>>>>") -> {
                        if (middle < 0) return null
                        return Conflict(
                            fromLine, line + 1, baseLine, middleLine, start, next, nameAt(text, start), nameAt(text, at),
                            text.substring(after(text, start), if (base < 0) middle else base), text.substring(after(text, middle), at), isRebased,
                            if (base < 0) null else text.substring(after(text, base), middle),
                        )
                    }
                }
                if (next >= text.length) return null
                at = next
                line++
            }
        }

        // The start of the line after the one that starts at [at], or the text's end.
        private fun after(text: String, at: Int): Int = text.indexOf('\n', at).let { if (it < 0) text.length else it + 1 }

        private fun markAt(text: String, mark: String, from: Int): Int {
            var at = text.indexOf(mark, from)
            while (at >= 0 && !((at == 0 || text[at - 1] == '\n') && isMark(text, at, mark))) at = text.indexOf(mark, at + 1)
            return at
        }

        // Seven of them and no more, with a name after a space or nothing: a line of a heading's underline is none.
        private fun isMark(text: String, at: Int, mark: String): Boolean =
            text.startsWith(mark, at) && (at + mark.length == text.length || text[at + mark.length] in " \r\n")

        private fun nameAt(text: String, at: Int): String = text.substring(at + 7, after(text, at)).trim()
    }
}
