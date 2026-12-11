package dev.kpui.desktop

import dev.kpui.Cursor
import dev.kpui.Element
import dev.kpui.FakeTextSystem
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.div
import dev.kpui.px
import dev.kpui.textInput
import dev.kpui.w
import java.awt.Canvas
import java.awt.event.InputMethodEvent
import java.awt.font.TextHitInfo
import java.text.AttributedCharacterIterator
import java.text.AttributedString
import java.text.CharacterIterator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [AwtInputMethod] against the events AWT's input methods send, without a screen: the events
 * are made here, as an input method on X11, Windows or macOS would send them.
 */
class AwtInputMethodTest {
    private class Field : View() {
        var text by state("")

        override fun render(): Element = div { textInput(text, { text = it }) { w(150.px) } }
    }

    private class Host : WindowHost {
        override val textSystem = FakeTextSystem()
        override var clipboardText: String? = null
        var bridge: AwtInputMethod? = null

        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
        override fun resetInputMethod() { bridge?.reset() }
    }

    private val component = Canvas()
    private val host = Host()
    private val field = Field()
    private val window = Window(host, field)
    private val bridge = AwtInputMethod(component, window).also { host.bridge = it }

    init {
        window.draw(200f, 100f)
        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
    }

    /** What an input method sends: [text], of which the first [committed] characters are done. */
    private fun send(text: String, committed: Int = 0, caret: Int? = null) {
        val iterator = if (text.isEmpty()) null else AttributedString(text).iterator
        val hit = caret?.let { TextHitInfo.leading(it) }
        bridge.inputMethodTextChanged(
            InputMethodEvent(component, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, iterator, committed, hit, hit),
        )
    }

    private fun AttributedCharacterIterator.string(): String {
        val out = StringBuilder()
        var c = first()
        while (c != CharacterIterator.DONE) { out.append(c); c = next() }
        return out.toString()
    }

    @Test
    fun inputMethodsReadTheCommittedTextAroundTheComposition() {
        window.textInput("ab cd")
        window.setImeSelection(3, 5)
        assertEquals("cd", bridge.getSelectedText(null).string())
        send("x", caret = 1)
        // The composition stands for the selection; around it is what is committed.
        assertEquals(3, bridge.committedTextLength)
        assertEquals("ab ", bridge.getCommittedText(0, 3, null).string())
        assertEquals("b", bridge.getCommittedText(1, 2, null).string())
        assertEquals(3, bridge.insertPositionOffset)
        assertEquals("", bridge.getSelectedText(null).string())
    }

    @Test
    fun composedTextIsShownAndCommittedTextInserted() {
        send("に", caret = 1)
        send("にほ", caret = 2)
        assertEquals("にほ", window.composition)
        assertEquals("", field.text)
        send("日本", committed = 2)
        assertEquals("日本", field.text)
        assertEquals(null, window.composition)
    }

    @Test
    fun oneEventCanCommitAndStartTheNextComposition() {
        send("日本ご", committed = 2, caret = 1)
        assertEquals("日本", field.text)
        assertEquals("ご", window.composition)
        // An input method clears what it composes with an event without text.
        send("")
        assertEquals(null, window.composition)
        assertEquals("日本", field.text)
    }

    @Test
    fun theCaretMovesInsideTheComposition() {
        send("にほん", caret = 3)
        window.draw(200f, 100f)
        val atEnd = bridge.getTextLocation(null)
        bridge.caretPositionChanged(
            InputMethodEvent(component, InputMethodEvent.CARET_POSITION_CHANGED, TextHitInfo.leading(1), TextHitInfo.leading(1)),
        )
        window.draw(200f, 100f)
        val atOne = bridge.getTextLocation(null)
        // Characters are 8.4 px wide; the component is not on screen, so it is at 0, 0.
        assertEquals(25, atEnd.x)
        assertEquals(8, atOne.x)
        assertEquals(0, atOne.y)
        assertEquals(17, atOne.height)
    }

    @Test
    fun theCandidateWindowIsPlacedInAwtUnits() {
        val scaled = AwtInputMethod(component, window, unitsPerPixel = { 2f })
        send("にほん", caret = 1)
        window.draw(200f, 100f)
        val caret = window.imeCursorRect!!
        val twice = scaled.getTextLocation(null)
        assertEquals(16, twice.x) // 8.4 logical pixels in, 16.8 AWT units
        assertEquals(kotlin.math.floor(caret.y * 2).toInt(), twice.y)
        assertEquals(kotlin.math.ceil((caret.y + caret.height) * 2).toInt() - twice.y, twice.height)
    }

    @Test
    fun whatTheWindowInsertedWhenFocusMovedIsNotInsertedAgain() {
        send("かな", caret = 2)
        window.endComposition()
        assertEquals("かな", field.text)
        // Told to end its composition, the input method clears it and commits it.
        send("")
        send("かな", committed = 2)
        assertEquals("かな", field.text)
        send("x", committed = 1)
        assertEquals("かなx", field.text)
    }

    @Test
    fun anEchoThatDoesNotComeDoesNotSwallowTheNextComposition() {
        send("かな", caret = 2)
        window.endComposition()
        send("か", caret = 1)
        send("か", committed = 1)
        assertEquals("かなか", field.text)
    }
}
