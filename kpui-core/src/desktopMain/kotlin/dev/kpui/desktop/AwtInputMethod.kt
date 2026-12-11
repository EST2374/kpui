package dev.kpui.desktop

import dev.kpui.Window
import java.awt.Component
import java.awt.IllegalComponentStateException
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.InputMethodEvent
import java.awt.event.InputMethodListener
import java.awt.font.TextHitInfo
import java.awt.im.InputMethodRequests
import java.text.AttributedCharacterIterator
import java.text.AttributedString
import java.text.CharacterIterator
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Connects AWT's input methods to a [Window], so that what an input method composes is shown in
 * the focused field ("on the spot") instead of in a window of the input method's own, and its
 * candidate window opens next to the field's caret.
 *
 * AWT treats a component as such a client when it has an [InputMethodListener] and returns
 * [InputMethodRequests] from `getInputMethodRequests`; [DesktopSurface.inputMethodRequests]
 * hands this object to the surface's component for that. Without it, input methods still work,
 * but compose in their own window and commit as typed characters.
 */
internal class AwtInputMethod(
    private val component: Component,
    private val window: Window,
    private val unitsPerPixel: () -> Float = { 1f },
) : InputMethodListener, InputMethodRequests {
    /** What AWT's input method composes, as it last said. */
    private var composing: String? = null

    /**
     * Has the input method end its composition: the window has inserted it already. See
     * [dev.kpui.WindowHost.resetInputMethod].
     */
    fun reset() {
        composing = null
        // Every AWT input method commits what it composed here (X11 and Windows at once, macOS
        // a little later), and none can be told to drop it instead. The window drops that echo.
        component.inputContext?.endComposition()
    }

    override fun inputMethodTextChanged(event: InputMethodEvent) {
        event.consume()
        val text = event.text
        val committedCount = event.committedCharacterCount
        val committed = StringBuilder()
        val composed = StringBuilder()
        if (text != null) {
            var index = 0
            var c = text.first()
            while (c != CharacterIterator.DONE) {
                if (index < committedCount) committed.append(c) else composed.append(c)
                c = text.next()
                index++
            }
        }
        if (committed.isNotEmpty()) window.commitComposition(committed.toString())
        // The caret's offset counts in the composed text, after what was committed.
        if (composed.isNotEmpty()) {
            composing = composed.toString()
            window.setComposition(composed.toString(), event.caret?.insertionIndex ?: composed.length)
        } else {
            composing = null
            if (committed.isEmpty()) window.cancelComposition()
        }
    }

    override fun caretPositionChanged(event: InputMethodEvent) {
        event.consume()
        val composed = composing ?: return
        window.setComposition(composed, event.caret?.insertionIndex ?: composed.length)
    }

    // -----------------------------------------------------------------------------------------
    // InputMethodRequests
    // -----------------------------------------------------------------------------------------

    /**
     * Where the input method's candidate window goes: under the caret of the focused field, in
     * screen coordinates. AWT's units are the window's logical pixels times [unitsPerPixel].
     */
    override fun getTextLocation(offset: TextHitInfo?): Rectangle {
        val origin = try {
            component.locationOnScreen
        } catch (_: IllegalComponentStateException) {
            Point(0, 0) // not on screen (yet)
        }
        val caret = window.imeCursorRect ?: return Rectangle(origin.x, origin.y, 0, 0)
        val units = unitsPerPixel()
        val left = floor(caret.x * units).toInt()
        val top = floor(caret.y * units).toInt()
        return Rectangle(
            origin.x + left, origin.y + top,
            max(1, ceil((caret.x + caret.width) * units).toInt() - left), ceil((caret.y + caret.height) * units).toInt() - top,
        )
    }

    /** Clicks into the composition are not passed to the input method; a click ends it. */
    override fun getLocationOffset(x: Int, y: Int): TextHitInfo? = null

    // The field's text without the composition, from Window.imeText: input methods read it for
    // reconversion (converting text again) and for suggestions from the words around the caret.

    override fun getInsertPositionOffset(): Int {
        val state = window.imeText ?: return 0
        return if (state.compositionStart >= 0) state.compositionStart else state.selectionStart
    }

    override fun getCommittedText(
        beginIndex: Int,
        endIndex: Int,
        attributes: Array<out AttributedCharacterIterator.Attribute>?,
    ): AttributedCharacterIterator {
        val text = window.imeText?.committedText ?: return EMPTY.iterator
        val begin = beginIndex.coerceIn(0, text.length)
        return AttributedString(text.substring(begin, endIndex.coerceIn(begin, text.length))).iterator
    }

    override fun getCommittedTextLength(): Int = window.imeText?.committedText?.length ?: 0

    override fun cancelLatestCommittedText(attributes: Array<out AttributedCharacterIterator.Attribute>?): AttributedCharacterIterator? = null

    override fun getSelectedText(attributes: Array<out AttributedCharacterIterator.Attribute>?): AttributedCharacterIterator {
        val state = window.imeText ?: return EMPTY.iterator
        if (state.compositionStart >= 0 || state.selectionStart == state.selectionEnd) return EMPTY.iterator
        return AttributedString(state.text.substring(state.selectionStart, state.selectionEnd)).iterator
    }

    private companion object {
        val EMPTY = AttributedString("")
    }
}
