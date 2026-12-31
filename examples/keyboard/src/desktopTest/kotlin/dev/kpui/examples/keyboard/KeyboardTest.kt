package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    // In code points, as Android's deleteSurroundingTextInCodePoints, which leaves a word being
    // typed alone and deletes what is before it.
    override fun deleteBefore(count: Int) {
        val caret = if (composingStart >= 0) composingStart else caret
        var start = caret
        repeat(count) {
            if (start >= 2 && text[start - 1].isLowSurrogate() && text[start - 2].isHighSurrogate()) start -= 2 else if (start > 0) start--
        }
        text.delete(start, caret)
        this.caret -= caret - start
        if (composingStart >= 0) { composingStart -= caret - start; composingEnd -= caret - start }
    }

    /** How often the field was asked for its text and for its capital: each is a wait for the app. */
    var reads = 0
    var capitalAsks = 0

    override fun textBefore(length: Int): String {
        reads++
        return text.substring((caret - length).coerceAtLeast(0), caret)
    }

    /** Whether the field tells the keyboard where its caret is, as most do ([takeUp]). */
    var says = true

    override fun textAfter(length: Int): String = text.substring(caret, (caret + length).coerceAtMost(text.length))

    override fun takeUp(word: String): Boolean {
        if (!says || !endsWordAt(text, caret, caret, word)) return false
        composingStart = caret - word.length
        composingEnd = caret
        return true
    }

    override fun moveCaret(steps: Int) { caret = (caret + steps).coerceIn(0, text.length) }

    // As a field does it: the same place in the line above or below, the text's start or end
    // from its first and last line.
    override fun moveCaretLines(steps: Int) {
        repeat(kotlin.math.abs(steps)) {
            val lineStart = text.lastIndexOf('\n', caret - 1) + 1
            val column = caret - lineStart
            caret = if (steps < 0) {
                if (lineStart == 0) 0 else {
                    val above = text.lastIndexOf('\n', lineStart - 2) + 1
                    minOf(above + column, lineStart - 1)
                }
            } else {
                val lineEnd = text.indexOf('\n', caret).let { if (it < 0) text.length else it }
                if (lineEnd == text.length) text.length else {
                    val belowEnd = text.indexOf('\n', lineEnd + 1).let { if (it < 0) text.length else it }
                    minOf(lineEnd + 1 + column, belowEnd)
                }
            }
        }
    }

    var caretTicks = 0

    override fun caretFeedback() { caretTicks++ }

    override fun capitalHere(): Boolean {
        capitalAsks++
        val before = text.substring(0, caret).trimEnd()
        return before.isEmpty() || (before.last() in ".!?" && caret > 0 && text[caret - 1] == ' ')
    }

    override fun perform(action: ActionKey) {
        actions += action
        if (action == ActionKey.Enter) commit("\n")
    }

    var lastTick = KeyTick.Off

    override fun keyFeedback(tick: KeyTick) {
        ticks++
        lastTick = tick
    }

    val sounds = ArrayList<KeySound>()

    override fun keySound(sound: KeySound) { sounds += sound }

    /** Keys pressed whole, as a hardware keyboard sends them: "Tab", "Ctrl+Left", "Ctrl+s". */
    val pressed = ArrayList<String>()

    override fun press(key: EditKey, control: Boolean) {
        pressed += (if (control) "Ctrl+" else "") + key.name
        if (key == EditKey.Left) moveCaret(-1)
        if (key == EditKey.Right) moveCaret(1)
    }

    override fun pressWithControl(letter: Char) { pressed += "Ctrl+$letter" }

    var settingsOpened = 0

    override fun openSettings() { settingsOpened++ }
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

    private fun key(id: String): Key = (model.rows.flatten() + codeRow).first { it.id == id }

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
    fun aHeldSpaceBarWritesItsSpaceBeforeTheNextThumbsLetter() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        tap("key-a")
        // Typing fast with two thumbs: the next letter lands before the space bar's thumb lifts.
        model.down(0, key("key-space"), 200f, 0)
        assertEquals("a", field.value, "a space bar alone waits: it may be slid along or held")
        model.down(1, key("key-b"), 0f, 30)
        assertEquals("a b", field.value, "in the order the thumbs came down")
        assertEquals("b", model.composing)
        model.move(0, 120f, 0f)
        assertEquals(3, field.caret, "its space is written: the bar moves no caret now")
        model.up(0)
        model.up(1)
        clock.advance(1000)
        assertEquals("a b", field.value, "and no second space as it lifts")
        assertFalse(model.caretMode, "nor is a bar still held the caret's")

        // The same with the action key: the line ends before the letter, once.
        model.down(0, key("key-action"), 0f, 2000)
        model.down(1, key("key-c"), 0f, 2030)
        model.up(0)
        model.up(1)
        assertEquals("a b\nc", field.value)
        assertEquals(listOf(ActionKey.Enter), field.actions)
    }

    @Test
    fun aHeldSpaceBarCorrectsItsWordBeforeTheNextLetter() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("hallo" to 200, "welt" to 150)))
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("hsllo")
        model.down(0, key("key-space"), 200f, 0)
        model.down(1, key("key-w"), 0f, 30)
        model.up(0)
        model.up(1)
        assertEquals("hallo w", field.value, "corrected as a space does, then the letter")
    }

    @Test
    fun aSlidOrHeldSpaceBarIsLeftAloneByAnotherThumb() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("abc")
        model.down(0, key("key-space"), 200f, 0)
        model.move(0, 160f, 0f)
        assertEquals(2, field.caret, "slid one step to the left")
        model.down(1, key("key-x"), 0f, 30)
        model.up(1)
        model.up(0)
        assertEquals("abxc", field.value, "a letter at the caret, and no space from the bar that slid")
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
        model.move(0, 180f, 0f)
        assertEquals(3, field.caret, "a thumb that rolls 20 px as it taps does not slide")
        model.move(0, 160f, 0f)
        assertEquals(2, field.caret, "one step to the left")
        model.move(0, 146f, 0f)
        assertEquals(1, field.caret, "two steps")
        model.up(0)
        assertEquals("abc", field.value)
        assertEquals(-1, field.composingStart, "the word was kept before the caret moved")
        model.down(0, key("key-space"), 200f, 0)
        model.move(0, 160f, -60f)
        model.up(0)
        assertEquals("a bc", field.value, "a thumb on its way up to the keys taps the space, at the caret")
    }

    @Test
    fun theSpaceBarHeldMovesTheCaretLeftRightUpAndDown() {
        val field = FakeField("eins zwei\ndrei vier\nfünf sechs")
        model.start(KeyboardField(capitals = Capitals.None), field)
        field.caret = 14
        model.down(0, key("key-space"), 200f, 0, 300f)
        assertFalse(model.caretMode, "not yet: a tap is a space")
        model.move(0, 205f, 303f)
        clock.advance(400)
        assertTrue(model.caretMode, "held, the bar is the caret's")
        assertNull(model.alternates, "and offers nothing")
        assertEquals(14, field.caret, "from where the finger is then: its way there moved nothing")
        assertEquals(2, field.ticks, "a second tick after the key's says so")
        model.move(0, 205f + 30f, 303f)
        assertEquals(16, field.caret, "two characters to the right")
        model.move(0, 205f + 30f - 45f, 303f)
        assertEquals(13, field.caret, "three back to the left")
        model.move(0, 190f, 303f - 30f)
        assertEquals(3, field.caret, "a line up, at the same place in it")
        model.move(0, 190f, 303f - 30f + 56f)
        assertEquals(23, field.caret, "two lines down")
        assertEquals(4, field.caretTicks, "the caret ticks as it goes, once for a move of the finger")
        model.up(0)
        assertFalse(model.caretMode)
        assertEquals("eins zwei\ndrei vier\nfünf sechs", field.value, "no space as it lifts")

        // A tap is still a space, at the caret.
        tap("key-space")
        assertEquals("eins zwei\ndrei vier\nfün f sechs", field.value)
    }

    @Test
    fun aSweepAlongALineChangesNoLineAndOneUpNoCharacter() {
        val field = FakeField("eins zwei drei vier\nfünf sechs sieben acht")
        model.start(KeyboardField(capitals = Capitals.None), field)
        field.caret = 5
        model.down(0, key("key-space"), 100f, 0, 300f)
        clock.advance(400)
        // Along the bar, rising a third as much as it goes: a thumb's arc.
        for (step in 1..12) model.move(0, 100f + step * 14f, 300f - step * 5f)
        assertEquals(17, field.caret, "twelve characters, and the line it was in")
        // Straight up, leaning as a thumb does.
        model.up(0)
        field.caret = 30
        model.down(0, key("key-space"), 100f, 0, 300f)
        clock.advance(400)
        for (step in 1..3) model.move(0, 100f + step * 4f, 300f - step * 13f)
        assertEquals(10, field.caret, "a line up, the same place in it")
        model.up(0)
    }

    @Test
    fun aFingerAtTheWindowsEdgeKeepsTheCaretGoing() {
        val lines = List(12) { "zeile $it" }.joinToString("\n")
        val field = FakeField(lines)
        model.start(KeyboardField(capitals = Capitals.None), field)
        field.caret = 0
        model.down(0, key("key-space"), 200f, 0, 370f)
        clock.advance(400)
        // The bar is at the window's lower edge: there is little room below it.
        model.move(0, 200f, 396f, 390f, 400f)
        assertEquals(8, field.caret, "one line for the way down")
        clock.advance(60 * 3 * 4)
        assertEquals(8 * 5, field.caret, "and four more while the finger rests at the edge")
        model.move(0, 200f, 380f, 390f, 400f)
        clock.advance(1000)
        assertEquals(8 * 5, field.caret, "away from the edge it stops")
        // The same along the bar, at the window's right edge.
        model.move(0, 386f, 380f, 390f, 400f)
        val there = field.caret
        clock.advance(60 * 5)
        assertEquals(there + 5, field.caret, "a character with every beat")
        model.up(0)
        clock.advance(1000)
        assertEquals(there + 5, field.caret, "and nothing after the lift")
    }

    @Test
    fun theCaretsTurnEndsTheWordAndAnotherKeyEndsTheTurn() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("hallo" to 200, "welt" to 150)))
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("hallo wel")
        assertTrue(model.suggestions.isNotEmpty())
        model.down(0, key("key-space"), 200f, 0, 300f)
        clock.advance(400)
        assertEquals("", model.composing, "the word is kept as the caret is about to leave it")
        assertEquals(-1, field.composingStart)
        assertTrue(model.suggestions.isEmpty(), "and no words are offered for a place the caret is leaving")
        // The field reports every step; the keyboard looks at the new place once, at the end.
        model.move(0, 200f - 14f * 4, 300f)
        model.selectionMoved()
        assertEquals(5, field.caret)
        model.down(1, key("key-x"), 0f, 500)
        assertFalse(model.caretMode, "a key under another finger ends the caret's turn")
        assertEquals("hallox wel", field.value, "and types where the caret is")
        model.move(0, 200f - 14f * 8, 300f)
        assertEquals(6, field.caret, "the bar's finger moves nothing any more")
        model.up(1)
        model.up(0)
        assertEquals("hallox wel", field.value, "nor does it write a space as it lifts")
    }

    @Test
    fun theHeldSpaceBarInTheWindow() {
        val field = FakeField("eins zwei\ndrei vier")
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val space = host.boundsOf("key-space")
        val x = space.x + space.width / 2
        val y = space.y + space.height / 2
        host.window.touchDown(0, x, y, 0)
        host.advance(400)
        host.renderFrame()
        assertTrue(model.caretMode)
        host.window.touchMove(0, x - 28f, y, 420)
        assertEquals(17, field.caret)
        // Up past the keys and out of the keyboard's window: the finger is still the caret's.
        host.window.touchMove(0, x - 28f, -20f, 440)
        assertEquals(0, field.caret, "from the first line an arrow up goes to the text's start")
        host.window.touchUp(0, x - 28f, -20f, 460)
        assertFalse(model.caretMode)
        assertEquals("eins zwei\ndrei vier", field.value)
        host.dispose()
    }

    @Test
    fun aSlideEndsTheWordAndItsSuggestions() {
        val field = FakeField()
        startWithWords(field)
        type("sch")
        assertTrue(model.suggestions.isNotEmpty())
        model.down(0, key("key-space"), 200f, 0)
        model.move(0, 160f, 0f)
        model.up(0)
        assertTrue(model.suggestions.isEmpty(), "nothing offered for a word that is left behind")
        assertEquals("", model.composing)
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
        model.language = KeyboardLanguage.English
        assertTrue(model.rows.flatten().none { it.id == "key-ü" })
        assertTrue(model.rows[3].any { it.id == "key-z" } && model.rows[1].any { it.id == "key-y" }, "QWERTY")
    }

    @Test
    fun theKeysInAWindowTakeTwoThumbsAtOnce() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val area = assertNotNull(host.window.inputMethodArea(), "the keys are the part that covers the app")
        assertEquals(56f, area.y, "the room for previews is above them")
        assertEquals(388f, area.y + area.height)
        assertEquals(388f, host.window.contentHeight(390f), "56 of room, the suggestions' 40, five rows of 50, gaps and padding")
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
    fun noTouchFallsBetweenTheKeys() {
        val field = FakeField()
        // A password's keys: no strip above them, and nothing composed or corrected.
        model.start(KeyboardField(kind = FieldKind.Password, capitals = Capitals.None), field)
        val host = HeadlessWindow(360, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val q = host.boundsOf("key-q")
        val w = host.boundsOf("key-w")
        val a = host.boundsOf("key-a")
        assertEquals(q.x + q.width, w.x, 0.01f, "a key's cell reaches to the next one's")
        assertEquals(q.y + q.height, a.y, 0.01f, "and to the row below")

        // Between the caps of q and w, nearer to w; and between two rows, nearer to the lower.
        host.window.touchDown(0, w.x + 1f, w.y + w.height / 2, 0)
        host.window.touchUp(0, w.x + 1f, w.y + w.height / 2, 10)
        host.window.touchDown(0, a.x + a.width / 2, a.y + 1f, 20)
        host.window.touchUp(0, a.x + a.width / 2, a.y + 1f, 30)
        assertEquals("wa", field.value)

        // Every place from the first row to the last types a key.
        val space = host.boundsOf("key-space")
        var dead = 0
        var y = q.y
        while (y < space.y + space.height) {
            var x = 1f
            while (x < 359f) {
                host.window.touchDown(1, x, y, 0)
                if (model.held.isEmpty()) dead++
                host.window.touchUp(1, x, y, 10)
                // A layer key was among them: back to the letters, whose keys are being counted.
                if (model.layer != Layer.Letters) {
                    model.start(KeyboardField(kind = FieldKind.Password, capitals = Capitals.None), field)
                    host.renderFrame()
                }
                x += 3f
            }
            y += 3f
        }
        assertEquals(0, dead, "touches that typed nothing")
    }

    @Test
    fun aPreviewStandsOverItsCap() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(360, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val h = host.boundsOf("key-h")
        // In the cell's corner, between the caps: still this key, and its preview in the middle.
        host.window.touchDown(0, h.x + 1f, h.y + 1f, 0)
        host.renderFrame()
        val letters = host.find { it.text == "h" }.map { it.bounds }
        assertEquals(2, letters.size, "on the key and in its preview")
        val preview = letters.minBy { it.y }
        assertTrue(preview.y + preview.height < h.y + 3f, "above the cap")
        assertEquals(h.x + h.width / 2, preview.x + preview.width / 2, 0.6f, "over its middle")
        host.screenshot(java.io.File("build/keyboard/keys-preview.png").also { it.parentFile.mkdirs() })
        host.window.touchUp(0, h.x + 1f, h.y + 1f, 30)
    }

    @Test
    fun aLongPressInTheWindowShowsTheAlternatesAboveTheKey() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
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

    // Suggestions and corrections, with a small list of words.

    private val words = WordList.parse(
        listOf("die" to 211, "haus" to 137, "Haus" to 137, "schön" to 111, "schon" to 160, "schule" to 120,
            "müssen" to 147, "hand" to 130, "nase" to 90, "rase" to 20)
            .joinToString("\n") { "${it.first}\t${it.second}" },
    )

    private fun startWithWords(field: FakeField, kind: KeyboardField = KeyboardField(capitals = Capitals.None)) {
        model.wordLists = mapOf(KeyboardLanguage.German to words)
        model.start(kind, field)
    }

    @Test
    fun theWordListFindsCompletionsAndNearWords() {
        val keys = KeyNeighbours.of(KeyboardLanguage.German)
        assertEquals(listOf("schon", "schule", "schön"), words.goingOn("sch", keys, 3).map { it.word })
        assertEquals(137, words.frequency("HAUS"))
        assertEquals(0.45f, keys.distance("hsus", "haus", 1f), 0.001f, "s is next to a")
        assertEquals(0.6f, keys.distance("hasu", "haus", 1f), 0.001f, "two letters swapped")
        assertEquals(0.2f, keys.distance("mussen", "müssen", 1f), 0.001f, "an umlaut without its dots")
        assertTrue(keys.distance("haus", "rase", 1f) > 1f, "not near")
        assertEquals("haus", words.corrections("hsus", keys, 3).first().word.lowercase())
    }

    @Test
    fun aSpaceCorrectsAMistypedWordAndABackspaceTakesItBack() {
        val field = FakeField()
        startWithWords(field)
        type("hsus")
        val first = model.suggestions.first()
        assertTrue(first.corrects && first.word.lowercase() == "haus", "the correction is offered first: ${model.suggestions}")
        assertTrue(model.suggestions.any { it.typed && it.word == "hsus" }, "and the typed word, to keep it")
        tap("key-space")
        assertEquals("haus ", field.value.lowercase())
        model.selectionMoved() // as Android reports the caret the space moved
        tap("key-backspace")
        assertEquals("hsus", field.value, "the typed word comes back")
        tap("key-space")
        type("hsus ")
        assertEquals("hsus hsus ", field.value, "kept against the correction, it is not corrected again")
    }

    @Test
    fun aKnownWordIsLeftAndCompletionsAreOffered() {
        val field = FakeField()
        startWithWords(field)
        type("sch")
        assertEquals(listOf("sch", "schon", "schule"), model.suggestions.map { it.word })
        assertTrue(model.suggestions.none { it.corrects }, "nothing near enough to correct")
        type("on ")
        assertEquals("schon ", field.value)
        type("mussen ")
        assertEquals("schon müssen ", field.value, "the dots added")
    }

    /** "zusammengefasst" ran over its neighbour's place and the edge of the screen. */
    @Test
    fun longWordsStayWithinTheirPlaces() {
        val words = listOf("zusammengefasst", "zusammenzufassen", "zusammengehörigkeitsgefühl", "zusammenkommen", "zusammen")
        for (pair in words.chunked(2)) {
            val keyboard = KeyboardModel(background = clock)
            keyboard.wordLists = mapOf(KeyboardLanguage.German to WordList(pair.map { it to 150 }))
            keyboard.start(KeyboardField(capitals = Capitals.None), FakeField())
            for (c in "zusa") keyboard.tap(keyboard.rows.flatten().first { it.id == "key-$c" }, 0)
            val host = HeadlessWindow(360, 400, clock = clock) { KeyboardView(keyboard) }
            host.advance(50)
            host.renderFrame()
            for (word in pair) {
                val at = keyboard.suggestions.indexOfFirst { it.word == word }
                val place = host.find { it.key == "suggestion-$at" }.single().bounds
                // Found by the text as it was painted: the painter would have cut one that is too wide.
                val written = host.find { it.text == fitted(word) }.single().bounds
                assertTrue(written.x >= place.x && written.x + written.width <= place.x + place.width, "$word: $written in $place")
            }
            host.screenshot(java.io.File("build/keyboard", "strip-long-${pair[0].length}.png"))
            host.dispose()
        }
        assertEquals("zusammengefasst", fitted("zusammengefasst"), "smaller, but whole")
        val shown = fitted("zusammengehörigkeitsgefühl")
        assertTrue(shown.startsWith("zusam\u2026") && shown.endsWith("gefühl"), "$shown: such words are told apart by their ends")
    }

    @Test
    fun theStripHasTheWordsThatGoOnBeforeTheNearOnes() {
        val field = FakeField()
        val list = WordList(listOf("tea" to 70, "tar" to 70, "travel" to 130, "training" to 148, "train" to 141))
        model.wordLists = mapOf(KeyboardLanguage.German to list)
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("tra")
        assertEquals(listOf("tra", "training", "train"), model.suggestions.map { it.word }, "nobody who writes on wants 'tea'")
        type("vwl")
        assertEquals("travel", model.suggestions.first().word)
        assertTrue(model.suggestions.first().corrects, "a finished word is still put right")
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        type("trsi")
        assertTrue(model.suggestions.any { it.word == "training" }, "found though a slip is in it: ${model.suggestions}")
    }

    @Test
    fun aSuggestionIsPickedWithASpaceAndKeepsTheCapital() {
        val field = FakeField()
        startWithWords(field, KeyboardField())
        type("schu")
        assertEquals("Schu", field.value)
        model.pick(model.suggestions.first { it.word == "Schule" })
        assertEquals("Schule ", field.value)
        assertTrue(model.suggestions.isEmpty())
    }

    @Test
    fun wordsTypedTwiceAreLearnedButNotFromFieldsThatAskNot() {
        val field = FakeField()
        val settings = SettingsStore.inMemory()
        val learning = KeyboardModel(settings)
        learning.wordLists = mapOf(KeyboardLanguage.German to words)
        learning.start(KeyboardField(capitals = Capitals.None, learns = false), field)
        fun typeInto(text: String) = text.forEach { c ->
            pointerTime += 400
            val key = learning.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            learning.down(0, key, 0f, pointerTime); learning.up(0)
        }
        typeInto("kpui kpui ")
        typeInto("kp")
        assertTrue(learning.suggestions.none { it.word == "kpui" }, "an incognito field teaches nothing")
        learning.start(KeyboardField(capitals = Capitals.None), FakeField())
        typeInto("kpui kpui ")
        typeInto("kp")
        assertTrue(learning.suggestions.any { it.word == "kpui" }, "learned: ${learning.suggestions}")
        learning.finish()
        assertTrue(settings.lines("keyboard.learned").any { it.startsWith("kpui\t") }, "kept on the device")
    }

    @Test
    fun theNextWordComesFromWhatTheUserTyped() {
        val field = FakeField()
        val settings = SettingsStore.inMemory()
        val keyboard = KeyboardModel(settings)
        keyboard.wordLists = mapOf(KeyboardLanguage.German to words)
        fun typeInto(text: String) = text.forEach { c ->
            pointerTime += 400
            val key = keyboard.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            keyboard.down(0, key, 0f, pointerTime); keyboard.up(0)
            // As Android reports a caret the keyboard moved without composing (its own composing
            // is told apart by the composing region, which the fake has no report for).
            if (!c.isLetter()) keyboard.selectionMoved()
        }
        keyboard.start(KeyboardField(capitals = Capitals.None), field)
        typeInto("guten morgen. guten ")
        assertEquals(listOf("morgen", "Abend", "Tag"), keyboard.suggestions.map { it.word }, "learned from the first time, then what is usual")
        keyboard.pick(keyboard.suggestions.first())
        assertEquals("guten morgen. guten morgen ", field.value)
        typeInto("morgen. ")
        assertTrue(keyboard.suggestions.isEmpty(), "nothing after a sentence's end")
        keyboard.finish()
        assertTrue(settings.lines("keyboard.next").any { it.startsWith("guten\tmorgen\t") }, "kept on the device")

        keyboard.start(KeyboardField(capitals = Capitals.None, learns = false), field)
        typeInto("guten ")
        assertEquals(listOf("Morgen", "Abend", "Tag"), keyboard.suggestions.map { it.word }, "an incognito field shows no history, only what is usual")
        typeInto("abend ")
        keyboard.start(KeyboardField(capitals = Capitals.None), field)
        typeInto("guten ")
        assertEquals("morgen", keyboard.suggestions.first().word, "and learns nothing")
    }

    @Test
    fun codeGetsItsRowAndNoCorrections() {
        val field = FakeField()
        startWithWords(field, KeyboardField(kind = FieldKind.Code, action = ActionKey.Enter, capitals = Capitals.None))
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        assertTrue(host.find { it.key == "suggestions" }.isEmpty(), "no suggestions in code")
        val esc = host.boundsOf("key-escape")
        assertTrue(esc.y + esc.height <= host.boundsOf("key-1").y, "the code row above the keys")
        type("hsus ")
        assertEquals("hsus ", field.value, "nothing corrected, nothing composed")
        assertEquals(-1, field.composingStart)
        host.click("key-tab")
        host.click("key-(")
        assertEquals("hsus (", field.value)
        assertEquals(listOf("Tab"), field.pressed)
        tap("key-control")
        assertTrue(model.control)
        tap("key-s")
        assertEquals("hsus (", field.value, "Ctrl+S is a shortcut, not a letter")
        assertEquals("Ctrl+s", field.pressed.last())
        assertTrue(!model.control, "Ctrl holds for one key")
        model.down(0, codeRow.first { it.id == "key-left" }, 0f, 0)
        clock.advance(400 + 60 * 3)
        model.up(0)
        clock.advance(1000)
        assertEquals(1, field.caret, "held, the arrow repeats: once down, then every 60 ms after 400")
        assertEquals(listOf("Tab", "Ctrl+s", "Left", "Left", "Left", "Left", "Left"), field.pressed)
    }

    @Test
    fun noKeyBesideTheSpaceBarChangesTheLanguage() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        for (kind in FieldKind.entries) for (layer in listOf(Layer.Letters, Layer.Symbols)) {
            val rows = keyRows(layer, KeyboardLanguage.German, KeyboardField(kind))
            assertTrue(rows.flatten().none { it.kind == KeyKind.Settings }, "$kind, $layer")
        }
        assertEquals(
            listOf("key-layer-symbols", "key-layer-emoji", "key-,", "key-space", "key-.", "key-action"),
            model.rows.last().map { it.id },
        )
        tap("key-layer-symbols")
        tap("key-layer-moresymbols")
        val settings = key("key-settings")
        model.down(0, settings, 0f, 0)
        assertEquals(0, field.settingsOpened, "not before the finger lifts")
        model.up(0)
        assertEquals(1, field.settingsOpened)
        model.down(0, settings, 0f, 0)
        model.cancel(0)
        assertEquals(1, field.settingsOpened)
    }

    @Test
    fun theLanguageIsChosenInTheSettingsAndIsThePhonesUntilThen() {
        val settings = SettingsStore.inMemory()
        val keyboard = KeyboardModel(settings, phoneLanguage = KeyboardLanguage.English)
        assertEquals(KeyboardLanguage.English, keyboard.language)
        val host = HeadlessWindow(390, 1000, clock = clock) { KeyboardSettingsView(keyboard) }
        host.renderFrame()
        assertTrue(host.find { it.text == "ü" }.isEmpty())
        host.clickText("Deutsch")
        host.renderFrame()
        assertEquals(KeyboardLanguage.German, keyboard.language)
        assertTrue(host.find { it.text == "ü" }.isNotEmpty(), "the preview has its letters")
        assertEquals(KeyboardLanguage.German, KeyboardModel(settings, phoneLanguage = KeyboardLanguage.English).language, "kept")
        host.dispose()
    }

    @Test
    fun theSettingsChangeTheHeightAndForgetWhatWasLearned() {
        val field = FakeField()
        val settings = SettingsStore.inMemory()
        val keyboard = KeyboardModel(settings)
        keyboard.wordLists = mapOf(KeyboardLanguage.German to words)
        keyboard.start(KeyboardField(capitals = Capitals.None), field)
        fun typeInto(text: String) = text.forEach { c ->
            pointerTime += 400
            val key = keyboard.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            keyboard.down(0, key, 0f, pointerTime); keyboard.up(0)
            if (!c.isLetter()) keyboard.selectionMoved()
        }
        typeInto("kpui rocks. kpui rocks. kpui ")
        assertEquals(listOf("rocks"), keyboard.suggestions.map { it.word })
        var closed = false
        // High enough for the whole page in a wide font too, whose texts take more lines.
        val host = HeadlessWindow(390, 2400, clock = clock) { KeyboardSettingsView(keyboard) { closed = true } }
        host.renderFrame()
        val before = host.boundsOf("keyboard-preview").height
        keyboard.rowHeight = 60f
        host.renderFrame()
        assertTrue(host.boundsOf("keyboard-preview").height > before + 30f, "the preview follows the height")
        assertEquals("60.0", settings["keyboard.rowHeight"], "kept")
        assertTrue(host.find { it.text == "kpui" }.isNotEmpty() && host.find { it.text == "rocks" }.isNotEmpty())
        host.click("forget-kpui")
        host.renderFrame()
        assertTrue(host.find { it.text == "kpui" }.isEmpty(), "forgotten")
        assertTrue(keyboard.learnedWords.none { it == "kpui" })
        keyboard.selectionMoved() // the caret still after "kpui "
        assertTrue(keyboard.suggestions.isEmpty(), "nothing offered after a forgotten word: ${keyboard.suggestions}")
        host.click("forget-all")
        host.renderFrame()
        host.click("confirm-action")
        host.renderFrame()
        assertTrue(keyboard.learnedWords.isEmpty() && keyboard.learnedPairs == 0)
        assertTrue(settings.lines("keyboard.learned").isEmpty() && settings.lines("keyboard.next").isEmpty(), "gone from the phone too")
        host.click("keyboard-settings-back")
        assertTrue(closed)
    }

    @Test
    fun aFieldSaysWhatItWantsOfWords() {
        fun of(type: Int, searches: Boolean = false) = fieldWords(type, searches)
        // As read on a phone, 2026-12-31: Claude's field asks for corrections, Gemini's for those and for no words.
        assertEquals(FieldWords.Corrected, of(0x22c001), "Claude")
        assertEquals(FieldWords.Corrected, of(0x2ac001), "Gemini")
        assertEquals(FieldWords.Corrected, of(0x1), "a plain field")
        assertEquals(FieldWords.Corrected, of(0x1, searches = true), "a search that says nothing about words")
        assertEquals(FieldWords.None, of(0x80001), "one that only wants no words")
        assertEquals(FieldWords.None, of(0x880a1), "autocomplete=\"off\" in a web page")
        assertEquals(FieldWords.Corrected, of(0x80a1), "any other field in a web page")
        // A search that wants no words, as Google's app has it and its page.
        assertEquals(FieldWords.Offered, of(0x2a0001, searches = true), "Google's app")
        assertEquals(FieldWords.Offered, of(0xa80a1, searches = true), "Google's page, a box of several lines")
        for (searches in listOf(false, true)) {
            assertEquals(FieldWords.None, of(0x800b1, searches), "a filter")
            assertEquals(FieldWords.None, of(0x80061, searches), "a person's name")
        }
    }

    @Test
    fun aSearchOffersWordsAndLeavesWhatIsTyped() {
        val search = KeyboardField(action = ActionKey.Search, capitals = Capitals.None, words = FieldWords.Offered)
        val field = FakeField()
        startWithWords(field, search)
        assertTrue(model.hasStrip)
        type("hsus")
        val offered = model.suggestions
        assertTrue(offered.any { it.word.equals("haus", ignoreCase = true) }, "$offered")
        assertTrue(offered.none { it.corrects }, "nothing a space would put in: $offered")
        type("  ")
        assertEquals("hsus  ", field.value, "neither the word nor two spaces are changed")
        type("hsus")
        model.pick(model.suggestions.first { it.word.equals("haus", ignoreCase = true) })
        assertTrue(field.value.endsWith("aus "), field.value)
        // Nothing of it is kept, not even a word picked as it was typed.
        repeat(3) { type("kpuix zwei ") }
        type("kpuiy")
        model.pick(model.suggestions.first { it.typed })
        model.finish()
        assertEquals(emptyList(), model.learnedWords)
        assertEquals(0, model.learnedPairs)
        assertEquals(0, model.ownFrequencies)
        assertEquals(emptyList(), model.ownSlips)
    }

    @Test
    fun aSearchShowsNothingOfWhatWasWrittenElsewhere() {
        val field = FakeField()
        startWithWords(field, KeyboardField(capitals = Capitals.None))
        repeat(4) { type("haus zwei ") }
        type("haus ")
        assertTrue(model.suggestions.any { it.word == "zwei" }, "${model.suggestions}")
        val other = FakeField()
        model.start(KeyboardField(action = ActionKey.Search, capitals = Capitals.None, words = FieldWords.Offered), other)
        type("haus ")
        assertTrue(model.suggestions.none { it.word == "zwei" }, "${model.suggestions}")
    }

    @Test
    fun passwordsAndAddressesGetNoSuggestions() {
        val field = FakeField()
        startWithWords(field, KeyboardField(kind = FieldKind.Email, capitals = Capitals.None))
        type("hsus")
        assertTrue(model.suggestions.isEmpty())
        startWithWords(field, KeyboardField(kind = FieldKind.Password, capitals = Capitals.None))
        type("hsus")
        assertTrue(model.suggestions.isEmpty())
        startWithWords(field, KeyboardField(capitals = Capitals.None, words = FieldWords.None))
        type("hsus ")
        assertTrue(field.value.endsWith("hsus "), "no correction where the field asked for none")
    }

    @Test
    fun theStripShowsTheBestInTheMiddleAndATapPicksOne() {
        val field = FakeField()
        startWithWords(field)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        type("hsus")
        host.renderFrame()
        assertTrue(host.find { it.text.equals("haus", ignoreCase = true) }.isEmpty(), "the key's own frame does not wait for the words")
        host.advance(30)
        host.renderFrame()
        val best = host.boundsOf("suggestion-0")
        val typed = host.boundsOf("suggestion-1")
        assertTrue(typed.x < best.x, "the typed word on the left, the correction in the middle")
        assertTrue(best.y + best.height <= host.boundsOf("key-q").y, "above the keys")
        host.click("suggestion-1")
        assertEquals("hsus ", field.value, "the typed word kept")
    }

    @OptIn(InternalKpuiApi::class)
    @Test
    fun aKeyGoingDownDrawsWhatShowsOfItAndNotTheKeys() {
        val field = FakeField()
        startWithWords(field, KeyboardField())
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        var rendered = 0
        host.window.onFrameStats = { rendered += it.viewsRendered }
        val h = host.boundsOf("key-h")
        // Among the keys, not in the strip above them, which offers the typed letter too.
        val keysTop = host.boundsOf("key-1").y
        fun shownAsH() = host.find { it.text == "H" && it.bounds.y > keysTop }
        host.window.touchDown(0, h.x + h.width / 2, h.y + h.height / 2, 0)
        host.renderFrame()
        // The shift of the sentence's start is used up by the letter: the keys show small
        // letters from here on, the one view of the three that has to follow.
        assertEquals(2, rendered, "the press and the keys, whose shift went")
        assertEquals(1, shownAsH().size, "the preview says what was typed, the key what comes next")
        host.window.touchUp(0, h.x + h.width / 2, h.y + h.height / 2, 40)
        host.renderFrame()
        assertEquals(3, rendered, "the lift: the press alone")
        assertEquals(1, shownAsH().size, "a quick tap still shows for a moment")
        host.advance(70)
        host.renderFrame()
        assertTrue(shownAsH().isEmpty(), "and then it is gone")
        // The next letters change nothing in the keys: each frame draws the press, and the
        // words once they are worked out.
        rendered = 0
        val a = host.boundsOf("key-a")
        host.window.touchDown(0, a.x + a.width / 2, a.y + a.height / 2, 200)
        host.renderFrame()
        assertEquals(1, rendered, "of fifty keys none is rendered or laid out again")
        host.window.touchUp(0, a.x + a.width / 2, a.y + a.height / 2, 240)
        host.advance(100)
        host.renderFrame()
        assertEquals(3, rendered, "the press gone, and the strip with the words for \"Ha\"")
        assertEquals("Ha", field.value)
        host.dispose()
    }

    @Test
    fun theWordsAreWorkedOutAfterTheKeysFrameOrByTheSpaceThatNeedsThem() {
        val field = FakeField()
        startWithWords(field)
        model.down(0, key("key-h"), 0f, 0)
        model.up(0)
        model.down(0, key("key-s"), 0f, 100)
        assertTrue(model.suggestionsShown.isEmpty(), "nothing is searched under the finger")
        clock.advance(29)
        assertTrue(model.suggestionsShown.isEmpty(), "nor before the key has shown")
        clock.advance(1)
        assertEquals("hs", model.suggestionsShown.first { it.typed }.word, "then the strip has them")
        model.up(0)
        // Keys that follow closely wait together: one search for the two.
        for ((i, c) in "us".withIndex()) {
            model.down(0, key("key-$c"), 0f, 200L + i * 20)
            model.up(0)
            clock.advance(20)
        }
        assertEquals("hs", model.suggestionsShown.first { it.typed }.word, "not yet: the keys came 20 ms apart")
        // A space at once, before the words were worked out, still corrects.
        model.down(0, key("key-space"), 0f, 250)
        model.up(0)
        assertEquals("haus ", field.value.lowercase())
        clock.advance(30)
        assertTrue(model.suggestionsShown.none { it.typed }, "and the strip follows")
    }

    @Test
    fun theFieldIsAskedOnceForARunOfKeys() {
        val field = FakeField()
        model.start(KeyboardField(), field)
        type("hallo welt. wie geht es dir. gut")
        tap("key-space")
        clock.advance(100)
        assertEquals("Hallo welt. Wie geht es dir. Gut ", field.value, "capitals where sentences begin")
        assertEquals(1, field.reads, "asked once as the field came up; the rest the keyboard wrote itself")
        assertEquals(0, field.capitalAsks, "and where a capital belongs it works out from that")
        tap("key-backspace")
        tap("key-backspace")
        assertEquals("Hallo welt. Wie geht es dir. Gu", field.value)
        assertEquals(1, field.reads, "a backspace asks for nothing either")

        // The app moved the caret: what is before it is the field's to say again, once.
        field.caret = 11
        model.selectionMoved(collapsed = true)
        clock.advance(100)
        type("x y")
        tap("key-backspace")
        tap("key-backspace")
        clock.advance(100)
        assertEquals("Hallo welt.x Wie geht es dir. Gu", field.value)
        assertEquals(2, field.reads)

        // And after a pause the app may have changed its text without a word to the keyboard.
        type(" ")
        field.text.setLength(0)
        field.text.append("Ein Satz ist ")
        assertEquals(field.text.length, field.caret, "the caret is where it was")
        pointerTime += 5000
        type("so ")
        clock.advance(100)
        assertEquals("Ein Satz ist so ", field.value)
        assertEquals(3, field.reads, "so the field is asked again, once")
        assertEquals(ShiftState.Off, model.shift, "and no capital follows a word that ended no sentence")
    }

    @Test
    fun whereACapitalBelongs() {
        fun sentences(before: String, whole: Boolean = true) = capitalAfter(before, whole, Capitals.Sentences)
        assertEquals(true, sentences(""), "a field's start")
        assertEquals(true, sentences("  "))
        assertEquals(true, sentences("Hallo.\n"), "a paragraph's start")
        assertEquals(true, sentences("Hallo. "))
        assertEquals(true, sentences("Wirklich? "))
        assertEquals(true, sentences("Er sagte \"Ja.\" "), "a quote may close the sentence")
        assertEquals(true, sentences("Ja. (\""), "and a bracket or a quote open the next")
        assertEquals(false, sentences("Hallo."), "no space yet")
        assertEquals(false, sentences("Hallo, "))
        assertEquals(false, sentences("Hallo "))
        assertEquals(false, sentences("z.B. "), "a point inside the word: an abbreviation")
        assertEquals(true, sentences("usw. "))
        assertEquals(false, capitalAfter("Hallo. ", true, Capitals.None))
        assertEquals(true, capitalAfter("hallo", true, Capitals.All))
        assertEquals(true, capitalAfter("Anna ", true, Capitals.Words))
        assertEquals(false, capitalAfter("Anna", true, Capitals.Words))
        // What is known may not reach far enough back to tell.
        assertNull(sentences("   ", whole = false), "the start of the field, or spaces after a word?")
        assertNull(sentences("B. ", whole = false), "the end of \"z.B.\", or of a sentence?")
        assertEquals(true, sentences(" B. ", whole = false))
    }

    /** The keyboard's copy of the text before the caret against the field itself, edit by edit. */
    @Test
    fun whatTheKeyboardRemembersIsWhatTheFieldHolds() {
        val random = kotlin.random.Random(7)
        val pieces = listOf("a", "bc", " ", ". ", "\n", "\uD83D\uDC4D", "ä", "wort", "'")
        repeat(40) {
            val field = FakeField(List(random.nextInt(0, 60)) { pieces.random(random) }.joinToString(""))
            val kept = RememberedField(field, Capitals.Sentences)
            var composing = ""
            repeat(200) {
                when (random.nextInt(9)) {
                    0, 1, 2 -> { composing += pieces.random(random); kept.compose(composing) }
                    3 -> { kept.finishComposing(); composing = "" }
                    4 -> { kept.commit(pieces.random(random)); composing = "" }
                    5 -> if (composing.isEmpty()) kept.deleteBefore(random.nextInt(1, 4))
                    6 -> { kept.finishComposing(); composing = ""; kept.moveCaret(random.nextInt(-5, 5)) }
                    7 -> {
                        // The app moves the caret and says so.
                        field.finishComposing(); kept.finishComposing(); composing = ""
                        field.caret = random.nextInt(0, field.text.length + 1)
                        kept.moved(collapsed = random.nextBoolean())
                    }
                    else -> Unit
                }
                val length = random.nextInt(1, 200)
                assertEquals(field.text.substring((field.caret - length).coerceAtLeast(0), field.caret), kept.textBefore(length))
            }
        }
    }

    /** Two slips in a short word are more likely a word the list lacks than another word. */
    @Test
    fun shortWordsAreNotCorrectedAwayAndEverydayWordsAreKnown() {
        val file = java.io.File("../keyboard-android/src/main/assets/keyboard/en.txt")
        if (!file.exists()) return
        val plain = WordList.parse(file.readText())
        fun typed(list: WordList, text: String): String {
            val keyboard = KeyboardModel(settings = SettingsStore.inMemory(mapOf("keyboard.language" to "English")))
            keyboard.wordLists = mapOf(KeyboardLanguage.English to list)
            val field = FakeField()
            keyboard.start(KeyboardField(capitals = Capitals.None), field)
            for (c in text) {
                val key = keyboard.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
                keyboard.down(0, key, 0f, 0); keyboard.up(0)
            }
            return field.value
        }
        assertEquals("WiFi ", typed(plain, "wifu "), "not 'with', two slips in four letters, but the one slip away")
        assertEquals("wqxu ", typed(plain, "wqxu "), "nothing near enough")
        assertEquals("the ", typed(plain, "thw "), "one slip still is")
        val everyday = plain.plus(EverydayWords.of(KeyboardLanguage.English))
        assertEquals("WiFi ", typed(everyday, "wifu "), "the list's own spelling stays")
        assertEquals("emoji ", typed(everyday, "emojo "))
        assertEquals("app ", typed(everyday, "app "), "known, so left as it is")
        assertTrue(everyday.size > plain.size)
    }

    /** The real lists, when `keyboard_words.py` made them: big enough, fast enough, and right. */
    @Test
    fun theRealGermanListCorrectsCommonMistakes() {
        val file = java.io.File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val started = System.nanoTime()
        val list = WordList.parse(file.readText())
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(list.size >= 40_000, "${list.size} words")
        assertTrue(millis < 2_000, "parsed in $millis ms")
        val keys = KeyNeighbours.of(KeyboardLanguage.German)
        fun best(typed: String) = list.corrections(typed, keys, 1).firstOrNull()?.word
        assertEquals("müssen", best("mussen"))
        val short = KeyboardModel()
        short.wordLists = mapOf(KeyboardLanguage.German to list)
        val field = FakeField()
        short.start(KeyboardField(capitals = Capitals.None), field)
        for (c in "hsu ") {
            val key = short.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            short.down(0, key, 0f, 0); short.up(0)
        }
        assertEquals("hsu ", field.value, "two slips in three letters are not corrected (it was 'neu')")
        assertEquals("nicht", best("nivht"))
        assertEquals("heute", best("hrute"))
        assertEquals(listOf("Deutschland"), list.goingOn("deutschl", keys, 1).map { it.word })
    }

    @Test
    fun twoSpacesAfterAWordMakeAPointAndABackspaceGivesThemBack() {
        val field = FakeField()
        model.start(KeyboardField(), field)
        type("gut  ")
        assertEquals("Gut. ", field.value, "the second space ends the sentence")
        assertEquals(ShiftState.Once, model.shift, "and the next one starts with a capital")
        tap("key-backspace")
        assertEquals("Gut  ", field.value, "taken back at once, the two spaces stand")
        tap("key-backspace")
        assertEquals("Gut ", field.value)
        type("so ")
        pointerTime += 2_000
        tap("key-space")
        assertEquals("Gut so  ", field.value, "a space much later is a space")
        type(" ")
        assertEquals("Gut so   ", field.value, "and after spaces there is no word to end")

        model.pointAfterSpaces = false
        type("ja  ")
        assertEquals("Gut so   ja  ", field.value, "switched off in the settings")
        model.pointAfterSpaces = true
        model.start(KeyboardField(kind = FieldKind.Url, capitals = Capitals.None), field)
        type("a  ")
        assertTrue(field.value.endsWith("a  "), "only where sentences are written: ${field.value}")
    }

    @Test
    fun aSignAfterAPickedWordStandsBeforeItsSpace() {
        val field = FakeField()
        startWithWords(field)
        type("schu")
        model.pick(model.suggestions.first { it.word == "schule" })
        assertEquals("schule ", field.value)
        tap("key-.")
        assertEquals("schule. ", field.value, "the space the keyboard wrote goes behind the point")
        tap("key-space")
        assertEquals("schule. ", field.value, "and the space bar adds no second one")
        type("die ")
        assertEquals("schule. die ", field.value)
        tap("key-,")
        assertEquals("schule. die ,", field.value, "a space the user typed stays where it is")

        field.text.clear(); field.caret = 0
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("schu")
        model.pick(model.suggestions.first { it.word == "schule" })
        tap("key-space")
        assertEquals("schule. ", field.value, "a space after the picked word's own makes the point")
        type("schu")
        model.pick(model.suggestions.first { it.word == "schule" })
        model.selectionMoved() // a tap into the field
        tap("key-.")
        assertEquals("schule. schule .", field.value, "after a tap elsewhere the space is not the keyboard's to move")
    }

    @Test
    fun theLettersComeBackAfterASignAndASpace() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("ab")
        tap("key-layer-symbols")
        tap("key-space")
        assertEquals(Layer.Symbols, model.layer, "nothing typed there yet: the symbols stay")
        tap("key-&")
        assertEquals(Layer.Symbols, model.layer, "several signs can follow each other")
        tap("key-space")
        assertEquals(Layer.Letters, model.layer, "a space after a sign goes back to the letters")
        type("cd")
        assertEquals("ab & cd", field.value)

        // The symbols' key held like a shift: a sign with the other thumb, and the letters are back.
        pointerTime += 400
        model.down(0, key("key-layer-symbols"), 0f, pointerTime)
        assertEquals(Layer.Symbols, model.layer)
        model.down(1, key("key-?"), 0f, pointerTime + 80)
        model.up(1)
        assertEquals(Layer.Symbols, model.layer, "while it is held")
        model.up(0)
        assertEquals(Layer.Letters, model.layer)
        assertEquals("ab & cd?", field.value)
        tap("key-layer-symbols")
        assertEquals(Layer.Symbols, model.layer, "tapped, it stays as before")
    }

    @Test
    fun anApostropheStaysInItsWordAndAMissingOneIsPutIn() {
        val english = WordList.parse(
            listOf("don't" to 185, "I'm" to 116, "in" to 200, "can't" to 160, "cant" to 70, "its" to 158, "it's" to 162, "so" to 150, "I" to 196)
                .joinToString("\n") { "${it.first}\t${it.second}" },
        )
        val keyboard = KeyboardModel(settings = SettingsStore.inMemory(mapOf("keyboard.language" to "English")))
        keyboard.wordLists = mapOf(KeyboardLanguage.English to english)
        val field = FakeField()
        keyboard.start(KeyboardField(capitals = Capitals.None), field)
        fun tapOn(id: String) {
            pointerTime += 400
            keyboard.down(0, keyboard.rows.flatten().first { it.id == id }, 0f, pointerTime); keyboard.up(0)
        }
        fun typeInto(text: String) = text.forEach { c ->
            when (c) {
                ' ' -> tapOn("key-space")
                '\'' -> { tapOn("key-layer-symbols"); tapOn("key-'"); tapOn("key-layer-letters") }
                else -> tapOn("key-$c")
            }
        }
        typeInto("don'")
        assertEquals("don'", keyboard.composing, "the apostrophe is part of the word")
        assertTrue(keyboard.suggestions.any { it.word == "don't" } && keyboard.suggestions.none { it.corrects })
        typeInto("t ")
        assertEquals("don't ", field.value)
        typeInto("dont im cant its i ")
        assertEquals("don't don't I'm can't its I ", field.value, "put in where it was left out, and only where the word is far more usual")
        typeInto("'so' ")
        assertEquals("don't don't I'm can't its I 'so' ", field.value, "a quote's end is not corrected away")
    }

    @Test
    fun aNounTypedSmallGetsItsCapitalAndTheChoiceIsKept() {
        val german = WordList.parse(
            listOf("Haus" to 137, "Zeit" to 157, "essen" to 106, "AG" to 120, "Frage" to 110, "Fahrt" to 113, "fahrt" to 80)
                .joinToString("\n") { "${it.first}\t${it.second}" },
        ).plus(listOf("frage" to 120))
        assertEquals("Haus", german.capitalFor("haus"))
        assertNull(german.capitalFor("essen"))
        assertNull(german.capitalFor("ag"), "an abbreviation is not forced on two letters")
        assertNull(german.capitalFor("frage"), "the verb was added beside the noun")
        assertNull(german.capitalFor("fahrt"))
        val field = FakeField()
        model.wordLists = mapOf(KeyboardLanguage.German to german)
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("haus")
        assertEquals(Suggestion("Haus", corrects = true), model.suggestions.first())
        type(" zeit essen frage ")
        assertEquals("Haus Zeit essen frage ", field.value)
        type("haus ")
        tap("key-backspace")
        assertEquals("Haus Zeit essen frage haus", field.value, "a backspace takes the capital back")
        type(" haus ")
        assertEquals("Haus Zeit essen frage haus haus ", field.value, "and it is kept small from then on")

        model.autoCorrect = false
        type("zeit")
        assertTrue(model.suggestions.any { it.word == "Zeit" } && model.suggestions.none { it.corrects }, "offered, not made")
        type(" ")
        assertTrue(field.value.endsWith("zeit "))
    }

    @Test
    fun backspaceTakesAWholeEmoji() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDE6\uD83C\uDDF9"
        val hand = "\uD83D\uDC4D\uD83C\uDFFD"
        val field = FakeField("a$family$flag$hand")
        model.start(KeyboardField(capitals = Capitals.None), field)
        tap("key-backspace")
        assertEquals("a$family$flag", field.value, "the hand with its colour")
        tap("key-backspace")
        assertEquals("a$family", field.value, "a flag of two letters")
        tap("key-backspace")
        assertEquals("a", field.value, "a family of three joined")
        tap("key-backspace")
        assertEquals("", field.value)
        tap("key-backspace")
        assertEquals("", field.value, "nothing left to delete")
    }

    @Test
    fun theSettingsSwitchTheDigitsRowAndTheTicks() {
        val field = FakeField()
        val settings = SettingsStore.inMemory()
        val keyboard = KeyboardModel(settings)
        keyboard.start(KeyboardField(capitals = Capitals.None), field)
        val played = ArrayList<KeyTick>()
        // High enough for the whole page in a wide font too, whose texts take more lines.
        val host = HeadlessWindow(390, 2400, clock = clock) { KeyboardSettingsView(keyboard, onTick = { played += it }) }
        host.renderFrame()
        assertEquals(5, keyboard.rows.size)
        host.click("keyboard-digits")
        host.renderFrame()
        assertEquals("false", settings["keyboard.numberRow"], "kept")
        assertEquals(4, keyboard.rows.size, "the letters without the digits above them")
        val e = keyboard.rows[0].first { it.id == "key-e" }
        assertEquals("3", e.alternates.last(), "the digit is hinted on the key and chosen first")
        keyboard.down(0, e, 0f, 0)
        clock.advance(400)
        keyboard.up(0)
        assertEquals("3", field.value, "a long press types it")
        assertEquals(1, field.ticks)
        assertEquals(KeyTick.Normal, field.lastTick)
        host.clickText("Strong")
        host.renderFrame()
        keyboard.tap(keyboard.rows[0].first { it.id == "key-r" }, 0)
        assertEquals(KeyTick.Strong, field.lastTick)
        assertEquals(2, field.ticks)
        host.clickText("Off")
        host.renderFrame()
        assertEquals(listOf(KeyTick.Strong), played, "a strength is felt as it is chosen")
        keyboard.tap(keyboard.rows[0].first { it.id == "key-w" }, 0)
        assertEquals(2, field.ticks, "no tick once switched off")
        host.click("keyboard-correct")
        host.click("keyboard-point")
        host.renderFrame()
        assertTrue(!keyboard.autoCorrect && !keyboard.pointAfterSpaces && keyboard.keyTick == KeyTick.Off && !keyboard.numberRow)
        assertTrue(!KeyboardModel(settings).numberRow, "a keyboard started later has it so too")
        assertEquals(KeyTick.Off, KeyboardModel(settings).keyTick)
        // The switch there was before the strengths.
        val older = SettingsStore.inMemory().also { it["keyboard.keyTicks"] = "false" }
        assertEquals(KeyTick.Off, KeyboardModel(older).keyTick, "who turned the ticks off keeps them off")

        val keys = HeadlessWindow(390, 400, clock = clock) { KeyboardView(keyboard) }
        keys.renderFrame()
        assertEquals(388f - 56f, keys.window.contentHeight(390f), "a row lower")
        assertTrue(keys.find { it.text == "3" }.isNotEmpty(), "the digit shows in the key's corner")
    }

    /** What people write to each other is known, as LatinIME's German list alone has little of it. */
    @Test
    fun theRealGermanListLeavesAMessagesWordsAlone() {
        val file = java.io.File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val plain = WordList.parse(file.readText())
        val list = plain.plus(EverydayWords.of(KeyboardLanguage.German))
        fun typed(words: WordList, text: String): String {
            val keyboard = KeyboardModel()
            keyboard.wordLists = mapOf(KeyboardLanguage.German to words)
            val field = FakeField()
            keyboard.start(KeyboardField(capitals = Capitals.None), field)
            var time = 0L
            for (c in text) {
                time += 400
                val key = keyboard.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
                keyboard.down(0, key, 0f, time); keyboard.up(0)
            }
            return field.value
        }
        val message = "hallo mama ich komme heute abend und freue mich schon danke "
        assertEquals("hallo Mama ich komme heute Abend und freue mich schon danke ", typed(list, message))
        assertTrue(typed(plain, message) != typed(list, message), "the list alone made other words of them: ${typed(plain, message)}")
        assertEquals("ich frage das Haus in Berlin am Montag ", typed(list, "ich frage das haus in berlin am montag "))
        assertEquals("wie geht's dir ", typed(list, "wie gehts dir "))
        assertEquals("wir essen morgen im Garten ", typed(list, "wir essen morgen im garten "), "a verb that is a noun too stays as typed")
    }

    @Test
    fun keysAreHeardOnceTheUserAsksForIt() {
        val field = FakeField()
        val settings = SettingsStore.inMemory()
        val keyboard = KeyboardModel(settings)
        keyboard.start(KeyboardField(capitals = Capitals.None, action = ActionKey.Send), field)
        fun tap(id: String) {
            val key = keyboard.rows.flatten().first { it.id == id }
            pointerTime += 400
            keyboard.down(0, key, 0f, pointerTime); keyboard.up(0)
        }
        tap("key-a")
        assertEquals(emptyList(), field.sounds, "quiet to begin with")

        var played = 0
        val host = HeadlessWindow(390, 1800, clock = clock) { KeyboardSettingsView(keyboard, onSound = { played++ }) }
        host.renderFrame()
        host.click("keyboard-sound")
        assertEquals(1, played, "heard at once")
        listOf("key-a", "key-space", "key-backspace", "key-action").forEach(::tap)
        assertEquals(listOf(KeySound.Key, KeySound.Space, KeySound.Delete, KeySound.Enter), field.sounds)
        keyboard.keyTick = KeyTick.Off
        tap("key-b")
        assertEquals(5, field.sounds.size, "with or without the tick")
        assertTrue(KeyboardModel(settings).keySounds, "kept on the device")

        host.click("keyboard-sound")
        tap("key-c")
        assertEquals(1, played)
        assertEquals(5, field.sounds.size)
    }
}
