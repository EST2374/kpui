package dev.kpui.editor.model

/** A place in the project: the file at [path] and an [offset] in its text, or -1 for wherever its caret is. */
data class Place(val path: String, val offset: Int = -1)

/**
 * The places IntelliJ's Back and Forward (Ctrl+Alt+Left and Right) go through: where the caret
 * was before each jump (to a declaration, a line, another file) and where it landed.
 *
 * [jumped] is told about every jump; [back] and [forward] are given where the caret is now,
 * which takes the place of the entry they leave, so that coming back returns to where the
 * caret was moved to after the jump, not to where it landed.
 */
class NavigationHistory(private val limit: Int = 100) {
    private val places = ArrayList<Place>()
    private var index = -1

    /** Whether [back] has somewhere to go. */
    val canGoBack: Boolean get() = index > 0

    /** Whether [forward] has somewhere to go. */
    val canGoForward: Boolean get() = index in 0 until places.size - 1

    /**
     * Tells that the caret jumps from [from] to [to]: what lay ahead of the current entry is
     * dropped, as in a browser. The current entry is replaced by [from] when it is in the same
     * file, since the caret has only moved on there.
     */
    fun jumped(from: Place, to: Place) {
        while (places.size > index + 1) places.removeAt(places.size - 1)
        if (index >= 0 && places[index].path == from.path) places[index] = from else places.add(from)
        if (to != from) places.add(to)
        while (places.size > limit) places.removeAt(0)
        index = places.size - 1
    }

    /** The place before the current one, with [current] kept for [forward]; `null` at the start. */
    fun back(current: Place): Place? {
        if (!canGoBack) return null
        places[index] = current
        index--
        return places[index]
    }

    /** The place after the current one, with [current] kept for [back]; `null` at the end. */
    fun forward(current: Place): Place? {
        if (!canGoForward) return null
        places[index] = current
        index++
        return places[index]
    }

    /** Keeps the places of the file at [from], or of the files in that folder, under the name [to]. */
    fun moved(from: String, to: String) {
        for (i in places.indices) PathText.moved(places[i].path, from, to)?.let { places[i] = places[i].copy(path = it) }
    }

    /** Forgets the places of the file at [path], or of the files in that folder, as when it was deleted. */
    fun forget(path: String) {
        var i = 0
        while (i < places.size) {
            if (places[i].path == path || PathText.isInside(places[i].path, path)) {
                places.removeAt(i)
                if (index >= i) index--
            } else {
                i++
            }
        }
        index = index.coerceIn(-1, places.size - 1)
    }
}

/** The files opened lately, the latest first, as IntelliJ's Recent Files (Ctrl+E) lists them. */
class RecentFiles(private val limit: Int = 50) {
    private val list = ArrayList<String>()

    /** The paths, the latest first. */
    val paths: List<String> get() = list

    /** Tells that the file at [path] was opened or brought to the front. */
    fun touch(path: String) {
        list.remove(path)
        list.add(0, path)
        if (list.size > limit) list.removeAt(list.size - 1)
    }

    /** Keeps the file at [from], or the files in that folder, under the name [to]. */
    fun moved(from: String, to: String) {
        for (i in list.indices) PathText.moved(list[i], from, to)?.let { list[i] = it }
    }

    /** Forgets the file at [path], or the files in that folder. */
    fun remove(path: String) {
        list.removeAll { it == path || PathText.isInside(it, path) }
    }
}

/**
 * Reads what IntelliJ's Go to Line takes: a line (`12`), or a line and a column (`12:5`), both
 * from 1. `null` for anything else. A missing column is 1.
 */
fun parseLineColumn(text: String): Pair<Int, Int>? {
    val parts = text.trim().split(':', ',')
    if (parts.size > 2 || parts[0].isBlank()) return null
    val line = parts[0].trim().toIntOrNull()?.takeIf { it >= 1 } ?: return null
    val column = if (parts.size == 2 && parts[1].isNotBlank()) parts[1].trim().toIntOrNull()?.takeIf { it >= 1 } ?: return null else 1
    return line to column
}
