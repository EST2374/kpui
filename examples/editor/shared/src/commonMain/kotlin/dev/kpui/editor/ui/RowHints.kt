package dev.kpui.editor.ui

import dev.kpui.TextLayout
import kotlin.math.ceil

/**
 * The hints between the characters of one row of code: they take room, so what is behind one is
 * further right than the row's text alone says. [columns] are where they stand, in order.
 */
internal class RowHints(val columns: IntArray, val labels: List<String>, private val leading: BooleanArray, fontSize: Float) {
    /** The size of their letters. */
    val textSize = fontSize * SIZE

    /** How wide each is with the room around it. Counted and not measured, so that rows and carets agree without a window at hand. */
    val widths = FloatArray(columns.size) { ceil(labels[it].length * textSize * LETTER + 2 * PADDING + 2 * MARGIN) }

    /** The next hint to be put into the row while it is built. */
    var next = 0

    /**
     * How far the caret before [column] is moved to the right. It stands behind the name of a
     * parameter there and before a type; the end of a marked stretch ([isEnd]) before both.
     */
    fun shift(column: Int, isEnd: Boolean = false): Float {
        var by = 0f
        for (i in columns.indices) if (columns[i] < column || columns[i] == column && leading[i] && !isEnd) by += widths[i]
        return by
    }

    /** The column nearest to [x] in the row's [layout]; on a hint, where it stands. */
    fun columnAt(layout: TextLayout, x: Float): Int {
        var by = 0f
        for (i in columns.indices) {
            val left = layout.caretX(columns[i]) + by
            if (x < left) break
            if (x < left + widths[i]) return columns[i]
            by += widths[i]
        }
        return layout.offsetAt(x - by, 0f)
    }

    /** Whether [x] is on a hint and not on the text. */
    fun covers(layout: TextLayout, x: Float): Boolean {
        var by = 0f
        for (i in columns.indices) {
            val left = layout.caretX(columns[i]) + by
            if (x < left) return false
            if (x < left + widths[i]) return true
            by += widths[i]
        }
        return false
    }

    companion object {
        // The size of a hint's letters beside the code's.
        private const val SIZE = 0.85f

        // How wide a letter of a monospace font is beside its size, at most.
        private const val LETTER = 0.62f
        const val PADDING = 4f
        const val MARGIN = 2f
    }
}
