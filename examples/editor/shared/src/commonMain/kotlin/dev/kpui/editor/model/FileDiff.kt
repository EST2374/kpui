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

/** A line of a change: the change by its line in [FileDiff.changeStarts], and which of its lines, counted from its first one that is gone. */
data class ChangedLine(val change: Int, val at: Int)

/**
 * What of a [FileDiff] stays out where only a part of it is wanted: whole [changes], by their
 * lines in [FileDiff.changeStarts], and of other changes some of their [lines] ([ChangedLine.at]).
 */
data class LeftOut(val changes: Set<Int> = emptySet(), val lines: Map<Int, Set<Int>> = emptyMap()) {
    /** Whether everything goes in. */
    val isNothing: Boolean get() = changes.isEmpty() && lines.isEmpty()

    /** Whether [line] stays out. */
    operator fun contains(line: ChangedLine): Boolean = line.change in changes || line.at in lines[line.change].orEmpty()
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

    /** The line [row] of the change it belongs to, or `null` for one that is the same in both. */
    fun changedLine(row: DiffRow.Line): ChangedLine? {
        val start = changeOf(row)
        if (start < 0) return null
        val change = changes[changeStarts.binarySearch(start)]
        return ChangedLine(start, if (row.isRemoved) row.old - start else change.old.lineTotal() + row.new - change.fromLine)
    }

    /** How many lines the change that starts at [start] has, those that are gone and those that are new. */
    fun lineCount(start: Int): Int = changes[changeStarts.binarySearch(start)].let { it.old.lineTotal() + it.toLine - it.fromLine }

    /** What is gone and what is new in the change that starts at [start]: while both stay the same, so does what its [ChangedLine]s mean. */
    fun texts(start: Int): Pair<String, String> = changes[changeStarts.binarySearch(start)].let { it.old to new.substring(it.start, it.end) }

    /** [leftOut] with [lines] put in or, unless they [go], left out as well. */
    fun choose(leftOut: LeftOut, lines: Collection<ChangedLine>, go: Boolean): LeftOut {
        val whole = HashSet(leftOut.changes)
        val some = HashMap(leftOut.lines)
        for ((start, chosen) in lines.groupBy({ it.change }, { it.at })) {
            val all = 0 until lineCount(start)
            val out = HashSet(if (start in whole) all.toSet() else some[start].orEmpty())
            if (go) out.removeAll(chosen.toSet()) else out.addAll(chosen)
            whole -= start
            some -= start
            if (out.size == all.last + 1) whole += start else if (out.isNotEmpty()) some[start] = out
        }
        return LeftOut(whole, some)
    }

    /**
     * The old text with the changes in it, but for what is [leftOut]: a line that is gone stays,
     * one that is new is not there. Its lines end as the old ones do.
     */
    fun part(leftOut: LeftOut): String {
        val before = old.toString()
        val after = new.toString()
        val out = StringBuilder(after.length)
        // Up to where the old text is taken over, and how far the new one is ahead of it.
        var taken = 0
        var ahead = 0
        for ((index, change) in changes.withIndex()) {
            val start = change.start - ahead
            out.append(before, taken, start)
            val some = leftOut.lines[changeStarts[index]]
            if (changeStarts[index] in leftOut.changes) out.append(change.old)
            else if (some == null) out.append(after, change.start, change.end)
            else appendSome(out, change.old.brokenLines(), after.substring(change.start, change.end).brokenLines(), some)
            taken = start + change.old.length
            ahead += change.end - change.start - change.old.length
        }
        out.append(before, taken, before.length)
        return if (windowsBreaks) out.toString().replace("\n", "\r\n") else out.toString()
    }

    // A change with some of its lines left out. Where as many are new as are gone, each took the
    // place of one; else those that stay come first, as Git has it where a patch is cut.
    private fun appendSome(out: StringBuilder, gone: List<String>, added: List<String>, leftOut: Set<Int>) {
        val from = out.length
        fun put(line: String) {
            // Only the last line of a file has no break, and here it may not be the last any more.
            if (out.length > from && !out.endsWith('\n')) out.append('\n')
            out.append(line)
        }
        val paired = gone.size == added.size
        for ((at, line) in gone.withIndex()) {
            if (at in leftOut) put(line)
            if (paired && gone.size + at !in leftOut) put(added[at])
        }
        if (!paired) for ((at, line) in added.withIndex()) if (gone.size + at !in leftOut) put(line)
    }

    private fun String.brokenLines(): List<String> = split('\n').let { lines ->
        lines.mapIndexedNotNull { at, line -> if (at < lines.size - 1) line + '\n' else line.ifEmpty { null } }
    }

    // The lines of a text; what follows its last line break is one only when there is something.
    private fun String.lineTotal(): Int = count { it == '\n' } + if (isEmpty() || endsWith('\n')) 0 else 1
}
