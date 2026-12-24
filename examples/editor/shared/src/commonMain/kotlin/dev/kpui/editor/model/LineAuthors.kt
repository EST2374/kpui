package dev.kpui.editor.model

/**
 * Which commit wrote each line of a file: [lines] has one for every line of [base], the file's
 * text in the last commit ([Git.annotate]).
 */
class LineAuthors(val base: String, val lines: List<GitCommit>) {
    /**
     * The commit of each of the [count] lines that the text has now, when [changes] are how it
     * differs from [base]: `null` for one that no commit has like this.
     */
    fun of(changes: List<LineChange>, count: Int): List<GitCommit?> {
        val out = ArrayList<GitCommit?>(count)
        var old = 0
        for (change in changes) {
            while (out.size < change.fromLine) out += lines.getOrNull(old++)
            while (out.size < change.toLine) out += null
            old += change.old.count { it == '\n' }
            // The last line of a text has no break to count.
            if (change.old.isNotEmpty() && !change.old.endsWith('\n')) old++
        }
        while (out.size < count) out += lines.getOrNull(old++)
        return out
    }
}
