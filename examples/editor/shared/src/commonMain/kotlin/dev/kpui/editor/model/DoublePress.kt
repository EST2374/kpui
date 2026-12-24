package dev.kpui.editor.model

/**
 * Notices a key that is tapped twice in a row, as IntelliJ's double Shift for Search Everywhere:
 * down and up within [withinMillis], then down again within [withinMillis] of that, with no
 * other key or mouse button between. Holding the key (Shift for a capital, or to select)
 * and a tap followed by typing are not it.
 *
 * It is fed by the program that sees the keyboard's raw events: kpui's windows report keys
 * with their modifiers, not a modifier pressed alone.
 */
class DoublePress(private val withinMillis: Long = 500) {
    private var downAt = NEVER
    private var upAt = NEVER

    /** The key went down at [atMillis]; `true` when this is the second tap. A repeat of a held key says nothing. */
    fun down(atMillis: Long): Boolean {
        if (downAt != NEVER) return false
        val second = upAt != NEVER && atMillis - upAt <= withinMillis
        upAt = NEVER
        if (second) return true
        downAt = atMillis
        return false
    }

    /** The key went up at [atMillis]. */
    fun up(atMillis: Long) {
        upAt = if (downAt != NEVER && atMillis - downAt <= withinMillis) atMillis else NEVER
        downAt = NEVER
    }

    /** Another key or a mouse button was pressed: what came before does not count. */
    fun other() {
        downAt = NEVER
        upAt = NEVER
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}
