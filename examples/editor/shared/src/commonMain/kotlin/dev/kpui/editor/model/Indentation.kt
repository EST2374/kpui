package dev.kpui.editor.model

/** How a file indents its code, taken from the lines it has. */
object Indentation {
    // So many lines tell; a long file is not read to its end for it.
    private const val LINES = 2_000

    // What one level may be: a step of one space is a comment's star or a list lined up.
    private const val LEAST = 2
    private const val MOST = 8

    /** One level of [rope]'s indentation, a tab or its number of spaces, or `null` if no line is indented. */
    fun of(rope: Rope): String? {
        var tabs = 0
        var spaces = 0
        val steps = IntArray(MOST + 1)
        var before = 0
        for (line in 0 until minOf(rope.lineCount, LINES)) {
            val start = rope.lineStart(line)
            val end = rope.lineEnd(line)
            if (start == end) continue
            if (rope[start] == '\t') {
                tabs++
                continue
            }
            var at = start
            while (at < end && rope[at] == ' ') at++
            if (at == end) continue
            val indent = at - start
            if (indent > 0) spaces++
            // Only what goes in tells: a line may go out by several levels at once.
            val step = indent - before
            if (step in LEAST..MOST) steps[step]++
            before = indent
        }
        if (tabs > spaces) return "\t"
        // Of two as frequent ones the smaller: the other is a line that goes on.
        val best = (LEAST..MOST).maxByOrNull { steps[it] } ?: return null
        return if (steps[best] == 0) null else " ".repeat(best)
    }
}
