package dev.kpui.editor.model

import kotlin.math.max
import kotlin.math.min

/**
 * How the lines of [rope] fall into rows that are at most [width] columns wide, with [folds] hiding some of
 * them: a longer line goes on in rows of its own, broken behind a space where there is one and
 * indented as the line is. Made from the rows of an earlier text ([before]), it counts only the lines
 * that changed, since it is asked after every letter typed.
 */
internal class WrapRows(private val rope: Rope, private val folds: FoldRows?, val width: Int, val tab: Int, before: WrapRows?) {
    // How many rows each line takes when nothing is folded.
    private val own: IntArray = if (before != null && before.width == width && before.tab == tab) recounted(before) else IntArray(rope.lineCount) { rowsOf(it) }

    // The first row of each line, and one more for how many rows there are; a hidden line has that of the one after it.
    private val firstRow = IntArray(rope.lineCount + 1)

    // Where the lines asked for break: a row is asked for several times in a frame.
    private val breaks = HashMap<Int, IntArray>()

    init {
        var row = 0
        var line = 0
        while (line < rope.lineCount) {
            firstRow[line] = row
            val base = folds?.rowOf(line)
            val folded = base?.let { folds.segments(it) }
            row += if (folded == null) own[line] else breaksOf(folded).also { breaks[line] = it }.size + 1
            line++
            // The lines that are hidden with it.
            val next = if (folded == null) line else rope.lineOf(folded.last()) + 1
            while (line < next) firstRow[line++] = row
        }
        firstRow[line] = row
    }

    /** How many rows there are. */
    val count: Int get() = firstRow[rope.lineCount]

    // Only the lines between what the two texts share at both ends are new.
    private fun recounted(before: WrapRows): IntArray {
        if (before.rope === rope) return before.own
        val shared = before.rope.sharedEnds(rope)
        val from = max(0, rope.lineOf((shared ushr 32).toInt()) - 1)
        val suffix = (shared and 0xFFFFFFFFL).toInt()
        val until = min(rope.lineCount, rope.lineOf(rope.length - suffix) + 2)
        val moved = before.own.size - rope.lineCount
        return IntArray(rope.lineCount) { if (it < from) before.own[it] else if (it >= until) before.own[it + moved] else rowsOf(it) }
    }

    private fun rowsOf(line: Int): Int {
        val start = rope.lineStart(line)
        val end = rope.lineEnd(line)
        // Even of tabs or signs of double width it fits.
        if ((end - start) * max(2, tab) <= width) return 1
        return breaksOf(intArrayOf(start, end)).size + 1
    }

    // The row of folds that [line] begins or is hidden in, as the line it begins with.
    private fun base(line: Int): Int = folds?.let { it.lineAt(it.rowOf(line)) } ?: line

    private fun segmentsOf(base: Int): IntArray = folds?.segments(folds.rowOf(base)) ?: intArrayOf(rope.lineStart(base), rope.lineEnd(base))

    // The offsets at which the rows of the line [base] begin, but for its first.
    private fun breaksAt(base: Int): IntArray {
        if (firstRow[base + 1] - firstRow[base] == 1) return NONE
        return breaks.getOrPut(base) { breaksOf(segmentsOf(base)) }
    }

    /** The row that shows [offset]; where a line is broken, the one that begins there. */
    fun rowOf(offset: Int): Int {
        val base = base(rope.lineOf(offset))
        return firstRow[base] + breaksAt(base).count { it <= offset }
    }

    // The line whose rows [row] is one of.
    private fun baseAt(row: Int): Int {
        // The last line that begins at or before it: those hidden before that begin there as well.
        var lo = 0
        var hi = rope.lineCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (firstRow[mid] <= row) lo = mid + 1 else hi = mid
        }
        return max(0, lo - 1)
    }

    /** The pieces of text that [row] shows, as [FoldRows.segments] says them, or null for a line in one row without a fold. */
    fun segments(row: Int): IntArray? {
        val base = baseAt(row)
        val part = row - firstRow[base]
        val breaks = breaksAt(base)
        if (breaks.isEmpty()) return folds?.segments(folds.rowOf(base))
        val all = segmentsOf(base)
        val from = if (part == 0) all[0] else breaks[part - 1]
        val until = if (part < breaks.size) breaks[part] else all.last()
        var out = NONE
        var i = 0
        while (i < all.size) {
            if (all[i] <= until && all[i + 1] >= from) out += intArrayOf(max(all[i], from), min(all[i + 1], until))
            i += 2
        }
        return out
    }

    /** Where the text of [row] begins. */
    fun startOf(row: Int): Int {
        val base = baseAt(row)
        return if (row == firstRow[base]) rope.lineStart(base) else breaksAt(base)[row - firstRow[base] - 1]
    }

    /** By how many columns [row] stands in: 0 for the first row of a line. */
    fun indentOf(row: Int): Int {
        val base = baseAt(row)
        return if (row == firstRow[base]) 0 else indentOfLine(rope.lineStart(base), rope.lineEnd(base))
    }

    /** Whether the line of [row] goes on in the next one. */
    fun goesOn(row: Int): Boolean = row + 1 < count && baseAt(row + 1) == baseAt(row)

    // The column of the text of the line from [start] to [end], behind the sign of a list; no more than half of the width.
    private fun indentOfLine(start: Int, end: Int): Int {
        var at = start
        var column = 0
        while (at < end && (rope[at] == ' ' || rope[at] == '\t')) column = if (rope[at++] == '\t') (column / tab + 1) * tab else column + 1
        var sign = at
        while (sign < end && sign - at < LIST_DIGITS && rope[sign] in '0'..'9') sign++
        if (sign < end && (if (sign > at) rope[sign] == '.' || rope[sign] == ')' else rope[sign] == '-' || rope[sign] == '*' || rope[sign] == '+') && sign + 1 < end && rope[sign + 1] == ' ') column += sign + 2 - at
        return min(column, width / 2)
    }

    private fun breaksOf(segments: IntArray): IntArray {
        // One line that long is a file of a program's, and each row of it would read all of it again.
        if (segments.last() - segments[0] > LONGEST) return NONE
        var out = NONE
        var size = 0
        val indent = indentOfLine(segments[0], segments[1])
        var rowStart = segments[0]
        var column = 0
        // Where the row can end: behind a space, or a sign that is a word.
        var good = -1
        var goodSegment = 0
        var hasText = false
        var s = 0
        var at = segments[0]
        while (true) {
            if (at >= segments[s + 1]) {
                s += 2
                if (s >= segments.size) break
                column += Folding.PLACEHOLDER.length
                hasText = true
                at = segments[s]
                continue
            }
            val c = rope[at]
            val isSpace = c == ' ' || c == '\t'
            val length = if (c.isHighSurrogate() && at + 1 < segments[s + 1]) 2 else 1
            val wide = length == 2 || isWide(c)
            val next = if (c == '\t') (column / tab + 1) * tab else column + if (wide) 2 else 1
            // Spaces may stand out over the edge, where nobody misses them.
            if (next > width && !isSpace && at > rowStart) {
                if (good > rowStart) {
                    at = good
                    s = goodSegment
                }
                if (size == out.size) out = out.copyOf(max(4, size * 2))
                out[size++] = at
                rowStart = at
                column = indent
                good = -1
                hasText = false
                continue
            }
            column = next
            at += length
            if (!isSpace) hasText = true
            if ((isSpace && hasText || wide) && at < segments[s + 1]) {
                good = at
                goodSegment = s
            }
        }
        return out.copyOf(size)
    }

    // Chinese, Japanese and Korean, which take two columns and may be parted anywhere.
    private fun isWide(c: Char): Boolean = c >= '\u1100' && (c <= '\u115f' || c in '\u2e80'..'\ua4cf' || c in '\uac00'..'\ud7a3' || c in '\uf900'..'\ufaff' || c in '\ufe30'..'\ufe6f' || c in '\uff00'..'\uff60' || c in '\uffe0'..'\uffe6')

    companion object {
        private val NONE = IntArray(0)
        private const val LIST_DIGITS = 4
        private const val LONGEST = 100_000

        /** A longer text is not wrapped: each new width would read all of it. */
        const val LONGEST_TEXT = 2_000_000
    }
}
