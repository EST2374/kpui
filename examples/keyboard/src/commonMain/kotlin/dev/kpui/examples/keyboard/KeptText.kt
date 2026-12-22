package dev.kpui.examples.keyboard

/**
 * A field's target that asks the field for the text before its caret once per key.
 *
 * Every such question waits for the app's thread to answer, and that thread is busy drawing the
 * letter before: on a slow app a question is tens of milliseconds in which the keyboard takes no
 * touch. A space asked three times (for the word before the one it ends, for the words to offer,
 * and for the same again once the space was written). The answer is kept here while one key is
 * handled and carried through the keyboard's own edits, which it knows; [forget] before the
 * next key, since the field may have changed by itself in between.
 */
internal class KeptText(private val to: TextTarget) : TextTarget {
    private var before: String? = null
    private var beforeIsAll = false

    // How long the word being composed is in the field, which the next edit replaces.
    private var composed = 0

    /** The next key begins: what was kept may no longer be what the field holds. */
    fun forget() {
        before = null
    }

    private fun written(text: String) {
        val kept = before
        if (kept != null) {
            if (kept.length < composed) {
                before = null
            } else {
                val now = kept.dropLast(composed) + text
                if (now.length > KEPT * 2) beforeIsAll = false
                before = now.takeLast(KEPT * 2)
            }
        }
    }

    override fun compose(text: String) {
        to.compose(text)
        written(text)
        composed = text.length
    }

    override fun finishComposing() {
        to.finishComposing()
        composed = 0
    }

    override fun commit(text: String) {
        to.commit(text)
        written(text)
        composed = 0
    }

    // A selection may go in place of the characters, and a character may be two units long:
    // the field is asked again.
    override fun deleteBefore(count: Int) {
        to.deleteBefore(count)
        before = null
    }

    override fun textBefore(length: Int): String {
        val kept = before
        if (kept != null && (kept.length >= length || beforeIsAll)) return kept.takeLast(length)
        val asked = maxOf(length, KEPT)
        val fresh = to.textBefore(asked)
        before = fresh
        beforeIsAll = fresh.length < asked
        return fresh.takeLast(length)
    }

    override fun moveCaret(steps: Int) {
        to.moveCaret(steps)
        before = null
    }

    override fun moveCaretLines(steps: Int) {
        to.moveCaretLines(steps)
        before = null
    }

    override fun capitalHere(): Boolean = to.capitalHere()

    override fun perform(action: ActionKey) {
        to.perform(action)
        before = null
    }

    override fun keyFeedback() = to.keyFeedback()

    override fun caretFeedback() = to.caretFeedback()

    override fun openSettings() = to.openSettings()

    override fun press(key: EditKey, control: Boolean) {
        to.press(key, control)
        before = null
    }

    override fun pressWithControl(letter: Char) {
        to.pressWithControl(letter)
        before = null
    }

    private companion object {
        // Asked for at least this much, which is what the model looks back for a word.
        const val KEPT = 64
    }
}
