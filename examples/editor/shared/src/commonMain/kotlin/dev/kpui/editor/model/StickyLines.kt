package dev.kpui.editor.model

import kotlin.math.floor

/**
 * The lines that begin the blocks of a file (a class, a function, a heading), each with the last
 * line of its block. While a block's beginning is scrolled out of view, that line stays at the top
 * of the code, so that a reader sees what the code in front belongs to.
 */
class StickyLines private constructor(private val firsts: IntArray, private val lasts: IntArray) {
    /** How many blocks there are. */
    val count: Int get() = firsts.size

    /**
     * Writes into [out] the lines that stay above the code when [top] rows of it are scrolled out of view,
     * those of the blocks furthest out first, and returns how many they are: at most as many as [out]
     * holds. [lineAt] says which line begins a row, for rows that folds make shorter than the text; behind
     * the last row it is the number of lines.
     */
    fun at(top: Float, out: IntArray, lineAt: (row: Int) -> Int): Int {
        var size = 0
        if (top <= 0f || out.isEmpty() || count == 0) return 0
        val row = floor(top).toInt()
        // The first row that shows below the lines that stay, or part of it, and the line after it.
        var covered = lineAt(if (top > row) row + 1 else row)
        var next = lineAt(row + 1)
        for (i in firsts.indices) {
            if (firsts[i] >= covered) break
            if (lasts[i] < next) continue
            out[size++] = firsts[i]
            if (size == out.size) break
            covered = lineAt((if (top > row) row + 1 else row) + size)
            next = lineAt(row + 1 + size)
        }
        return size
    }

    /** How many blocks begin above [line] and reach it, at most [limit]: as many lines stay above it when it is the first in view. */
    fun around(line: Int, limit: Int): Int {
        var size = 0
        for (i in firsts.indices) {
            if (firsts[i] >= line || size == limit) break
            if (lasts[i] >= line) size++
        }
        return size
    }

    companion object {
        /** No blocks. */
        val None: StickyLines = StickyLines(IntArray(0), IntArray(0))

        // How far above its bracket a statement is looked for.
        private const val HEADER_LINES = 40
        private const val COLUMNS_OF_TAB = 8

        /** The blocks of [rope]. It reads all of it, so not on the thread that draws. */
        fun of(rope: Rope, highlighter: Highlighter): StickyLines {
            val lasts = HashMap<Int, Int>()
            for (fold in Blocks.all(rope, highlighter)) {
                val opening = rope.lineOf(fold.start)
                val content = rope.line(opening).trimStart()
                if (NOT_WORTH_IT.any { content.startsWith(it) }) continue
                val last = rope.lineOf(fold.end)
                val first = headerOf(rope, opening, last)
                // The parentheses of a function and its body begin on the same line.
                lasts[first] = maxOf(lasts[first] ?: 0, last)
            }
            val firsts = lasts.keys.sorted()
            return StickyLines(firsts.toIntArray(), IntArray(firsts.size) { lasts.getValue(firsts[it]) })
        }

        // Comments and imports say nothing about the code below them.
        private val NOT_WORTH_IT = listOf("/*", "<!--", "import ")

        // The line on which the statement begins whose block opens on [opening]. The bracket may stand
        // on a line further down, as in `) {` or C#'s `{`; the one that closes it is as far in as the statement.
        private fun headerOf(rope: Rope, opening: Int, last: Int): Int {
            val closing = rope.line(last)
            if (closing.trimStart().firstOrNull() !in CLOSING) return opening
            val indent = indentOf(closing)
            var line = opening
            while (line >= 0 && opening - line < HEADER_LINES) {
                val content = rope.line(line)
                if (content.isBlank()) return opening
                if (indentOf(content) <= indent && !goesOn(content.trim())) return line
                line--
            }
            return opening
        }

        private const val CLOSING = "}])"

        private operator fun String.contains(char: Char?): Boolean = char != null && indexOf(char) >= 0

        private fun goesOn(content: String): Boolean = content == "{" || content[0] == ')' || content[0] == ']'

        private fun indentOf(line: String): Int {
            var columns = 0
            for (char in line) columns += if (char == ' ') 1 else if (char == '\t') COLUMNS_OF_TAB - columns % COLUMNS_OF_TAB else return columns
            return columns
        }
    }
}
