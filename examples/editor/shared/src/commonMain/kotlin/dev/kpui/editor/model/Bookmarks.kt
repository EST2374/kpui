package dev.kpui.editor.model

import kotlin.math.abs
import kotlin.math.min

/**
 * A marked line of a file (IntelliJ's F11): the [line] from 0, and its [text] when it was last
 * seen, without its indentation, which finds the line again in a file that changed while it was
 * closed and is what a list of bookmarks shows.
 */
data class Bookmark(val line: Int, val text: String)

/** A [Bookmark] in the file at [path]. */
data class FileBookmark(val path: String, val mark: Bookmark)

/** The bookmark of [line] in [rope] as it is now. A tab becomes a space, since [IdeSession] parts with tabs. */
internal fun bookmarkAt(rope: Rope, line: Int): Bookmark {
    val start = rope.lineStart(line)
    return Bookmark(line, rope.substring(start, min(rope.lineEnd(line), start + LONGEST_TEXT)).trim().replace('\t', ' '))
}

/**
 * The lines of [rope] that [marks] mean, sorted: each its own line where that still says the
 * same, else the nearest line that does, else the line it was, as far as the text goes.
 */
internal fun linesOf(marks: List<Bookmark>, rope: Rope): List<Int> {
    val out = HashSet<Int>()
    val last = rope.lineCount - 1
    var places: Map<String, List<Int>>? = null
    for (mark in marks) {
        val line = mark.line.coerceIn(0, last)
        // An empty line is no sign: the next empty one is as good as any.
        if (mark.text.isEmpty() || bookmarkAt(rope, line).text == mark.text) {
            out += line
            continue
        }
        // The text is read once for all marks that are not where they were, not once for each:
        // forty marks of a file that was written anew, forty thousand lines long, held the
        // editor up for five seconds when it opened.
        val lines = (places ?: placesOf(marks, rope).also { places = it })[mark.text].orEmpty()
        out += if (lines.isEmpty()) line else closest(lines, line)
    }
    return out.sorted()
}

// For what each of [marks] says, the lines of [rope] that say it, from the first on.
private fun placesOf(marks: List<Bookmark>, rope: Rope): Map<String, List<Int>> {
    val out = HashMap<String, ArrayList<Int>>()
    for (mark in marks) if (mark.text.isNotEmpty()) out[mark.text] = ArrayList()
    for (line in 0 until rope.lineCount) out[bookmarkAt(rope, line).text]?.add(line)
    return out
}

// The one of the sorted [lines] closest to [line], which is none of them; the one above where two are as close.
private fun closest(lines: List<Int>, line: Int): Int {
    val next = -(lines.binarySearch(line) + 1)
    val above = lines.getOrNull(next - 1) ?: return lines[next]
    val below = lines.getOrNull(next) ?: return above
    return if (line - above <= below - line) above else below
}

/**
 * Where the marked [lines] of [before] are in [after], which [edits] made of it (`null`: the
 * text was replaced at once, as undo does, and the change is where the two differ). A mark goes
 * with what its line says: along when a line break is typed before it, and to where the line
 * was moved. It ends when its line is deleted.
 */
internal fun moveLines(lines: List<Int>, before: Rope, after: Rope, edits: List<Edit>?): List<Int> {
    if (lines.isEmpty()) return lines
    val changes: List<Shift> = edits?.map { Shift(it.start, it.end, it.text.length) } ?: listOf(changeBetween(before, after))
    val out = HashSet<Int>()
    for (line in lines) {
        // Two lines that change places can begin alike, so that the change found between the
        // texts begins inside them: whole lines are compared first.
        val again = if (edits == null) sameLine(line, before, after, changes[0]) else null
        (again ?: moved(line, before, after, changes))?.let { out += it }
    }
    return out.sorted()
}

private class Shift(val start: Int, val end: Int, val length: Int)

private fun changeBetween(before: Rope, after: Rope): Shift {
    val shared = before.sharedEnds(after)
    val prefix = (shared ushr 32).toInt()
    val suffix = (shared and 0xFFFFFFFFL).toInt()
    return Shift(prefix, before.length - suffix, after.length - suffix - prefix)
}

// The line of [after] that says what [line] said, among those of the one change; null when none does or the change is elsewhere.
private fun sameLine(line: Int, before: Rope, after: Rope, change: Shift): Int? {
    val first = before.lineOf(change.start)
    if (line < first || line > before.lineOf(change.end)) return null
    val said = bookmarkAt(before, line).text
    if (said.isEmpty()) return null
    val last = after.lineOf(change.start + change.length)
    return nearest(min(line, last), first, last) { bookmarkAt(after, it).text == said }
}

private fun moved(line: Int, before: Rope, after: Rope, changes: List<Shift>): Int? {
    val end = before.lineEnd(line)
    // The line is where its first letter is: Enter before that moves it down, new indentation does not matter.
    var anchor = before.lineStart(line)
    while (anchor < end && before[anchor].let { it == ' ' || it == '\t' }) anchor++
    var delta = 0
    for (change in changes) {
        if (change.start > anchor) break
        if (change.end <= anchor) {
            delta += change.length - (change.end - change.start)
            continue
        }
        val from = change.start + delta
        val to = from + change.length
        // Only the beginning of what it says was replaced: the line is where the rest is.
        if (change.end < end) return after.lineOf(to)
        val first = before.lineOf(change.start)
        if (first == line && before.lineOf(change.end) == line) return after.lineOf(from)
        if (change.length == 0) return null
        val start = after.lineOf(from)
        // A text that ends with a line break has no part of the line after it.
        val last = after.lineOf(to - 1)
        val same = min(start + line - first, last)
        val said = bookmarkAt(before, line).text
        return nearest(same, start, last) { bookmarkAt(after, it).text == said } ?: same
    }
    return after.lineOf(anchor + delta)
}

// The line closest to [line] among first to last for which [matches] holds.
private inline fun nearest(line: Int, first: Int, last: Int, matches: (Int) -> Boolean): Int? {
    for (away in 0..maxOf(abs(line - first), abs(last - line))) {
        if (line - away >= first && matches(line - away)) return line - away
        if (away > 0 && line + away <= last && matches(line + away)) return line + away
    }
    return null
}

// What a list shows of a line, and enough to know it by; a minified file has all of itself in one.
private const val LONGEST_TEXT = 200
