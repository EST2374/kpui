package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A field in another app, as the keyboard's service sees one: every edit is made at once, and
 * the field's report of where its caret is then waits until the test [deliver]s it, as an
 * app's answer waits for its thread or its next frame.
 */
private class LateField(
    private val model: KeyboardModel,
    private val edits: OwnEdits,
    private val inner: FakeField = FakeField(),
) : TextTarget by inner {
    var now = 0L
    private val reports = ArrayList<IntArray>()

    /** How often a report was taken for a caret that had moved. */
    var moves = 0

    val value: String get() = inner.value

    /** How often the keyboard asked for the text. */
    val reads: Int get() = inner.reads

    private fun report() {
        reports += intArrayOf(inner.caret, inner.caret, inner.composingStart, inner.composingEnd)
    }

    override fun compose(text: String) {
        inner.compose(text)
        edits.composed(text.length, now)
        report()
    }

    override fun finishComposing() {
        val changes = inner.composingStart >= 0
        inner.finishComposing()
        edits.finished(now)
        // Android tells of a change only.
        if (changes) report()
    }

    override fun commit(text: String) {
        inner.commit(text)
        edits.committed(text.length, now)
        report()
    }

    override fun deleteBefore(count: Int) {
        inner.deleteBefore(count)
        edits.deleted(count, now)
        report()
    }

    override fun takeUp(word: String): Boolean {
        if (!inner.takeUp(word)) return false
        edits.takenUp(word.length, inner.caret, now)
        report()
        return true
    }

    override fun moveCaret(steps: Int) {
        inner.moveCaret(steps)
        edits.lost()
        report()
    }

    // Enter is a key the field answers as it likes: the keyboard cannot tell where the caret is after it.
    override fun perform(action: ActionKey) {
        edits.lost()
        inner.perform(action)
        report()
    }

    /** The user taps into the field at [caret]. */
    fun tapAt(caret: Int) {
        inner.caret = caret
        report()
    }

    /** An edit whose report the app never sends. */
    fun dropReports() = reports.clear()

    /** The reports made so far reach the keyboard, in their order. */
    fun deliver() {
        // Taking one may make the keyboard edit, which reports again: those wait for the next call.
        val arrived = ArrayList(reports)
        reports.clear()
        for (r in arrived) if (model.fieldReported(edits, r[0], r[1], r[2], r[3], now)) moves++
    }
}

/** The keyboard's own edits told from a moved caret, as its service does on Android. */
class OwnEditsTest {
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
    private val edits = OwnEdits()

    private fun type(text: String) {
        for (c in text) {
            val key = model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-${c.lowercaseChar()}" }
            model.down(0, key, 0f, 0)
            model.up(0)
        }
    }

    private fun started(at: Int = 0): LateField {
        val field = LateField(model, edits)
        edits.start(at)
        model.start(KeyboardField(capitals = Capitals.None), field)
        return field
    }

    @Test
    fun aSpacesLateReportDoesNotEndTheNextWordAfterOneLetter() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("hallo" to 200, "welt" to 150)))
        val field = started()
        // Faster than the app answers: nothing of "hallo w" is reported before the w is typed.
        type("hallo w")
        assertEquals("w", model.composing)
        field.deliver()
        assertEquals(0, field.moves, "all of them the keyboard's own")
        assertEquals("w", model.composing, "the word goes on")
        type("rlt")
        assertEquals("wrlt", model.composing, "as one word")
        field.deliver()
        type(" ")
        assertEquals("hallo welt ", field.value, "which the space corrects whole")
        field.deliver()
        assertEquals(0, field.moves)
    }

    @Test
    fun aTapIntoTheFieldIsAMovedCaret() {
        val field = started()
        type("hallo welt")
        field.deliver()
        assertEquals("welt", model.composing)
        field.tapAt(2)
        field.deliver()
        assertEquals(1, field.moves)
        assertEquals("", model.composing, "the word is kept where it is")
        // What the keyboard did about it (it ended the word) is its own again.
        field.deliver()
        assertEquals(1, field.moves)
        type("x")
        assertEquals("haxllo welt", field.value)
        field.deliver()
        assertEquals(1, field.moves)
    }

    @Test
    fun aFieldThatDoesNotSayWhereItsCaretIsIsFollowedFromItsFirstReport() {
        val field = started(at = -1)
        assertEquals(-1, edits.expectedCaret)
        type("ab")
        assertEquals(-1, edits.expectedCaret, "nothing to go by yet")
        field.deliver()
        assertEquals(0, field.moves, "the caret at the end of the word being typed is the keyboard's")
        assertEquals("ab", model.composing)
        assertEquals(2, edits.expectedCaret, "and tells the place")
        type(" cd e")
        field.deliver()
        assertEquals(0, field.moves, "from there on every report is known")
        assertEquals("e", model.composing)
        assertEquals("ab cd e", field.value)
    }

    @Test
    fun deletingAndASlideAlongTheSpaceBar() {
        val field = started()
        type("ab ")
        val backspace = model.rows.flatten().first { it.kind == KeyKind.Backspace }
        model.down(0, backspace, 0f, 0); model.up(0)
        model.down(0, backspace, 0f, 0); model.up(0)
        type("c")
        field.deliver()
        assertEquals(0, field.moves, "a deletion's report is the keyboard's own")
        assertEquals("ac", field.value)
        // Sliding moves the caret with keys the field counts itself: the place is the app's to say.
        val space = model.rows.flatten().first { it.kind == KeyKind.Space }
        model.down(0, space, 200f, 0)
        model.move(0, 160f, 0f)
        model.up(0)
        field.deliver()
        assertTrue(field.moves > 0)
        field.deliver()
        val before = field.moves
        type("x")
        field.deliver()
        assertEquals(before, field.moves, "and known again from its report")
        assertEquals("axc", field.value)
    }

    @Test
    fun anEditNeverReportedDoesNotHideALaterTap() {
        val field = started()
        type("abc")
        field.dropReports()
        field.now = 5_000
        // Where the caret was after the b, which the app never reported.
        field.tapAt(2)
        field.deliver()
        assertEquals(1, field.moves, "the place of an edit long ago is a tap's now")
        assertEquals("", model.composing)
    }

    @Test
    fun reportsAreMatchedInTheirOrder() {
        val own = OwnEdits()
        own.start(10)
        own.composed(1, 0)
        own.composed(2, 0)
        own.committed(3, 0)
        assertEquals(13, own.expectedCaret)
        assertTrue(own.reported(12, 12, 1), "a field may skip a report")
        assertFalse(own.reported(11, 11, 1), "what led there is done with: 11 now is a move")
        assertEquals(11, own.expectedCaret)
        assertFalse(own.reported(4, 9, 1), "a selection is never the keyboard's")
        assertEquals(-1, own.expectedCaret)
    }

    @Test
    fun entersLateReportDoesNotEndTheWordBegunOnTheNextLine() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("die" to 211, "sonne" to 120, "ohne" to 150)))
        val field = started()
        val enter = model.rows.flatten().first { it.kind == KeyKind.Action }
        type("die")
        model.down(0, enter, 0f, 0); model.up(0)
        // Faster than the app answers: Enter's report comes when the next line's word is begun.
        type("so")
        field.deliver()
        assertEquals(0, field.moves, "the caret after Enter is told, and the word typed since stands")
        assertEquals("so", model.composing)
        assertEquals("die\nso".length, edits.expectedCaret, "followed from where the report put it")
        type("nne")
        assertEquals("sonne", model.composing, "as one word (it was \"so\" and \"nne\", and a space made \"ohne\" of that)")
        field.deliver()
        type(" ")
        field.deliver()
        assertEquals("die\nsonne ", field.value)
        assertEquals(0, field.moves)
        // With nothing typed since, Enter's report is a caret to go on from, as before.
        model.down(0, enter, 0f, 0); model.up(0)
        field.deliver()
        assertEquals(1, field.moves)
        type("die")
        field.deliver()
        assertEquals(1, field.moves)
        assertEquals("die\nsonne \ndie", field.value)
    }

    @Test
    fun entersLateReportMakesTheKeyboardAskWhatIsBeforeTheWordAgain() {
        val field = started()
        // Wanting capitals, it is asked for its text as soon as Enter is sent.
        model.start(KeyboardField(), field)
        val enter = model.rows.flatten().first { it.kind == KeyKind.Action }
        type("die ")
        field.deliver()
        model.down(0, enter, 0f, 0); model.up(0)
        type("so")
        val asked = field.reads
        // An app may have answered that before it broke the line: only now is it sure to have.
        field.deliver()
        type(" ")
        assertEquals(asked + 1, field.reads, "what was kept may lack the line break")
        assertEquals("Die \nSo ", field.value)
    }

    @Test
    fun whatIsTypedRightAfterEnterStandsOnTheNextLine() {
        for (capitals in listOf(Capitals.Sentences, Capitals.None)) {
            // An app gets to a key once it has answered the question asked after it, with the
            // text as it was before; text written without a question comes before the key.
            val inner = FakeField()
            var enter = {}
            val field = object : TextTarget by inner {
                override fun perform(action: ActionKey) {
                    enter = { inner.perform(action) }
                }

                override fun textBefore(length: Int): String = inner.textBefore(length).also {
                    enter()
                    enter = {}
                }
            }
            model.start(KeyboardField(capitals = capitals), field)
            val key = model.rows.flatten().first { it.kind == KeyKind.Action }
            type("das ist")
            model.down(0, key, 0f, 0); model.up(0)
            type("ein")
            assertEquals(if (capitals == Capitals.None) "das ist\nein" else "Das ist\nEin", inner.value)
        }
    }

    @Test
    fun aFieldFarBehindAFastTypistIsStillFollowed() {
        val field = started()
        // Three seconds of typing, of which the field has reported nothing yet: more edits than
        // were kept before (16), the oldest older than an edit was kept (2 s).
        for (word in listOf("eins ", "zwei ", "drei ", "vier ", "acht ", "zehn ")) {
            type(word)
            field.now += 500
        }
        type("elf")
        field.deliver()
        assertEquals(0, field.moves, "every late report is the keyboard's own")
        assertEquals("elf", model.composing)
        assertEquals("eins zwei drei vier acht zehn elf", field.value)
    }

    @Test
    fun theReportOfAWordTakenUpIsNoMovedCaret() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("tisch" to 150, "tischlerei" to 90, "leere" to 160)))
        val field = started()
        type("tisch ")
        field.deliver()
        val backspace = model.rows.flatten().first { it.id == "key-backspace" }
        model.down(0, backspace, 0f, 0); model.up(0)
        clock.advance(100)
        assertEquals("tisch", model.composing)
        // The field answers for the space's deletion, and then for the word shown as typed again.
        field.deliver()
        assertEquals(0, field.moves)
        assertEquals("tisch", model.composing)
        type("ler")
        field.deliver()
        type("ei ")
        field.deliver()
        assertEquals(0, field.moves)
        assertEquals("tischlerei ", field.value)
    }

    @Test
    fun aTapBehindAWordTakesItUpOnceAndATapElsewhereLetsItGo() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("das" to 150, "haus" to 90)))
        val field = started()
        type("das haus ist ")
        field.deliver()
        field.tapAt(8)
        repeat(5) {
            field.deliver()
            clock.advance(100)
        }
        assertEquals(1, field.moves, "the tap; showing the word as typed again is the keyboard's doing")
        assertEquals("haus", model.composing)
        field.tapAt(3)
        repeat(5) {
            field.deliver()
            clock.advance(100)
        }
        assertEquals(2, field.moves)
        assertEquals("das", model.composing)
        type("s")
        assertEquals("dass haus ist ", field.value)
    }

    @Test
    fun aWordIsTakenUpWhereTheFieldSaysItIs() {
        val field = started()
        type("eins zwei")
        field.deliver()
        // An arrow, whose report is still on its way as the field is asked for the word.
        val space = model.rows.flatten().first { it.id == "key-space" }
        model.down(0, space, 100f, 0)
        clock.advance(400)
        model.move(0, 100f - 5 * 14f, 0f)
        model.up(0)
        clock.advance(100)
        assertEquals("eins", model.composing)
        assertEquals(4, edits.expectedCaret)
        repeat(3) {
            field.deliver()
            clock.advance(100)
        }
        type("x")
        assertEquals("einsx zwei", field.value)
    }
}
