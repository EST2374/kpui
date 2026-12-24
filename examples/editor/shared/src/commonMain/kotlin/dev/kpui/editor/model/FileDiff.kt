package dev.kpui.editor.model

/** A row of a [FileDiff]: a line of the file, or lines left out because nothing changed near them. */
sealed class DiffRow {
    /** A line with its number in the old and in the new text, from 0; -1 in the one that does not have it. */
    data class Line(val old: Int, val new: Int) : DiffRow() {
        /** Whether the line is new. */
        val isAdded: Boolean get() = old < 0

        /** Whether the line is gone. */
        val isRemoved: Boolean get() = new < 0
    }

    /** [count] lines that are the same in both, the first of them line [new] of the new text. */
    data class Gap(val new: Int, val count: Int) : DiffRow()
}

/**
 * How [new] differs from [old], for reading from top to bottom: the lines that are gone, those
 * that took their place, and some around them. How lines end is not looked at.
 */
class FileDiff(old: String, new: String) {
    /** The texts, with plain line breaks: what [DiffRow.Line] counts the lines of. */
    val old: Rope = Rope.of(old.replace("\r\n", "\n"))
    val new: Rope = Rope.of(new.replace("\r\n", "\n"))

    private val changes = lineChanges(this.old.toString(), this.new.toString())
    private val lines = this.new.toString().lineTotal()

    // How the old text ends its lines; a single line has no say in it.
    private val windowsBreaks = "\r\n" in if ('\n' in old) old else new

    /**
     * The line of the old text that each change starts at, from the top: what a change is known
     * by, since it stays the same while others are made and undone in the new text.
     */
    val changeStarts: List<Int> = ArrayList<Int>(changes.size).also { starts ->
        // The lines that the changes before made the new text longer by.
        var longer = 0
        for (change in changes) {
            starts += change.fromLine - longer
            longer += change.toLine - change.fromLine - change.old.lineTotal()
        }
    }

    /**
     * Whether [part] gives a text that can stand for the file: not where a character was in no
     * encoding that is read here, and not where the old lines end now in one way, now in another.
     */
    val splits: Boolean = '\uFFFD' !in old && '\uFFFD' !in new &&
        !("\r\n" in old && old.indices.any { old[it] == '\n' && (it == 0 || old[it - 1] != '\r') })

    /** How many lines are new, and how many are gone. */
    val added: Int = changes.sumOf { it.toLine - it.fromLine }
    val removed: Int = changes.sumOf { it.old.lineTotal() }

    /**
     * The rows to show: every line that differs and [around] of those before and after it. A
     * [DiffRow.Gap] stands for the others, unless its first line is in [opened].
     */
    fun rows(around: Int = 3, opened: Set<Int> = emptySet()): List<DiffRow> {
        val out = ArrayList<DiffRow>()
        // The next line of each text.
        var before = 0
        var now = 0
        fun same(until: Int, after: Int) {
            val lead = if (out.isEmpty()) 0 else around
            val gap = DiffRow.Gap(now + lead, until - now - lead - after)
            // One line takes no more room than what says that it is left out.
            val hides = gap.count > 1 && gap.new !in opened
            while (now < until) {
                if (hides && now == gap.new) {
                    out += gap
                    now += gap.count
                    before += gap.count
                } else {
                    out += DiffRow.Line(before++, now++)
                }
            }
        }
        for (change in changes) {
            same(change.fromLine, after = around)
            repeat(change.old.lineTotal()) { out += DiffRow.Line(before++, -1) }
            while (now < change.toLine) out += DiffRow.Line(-1, now++)
        }
        if (changes.isNotEmpty()) same(lines, after = 0)
        return out
    }

    /** The change that [row] belongs to, by its line in [changeStarts], or -1 for a line that is the same in both. */
    fun changeOf(row: DiffRow.Line): Int {
        if (!row.isAdded && !row.isRemoved) return -1
        var low = 0
        var high = changes.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            val from = if (row.isRemoved) changeStarts[middle] else changes[middle].fromLine
            if (from <= (if (row.isRemoved) row.old else row.new)) low = middle else high = middle - 1
        }
        return changeStarts[low]
    }

    /** The old text with the changes in it, but for those that start at the lines [leftOut] ([changeStarts]). Its lines end as the old ones do. */
    fun part(leftOut: Set<Int>): String {
        val before = old.toString()
        val after = new.toString()
        val out = StringBuilder(after.length)
        // Up to where the old text is taken over, and how far the new one is ahead of it.
        var taken = 0
        var ahead = 0
        for ((index, change) in changes.withIndex()) {
            val start = change.start - ahead
            out.append(before, taken, start)
            if (changeStarts[index] in leftOut) out.append(change.old) else out.append(after, change.start, change.end)
            taken = start + change.old.length
            ahead += change.end - change.start - change.old.length
        }
        out.append(before, taken, before.length)
        return if (windowsBreaks) out.toString().replace("\n", "\r\n") else out.toString()
    }

    // The lines of a text; what follows its last line break is one only when there is something.
    private fun String.lineTotal(): Int = count { it == '\n' } + if (isEmpty() || endsWith('\n')) 0 else 1
}
