package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: what the keyboard learned of its user's words, and what it offers of them. */
class LearnedWordsTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val settings = SettingsStore.inMemory()
    private val words = WordList(listOf("ich" to 175, "habe" to 175, "hier" to 175, "haus" to 160, "hoffe" to 90, "heute" to 175, "das" to 195, "du" to 175, "hast" to 175))

    private fun keyboard() = KeyboardModel(settings).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }

    private fun type(text: String, on: KeyboardModel) {
        for (char in text) on.tap(on.rows.flatten().first { it.id == if (char == ' ') "key-space" else "key-$char" }, 0)
        clock.advance(50)
    }

    @Test
    fun theWordTypedAfterTheOneBeforeComesFirst() {
        val model = keyboard()
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        type("ich h", model)
        assertFalse(model.suggestions.any { it.word == "hoffe" }, "${model.suggestions}")
        type("offe das ich h", model)
        assertEquals("hoffe", model.suggestions.first { !it.typed }.word)
        type("ier du h", model)
        assertFalse(model.suggestions.any { it.word == "hoffe" }, "only after the same word: ${model.suggestions}")

        model.start(KeyboardField(capitals = Capitals.None, learns = false), FakeField())
        type("ich h", model)
        assertFalse(model.suggestions.any { it.word == "hoffe" }, "a private field shows no history: ${model.suggestions}")
    }

    @Test
    fun theWordsAreWrittenDownWhenAFieldIsLeft() {
        val model = keyboard()
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        type("ich hoffe das ", model)
        assertTrue(settings.lines("keyboard.next").isEmpty(), "not with every word")
        model.finish()
        assertEquals(2, keyboard().learnedPairs)

        val next = NextWords(settings)
        repeat(60) { next.record("ich", "wort$it") }
        assertTrue(NextWords(settings).size >= 50, "a long text is written down on the way")
    }

    @Test
    fun aFullListGoesOnLearning() {
        val learned = LearnedWords(SettingsStore.inMemory())
        for (i in 0 until 500) learned.record("wort$i", 2)
        learned.record("neu")
        learned.record("neu")
        assertTrue(learned.knows("neu"))
        assertFalse(learned.knows("wort0"), "the one not typed for longest went")
        assertTrue(learned.knows("wort2"))

        val next = NextWords(SettingsStore.inMemory())
        repeat(2) { for (i in 0 until 5000) next.record("wort${i / 10}", "danach$i") }
        next.record("ganz", "neu")
        assertEquals(listOf("neu"), next.after("ganz", 1))
        assertEquals(5000, next.size)
    }
}
