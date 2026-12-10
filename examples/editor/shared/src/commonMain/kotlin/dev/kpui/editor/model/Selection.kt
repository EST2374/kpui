package dev.kpui.editor.model

import kotlin.math.max
import kotlin.math.min

/**
 * A selection in a [Document]: from [anchor], where it was started, to [head], where its caret
 * is. A selection whose two ends are equal is a plain caret.
 *
 * [goalColumn] is the column a caret wants to be in while it moves up and down, so that it
 * comes back to it after passing a shorter line; -1 when the caret has not moved vertically.
 */
data class Selection(val anchor: Int, val head: Int = anchor, val goalColumn: Int = -1) {
    /** The smaller end. */
    val start: Int get() = min(anchor, head)

    /** The larger end. */
    val end: Int get() = max(anchor, head)

    /** Whether nothing is selected, only a caret placed. */
    val isEmpty: Boolean get() = anchor == head

    /** Whether the caret is at the start, as after selecting with Shift+Left. */
    val isReversed: Boolean get() = head < anchor
}

/** One replacement in a text: the characters from [start] up to [end] become [text]. */
class Edit(val start: Int, val end: Int, val text: String) {
    override fun toString(): String = "Edit($start..<$end, \"$text\")"
}

/** Where a caret moves, see [Document.move]. */
enum class Motion {
    Left,
    Right,

    /** To the start of the word before the caret. */
    WordLeft,

    /** To the end of the word after the caret. */
    WordRight,

    /** To the first character that is not a space; from there to the start of the line. */
    LineStart,
    LineEnd,
    Up,
    Down,
    PageUp,
    PageDown,
    DocumentStart,
    DocumentEnd,
}
