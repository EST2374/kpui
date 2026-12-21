package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.keyboard.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A text field as an `InputConnection` shows it to a keyboard: text, a caret, and the word being
 * composed. It answers a capital at a sentence's start, as Android's `getCursorCapsMode` does.
 */
class FakeField(initial: String = "") : TextTarget {
    val text = StringBuilder(initial)
    var caret = initial.length
    var composingStart = -1
    var composingEnd = -1
    val actions = ArrayList<ActionKey>()
    var ticks = 0

    val value: String get() = text.toString()

    override fun compose(text: String) {
        val start = if (composingStart >= 0) composingStart else caret
        if (composingStart >= 0) this.text.delete(composingStart, composingEnd)
        this.text.insert(start, text)
        caret = start + text.length
        if (text.isEmpty()) { composingStart = -1; composingEnd = -1 } else { composingStart = start; composingEnd = caret }
    }

    override fun finishComposing() { composingStart = -1; composingEnd = -1 }

    override fun commit(text: String) {
        if (composingStart >= 0) {
            this.text.delete(composingStart, composingEnd)
            caret = composingStart
            finishComposing()
        }
        this.text.insert(caret, text)
        caret += text.length
    }

    override fun deleteBefore(count: Int) {
        val start = (caret - count).coerceAtLeast(0)
        text.delete(start, caret)
        caret = start
    }

    override fun textBefore(length: Int): String = text.substring((caret - length).coerceAtLeast(0), caret)

    override fun moveCaret(steps: Int) { caret = (caret + steps).coerceIn(0, text.length) }

    override fun capitalHere(): Boolean {
        val before = textBefore(caret).trimEnd()
        return before.isEmpty() || (before.last() in ".!?" && textBefore(1) == " ")
    }

    override fun perform(action: ActionKey) {
        actions += action
        if (action == ActionKey.Enter) commit("\n")
    }

    override fun keyFeedback() { ticks++ }
}

/** W10 of APPS-ROADMAP.md: the soft keyboard, its model by itself and its keys in a window. */
class KeyboardTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val model = KeyboardModel()
    private var pointerTime = 0L

    private fun key(id: String): Key = model.rows.flatten().first { it.id == id }

    /** A finger taps [id]: down and up, a little later. */
    private fun tap(id: String, pointer: Int = 0) {
        pointerTime += 400
        model.down(pointer, key(id), 0f, pointerTime)
        model.up(pointer)
    }

    private fun type(text: String) {
        for (c in text) tap(if (c == ' ') "key-space" else "key-${c.lowercaseChar()}")
    }

    @Test
    fun lettersAreComposedIntoWordsAndASpaceKeepsThem() {
        val field = FakeField()
        model.start(KeyboardField(), field)
        assertEquals(ShiftState.Once, model.shift, "a sentence starts with a capital")
        type("hallo welt")
        assertEquals("Hallo welt", field.value)
        assertEquals("welt", model.composing, "the last word is still being typed")
        assertEquals(field.composingStart, 6)
        tap("key-space")
        assertEquals("Hallo welt ", field.value)
        assertEquals(-1, field.composingStart)
        assertEquals(11, field.ticks, "every key ticks")
    }

    @Test
    fun aLetterIsWrittenAsTheFingerComesDownAndTwoFingersOverlap() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.down(0, key("key-a"), 0f, 0)
        assertEquals("a", field.value, "before the finger lifts")
        // The next thumb goes down before the first is up.
        model.down(1, key("key-b"), 0f, 30)
        assertEquals("ab", field.value)
        assertEquals(setOf(0, 1), model.held.keys)
        model.up(0)
        model.up(1)
        assertEquals("ab", field.value)
        assertTrue(model.held.isEmpty())
    }

    @Test
    fun shiftOnceThenLockedByADoubleTap() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        assertEquals(ShiftState.Off, model.shift)
        tap("key-shift")
        assertEquals(ShiftState.Once, model.shift)
        type("ab")
        assertEquals("Ab", field.value)
        tap("key-shift")
        pointerTime -= 350
        tap("key-shift")
        assertEquals(ShiftState.Locked, model.shift)
        type("cd")
        assertEquals("AbCD", field.value)
        tap("key-shift")
        assertEquals(ShiftState.Off, model.shift)
    }

    @Test
    fun aSentencesEndBringsTheCapitalBack() {
        val field = FakeField()
        model.start(KeyboardField(), field)
        type("ja")
        tap("key-.")
        assertEquals(ShiftState.Off, model.shift, "right after the point")
        tap("key-space")
        assertEquals(ShiftState.Once, model.shift)
        type("gut")
        assertEquals("Ja. Gut", field.value)
    }

    @Test
    fun aLongPressOffersTheAlternatesAndTheChosenOneReplacesTheLetter() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("gr")
        model.down(0, key("key-u"), 100f, 0)
        assertEquals("gru", field.value)
        clock.advance(400)
        val shown = assertNotNull(model.alternates)
        assertEquals(listOf("ú", "ù", "û", "ü"), shown.choices)
        assertEquals(3, shown.chosen, "the ü hinted on the key comes first")
        model.move(0, 100f - 36f - 10f, 0f)
        assertEquals(2, model.alternates?.chosen, "one to the left")
        model.move(0, 100f + 5f, 0f)
        assertEquals(3, model.alternates?.chosen, "and back")
        model.up(0)
        assertNull(model.alternates)
        assertEquals("grü", field.value)
        assertEquals("grü", model.composing, "still the same word")
    }

    @Test
    fun theEuroSignOnEEndsTheWord() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("5 ")
        model.down(0, key("key-e"), 0f, 0)
        clock.advance(400)
        model.up(0)
        assertEquals("5 €", field.value)
        assertEquals("", model.composing)
    }

    @Test
    fun backspaceRepeatsWhenHeldAndThenTakesWholeWords() {
        val field = FakeField("eins zwei drei vier fünf sechs sieben acht neun zehn elf zwölf")
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.down(0, key("key-backspace"), 0f, 0)
        assertEquals("eins zwei drei vier fünf sechs sieben acht neun zehn elf zwöl", field.value)
        clock.advance(399)
        assertEquals("eins zwei drei vier fünf sechs sieben acht neun zehn elf zwöl", field.value, "not yet")
        clock.advance(1 + 60 * 14)
        assertEquals("eins zwei drei vier fünf sechs sieben acht neu", field.value, "fifteen more, one at a time")
        clock.advance(60)
        assertEquals("eins zwei drei vier fünf sechs sieben acht ", field.value, "then a word at a time")
        model.up(0)
        clock.advance(1000)
        assertEquals("eins zwei drei vier fünf sechs sieben acht ", field.value, "and nothing after the lift")
    }

    @Test
    fun aSlideAlongTheSpaceMovesTheCaretAndTypesNoSpace() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("abc")
        model.down(0, key("key-space"), 200f, 0)
        model.move(0, 190f, 0f)
        assertEquals(3, field.caret, "not yet a slide")
        model.move(0, 175f, 0f)
        assertEquals(1, field.caret, "two steps to the left")
        model.up(0)
        assertEquals("abc", field.value)
        assertEquals(-1, field.composingStart, "the word was kept before the caret moved")
    }

    @Test
    fun theFieldDecidesTheKeys() {
        val field = FakeField()
        model.start(KeyboardField(kind = FieldKind.Number, action = ActionKey.Done), field)
        assertEquals(Layer.Numbers, model.layer)
        tap("key-4"); tap("key-2")
        tap("key-action")
        assertEquals("42", field.value)
        assertEquals(listOf(ActionKey.Done), field.actions)

        model.start(KeyboardField(kind = FieldKind.Phone), FakeField())
        assertEquals(Layer.Phone, model.layer)

        model.start(KeyboardField(kind = FieldKind.Email, action = ActionKey.Next), FakeField())
        assertEquals(Layer.Letters, model.layer)
        assertTrue(model.rows.flatten().any { it.id == "key-@" }, "an e-mail field has its @ at hand")
    }

    @Test
    fun aPasswordIsWrittenAsTypedAndNotComposed() {
        val field = FakeField()
        model.start(KeyboardField(kind = FieldKind.Password, capitals = Capitals.None, learns = false), field)
        type("geheim")
        assertEquals("geheim", field.value)
        assertEquals("", model.composing)
        assertEquals(-1, field.composingStart)
    }

    @Test
    fun symbolsAndTheLanguage() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        assertTrue(model.rows.flatten().any { it.id == "key-ü" }, "German starts with ü")
        tap("key-layer-symbols")
        assertEquals(Layer.Symbols, model.layer)
        tap("key-?")
        tap("key-layer-letters")
        assertEquals(Layer.Letters, model.layer)
        assertEquals("?", field.value)
        tap("key-language")
        assertEquals(KeyboardLanguage.English, model.language)
        assertTrue(model.rows.flatten().none { it.id == "key-ü" })
        assertTrue(model.rows[3].any { it.id == "key-z" } && model.rows[1].any { it.id == "key-y" }, "QWERTY")
    }

    @Test
    fun theKeysInAWindowTakeTwoThumbsAtOnce() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 360, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val area = assertNotNull(host.window.inputMethodArea(), "the keys are the part that covers the app")
        assertEquals(56f, area.y, "the room for previews is above them")
        assertEquals(342f, area.y + area.height)
        assertEquals(342f, host.window.contentHeight(390f), "56 of room, five rows of 50, gaps and padding")
        val h = host.boundsOf("key-h")
        val i = host.boundsOf("key-i")
        host.window.touchDown(0, h.x + h.width / 2, h.y + h.height / 2, 0)
        host.renderFrame()
        host.window.touchDown(1, i.x + i.width / 2, i.y + i.height / 2, 20)
        assertEquals("hi", field.value, "both written as they came down")
        host.renderFrame()
        // Each letter twice: on its key, and in a preview above it.
        val h2 = host.find { it.text == "h" }.map { it.bounds.y }
        val i2 = host.find { it.text == "i" }.map { it.bounds.y }
        assertEquals(2, h2.size, "the first thumb's preview")
        assertEquals(2, i2.size, "and the second's")
        assertTrue(h2.min() < h.y && i2.min() < i.y, "above their keys")
        host.window.touchUp(0, h.x + h.width / 2, h.y + h.height / 2, 40)
        host.window.touchUp(1, i.x + i.width / 2, i.y + i.height / 2, 60)
        host.renderFrame()
        assertTrue(model.held.isEmpty())
    }

    @Test
    fun aLongPressInTheWindowShowsTheAlternatesAboveTheKey() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 360, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val o = host.boundsOf("key-o")
        host.window.touchDown(0, o.x + o.width / 2, o.y + o.height / 2, 0)
        host.advance(400)
        host.renderFrame()
        val shown = host.find { it.text in listOf("ó", "ò", "ô", "õ", "ø", "œ", "ö") && it.bounds.y < o.y }
        assertEquals(7, shown.size, "every alternate, above the key")
        host.window.touchUp(0, o.x + o.width / 2, o.y + o.height / 2, 450)
        assertEquals("ö", field.value)
    }
}
