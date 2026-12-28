package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.PathText

/**
 * What is chosen in the project's tree: one row, or several as a file manager lets one choose
 * them. [front] is the row that the keys go on from; what opens, is renamed or has its Git
 * history shown is that one. [rows] are the paths that show, from the top. In the log they are
 * the ids of the commits.
 */
internal class TreeChoice(private val rows: () -> List<String>) : Entity() {
    /** The row that was chosen last, or `null` without one. */
    var front: String? by state(null)
        private set

    private var others: Set<String> by state(emptySet())

    // Where Shift chooses from.
    private var anchor: String? = null

    // The row of several that a press left as they are, in case it becomes a pull.
    private var held: String? = null

    /** Whether more than one row that shows is chosen. */
    val isSeveral: Boolean get() = others.isNotEmpty() && paths.size > 1

    /** What is chosen, in the order of the tree. What a folded folder hides is left out while others show: nobody sees it. */
    val paths: List<String>
        get() {
            val at = front ?: return emptyList()
            if (others.isEmpty()) return listOf(at)
            return rows().filter { it in this }.ifEmpty { listOf(at) }
        }

    /** [paths] without what is in a folder that is chosen as well: it goes where the folder goes. */
    val whole: List<String>
        get() {
            val out = ArrayList<String>()
            // A folder stands right above what is in it.
            for (path in paths) if (out.isEmpty() || !PathText.isInside(path, out.last())) out += path
            return out
        }

    operator fun contains(path: String): Boolean = path == front || path in others

    /** Chooses [path] alone, or nothing. */
    fun only(path: String?) {
        front = path
        others = emptySet()
        anchor = path
    }

    /** Chooses [paths]; the last is the one in front. */
    fun all(paths: List<String>) {
        only(paths.lastOrNull())
        others = paths.dropLast(1).toSet()
    }

    /** What is chosen at [from] or below it is at [to] now. */
    fun moved(from: String, to: String) {
        fun now(path: String): String = PathText.moved(path, from, to) ?: path
        others = others.mapTo(HashSet(), ::now)
        anchor = anchor?.let(::now)
        front = front?.let(::now)
    }

    /** Adds [path], or takes it out again where it is not the only one. */
    fun toggle(path: String) {
        val before = paths
        anchor = path
        if (path !in this) {
            others = before.toSet()
            front = path
        } else if (before.size > 1) {
            val at = before.indexOf(path)
            val left = before - path
            // The keys go on from the row that is next to it now.
            if (path == front) front = left[at.coerceAtMost(left.lastIndex)]
            others = (left - front!!).toSet()
        }
    }

    /** Chooses everything from the row chosen last without Shift to [path], which is in front then. */
    fun extend(path: String) {
        val shown = rows()
        val to = shown.indexOf(path)
        val from = shown.indexOf(anchor ?: front)
        if (to < 0) return
        if (from < 0) return only(path)
        front = path
        others = (shown.subList(minOf(from, to), maxOf(from, to) + 1) - path).toSet()
        anchor = shown[from]
    }

    /** [extend]s to the row that is [by] rows below the one in front, or above it below zero. */
    fun extend(by: Int) {
        val shown = rows()
        if (shown.isEmpty()) return
        val at = shown.indexOf(front)
        extend(shown[if (at < 0) 0 else (at + by).coerceIn(0, shown.lastIndex)])
    }

    /** Chooses every row; the one in front stays it. */
    fun everything() {
        val shown = rows()
        val at = front?.takeIf { it in shown } ?: shown.firstOrNull() ?: return
        front = at
        others = (shown - at).toSet()
    }

    /** A press on the row of [path]. One of several that are chosen stays with them, since they may be pulled; [release] says how it ended. */
    fun press(path: String, event: MouseEvent) {
        held = null
        when {
            event.pointer == PointerKind.Touch -> only(path)
            // The menu is about all of them.
            event.button == MouseButton.Right -> if (path !in this) only(path)
            event.modifiers.shift -> extend(path)
            event.modifiers.primary -> toggle(path)
            isSeveral && path in this -> held = path
            else -> only(path)
        }
    }

    /** The button came up over the row of [path] again: the press was a click on it alone. */
    fun release(path: String) {
        if (held == path) only(path)
        held = null
    }
}
