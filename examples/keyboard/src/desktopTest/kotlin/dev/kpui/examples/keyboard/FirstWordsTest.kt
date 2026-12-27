package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * W10 of APPS-ROADMAP.md: a sentence's first word has none before it to tell what is meant. What
 * the user begins sentences with does: it is offered in an empty field, and tells slips.
 */
class FirstWordsTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val words = WordList(listOf("wie" to 178, "wir" to 200, "hallo" to 150, "du" to 200, "und" to 213, "geht" to 170))
    private val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
    private var field = FakeField()
    private var now = 0L

    private fun open(capitals: Capitals = Capitals.Sentences, learns: Boolean = true, text: String = "") {
        field = FakeField(text)
        model.start(KeyboardField(capitals = capitals, learns = learns), field)
        clock.advance(50)
    }

    /** Every finger in the middle of its key, but the one on the letter at [slip], which lands [x] beside it. */
    private fun type(text: String, slip: Int = -1, x: Float = 0f): String {
        for ((i, c) in text.withIndex()) {
            now += 300
            val key = model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            if (c == ' ') model.down(0, key, 0f, now) else model.down(0, key, 0f, now, 0f, Landing(if (i == slip) x else 0f, 0f, 35f, 56f))
            model.up(0)
        }
        clock.advance(50)
        return field.value
    }

    private fun offered() = model.suggestions.map { it.word }

    @Test
    fun whatTheUserOftenBeginsWithIsOfferedInAnEmptyField() {
        repeat(2) { open(); type("hallo du ") }
        open()
        assertEquals(emptyList(), offered(), "twice may be chance, and it is what everyone who looks on sees")
        repeat(3) { open(); type("hallo du ") }
        repeat(3) { open(); type("wie geht ") }
        open()
        assertEquals(listOf("Hallo", "Wie"), offered(), "most often first, with the capital they were written with")
    }

    @Test
    fun afterASentenceTheNextBeginsAnew() {
        repeat(3) { open(); type("hallo du ") }
        for (text in listOf("Du. ", "Du!  ", "Du?\n")) {
            open(text = text)
            assertEquals(listOf("Hallo"), offered(), text)
        }
        for (text in listOf("Du.", "Du, ", "12 ", "z.B. ")) {
            open(text = text)
            assertFalse("Hallo" in offered(), text)
        }
    }

    @Test
    fun aSlipInTheFirstWordIsToldByIt() {
        repeat(10) { open(); assertEquals("Wie geht ", type("wie geht ")) }
        // The r's key begins 17.5 to the right of the e's middle.
        open()
        assertEquals("Wie ", type("wir ", slip = 2, x = -17f), "the finger was on the edge of the e")
        open()
        assertEquals("Wir ", type("wir ", slip = 2, x = 0f), "in the key's middle it was meant")
        open(text = "du und ")
        assertEquals("du und wir ", type("wir ", slip = 2, x = -17f), "in the middle of a sentence that says nothing")
    }

    @Test
    fun whatASearchBeginsWithIsNoFirstWord() {
        repeat(5) { open(capitals = Capitals.None); type("wie geht ") }
        open()
        assertEquals(emptyList(), offered())
        repeat(5) { open(); type("hallo du ") }
        open(capitals = Capitals.None)
        assertEquals(emptyList(), offered())
        open(capitals = Capitals.Words)
        assertEquals(emptyList(), offered(), "a name")
    }

    @Test
    fun aFieldThatDoesNotLearnNeitherKeepsNorShowsThem() {
        repeat(5) { open(learns = false); type("wie geht ") }
        open()
        assertEquals(emptyList(), offered())
        repeat(5) { open(); type("hallo du ") }
        open(learns = false)
        assertEquals(emptyList(), offered())
    }

    @Test
    fun forgottenWithTheRest() {
        repeat(5) { open(); type("hallo du ") }
        model.forgetAll()
        open()
        assertEquals(emptyList(), offered())
    }
}
