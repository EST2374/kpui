package dev.kpui.web

import dev.kpui.ImeText
import dev.kpui.TextKind
import dev.kpui.Window
import kotlin.math.max
import kotlin.math.min

/**
 * The page's hidden text field as [TextMirror] reads and writes it: the `<textarea>` of a
 * [BrowserWindow], a plain object in tests. Offsets count UTF-16 code units, as the DOM's do.
 */
internal interface MirrorField {
    /** The text the field holds. */
    val value: String

    /** Where its selection starts; the caret when nothing is selected. */
    val selectionStart: Int

    /** Where its selection ends. */
    val selectionEnd: Int

    /** Puts [value] in the field, selected from [start] to [end]. The input method starts over with it. */
    fun write(value: String, start: Int, end: Int)

    /** Selects from [start] to [end] and leaves the text alone. */
    fun select(start: Int, end: Int)

    /** Has the input method forget what it composes; the text stays as it shows. */
    fun restart()

    /** Says what kind of text the field takes, for the keyboard's corrections and capitals; `null` for none. */
    fun describe(kind: TextKind?)
}

/**
 * Keeps the page's hidden text field ([field]) and the focused text field of [window] the
 * same, in both directions, so that a phone's keyboard works in a canvas as it does in a page:
 * it reads the words around the caret for corrections, suggestions and capitals, deletes what
 * is before the caret, replaces a word it corrects, and composes over a word that is already
 * there. Android's keyboards do the same through `KpuiInputConnection`; in a browser there is
 * no such interface, only a text field the keyboard edits, and the events of what it did.
 *
 * From the window to the field ([sync], after every event the window got and every frame): the
 * text around the selection ([Window.imeText]) is written when the field does not hold it,
 * and only then, because a write makes the input method start over; a selection that moved is
 * only selected. While the browser composes, nothing is written.
 *
 * From the field to the window ([input], [compositionStart], [compositionUpdate],
 * [compositionEnd], [selectionChanged]): what the field held before is compared with what it
 * holds now, and the difference is done to the window's field, as typed text, a deletion
 * around the caret or a composition. The events say too little for that (a browser reports a
 * correction, a deletion and a swiped word as it likes), the text says it all.
 *
 * A password is not mirrored: the field stays empty, as it was for every text before, and
 * what is typed still arrives. An element that takes text without saying what it holds
 * ([Window.imeText] is null) is treated the same way.
 */
internal class TextMirror(private val window: Window, private val field: MirrorField) {
    // What the field holds, as far as this mirror put it there or heard of it.
    private var text = ""
    private var start = 0
    private var end = 0

    /** Where [text] starts in the whole text of the window's field. */
    private var offset = 0

    private var kind: TextKind? = null

    /** Whether the browser's input method composes, between `compositionstart` and `compositionend`. */
    var composing = false
        private set

    /** What it composes, from the last `compositionupdate`. */
    private var data = ""

    /** Where what it composes is in [text]; -1 before that is known. */
    private var composedFrom = -1
    private var composedTo = -1

    /** Set while this mirror itself has the field restart, whose events are not the keyboard's. */
    private var restarting = false

    // What the field should hold, from the last [want]: a part of the window's field's text.
    private var wantText: String? = null
    private var wantFrom = 0
    private var wantTo = 0
    private var wantStart = 0
    private var wantEnd = 0
    private var wantOffset = 0

    /** Whether the window's field says what it holds; one that does not only gets what is typed. */
    private var wantMirrored = false

    /**
     * Whether the field's text is a part of the window's field's text, where [offset] says,
     * with the selection in it: then a place in the field is a place there, and what a keyboard
     * did to the field can be done to it. [fitStart] and [fitEnd] are the selection in the field.
     */
    private var fits = false
    private var fitStart = 0
    private var fitEnd = 0

    /** The window's field as input methods read it, unless it holds a secret. */
    private fun imeText(): ImeText? = if (window.focusedTextKind == TextKind.Password) null else window.imeText

    /**
     * Compares the field with the window's field and returns whether it can stay as it is. It
     * can while it holds a part of that text around the selection ([fits]) with enough of it
     * before and after for a keyboard to read ([MARGIN], or all there is), and nothing that the
     * window's field does not say. Otherwise the `want` values are the part to write: [REACH]
     * characters before and after the selection.
     *
     * Not the whole text, and not the same part of it as far as possible, for two reasons. A
     * write restarts the input method, so a part that holds must be kept while the caret
     * moves and the keyboard types, wherever a new one would be cut. And an editor gives only
     * the blocks of its text around the caret ([ImeText.offset]), which it cuts anew as the
     * caret goes on: the field's part is well inside them, so that typing does not push it
     * out of what the editor says. Text that the app adds far from the caret is not in the
     * field until the caret comes near, which no keyboard notices.
     */
    private fun want(): Boolean {
        val ime = imeText()
        wantMirrored = ime != null
        if (ime == null) {
            wantText = ""
            wantFrom = 0
            wantTo = 0
            wantStart = 0
            wantEnd = 0
            wantOffset = 0
            fits = text.isEmpty() && offset == 0
            fitStart = 0
            fitEnd = 0
            return fits
        }
        val whole = ime.text
        val length = whole.length
        var low = ime.selectionStart
        var high = ime.selectionEnd
        if (ime.compositionStart >= 0) {
            low = min(low, ime.compositionStart)
            high = max(high, ime.compositionEnd)
        }
        wantText = whole
        // Where the part that the field holds is in [whole]; an editor's blocks may have moved on.
        val held = offset - ime.offset
        val heldEnd = held + text.length
        val known = max(held, 0)
        fits = held <= low && high <= heldEnd && whole.regionMatches(known, text, known - held, min(heldEnd, length) - known)
        if (fits) {
            fitStart = ime.selectionStart - held
            fitEnd = ime.selectionEnd - held
            val before = low - held
            val after = heldEnd - high
            if (held >= 0 && heldEnd <= length && (held == 0 || before >= MARGIN) && (heldEnd == length || after >= MARGIN) &&
                before <= MOST && after <= MOST
            ) {
                wantFrom = held
                wantTo = heldEnd
                wantStart = fitStart
                wantEnd = fitEnd
                wantOffset = offset
                return true
            }
        }
        var from = max(0, low - REACH)
        var to = min(length, high + REACH)
        // Never half of a character outside the Basic Multilingual Plane.
        if (from > 0 && whole[from].isLowSurrogate() && whole[from - 1].isHighSurrogate()) from--
        if (to < length && whole[to].isLowSurrogate() && whole[to - 1].isHighSurrogate()) to++
        wantFrom = from
        wantTo = to
        wantStart = ime.selectionStart - from
        wantEnd = ime.selectionEnd - from
        wantOffset = ime.offset + from
        return false
    }

    /** Whether what a keyboard did to the field can be done to the window's field: see [fits]. */
    private fun follows(): Boolean {
        want()
        return fits
    }

    /**
     * Makes the field hold what the window's field holds. Called after everything that can
     * have changed it there: a key, a click, a paste, a frame.
     */
    fun sync() {
        val kind = window.focusedTextKind
        if (kind != this.kind) {
            this.kind = kind
            field.describe(kind)
        }
        var same = want()
        if (composing) {
            // The input method's own steps leave both sides the same, and a field that is not
            // mirrored holds only what is composed until that is done. Anything else while it
            // composes is the app's doing (a field cleared after sending, a value corrected):
            // the input method starts over with the new text and what it composed is dropped,
            // as Android's does for a text that changed under it.
            if (fits || !wantMirrored) return
            if (window.composition != null) window.cancelComposition()
            forget()
            same = want()
        }
        if (!same) {
            val whole = wantText!!
            text = if (wantFrom == 0 && wantTo == whole.length) whole else whole.substring(wantFrom, wantTo)
            field.write(text, wantStart, wantEnd)
        } else if (wantStart != start || wantEnd != end) {
            field.select(wantStart, wantEnd)
        }
        start = wantStart
        end = wantEnd
        offset = wantOffset
    }

    /** The field takes no text any more: it is emptied, so that nothing of a text stays in the page. */
    fun clear() {
        composing = false
        composedFrom = -1
        composedTo = -1
        data = ""
        if (kind != null) {
            kind = null
            field.describe(null)
        }
        if (text.isNotEmpty()) field.write("", 0, 0)
        text = ""
        start = 0
        end = 0
        offset = 0
    }

    /**
     * The window ended a composition itself (a click moved the caret, focus moved on, the app
     * put other text in the field): the browser's input method forgets it.
     */
    fun forget() {
        if (!composing) return
        composing = false
        composedFrom = -1
        composedTo = -1
        data = ""
        restarting = true
        try {
            field.restart()
        } finally {
            restarting = false
        }
        // What was composed stays in the field as text, where the window's field has it too.
        text = field.value
        start = field.selectionStart.coerceIn(0, text.length)
        end = field.selectionEnd.coerceIn(start, text.length)
    }

    // -----------------------------------------------------------------------------------------
    // What the keyboard did to the field
    // -----------------------------------------------------------------------------------------

    /** The field's `input` event: its text changed, by a key, a keyboard or an input method. */
    fun input() {
        if (restarting) return
        val value = field.value
        if (composing && composed(value)) return
        edited(value)
    }

    /**
     * The field's `compositionstart`, with the event's [data]: the selected text that the
     * composition will replace, or, with nothing selected, the word a phone's keyboard takes
     * up again to offer others for it (Android's `setComposingRegion`).
     */
    fun compositionStart(data: String) {
        if (restarting) return
        val value = field.value
        if (value != text) edited(value)
        composing = true
        this.data = ""
        val caret = field.selectionStart.coerceIn(0, value.length)
        composedFrom = caret
        composedTo = caret
        if (data.isEmpty() || field.selectionEnd != field.selectionStart) return
        // A word that is already there: it is around the caret.
        for (from in max(0, caret - data.length)..min(caret, value.length - data.length)) {
            if (!value.startsWith(data, from)) continue
            if (follows() && compose(from, data.length)) {
                this.data = data
                composedFrom = from
                composedTo = from + data.length
            }
            return
        }
    }

    /** The field's `compositionupdate`: [data] is what is composed from now on; the text follows with `input`. */
    fun compositionUpdate(data: String) {
        if (restarting) return
        if (!composing) compositionStart("")
        this.data = data
    }

    /** The field's `compositionend`: the input method is done, and [data] stays as text. */
    fun compositionEnd(data: String) {
        if (restarting) return
        val value = field.value
        if (!composing) {
            if (value != text) edited(value) else sync()
            return
        }
        // Chrome changes the text and says `input` before this, Firefox after: either way the
        // field holds the final text now.
        this.data = data
        val followed = value == text || composed(value)
        composing = false
        composedFrom = -1
        composedTo = -1
        this.data = ""
        if (!followed) return edited(value)
        if (window.composition != null) window.commitComposition()
        sync()
    }

    /** The field's selection changed: a keyboard moved the caret (a swipe along its space bar). */
    fun selectionChanged() {
        if (restarting) return
        val from = field.selectionStart
        val to = field.selectionEnd
        if (from == start && to == end) return
        // With other text too, an `input` event is on its way and brings the selection.
        if (field.value != text) return
        if (composing) {
            // The input method's caret inside what it composes.
            if (from == to && from in composedFrom..composedTo && window.composition != null && window.composition == data) {
                window.setComposition(data, from - composedFrom)
            }
            start = from
            end = to
            return
        }
        if (!follows()) return sync()
        if (imeText() != null) window.setImeSelection(offset + from, offset + to)
        start = from
        end = to
        sync()
    }

    /**
     * The field holds [value] in place of [text], and nothing is composed (or what is composed
     * could not be followed): one stretch of the text was replaced, which is done to the
     * window's field. The caret, which is after what was put in, says which stretch where the
     * text alone does not ("aa" to "aaa").
     */
    private fun edited(value: String) {
        val selectionStart = field.selectionStart.coerceIn(0, value.length)
        val selectionEnd = field.selectionEnd.coerceIn(selectionStart, value.length)
        if (value != text) {
            val old = text
            var suffix = 0
            val longest = min(old.length, value.length)
            val afterCaret = min(longest, value.length - selectionEnd)
            while (suffix < afterCaret && old[old.length - 1 - suffix] == value[value.length - 1 - suffix]) suffix++
            var prefix = 0
            while (prefix < longest - suffix && old[prefix] == value[prefix]) prefix++
            // Whole characters: two that share half of their code are replaced as a whole.
            if (prefix > 0 && old[prefix - 1].isHighSurrogate()) prefix--
            if (suffix > 0 && old[old.length - suffix].isLowSurrogate()) suffix--
            val inserted = value.substring(prefix, value.length - suffix)
            // The keyboard edited the text this mirror showed it. If the window's field holds
            // another by now, the places mean nothing there: what was typed is still typed.
            if (follows()) replace(prefix, old.length - suffix, inserted) else if (inserted.isNotEmpty()) insert(inserted)
            text = value
            start = selectionStart
            end = selectionEnd
            // Where the keyboard left the caret, if that is not after what it put in.
            if (follows() && wantMirrored && (fitStart != selectionStart || fitEnd != selectionEnd)) {
                window.setImeSelection(offset + selectionStart, offset + selectionEnd)
            }
        } else {
            start = selectionStart
            end = selectionEnd
        }
        // A field may take an edit differently (a single line drops a line break): it decides.
        sync()
    }

    /** Replaces [from] to [to] of [text] with [inserted] in the window's field, which holds [text]. */
    private fun replace(from: Int, to: Int, inserted: String) {
        // Composed in the window only (the browser's input method is not composing): it stays as text.
        if (window.composition != null) window.finishComposition()
        val ime = imeText()
        if (ime == null) {
            if (inserted.isNotEmpty()) insert(inserted)
            return
        }
        val selectionStart = ime.offset + ime.selectionStart
        val selectionEnd = ime.offset + ime.selectionEnd
        val first = offset + from
        val last = offset + to
        if (inserted.isEmpty()) {
            // A deletion around the caret, as a keyboard's backspace is; elsewhere from its end.
            var caret = selectionStart
            if (selectionStart != selectionEnd || caret < first || caret > last) {
                window.setImeSelection(last, last)
                caret = last
            }
            window.deleteSurroundingText(caret - first, last - caret)
            return
        }
        if (selectionStart != first || selectionEnd != last) window.setImeSelection(first, last)
        insert(inserted)
    }

    /** Typed text. A line break alone is the keyboard's Enter, which a text area may take as a key. */
    private fun insert(text: String) {
        if (text == "\n") window.commitComposition(text) else window.textInput(text)
    }

    /**
     * The field holds [value] while the input method composes [data]: finds where, and what of
     * [text] that replaced, and shows it as the composition of the window's field. Returns
     * false when [value] is not [text] with one stretch replaced by [data].
     */
    private fun composed(value: String): Boolean {
        val caret = field.selectionEnd.coerceIn(0, value.length)
        // What it replaced is as much longer or shorter than [data] as the text is.
        val replaced = text.length - value.length + data.length
        if (replaced < 0) return false
        var from = -1
        if (fits(value, composedFrom, replaced)) {
            from = composedFrom
        } else if (fits(value, caret - data.length, replaced)) {
            // The first step of a composition over a word that was there, which no event named.
            from = caret - data.length
        } else {
            var prefix = 0
            while (prefix < min(text.length, value.length) && text[prefix] == value[prefix]) prefix++
            if (fits(value, prefix, replaced)) from = prefix
        }
        if (from < 0) return false
        if (imeText() == null) {
            // Not mirrored: the field holds what is composed and nothing else.
            if (replaced != text.length || data.length != value.length) return false
            if (data.isEmpty()) window.cancelComposition()
        } else {
            if (!follows() || !compose(from, replaced)) return false
            // Composed away: nothing is left of it, nor of the text it stood for. The input
            // method may still go on composing.
            if (data.isEmpty() && window.composition != null) window.commitComposition("")
        }
        if (data.isNotEmpty()) window.setComposition(data, (caret - from).coerceIn(0, data.length))
        text = value
        start = field.selectionStart.coerceIn(0, value.length)
        end = caret
        composedFrom = from
        composedTo = from + data.length
        return true
    }

    /** Whether [value] is [text] with [replaced] characters at [from] replaced by [data]. */
    private fun fits(value: String, from: Int, replaced: Int): Boolean {
        if (from < 0 || from + data.length > value.length || from + replaced > text.length) return false
        if (!value.startsWith(data, from)) return false
        val rest = value.length - from - data.length
        return text.regionMatches(0, value, 0, from) && text.regionMatches(from + replaced, value, from + data.length, rest)
    }

    /**
     * Has the window's field compose the [length] characters at [from] of [text], which it
     * holds: what is composed next takes their place. With none, the caret goes there.
     */
    private fun compose(from: Int, length: Int): Boolean {
        val ime = imeText() ?: return false
        val first = offset + from
        val composes = window.composition != null && ime.compositionStart >= 0
        if (composes && ime.offset + ime.compositionStart == first && ime.compositionEnd - ime.compositionStart == length) return true
        if (window.composition != null) window.finishComposition()
        if (length > 0) return window.setCompositionRange(first, first + length)
        val now = imeText() ?: return false
        if (now.selectionStart != now.selectionEnd || now.offset + now.selectionStart != first) window.setImeSelection(first, first)
        return true
    }

    private companion object {
        /**
         * How much text before and after the selection is written to the field: more than a
         * keyboard reads for its suggestions, and half of the blocks an editor gives.
         */
        const val REACH = 512

        /** With less than this left between the selection and an end of the field's part, a new part is written. */
        const val MARGIN = 128

        /** And with more than this, which only much typing or a long selection given up leaves. */
        const val MOST = 4096
    }
}
