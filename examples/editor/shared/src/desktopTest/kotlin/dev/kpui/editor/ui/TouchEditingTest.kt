package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Stage EM1 through a window with Skia's text: a finger, a soft keyboard's input connection and
 * the extra keys edit the code as on a phone, and pictures go to `build/editor/`.
 */
class TouchEditingTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var time = 0L

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun open(text: String = SAMPLE, theme: Theme = Theme.light(), width: Int = 400): Pair<HeadlessWindow, EditorView> {
        val editor = EditorView()
        editor.show("Main.kt", text)
        val window = HeadlessWindow(width, 700, clock = VirtualClock()) { Themed(theme, editor) }
        host = window
        window.renderFrame()
        return window to editor
    }

    private fun HeadlessWindow.after(millis: Long) {
        time += millis
        advance(millis)
        renderFrame()
    }

    private fun HeadlessWindow.tap(point: Point) {
        window.touchDown(0, point.x, point.y, time)
        after(50)
        window.touchUp(0, point.x, point.y, time)
        after(400)
    }

    // Where character [index] of the first [piece] of code is, from the advance of a monospace font.
    private fun HeadlessWindow.pointIn(piece: String, index: Int): Point {
        val code = boundsOf("code")
        val found = find { it.text?.contains(piece) == true && it.bounds.x > code.x + 20f && it.bounds.y >= code.y }.first()
        val text = found.text!!
        val advance = found.bounds.width / text.length
        return Point(found.bounds.x + advance * (text.indexOf(piece) + index) + 1f, found.bounds.y + found.bounds.height / 2)
    }

    private fun HeadlessWindow.has(key: String) = find { it.key == key }.isNotEmpty()

    private fun EditorView.selected(): String = code.document.textOf(code.document.primary)

    private fun HeadlessWindow.picture(name: String) {
        renderFrame()
        val dir = File("build/editor").apply { mkdirs() }
        screenshot(File(dir, "$name.png"))
    }

    @Test
    fun aTapPlacesTheCaretWithItsHandleAndATapOnItOpensTheToolbar() {
        val (window, editor) = open()
        window.window.clipboardText = "x"
        window.tap(window.pointIn("greeting", 3))
        val doc = editor.code.document
        assertEquals(doc.rope.toString().indexOf("greeting") + 3, doc.primary.head)
        assertTrue(window.has("caretHandle"), "a finger's caret has a handle")
        assertFalse(window.has("paste"), "no toolbar after the first tap")
        assertTrue(window.has("extra-keys"), "the extra keys show for a finger")
        window.tap(window.pointIn("greeting", 3))
        assertTrue(window.has("paste"), "a tap on the caret asks for the toolbar")
        window.click("paste")
        window.renderFrame()
        assertTrue(doc.rope.toString().contains("grexeting"))
        assertFalse(window.has("paste"), "pasted, the toolbar closes")
    }

    @Test
    fun aLongPressSelectsAWordWithHandlesAndTheToolbarCopiesIt() {
        val (window, editor) = open()
        window.longPress(window.pointIn("greeting", 2))
        assertEquals("greeting", editor.selected())
        assertTrue(window.has("selectionStart") && window.has("selectionEnd"))
        assertTrue(window.has("copy") && window.has("cut") && window.has("selectAll"))
        window.picture("touch-selection")
        window.click("copy")
        window.renderFrame()
        assertEquals("greeting", window.window.clipboardText)
        assertTrue(editor.code.document.primary.isEmpty, "copied, the caret goes to the end")
    }

    // A phone's keyboard of [height] comes up, or goes with 0: it takes the foot of the window, as Android says it.
    private fun HeadlessWindow.keyboard(height: Float) {
        SystemAppearance.safeArea = Edges(0f, 0f, height, 0f)
        SystemAppearance.keyboardHeight = height
        renderFrame()
    }

    private fun HeadlessWindow.isInCode(key: String): Boolean {
        val code = boundsOf("code")
        val shown = find { it.key == key }.singleOrNull()?.bounds ?: return false
        return shown.y >= code.y && shown.y + shown.height <= code.y + code.height + 1f
    }

    private fun longFile() = (1..60).joinToString("\n") { "val cup$it = $it" }

    @Test
    fun theKeyboardDoesNotCoverWhatALongPressSelected() {
        val (window, editor) = open(longFile())
        window.longPress(window.pointIn("cup28 ", 2))
        assertEquals("cup28", editor.selected())
        window.keyboard(320f)
        assertTrue(window.isInCode("selectionStart") && window.isInCode("selectionEnd"), "the word is over the keyboard, its handles too")
        assertTrue(window.has("copy"), "and so is the toolbar")
        assertTrue(window.find { it.key == "copy" }.single().bounds.y > 0f)
        window.picture("touch-over-keyboard")
        window.click("copy")
        assertEquals("cup28", window.window.clipboardText)
    }

    @Test
    fun theKeyboardDoesNotCoverTheCaretOfATap() {
        val (window, editor) = open(longFile())
        window.tap(window.pointIn("cup28 ", 3))
        window.keyboard(320f)
        assertTrue(window.isInCode("caretHandle"))
        // It grows by a row of suggestions, and typing goes on in view.
        window.keyboard(370f)
        assertTrue(window.isInCode("caretHandle"))
        repeat(8) { window.window.textInput("\n"); window.renderFrame() }
        val code = window.boundsOf("code")
        val caret = window.find { it.text?.contains("28 = 28") == true }.first().bounds
        assertTrue(caret.y + caret.height <= code.y + code.height + 1f, "typed below the keyboard's edge")
        assertTrue(editor.code.document.rope.toString().contains("cup\n"))
    }

    @Test
    fun whereTheKeyboardLeavesHardlyAnyRoomTheRowItselfShows() {
        // As on a phone held sideways: a row fits, its handle below it does not.
        val (window, _) = open(longFile())
        window.tap(window.pointIn("cup28 ", 3))
        val full = window.boundsOf("code").height
        window.keyboard(full - 24f)
        val code = window.boundsOf("code")
        val row = window.find { it.text?.contains("cup28 ") == true }.first().bounds
        assertTrue(code.height in 20f..30f, "${code.height}")
        assertTrue(row.y >= code.y - 1f && row.y < code.y + code.height / 2, "$row in $code")
    }

    @Test
    fun aCaretThatWasScrolledAwayStaysThereWhenTheKeyboardComes() {
        val (window, editor) = open(longFile())
        window.tap(window.pointIn("cup3 ", 3))
        window.drag(200f, 500f, 200f, 100f)
        window.after(2_000)
        val shown = window.find { it.text?.contains("cup") == true }.minOf { it.text!!.substringAfter("cup").substringBefore(' ').toInt() }
        assertTrue(shown > 4, "scrolled past the caret: $shown")
        window.keyboard(320f)
        assertEquals(shown, window.find { it.text?.contains("cup") == true }.minOf { it.text!!.substringAfter("cup").substringBefore(' ').toInt() })
        assertEquals(2, editor.code.document.rope.lineOf(editor.code.document.primary.head))
    }

    @Test
    fun aLongPressOnANameOffersToRenameIt() {
        val (window, editor) = open()
        window.window.clipboardText = "x"
        window.longPress(window.pointIn("greeting", 2))
        window.picture("touch-name")
        window.clickText("Rename")
        window.renderFrame()
        assertFalse(window.has("copy"), "the toolbar makes room for the field")
        assertTrue(editor.code.renameOpen)
        editor.code.typeNewName("hello")
        editor.code.finishRename()
        window.settle()
        assertEquals(SAMPLE.replace("greeting", "hello"), editor.code.document.rope.toString())
    }

    @Test
    fun onlyAWholeNameIsOfferedToRename() {
        val (window, editor) = open()
        window.longPress(window.pointIn("Hello", 2))
        assertEquals("Hello", editor.selected())
        assertTrue(window.has("copy"))
        assertFalse(window.has("rename"), "a word of a text is no name")
        window.longPress(window.pointIn("val ", 1))
        assertEquals("val", editor.selected())
        assertFalse(window.has("rename"), "nor is a keyword")
    }

    @Test
    fun aLongPressThatMovesExtendsTheSelectionByWords() {
        val (window, editor) = open()
        val start = window.pointIn("val greeting", 5)
        window.window.touchDown(0, start.x, start.y, time)
        window.after(500)
        val end = window.pointIn("\"Hello", 2)
        window.window.touchMove(0, end.x, end.y, time)
        window.after(16)
        window.window.touchUp(0, end.x, end.y, time)
        window.after(16)
        assertEquals("greeting = \"Hello", editor.selected())
        assertTrue(window.has("copy"), "the toolbar shows when the finger lifts")
    }

    @Test
    fun theHandlesFollowTheTextWhenItScrolls() {
        val long = buildString { repeat(200) { append("val line$it = $it\n") } }
        val (window, _) = open(long)
        window.longPress(window.pointIn("line5 ", 1))
        val before = window.boundsOf("selectionStart")
        window.window.scroll(200f, 300f, 0f, 60f)
        window.renderFrame()
        val after = window.boundsOf("selectionStart")
        assertEquals(before.y - 60f, after.y, 0.5f)
        window.window.scroll(200f, 300f, 0f, 400f)
        window.renderFrame()
        assertFalse(window.has("selectionStart"), "scrolled out of view, the handle hides")
    }

    @Test
    fun draggingTheEndHandleMovesTheEndOfTheSelection() {
        val (window, editor) = open()
        window.longPress(window.pointIn("greeting", 2))
        val handle = window.boundsOf("selectionEnd")
        val grabX = handle.x + handle.width / 2
        val grabY = handle.y + handle.height / 2
        window.window.touchDown(0, grabX, grabY, time)
        window.after(16)
        val target = window.pointIn("\"Hello", 3)
        window.window.touchMove(0, target.x + (grabX - handle.x), grabY, time)
        window.after(16)
        window.window.touchUp(0, target.x + (grabX - handle.x), grabY, time)
        window.after(16)
        assertTrue(editor.selected().startsWith("greeting = \"H"), "selected: ${editor.selected()}")
        assertTrue(window.has("copy"), "let go, the toolbar comes back")
    }

    @Test
    fun theKeyboardReadsTheCodeAroundTheCaretAndEditsIt() {
        val (window, editor) = open()
        window.tap(window.pointIn("greeting", 8))
        val w = window.window
        assertEquals(TextKind.Code, w.focusedTextKind, "a keyboard should not correct code")
        assertTrue(w.acceptsMultiLineText)
        val state = assertNotNull(w.imeText)
        val doc = editor.code.document
        val caret = doc.primary.head
        assertEquals(caret, state.offset + state.selectionStart)
        assertEquals("greeting", state.text.substring(state.selectionStart - 8, state.selectionStart))

        // A keyboard picks the word at the caret to offer others for it, and replaces it.
        assertTrue(w.setCompositionRange(caret - 8, caret))
        assertEquals(caret - 8, w.imeText!!.offset + w.imeText!!.compositionStart)
        w.setComposition("message")
        w.commitComposition()
        window.renderFrame()
        assertTrue(doc.rope.toString().contains("val message = "), doc.rope.toString())

        // It deletes around the caret, and selects by absolute offsets.
        w.deleteSurroundingText(3, 0)
        window.renderFrame()
        assertTrue(doc.rope.toString().contains("val mess = "))
        w.setImeSelection(0, 3)
        assertEquals("fun", editor.selected())
        // Punctuation a keyboard commits without composing is typed: the bracket closes.
        w.setImeSelection(doc.primary.end, doc.primary.end)
        w.commitComposition("(")
        window.renderFrame()
        assertTrue(doc.rope.toString().startsWith("fun()"), doc.rope.toString().take(20))
    }

    @Test
    fun aLongFileGivesTheKeyboardOnlyThePartAroundTheCaret() {
        val long = buildString { repeat(5000) { append("val line$it = $it\n") } }
        val (window, editor) = open(long)
        val doc = editor.code.document
        doc.setCaret(doc.rope.lineStart(3000))
        editor.code.refresh(reveal = true)
        window.renderFrame()
        window.tap(window.pointIn("line3000", 0))
        val state = assertNotNull(window.window.imeText)
        assertTrue(state.text.length < 5000, "a part, not ${state.text.length} characters")
        assertEquals(doc.primary.head, state.offset + state.selectionStart)
        assertTrue(state.text.substring(state.selectionStart).startsWith("line3000"))
    }

    @Test
    fun theExtraKeysTypeTabSymbolsAndArrowsAndCtrlLatches() {
        // Wide enough for the symbols, which scroll into view on a phone.
        val (window, editor) = open(width = 1400)
        window.tap(window.pointIn("println", 0))
        val doc = editor.code.document
        val before = doc.rope.toString()
        window.click("key-{")
        window.renderFrame()
        assertTrue(doc.rope.toString().contains("{println"), "typed: ${doc.rope}")
        window.click("left")
        window.click("undo")
        window.renderFrame()
        assertEquals(before, doc.rope.toString())
        window.click("redo")
        window.renderFrame()
        assertTrue(doc.rope.toString().contains("{println"))
        window.click("undo")
        window.renderFrame()

        // Ctrl latches for the next letter, which a soft keyboard composes: Ctrl+A selects all.
        window.click("ctrl")
        window.renderFrame()
        assertTrue(editor.code.controlLatched)
        window.window.setComposition("a")
        window.renderFrame()
        assertFalse(editor.code.controlLatched, "the latch lets go")
        assertEquals(null, window.window.composition, "the letter is not composed")
        assertEquals(before, doc.rope.toString(), "nor typed")
        assertEquals(doc.rope.length, editor.selected().length, "Ctrl+A selected everything")
        window.picture("touch-extra-keys")
    }

    @Test
    fun besideAKeyboardWithARowForCodeOnlyTheOtherKeysShow() {
        val (window, editor) = open()
        var ofKeyboard by globalState(true)
        editor.keyboardHasCodeKeys = { ofKeyboard }
        window.tap(window.pointIn("greeting", 3))
        assertTrue(window.has("esc") && window.has("left"), "no keyboard is up yet")
        window.keyboard(320f)
        for (key in listOf("esc", "tab", "ctrl", "left", "up", "down", "right", "key-(", "key-]", "key-{")) assertFalse(window.has(key), key)
        for (key in listOf("undo", "redo", "key-<", "key-;", "key-=")) assertTrue(window.has(key), key)
        window.picture("touch-extra-keys-beside")
        window.click("key-;")
        window.renderFrame()
        assertTrue(editor.code.document.rope.toString().contains("gre;eting"))
        window.click("undo")
        window.renderFrame()
        assertFalse(editor.code.document.rope.toString().contains("gre;eting"))
        // Another keyboard is chosen while the code is in front.
        ofKeyboard = false
        window.renderFrame()
        assertTrue(window.has("esc") && window.has("ctrl") && window.has("key-("))
        window.click("ctrl")
        ofKeyboard = true
        window.renderFrame()
        assertTrue(window.has("ctrl"), "latched, it stays to let go of it")
        window.click("ctrl")
        window.renderFrame()
        assertFalse(window.has("ctrl"))
    }

    @Test
    fun twoFingersChangeTheFontSize() {
        val (window, editor) = open()
        val size = editor.code.fontSize
        val w = window.window
        w.touchDown(0, 150f, 300f, time)
        w.touchDown(1, 250f, 300f, time)
        window.after(16)
        w.touchMove(0, 100f, 300f, time)
        w.touchMove(1, 300f, 300f, time)
        window.after(16)
        w.touchUp(0, 100f, 300f, time)
        w.touchUp(1, 300f, 300f, time)
        window.after(16)
        assertTrue(editor.code.fontSize > size * 1.5f, "pinched open: ${editor.code.fontSize}")
    }

    @Test
    fun onANarrowPhoneTheStatusStaysOnOneLine() {
        val (window, _) = open(width = 160)
        // A wrapped status is two lines, centred in the bar: the first would sit above the name.
        val status = window.find { it.text?.startsWith("Ln ") == true }.single()
        val name = window.find { it.text == "Main.kt" }.single()
        assertEquals(name.bounds.y, status.bounds.y, "status wraps: ${status.text} at ${status.bounds}")
        assertTrue(status.bounds.right <= 160f, "status leaves the window: ${status.bounds}")
    }

    private companion object {
        val SAMPLE = """
            fun main() {
                val greeting = "Hello, kpui"
                println(greeting)
            }
        """.trimIndent()
    }
}
