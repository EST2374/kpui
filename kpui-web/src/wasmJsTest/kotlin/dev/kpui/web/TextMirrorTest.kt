package dev.kpui.web

import dev.kpui.ImeText
import dev.kpui.TextKind
import dev.kpui.View
import dev.kpui.div
import dev.kpui.h
import dev.kpui.px
import dev.kpui.textArea
import dev.kpui.textInput
import dev.kpui.w
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * [TextMirror] between a field that behaves as a browser's textarea does and the text fields of
 * a window, driven with the steps of keyboards in the order browsers report them: Chrome with
 * Android's keyboards (a word composed letter by letter, corrected on Space, taken up again
 * with `setComposingRegion`, deleted with `deleteSurroundingText`), a desktop's keys and input
 * methods, and Firefox, which says `compositionend` before `input`.
 */
class TextMirrorTest {
    private class Fields : View() {
        var line by state("")
        var prose by state("")
        var secret by state("")
        val typed = ArrayList<String>()

        override fun render() = div {
            textInput(line, { line = it }) { id("line"); w(300.px) }
            textArea(prose, { prose = it }) { id("prose"); w(300.px); h(80.px) }
            textInput(secret, { secret = it }) { id("secret"); password(); w(300.px) }
            div { id("keys"); w(300.px); h(20.px); onTextInput { typed.add(it) } }
        }
    }

    /** A textarea as the mirror sees one, with what a browser does to it for a keyboard. */
    private class Field : MirrorField {
        override var value = ""
        override var selectionStart = 0
        override var selectionEnd = 0
        var writes = 0
        var restarts = 0
        var kind: TextKind? = null

        override fun write(value: String, start: Int, end: Int) {
            this.value = value
            selectionStart = start
            selectionEnd = end
            writes++
        }

        override fun select(start: Int, end: Int) {
            selectionStart = start
            selectionEnd = end
        }

        override fun restart() { restarts++ }

        override fun describe(kind: TextKind?) { this.kind = kind }

        /** Puts [text] in place of [from] to [to], the caret after it, as typing does. */
        fun put(text: String, from: Int = selectionStart, to: Int = selectionEnd) {
            value = value.substring(0, from) + text + value.substring(to)
            selectionStart = from + text.length
            selectionEnd = selectionStart
        }
    }

    /** A page with a window, its mirror and a keyboard that edits the field as browsers have it. */
    private class Page(val host: HeadlessWindow, val view: Fields) {
        val field = Field()
        val mirror = TextMirror(host.window, field)
        val window get() = host.window

        // What the browser's input method composes, in the field.
        private var from = -1
        private var to = -1

        /** Clicks the field [id], as a page does: the frame after it brings the mirror up to date. */
        fun focus(id: String) {
            host.click(id)
            frame()
        }

        fun frame() {
            host.renderFrame()
            mirror.sync()
        }

        /** A key that types, or a keyboard that commits text without composing it. */
        fun type(text: String) {
            field.put(text)
            mirror.input()
            frame()
        }

        /** A keyboard's backspace, which deletes around the caret (`deleteSurroundingText`). */
        fun delete(before: Int, after: Int = 0) {
            field.put("", field.selectionStart - before, field.selectionEnd + after)
            mirror.input()
            frame()
        }

        /** The input method composes [text], with its caret [caret] characters in: Chrome's and Firefox's order. */
        fun compose(text: String, caret: Int = text.length) {
            if (from < 0) {
                from = field.selectionStart
                to = field.selectionEnd
                mirror.compositionStart(field.value.substring(from, to))
            }
            mirror.compositionUpdate(text)
            field.put(text, from, to)
            to = from + text.length
            field.select(from + caret, from + caret)
            mirror.input()
            frame()
        }

        /** Android's `setComposingRegion`: a word that is there becomes what is composed; nothing changes. */
        fun composeRegion(start: Int, end: Int, announced: Boolean = true) {
            from = start
            to = end
            val word = field.value.substring(start, end)
            mirror.compositionStart(if (announced) word else "")
            mirror.compositionUpdate(word)
            frame()
        }

        /** The input method commits [text] in place of what it composed, as Chrome says it: `input`, then `compositionend`. */
        fun commit(text: String) {
            if (from < 0) {
                from = field.selectionStart
                to = field.selectionEnd
                mirror.compositionStart(field.value.substring(from, to))
            }
            if (field.value.substring(from, to) != text) {
                mirror.compositionUpdate(text)
                field.put(text, from, to)
                mirror.input()
            }
            mirror.compositionEnd(text)
            from = -1
            to = -1
            frame()
        }

        /** The same as Firefox says it: `compositionend` first, `input` after. */
        fun commitAsFirefox(text: String) {
            mirror.compositionUpdate(text)
            field.put(text, from, to)
            mirror.compositionEnd(text)
            mirror.input()
            from = -1
            to = -1
            frame()
        }

        /** The window ended the composition; the browser's input method composes nothing. */
        fun ended() {
            from = -1
            to = -1
        }

        /** The keyboard moves the caret. */
        fun select(start: Int, end: Int = start) {
            field.select(start, end)
            mirror.selectionChanged()
            frame()
        }

        fun assertField(value: String, start: Int, end: Int = start, message: String = "") {
            assertEquals(Triple(value, start, end), Triple(field.value, field.selectionStart, field.selectionEnd), message)
        }
    }

    private suspend fun page(): Page {
        val view = Fields()
        val host = HeadlessWindow(machineFonts(), 320, 240) { view }
        host.renderFrame()
        return Page(host, view)
    }

    @Test
    fun theFieldHoldsTheFocusedFieldsText() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.view.line = "hello world"
            page.focus("line")
            assertEquals(TextKind.Line, page.field.kind)
            assertEquals("hello world", page.field.value, "the keyboard reads the words around the caret")
            assertEquals(1, page.field.writes)

            // A caret that moves in the window is only selected in the field: nothing restarts.
            page.window.setImeSelection(5, 5)
            page.frame()
            page.assertField("hello world", 5)
            page.window.setImeSelection(0, 5)
            page.frame()
            page.assertField("hello world", 0, 5)
            assertEquals(1, page.field.writes)

            // The app changes the text: the field is written again.
            page.view.line = "other"
            page.frame()
            assertEquals("other", page.field.value)
            assertEquals(2, page.field.writes)

            // Another field: its text and its kind.
            page.view.prose = "Two\nlines"
            page.focus("prose")
            assertEquals(TextKind.Prose, page.field.kind)
            assertEquals("Two\nlines", page.field.value)

            // A password stays out of the page.
            page.view.secret = "hunter2"
            page.focus("secret")
            assertEquals(TextKind.Password, page.field.kind)
            page.assertField("", 0)
            page.type("x")
            assertTrue(page.view.secret.contains("x") && page.view.secret.length == 8, "typed into the password: ${page.view.secret}")
            page.assertField("", 0, message = "and gone from the field")

            // Text input ends: nothing stays behind.
            page.focus("line")
            assertEquals("other", page.field.value)
            page.mirror.clear()
            page.assertField("", 0)
            assertNull(page.field.kind)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun keysTypeAndDeleteWithoutRestartingTheKeyboard() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.focus("line")
            val writes = page.field.writes
            page.type("a")
            page.type("b")
            page.type("c")
            assertEquals("abc", page.view.line)
            // A selection typed over.
            page.window.setImeSelection(1, 2)
            page.frame()
            page.assertField("abc", 1, 2)
            page.type("XY")
            assertEquals("aXYc", page.view.line)
            assertEquals(ImeText("aXYc", 3, 3), page.window.imeText)
            // Backspace and Delete as a phone's keyboard does them.
            page.delete(1)
            assertEquals("aXc", page.view.line)
            page.delete(0, 1)
            assertEquals("aX", page.view.line)
            // The same letter again: the caret says where it went.
            page.type("X")
            page.select(1)
            assertEquals(ImeText("aXX", 1, 1), page.window.imeText, "the keyboard moved the caret")
            page.type("X")
            assertEquals(ImeText("aXXX", 2, 2), page.window.imeText)
            // A deletion that is not at the caret (a keyboard's correction).
            page.field.value = "XXX"
            page.field.select(3, 3)
            page.mirror.input()
            page.frame()
            assertEquals("XXX", page.view.line)
            assertEquals(ImeText("XXX", 3, 3), page.window.imeText)
            // Characters outside the Basic Multilingual Plane are replaced whole.
            page.select(3)
            page.type("\uD83D\uDE00")
            page.field.put("\uD83D\uDE01", 3, 5)
            page.mirror.input()
            page.frame()
            assertEquals("XXX\uD83D\uDE01", page.view.line)
            assertEquals(writes, page.field.writes, "the keyboard's own edits never write the field")
            assertEquals(0, page.field.restarts)

            // A single line drops a line break: the field decides, and the textarea follows.
            page.type("\n")
            assertEquals("XXX\uD83D\uDE01", page.view.line)
            assertEquals("XXX\uD83D\uDE01", page.field.value)
            assertEquals(writes + 1, page.field.writes)

            // A text area takes it.
            page.focus("prose")
            page.type("one")
            page.type("\n")
            page.type("two")
            assertEquals("one\ntwo", page.view.prose)
            assertEquals("one\ntwo", page.field.value)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun aPhoneKeyboardComposesCorrectsAndTakesWordsUpAgain() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.focus("line")
            val writes = page.field.writes
            // A word composed letter by letter shows as the composition, in place.
            page.compose("t")
            page.compose("te")
            page.compose("teh")
            assertTrue(page.mirror.composing)
            assertEquals("teh", page.window.composition)
            assertEquals(ImeText("teh", 3, 3, 0, 3), page.window.imeText)
            assertEquals("", page.view.line, "the owner sees the word once it is committed")
            // Space corrects it.
            page.commit("the ")
            assertFalse(page.mirror.composing)
            assertNull(page.window.composition)
            assertEquals("the ", page.view.line)
            page.assertField("the ", 4)

            // The next word, committed as it is (finishComposingText), then a space typed.
            page.compose("c")
            page.compose("ca")
            assertEquals(ImeText("the ca", 6, 6, 4, 6), page.window.imeText)
            page.commit("ca")
            page.type(" ")
            assertEquals("the ca ", page.view.line)

            // Backspace into the word: the keyboard composes it again, without changing it.
            page.delete(1)
            page.composeRegion(4, 6)
            assertEquals("ca", page.window.composition)
            assertEquals(ImeText("the ca", 6, 6, 4, 6), page.window.imeText)
            assertEquals("the ca", page.view.line)
            // It goes on with the word, and a suggestion replaces it.
            page.compose("cat")
            assertEquals(ImeText("the cat", 7, 7, 4, 7), page.window.imeText)
            page.commit("cart ")
            assertEquals("the cart ", page.view.line)

            // A browser that does not name the word it takes up: the first step shows it.
            page.delete(1)
            page.composeRegion(4, 8, announced = false)
            assertNull(page.window.composition)
            page.compose("carts")
            assertEquals(ImeText("the carts", 9, 9, 4, 9), page.window.imeText)
            page.commit("carts")
            assertEquals("the carts", page.view.line)

            // A word composed away is gone, and the input method goes on from there.
            page.composeRegion(4, 9)
            page.compose("")
            assertEquals("the ", page.view.line)
            assertEquals(ImeText("the ", 4, 4), page.window.imeText)
            page.compose("dog")
            assertEquals(ImeText("the dog", 7, 7, 4, 7), page.window.imeText)
            page.commit("dog")
            assertEquals("the dog", page.view.line)

            // The input method's caret inside what it composes (a Japanese one moves it).
            page.compose("にほんご", caret = 2)
            assertEquals(ImeText("the dogにほんご", 9, 9, 7, 11), page.window.imeText)
            page.select(8)
            assertEquals(ImeText("the dogにほんご", 8, 8, 7, 11), page.window.imeText)
            page.commit("日本語")
            assertEquals("the dog日本語", page.view.line)

            // A selection that an input method composes over.
            page.window.setImeSelection(0, 3)
            page.frame()
            page.compose("A")
            assertEquals(ImeText("A dog日本語", 1, 1, 0, 1), page.window.imeText)
            page.commit("A")
            assertEquals("A dog日本語", page.view.line)

            assertEquals(writes, page.field.writes, "composing never writes the field: a write restarts the input method")
            assertEquals(0, page.field.restarts)
            page.assertField("A dog日本語", 1)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun firefoxSaysTheEndBeforeTheText() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.view.line = "ab"
            page.focus("line")
            page.select(1)
            page.compose("に")
            page.compose("にほ")
            page.commitAsFirefox("日本")
            assertNull(page.window.composition)
            assertEquals("a日本b", page.view.line)
            assertEquals(ImeText("a日本b", 3, 3), page.window.imeText)
            assertEquals(1, page.field.writes)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun theWindowEndsACompositionAndTheAppReplacesText() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.focus("line")
            page.compose("wor")
            // A click in the field ends the composition where it is (Window.endComposition has
            // the host's input method forget it): the word stays, on both sides.
            page.window.endComposition()
            page.mirror.forget()
            page.ended()
            page.frame()
            assertEquals(1, page.field.restarts)
            assertFalse(page.mirror.composing)
            assertEquals("wor", page.view.line)
            page.assertField("wor", 3)
            // The browser's late word of it changes nothing.
            page.mirror.compositionEnd("wor")
            page.frame()
            assertEquals("wor", page.view.line)

            // The app clears the field while a word is composed (a message sent): the input
            // method starts over with the empty field.
            page.compose("d")
            assertEquals(ImeText("word", 4, 4, 3, 4), page.window.imeText)
            val writes = page.field.writes
            page.view.line = ""
            page.frame()
            page.ended()
            assertEquals(2, page.field.restarts)
            assertFalse(page.mirror.composing)
            assertNull(page.window.composition)
            page.assertField("", 0)
            assertEquals(writes + 1, page.field.writes)
            assertEquals("", page.view.line)
            page.type("x")
            assertEquals("x", page.view.line)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun anElementThatOnlyTakesTextGetsWhatIsTyped() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            page.focus("keys")
            assertNull(page.window.imeText)
            page.type("a")
            page.assertField("", 0, message = "the field is emptied after each text, as before")
            page.compose("に")
            page.compose("にほ")
            assertEquals("にほ", page.window.composition)
            page.commit("日本")
            assertNull(page.window.composition)
            page.assertField("", 0)
            assertEquals(listOf("a", "日本"), page.view.typed)
        } finally {
            page.host.dispose()
        }
    }

    @Test
    fun aLongTextIsMirroredAroundTheCaret() = runTest(timeout = 5.minutes) {
        val page = page()
        try {
            val long = buildString { repeat(2000) { append("word").append(it % 10).append(' ') } }
            page.view.prose = long
            page.focus("prose")
            page.window.setImeSelection(6000, 6000)
            page.frame()
            val writes = page.field.writes
            assertEquals(1024, page.field.value.length, "a part of the text")
            val caret = page.field.selectionStart
            assertEquals(long.substring(6000 - caret, 6000 - caret + page.field.value.length), page.field.value)
            // Typing and moving a little keep the part: nothing is written.
            page.type("X")
            page.delete(1)
            page.type("Y")
            assertEquals(long.substring(0, 6000) + "Y" + long.substring(6000), page.view.prose)
            page.window.setImeSelection(6100, 6100)
            page.frame()
            assertEquals(writes, page.field.writes)
            // Far away it is another part.
            page.window.setImeSelection(100, 100)
            page.frame()
            assertEquals(writes + 1, page.field.writes)
            assertEquals(100, page.field.selectionStart)
            assertTrue(page.field.value.startsWith("word0 word1"))
        } finally {
            page.host.dispose()
        }
    }
}
