package dev.kpui.examples.keyboard

import dev.kpui.Graphemes
import kotlin.math.abs

/**
 * Moves a field's caret with arrow keys, for the space bar's finger, and never sends one the
 * field has no room for: an arrow at the text's end is the app's, which moves its focus to the
 * next view with it.
 *
 * Whether there is room is the field's to say, but it says so before it has got to the keys sent
 * just now: a quick drag of three lines asked three times, was told three times that there is
 * text above, and sent one arrow too many. So the next keys wait until the field reported the
 * last ones ([moved]), and what the finger asks for meanwhile is kept ([lines], [columns]).
 */
class CaretKeys(private val field: Field, private val patienceMillis: Long = 600) {
    /** The field, as far as moving its caret goes. */
    interface Field {
        /** Up to [length] of the text before the caret; `null` when the field does not say. */
        fun before(length: Int): CharSequence?

        /** Up to [length] of the text after the caret; `null` when the field does not say. */
        fun after(length: Int): CharSequence?

        /** Sends the arrow [key]. */
        fun press(key: EditKey)
    }

    // What the finger asked for and no key was sent for yet: down and right are positive.
    private var linesWanted = 0
    private var columnsWanted = 0

    // How far the caret has yet to go by the field's reports for the keys sent, and when they were.
    private var waiting = 0
    private var sentAt = 0L

    // A field that takes keys and never reports a caret is not waited for again.
    private var heard = false
    private var silent = false

    /** The caret is to go [steps] lines, up when negative. */
    fun lines(steps: Int, now: Long) {
        linesWanted += steps
        send(now)
    }

    /** The caret is to go [steps] characters, left when negative. */
    fun columns(steps: Int, now: Long) {
        columnsWanted += steps
        send(now)
    }

    /** The field reported its caret, [distance] from where it was. */
    fun moved(distance: Int, now: Long) {
        if (distance == 0) return
        heard = true
        silent = false
        if (waiting == 0) return
        waiting = (waiting - abs(distance)).coerceAtLeast(0)
        send(now)
    }

    /** Something else happens in the field: what is still wanted was for the text as it was. */
    fun stop() {
        linesWanted = 0
        columnsWanted = 0
        waiting = 0
    }

    private fun send(now: Long) {
        if (waiting > 0) {
            if (now - sentAt < patienceMillis) return
            waiting = 0
            silent = !heard
        }
        while (waiting == 0 && (linesWanted != 0 || columnsWanted != 0)) {
            if (linesWanted != 0) sendLine(now) else sendColumns(now)
        }
    }

    private fun sendLine(now: Long) {
        val up = linesWanted < 0
        val room = if (up) field.before(1) else field.after(1)
        if (room != null && room.isEmpty()) {
            linesWanted = 0
            return
        }
        linesWanted += if (up) 1 else -1
        // A field's first line takes the caret to its start, its last to its end: it moves either way.
        await(if (room == null) 0 else 1, now)
        field.press(if (up) EditKey.Up else EditKey.Down)
    }

    private fun sendColumns(now: Long) {
        val left = columnsWanted < 0
        val wanted = minOf(abs(columnsWanted), LONGEST)
        val room = if (left) field.before(wanted) else field.after(wanted)
        // One arrow takes a whole character, however long it is (an emoji).
        val keys = if (room == null) wanted else Graphemes.count(room)
        if (room != null && room.length < wanted) columnsWanted = 0 else columnsWanted += if (left) keys else -keys
        if (keys == 0) return
        await(room?.length ?: 0, now)
        val key = if (left) EditKey.Left else EditKey.Right
        repeat(keys) { field.press(key) }
    }

    private fun await(distance: Int, now: Long) {
        if (silent) return
        waiting = distance
        sentAt = now
    }

    private companion object {
        const val LONGEST = 64
    }
}
