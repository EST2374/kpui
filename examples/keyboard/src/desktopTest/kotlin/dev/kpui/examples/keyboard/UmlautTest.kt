package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: an umlaut typed as two letters ("gruesse", "fuer"), as on a keyboard
 * that has none, and one at a word's beginning typed without its dots ("uber").
 */
class UmlautTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val words = WordList(
        listOf(
            "für" to 200, "schön" to 140, "schien" to 118, "Grüße" to 110, "grosse" to 95, "über" to 180, "Öl" to 107, "Tür" to 120, "Tier" to 125,
            "neue" to 150, "Feuer" to 125, "aktuell" to 120, "müssen" to 150, "ließen" to 120, "Glück" to 109, "Gluck" to 73, "Müller" to 119, "Mueller" to 74,
            "Krüger" to 94, "Krueger" to 66, "erhält" to 137, "Erhalt" to 104, "schon" to 188, "größere" to 130, "grössere" to 70, "Bär" to 95, "Baer" to 77,
            "ich" to 210, "das" to 220,
        ),
    )
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)
    private val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
    private var field = FakeField()

    /** What becomes of [text], typed into an empty field letter by letter. */
    private fun typed(text: String): String {
        field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        type(text)
        return field.value
    }

    private fun type(text: String) {
        for (c in text) {
            if (c.isUpperCase()) model.tap(model.rows.flatten().first { it.id == "key-shift" }, 0)
            model.tap(model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-${c.lowercaseChar()}" }, 0)
        }
        clock.advance(50)
    }

    @Test
    fun twoLettersForAnUmlautCostWhatDotsLeftOutCost() {
        assertEquals(0.2f, keys.distance("fuer", "für", 1f), 0.001f)
        assertEquals(0.2f, keys.distance("ueber", "über", 1f), 0.001f)
        assertEquals(0.4f, keys.distance("gruesse", "grüße", 1f), 0.001f, "two of them, and two letters shorter")
        assertEquals(0.2f, keys.distance("fur", "für", 1f), 0.001f, "one letter for it, as before")
        assertTrue(keys.distance("fürst", "fuerst", 1f) > 1f, "nobody types an umlaut for two letters")
        assertTrue(keys.distance("abcde", "abc", 1f) > 1f, "two letters less are no slip")
    }

    @Test
    fun aWordTypedWithTwoLettersGetsItsUmlaut() {
        assertEquals("das für ", typed("das fuer "))
        assertEquals("schön ", typed("schoen "), "not \"schien\", though that is one letter away")
        assertEquals("Tür ", typed("tuer "), "not \"Tier\"")
        assertEquals("müssen ", typed("muessen "), "not \"ließen\"")
        assertEquals("Grüße ", typed("gruesse "))
        assertEquals("Über ", typed("Ueber "), "with the capital that was typed")
        assertEquals("größere ", typed("groessere "), "not as the Swiss write it")
    }

    @Test
    fun aWordThatIsSpelledSoStays() {
        for (word in listOf("neue", "aktuell")) assertEquals("$word ", typed("$word "))
        assertEquals("Feuer ", typed("feuer "))
    }

    @Test
    fun anUmlautAtTheBeginningIsFoundWithoutItsDots() {
        assertEquals("über ", typed("uber "))
        assertEquals("Öl ", typed("ol "))
    }

    @Test
    fun aNameTypedSmallIsTheFarMoreUsualWord() {
        assertEquals("Glück", words.withUmlaut("gluck"))
        assertEquals("Müller", words.withUmlaut("mueller"))
        assertNull(words.withUmlaut("erhalt"), "a word of its own")
        assertNull(words.withUmlaut("schon"))
        assertNull(words.withUmlaut("baer"), "not usual enough to tell")
        assertEquals("ich Glück ", typed("ich gluck "))
        assertEquals("schon ", typed("schon "))
    }

    @Test
    fun aNameTypedWithItsCapitalStays() {
        assertEquals("Mueller ", typed("Mueller "))
        assertEquals("Krueger ", typed("Krueger "))
        assertEquals("Krüger ", typed("krueger "))
    }

    @Test
    fun theWordIsOfferedBeforeItIsAllTyped() {
        typed("gruess")
        assertTrue(model.suggestions.any { it.word == "Grüße" }, "${model.suggestions}")
    }

    @Test
    fun takenBackItStays() {
        assertEquals("für ", typed("fuer "))
        model.tap(model.rows.flatten().first { it.id == "key-backspace" }, 0)
        assertEquals("fuer", field.value)
        type(" ")
        assertEquals("fuer ", typed("fuer "))
    }

    @Test
    fun theRealListPutsEverydayWordsRight() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val german = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        fun written(typed: String) = german.withUmlaut(typed) ?: german.correction(typed, german.corrections(typed, keys, 4))?.word ?: typed
        val meant = listOf(
            "für", "über", "schön", "Grüße", "müssen", "können", "möchte", "hätte", "wäre", "würde", "später", "zurück", "natürlich", "nächste",
            "früher", "Schlüssel", "Küche", "Mädchen", "tschüss", "müde", "Glück", "böse", "König", "übrigens", "Öffnung", "Überraschung", "größer",
        )
        for (word in meant) {
            val two = word.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            assertEquals(word, written(two), two)
        }
        for ((typed, word) in mapOf("uber" to "über", "ubrigens" to "übrigens", "offnung" to "Öffnung", "gluck" to "Glück")) assertEquals(word, written(typed), typed)
        val english = File("../keyboard-android/src/main/assets/keyboard/en.txt")
        if (english.exists()) {
            // "uber" and "fur" are English words too, but this is a German sentence; and an English one stays.
            model.wordLists = mapOf(KeyboardLanguage.German to german, KeyboardLanguage.English to WordList.parse(english.readText()).plus(EverydayWords.of(KeyboardLanguage.English)))
            assertEquals("wir reden über das ", typed("wir reden uber das "))
            assertEquals("das ist für dich ", typed("das ist fur dich "))
            assertEquals("schöne Grüße bis später ", typed("schoene gruesse bis spaeter "))
            assertEquals("the true queue is due ", typed("the true queue is due "))
            assertEquals("we take an uber to the city ", typed("we take an uber to the city "))
        }
        // Words with these letters in them, and names, are not touched.
        for (typed in listOf("neue", "aktuell", "Feuer", "zuerst", "Abenteuer", "Poesie", "Michael", "Israel", "Goethe", "Krueger", "Mueller")) assertEquals(typed, written(typed), typed)
    }

    /** LatinIME's list has nearly no word that begins with a small umlaut ("Übernahme", not "übernehmen"). */
    @Test
    fun wordsThatBeginWithAnUmlautAreKnown() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val german = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        model.wordLists = mapOf(KeyboardLanguage.German to german)
        assertEquals("älter ", typed("älter "), "not \"Ämter\"")
        assertEquals("ich will üben ", typed("ich will üben "), "not \"übel\"")
        assertEquals("ängstlich ", typed("ängstlich "), "not \"ängstmich\"")
        assertEquals("die Tür öffnen ", typed("die tuer offnen "))
        assertEquals("ähnlich ", typed("aehnlich "))
        assertEquals("übernehmen ", typed("übernehnen "), "a slip in one is put right")
        typed("überr")
        assertTrue(model.suggestions.any { it.word.startsWith("überr") && it.word.length > 5 }, "${model.suggestions}")
    }
}
