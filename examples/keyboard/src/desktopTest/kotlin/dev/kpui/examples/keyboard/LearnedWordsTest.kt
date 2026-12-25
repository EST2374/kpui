package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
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

    @Test
    fun whatUsuallyFollowsIsOfferedBeforeAnythingWasLearned() {
        val model = keyboard()
        model.wordLists += KeyboardLanguage.English to WordList(listOf("how" to 170, "are" to 200, "thank" to 150, "the" to 222))
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("du ", model)
        assertEquals(listOf("hast", "bist", "kannst"), model.suggestions.map { it.word })
        model.pick(model.suggestions.first())
        assertEquals("du hast ", field.value)
        type("das ich h", model)
        assertEquals("habe", model.suggestions.first { !it.typed }.word, "and before the others that begin so")
        // What the user writes there comes first from then on.
        type("ier du h", model)
        type("eute du heute du ", model)
        assertEquals("heute", model.suggestions.first().word)

        val english = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), english)
        type("how ", model)
        assertEquals("are", model.suggestions.first().word, "in the language that is written")
        model.bothLanguages = false
        assertTrue(model.suggestions.isEmpty(), "${model.suggestions}")
    }

    @Test
    fun theUsualPairsAreWordsTheListsKnow() {
        for (language in KeyboardLanguage.entries) {
            val file = File("../keyboard-android/src/main/assets/keyboard/${if (language == KeyboardLanguage.German) "de" else "en"}.txt")
            if (!file.exists()) return
            val list = WordList.parse(file.readText()).plus(EverydayWords.of(language))
            for (word in UsualNext.words(language)) {
                val next = UsualNext.after(word, language)
                assertTrue(next.isNotEmpty() && next.distinct() == next, "$word: $next")
                assertEquals(emptyList(), (next + word).filter { list.frequency(it) < 0 }, "after $word")
            }
        }
    }
}
