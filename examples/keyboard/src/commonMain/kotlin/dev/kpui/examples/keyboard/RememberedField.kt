package dev.kpui.examples.keyboard

/**
 * [target] with what is before its caret remembered. Asking a field for its text is a question
 * to another app, answered when that app's UI thread gets to it: behind the frame it draws for
 * the letter just written, a space that asks four times waits four times, and the next key
 * waits with it. The keyboard wrote most of that text itself, so it keeps a copy, follows its
 * own edits in it, and asks only where it lost track ([forget]): after the app or an arrow key
 * moved the caret, or the keys lay idle.
 *
 * Whether a capital belongs at the caret is worked out from the copy as well ([capitalAfter]).
 */
internal class RememberedField(private val target: TextTarget, private val capitals: Capitals) : TextTarget by target {
    // The text before the caret, the word being typed included; `null` while it is not known.
    private var before: StringBuilder? = null

    // Whether [before] begins where the field does.
    private var whole = false

    // How much of [before]'s end is the word being typed.
    private var composing = 0

    // Whether the caret is known to be one place and no selection: the keyboard wrote there last.
    private var collapsed = false

    /** The text before the caret is the app's to say again: it may have changed, or the caret moved. */
    fun forget() {
        before = null
        whole = false
        collapsed = false
    }

    /** The app moved the caret, to one place and no selection where [collapsed]. */
    fun moved(collapsed: Boolean) {
        forget()
        this.collapsed = collapsed
    }

    override fun compose(text: String) {
        target.compose(text)
        replaceEnd(composing, text)
        composing = text.length
    }

    override fun finishComposing() {
        target.finishComposing()
        composing = 0
    }

    override fun commit(text: String) {
        target.commit(text)
        replaceEnd(composing, text)
        composing = 0
    }

    // What the keyboard writes replaces the word being typed, or a selection, which ends
    // before the caret as the copy does.
    private fun replaceEnd(count: Int, text: String) {
        val kept = before ?: return
        if (count > kept.length) return forget()
        kept.setLength(kept.length - count)
        kept.append(text)
        collapsed = true
        if (kept.length > 2 * KEPT) {
            kept.deleteRange(0, kept.length - KEPT)
            whole = false
        }
    }

    override fun deleteBefore(count: Int) {
        target.deleteBefore(count)
        val kept = before ?: return
        // With a selection the field deletes that, and where it began is not known here.
        if (!collapsed || composing != 0) return forget()
        var end = kept.length
        repeat(count) {
            if (end == 0) {
                if (!whole) return forget()
            } else {
                end -= if (end >= 2 && kept[end - 1].isLowSurrogate() && kept[end - 2].isHighSurrogate()) 2 else 1
            }
        }
        kept.setLength(end)
    }

    override fun textBefore(length: Int): String {
        val kept = before
        if (kept != null && (whole || kept.length >= length)) {
            return if (kept.length <= length) kept.toString() else kept.substring(kept.length - length)
        }
        // More than was asked for: the next questions are answered from it.
        val asked = maxOf(length, KEPT)
        val answer = target.textBefore(asked)
        before = StringBuilder(answer)
        whole = answer.length < asked
        return if (answer.length <= length) answer else answer.substring(answer.length - length)
    }

    override fun takeUp(word: String): Boolean {
        if (!target.takeUp(word)) return false
        composing = word.length
        collapsed = true
        return true
    }

    override fun capitalHere(): Boolean {
        if (before == null) textBefore(KEPT)
        return capitalAfter(before ?: return target.capitalHere(), whole, capitals) ?: target.capitalHere()
    }

    override fun moveCaret(steps: Int) {
        target.moveCaret(steps)
        forget()
    }

    override fun moveCaretLines(steps: Int) {
        target.moveCaretLines(steps)
        forget()
    }

    override fun perform(action: ActionKey) {
        target.perform(action)
        forget()
        if (action != ActionKey.Enter) return
        // Enter is a key, which an app gets to later than to text written after it: the next
        // line's first letter would stand before the line break. The answer to a question comes
        // once the key is on its way through the app, so one is waited for.
        target.textBefore(1)
        // It may still be about the line before, and the next one began small. That a line
        // begins here is known without it, and a field that Enter emptied (a message sent)
        // begins with a capital as well.
        before = StringBuilder("\n")
    }

    override fun press(key: EditKey, control: Boolean) {
        target.press(key, control)
        forget()
    }

    override fun pressWithControl(letter: Char) {
        target.pressWithControl(letter)
        forget()
    }

    private companion object {
        // How much is asked for at once, and about how much is kept: more than any question
        // of the keyboard's (the word before the last, 48 characters back).
        const val KEPT = 128
    }
}

/**
 * Whether a capital belongs after [before], the text up to the caret, in a field that wants
 * [capitals]: at a paragraph's start, after a sentence's end and a space, or at every word's
 * start. `null` where [before] is too short to tell and does not begin where the field does
 * ([whole]).
 *
 * The rules are those of Android's `TextUtils.getCapsMode`, with which fields answer
 * `getCursorCapsMode`: quotes and brackets may stand between the space and the caret, or
 * between the sentence's end and the space, and a point after a word that has one inside
 * ("z.B.") ends no sentence.
 */
internal fun capitalAfter(before: CharSequence, whole: Boolean, capitals: Capitals): Boolean? {
    if (capitals == Capitals.All) return true
    if (capitals == Capitals.None) return false
    var open = before.length
    while (open > 0 && (before[open - 1].isQuote() || before[open - 1].category == CharCategory.START_PUNCTUATION)) open--
    var space = open
    while (space > 0 && (before[space - 1] == ' ' || before[space - 1] == '\t')) space--
    if (space == 0) return if (whole) true else null
    if (before[space - 1] == '\n') return true
    if (capitals == Capitals.Words) return open != space
    // A sentence's start comes after a space.
    if (open == space) return false
    var end = space
    while (end > 0 && (before[end - 1].isQuote() || before[end - 1].category == CharCategory.END_PUNCTUATION)) end--
    if (end == 0) return if (whole) false else null
    val sign = before[end - 1]
    if (sign != '.' && sign != '?' && sign != '!') return false
    if (sign == '.') {
        var at = end - 2
        while (at >= 0 && before[at].isLetter()) at--
        if (at >= 0 && before[at] == '.') return false
        // The word may go on before what is known, with a point in it.
        if (at < 0 && !whole) return null
    }
    return true
}

private fun Char.isQuote(): Boolean = this == '"' || this == '\''
