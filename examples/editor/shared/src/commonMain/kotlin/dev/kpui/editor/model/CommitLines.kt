package dev.kpui.editor.model

/**
 * The lines beside one commit of a log, which lead from it to those before it: the commit is in
 * the column [column] and has the color [color], a number that counts up. [upper] is what runs
 * through the upper half of its row, [lower] what runs through the lower one.
 */
class CommitLines internal constructor(val column: Int, val color: Int, val upper: List<Line>, val lower: List<Line>) {
    /** A line from the column [from] at the upper end of a half to the column [to] at its lower end. */
    data class Line(val from: Int, val to: Int, val color: Int)

    /** How many columns the row needs. */
    val width: Int = maxOf(column + 1, upper.maxOfOrNull { it.from + 1 } ?: 0, lower.maxOfOrNull { it.to + 1 } ?: 0)

    companion object {
        /**
         * The lines of [commits], the last one first; [goesOn] where Git has more of them than
         * these. Without that a line to a commit that is not among them is left out.
         *
         * A line keeps its column and its color until the commit it leads to. The first commit
         * before a merge goes on in the merge's column and what it brought runs beside it, so a
         * branch is a straight line wherever no other one takes its commits over.
         */
        fun of(commits: List<GitCommit>, goesOn: Boolean = false): List<CommitLines> {
            val rows = HashMap<String, Int>(commits.size * 2)
            for ((row, commit) in commits.withIndex()) rows[commit.id] = row
            // For each column the commit that its line leads to, or null while it is free.
            val ahead = ArrayList<String?>()
            val colors = ArrayList<Int>()
            var used = 0
            fun free(): Int {
                val at = ahead.indexOf(null)
                if (at >= 0) return at
                ahead += null
                colors += 0
                return ahead.lastIndex
            }
            return commits.mapIndexed { row, commit ->
                val upper = ArrayList<Line>()
                var column = ahead.indexOf(commit.id)
                // One that none of the others comes from: the last commit of a branch.
                if (column < 0) {
                    column = free()
                    colors[column] = used++
                }
                val color = colors[column]
                for (at in ahead.indices) {
                    val id = ahead[at] ?: continue
                    upper += Line(at, if (id == commit.id) column else at, colors[at])
                    if (id == commit.id) ahead[at] = null
                }
                val lower = ArrayList<Line>()
                for (at in ahead.indices) if (ahead[at] != null) lower += Line(at, at, colors[at])
                for ((number, parent) in commit.parents.withIndex()) {
                    // A clock that was wrong can put it above this one, where no line leads.
                    val place = rows[parent]
                    val leads = if (place == null) goesOn else place > row
                    if (!leads) continue
                    // The first one stays in the column, also where another line leads to it: they meet there.
                    val at = if (number == 0) column else ahead.indexOf(parent).takeIf { it >= 0 } ?: free().also { colors[it] = used++ }
                    ahead[at] = parent
                    lower += Line(column, at, colors[at])
                }
                while (ahead.isNotEmpty() && ahead.last() == null) {
                    ahead.removeAt(ahead.lastIndex)
                    colors.removeAt(colors.lastIndex)
                }
                CommitLines(column, color, upper, lower)
            }
        }
    }
}
