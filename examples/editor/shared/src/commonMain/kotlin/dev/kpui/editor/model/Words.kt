package dev.kpui.editor.model

/**
 * Completion without a language server (stage EM3): the names written in the open files, as
 * IntelliJ's "cyclic expand word" and Vim's Ctrl+N find them, and the language's keywords. A
 * phone runs no server, and on the desktop a file without one still completes its own names.
 */
object Words {
    /** Names shorter than this are typed faster than chosen. */
    private const val MIN_LENGTH = 2

    /** At most this many names are proposed for a first letter, which typing narrows further. */
    private const val LIMIT = 500

    /**
     * How far around the caret this file is read, each way. A name is proposed at the first
     * letter of every name typed, so a file of a hundred thousand lines must not be read whole
     * each time; what is further away is seldom what is meant.
     */
    private const val AROUND = 50_000

    /** How much of another file is read: its start, which holds its declarations. */
    private const val OTHER = 400_000

    // The names of the other files and how often each is written, kept per text: they change
    // only when edited, and a rope that changed is a new rope.
    private val counted = ArrayList<Pair<Rope, Map<String, Int>>>()
    private const val KEPT = 16

    /**
     * The names that start with [prefix] (letters case-insensitive), best first: those of
     * [current] nearest to [at] (where the name being typed starts, which itself is left out),
     * then those of the [others] most often written, then [keywords] none of them had.
     */
    fun complete(
        prefix: String,
        current: Rope,
        at: Int,
        others: List<Rope> = emptyList(),
        keywords: Collection<String> = emptyList(),
    ): List<String> {
        // How far each name of this file is from the caret, at its nearest.
        val near = HashMap<String, Int>()
        // From the start of a line, so that no name is cut in two.
        val from = current.lineStart(current.lineOf((at - AROUND).coerceAtLeast(0)))
        val to = current.lineEnd(current.lineOf((at + AROUND).coerceAtMost(current.length)))
        val text = current.substring(from, to)
        val caret = at - from
        scan(text) { start, end ->
            // The name being typed, wherever the caret is in it.
            if (start <= caret && caret <= end) return@scan
            val name = text.substring(start, end)
            if (!name.startsWith(prefix, ignoreCase = true) || name == prefix) return@scan
            val distance = if (end <= caret) caret - end else start - caret
            val known = near[name]
            if (known == null || distance < known) near[name] = distance
        }
        val counts = HashMap<String, Int>()
        for (rope in others) {
            if (rope === current) continue
            for ((name, count) in namesOf(rope)) {
                if (name.startsWith(prefix, ignoreCase = true) && name != prefix && name !in near) {
                    counts[name] = (counts[name] ?: 0) + count
                }
            }
        }
        val result = ArrayList<String>(near.size + counts.size)
        near.entries.sortedWith(compareBy({ it.value }, { it.key })).mapTo(result) { it.key }
        counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).mapTo(result) { it.key }
        for (keyword in keywords.sorted()) {
            if (keyword.length >= MIN_LENGTH && keyword.startsWith(prefix, ignoreCase = true) && keyword != prefix &&
                keyword !in near && keyword !in counts
            ) {
                result.add(keyword)
            }
        }
        return if (result.size > LIMIT) result.subList(0, LIMIT) else result
    }

    private fun namesOf(rope: Rope): Map<String, Int> {
        for (i in counted.indices) {
            val (text, names) = counted[i]
            if (text === rope) return names
        }
        val text = rope.substring(0, minOf(rope.length, OTHER))
        val names = HashMap<String, Int>()
        scan(text) { start, end ->
            val name = text.substring(start, end)
            names[name] = (names[name] ?: 0) + 1
        }
        if (counted.size == KEPT) counted.removeAt(0)
        counted.add(rope to names)
        return names
    }

    // Calls [found] with the start and end of every name in [text] of at least MIN_LENGTH
    // characters: a letter or `_`, then letters, digits and `_`. Digits alone are numbers, and
    // a name glued to the end of a number (`10dp`) is not one.
    private inline fun scan(text: String, found: (start: Int, end: Int) -> Unit) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c.isLetter() || c == '_') {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                if (i - start >= MIN_LENGTH) found(start, i)
            } else if (c.isDigit()) {
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
            } else {
                i++
            }
        }
    }
}
