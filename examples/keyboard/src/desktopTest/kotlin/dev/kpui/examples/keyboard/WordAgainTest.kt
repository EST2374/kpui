package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: a word the caret comes back to is typed on as that word, not as a new one. */
class WordAgainTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val model = KeyboardModel().apply {
        wordLists = mapOf(
            KeyboardLanguage.German to WordList(
                listOf("tisch" to 150, "tischlerei" to 90, "leere" to 160, "lerne" to 170, "haus" to 200, "ist" to 210, "geht" to 190),
            ),
        )
    }

    private fun started(text: String = "", caret: Int = text.length): FakeField {
        val field = FakeField(text)
        field.caret = caret
        model.start(KeyboardField(capitals = Capitals.None), field)
        return field
    }

    private fun tap(id: String) {
        val key = model.rows.flatten().first { it.id == id }
        model.down(0, key, 0f, 0L)
        model.up(0)
    }

    private fun type(text: String) {
        for (c in text) tap(if (c == ' ') "key-space" else "key-$c")
    }


    /** The user taps into the field at [caret], and the field reports it. */
    private fun FakeField.tapAt(caret: Int) {
        this.caret = caret
        model.selectionMoved(collapsed = true)
        clock.advance(100)
    }

    @Test
    fun aWordGoesOnAfterItsSpaceWasDeleted() {
        for (pause in listOf(0L, 100L)) {
            val field = started()
            type("tisch ")
            tap("key-backspace")
            clock.advance(pause)
            type("lere")
            clock.advance(100)
            assertEquals("tischlere", model.composing, "one word, ${pause} ms after the backspace")
            assertTrue(model.suggestions.any { it.word == "tischlerei" }, "with that word's suggestions: ${model.suggestions}")
            type("i ")
            assertEquals("tischlerei ", field.value, "\"lerei\" by itself would have been corrected")
        }
        assertEquals(emptyList(), model.learnedWords, "nor is it learned")
    }

    @Test
    fun aBackspaceDeletesAfterTheInputBeganAnewWithinAWord() {
        val field = started()
        type("haus tis")
        // Android begins anew on the same field, which still holds the word as being typed.
        model.start(KeyboardField(capitals = Capitals.None), field)
        clock.advance(100)
        assertEquals(-1, field.composingStart, "the field's word has ended too")
        assertEquals("haus tis", field.value)
        tap("key-backspace")
        clock.advance(100)
        assertEquals("haus ti", field.value)
        repeat(2) { tap("key-backspace"); clock.advance(100) }
        assertEquals("haus ", field.value)
    }

    @Test
    fun aWordGoesOnAfterTheInputBeganAnew() {
        val field = started()
        type("tischle")
        model.start(KeyboardField(capitals = Capitals.None), field)
        clock.advance(100)
        assertEquals("", model.composing, "taken up with the next key only")
        type("rei")
        clock.advance(100)
        assertEquals("tischlerei", model.composing)
        type(" ")
        assertEquals("tischlerei ", field.value)
    }

    @Test
    fun aWordTappedOffersOthersAndIsNotChangedByItself() {
        val field = started("das huas ist", 0)
        field.tapAt(8)
        assertEquals("huas", model.composing)
        assertEquals("das huas ist", field.value)
        assertTrue(model.suggestions.none { it.corrects }, "it was left that way before: ${model.suggestions}")
        // Picked, it takes the word's place, and the space behind it is the text's own.
        model.pick(model.suggestions.first { it.word == "haus" })
        assertEquals("das haus ist", field.value)
        assertEquals(8, field.caret)
        // A space there is the user's, with the word as it is.
        val again = started("das huas ist", 0)
        again.tapAt(8)
        type(" ")
        assertEquals("das huas  ist", again.value)
        assertFalse("huas" in model.learnedWords, "nobody typed it now")
    }

    @Test
    fun aKnownWordTappedOffersTheOnesBesideIt() {
        model.wordLists = mapOf(
            KeyboardLanguage.German to WordList(listOf("vielen" to 200, "dank" to 190, "sank" to 90, "rank" to 80, "sanken" to 70, "sanktion" to 85)),
        )
        val field = started("vielen sank", 0)
        field.tapAt(11)
        assertEquals("sank", model.suggestions.first().word)
        assertTrue(model.suggestions.any { it.word == "dank" }, "${model.suggestions}")
        // Typed just now, it goes on as well as being another.
        val typed = started()
        type("sank ")
        tap("key-backspace")
        clock.advance(100)
        assertEquals(listOf("sank", "dank", "sanktion"), model.suggestions.map { it.word })
        assertEquals("sank", typed.value)
    }

    @Test
    fun aWordTakenUpAndChangedIsCorrectedAsAnyOther() {
        val field = started("das hua", 0)
        field.tapAt(7)
        type("s ")
        assertEquals("das haus ", field.value)
        tap("key-backspace")
        assertEquals("das huas", field.value, "and a backspace gives back what was typed")
    }

    @Test
    fun anEndOfAWordIsNeitherCorrectedNorLearned() {
        // This field does not say where its caret is.
        val field = started()
        field.says = false
        type("tisch ")
        tap("key-backspace")
        type("lerei ")
        assertEquals("tischlerei ", field.value)
        // And a caret in the middle of a word has the word's rest behind it.
        val middle = started("tischlerei", 0)
        middle.tapAt(5)
        assertEquals("", model.composing)
        type("huas ")
        assertEquals("tischhuas lerei", middle.value)
        assertEquals(emptyList(), model.learnedWords)
    }

    @Test
    fun onlyLettersAreTakenUp() {
        for ((text, word) in listOf("geht's" to "geht's", "'haus" to "haus", "3tisch" to "tisch", "haus." to "", "haus " to "", "(ist" to "ist", "" to "")) {
            started(text, 0).tapAt(text.length)
            assertEquals(word, model.composing, "in \"$text\"")
        }
        // Longer than anything typed: how far it goes is not known.
        started("a".repeat(200), 0).tapAt(200)
        assertEquals("", model.composing)
    }

    @Test
    fun aFieldThatWantsNoCorrectionsIsLeftAlone() {
        val field = FakeField("haus")
        field.caret = 0
        model.start(KeyboardField(words = FieldWords.None, capitals = Capitals.None), field)
        field.tapAt(4)
        assertEquals(-1, field.composingStart)
        type("es")
        assertEquals("hauses", field.value)
    }

    @Test
    fun aSearchThatWasSentIsNotTakenUpAgain() {
        val field = FakeField()
        model.start(KeyboardField(action = ActionKey.Search, capitals = Capitals.None), field)
        type("haus")
        tap("key-action")
        clock.advance(100)
        assertEquals("", model.composing)
        assertEquals(-1, field.composingStart)
    }

    @Test
    fun aHeldBackspaceGoesOnThroughWords() {
        val field = started("das ist haus", 0)
        field.tapAt(12)
        val key = model.rows.flatten().first { it.id == "key-backspace" }
        model.down(0, key, 0f, 0)
        clock.advance(400 + 5 * 60)
        model.up(0)
        clock.advance(100)
        assertEquals("das i", field.value)
        type("st ")
        assertEquals("das ist ", field.value)
        assertEquals(emptyList(), model.learnedWords)
    }
}
