package dev.kpui.editor.model

/**
 * A run of lines that differs from an older version of the text: lines [fromLine] up to
 * [toLine], the characters [start] up to [end], stand where [old] stood. [old] is empty for
 * lines that are new; where lines are gone the range is empty, before line [fromLine].
 */
class LineChange(val fromLine: Int, val toLine: Int, val start: Int, val end: Int, val old: String) {
    /** Whether the lines are new. */
    val isAdded: Boolean get() = old.isEmpty()

    /** Whether lines are gone here and none took their place. */
    val isRemoved: Boolean get() = start == end

    /** Whether the change is at one of the lines [first] to [last]; one that only removed lines is at the line after them. */
    fun touches(first: Int, last: Int): Boolean = if (isRemoved) fromLine in first..last else fromLine <= last && toLine > first

    override fun toString(): String = "LineChange($fromLine..<$toLine, was \"$old\")"
}

/**
 * How [new] differs from [old], line by line, from the top. Line breaks are taken as [new] has
 * them: Git may keep a file of Windows' with plain breaks, and not every line of it changed.
 */
internal fun lineChanges(old: String, new: String): List<LineChange> {
    val before = when {
        "\r\n" in new -> if ("\r\n" in old) old else old.replace("\n", "\r\n")
        "\r\n" in old -> old.replace("\r\n", "\n")
        else -> old
    }
    val out = ArrayList<LineChange>()
    // Where the edits so far put the old text's offsets, and the line counted up to there.
    var moved = 0
    var line = 0
    var counted = 0
    fun lineAt(offset: Int): Int {
        while (counted < offset) if (new[counted++] == '\n') line++
        return line
    }
    for (edit in lineEdits(before, new)) {
        val start = edit.start + moved
        val end = start + edit.text.length
        val fromLine = lineAt(start)
        val last = lineAt(end)
        // The last line of a text has no break to count.
        val toLine = if (end > start && new[end - 1] != '\n') last + 1 else last
        out.add(LineChange(fromLine, toLine, start, end, before.substring(edit.start, edit.end)))
        moved += edit.text.length - (edit.end - edit.start)
    }
    return out
}

/** How many lines a text has; what follows its last line break is one only when there is something. */
internal fun String.lineTotal(): Int = count { it == '\n' } + if (isEmpty() || endsWith('\n')) 0 else 1
