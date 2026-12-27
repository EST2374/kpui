package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: the "ß" is a long press on the s, so who is in a hurry types "ss" for
 * it, and the Swiss always do. That is no slip of a finger: it costs what dots left out cost,
 * and "weisst" is "weißt", not the "weist" one letter less makes of it.
 */
class SharpSTest {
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
            "weißt" to 120, "weist" to 138, "Fuß" to 120, "muss" to 175, "Masse" to 114, "Maße" to 111, "groß" to 150, "gross" to 88,
            "Straße" to 150, "Strasse" to 92, "Wasser" to 150, "heißen" to 125, "Straßenbahn" to 111, "floss" to 103, "Floß" to 64,
            "du" to 200, "die" to 225, "ist" to 220,
        ),
    )
    private val english = WordList(listOf("pass" to 150, "miss" to 140, "the" to 220, "gross" to 110))
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)
    private val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words, KeyboardLanguage.English to english) }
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
    fun twoLettersForTheOneCostWhatDotsLeftOutCost() {
        assertEquals(0.2f, keys.distance("weisst", "weißt", 1f), 0.001f)
        assertEquals(0.2f, keys.distance("strasse", "straße", 1f), 0.001f)
        assertEquals(0.2f, keys.distance("fuss", "fuß", 1f), 0.001f)
        assertEquals(0.2f, keys.distance("fus", "fuß", 1f), 0.001f, "one s for it, as before")
        assertEquals(0.5f, keys.distance("weisst", "weist", 1f), 0.001f, "a letter twice is a finger that bounced")
        assertTrue(keys.distance("fuß", "fuss", 1f) > 1f, "nobody holds the s by accident")
    }

    @Test
    fun aWordTheListLacksIsTheOneWithTheSharpS() {
        assertEquals("weißt ", typed("weisst "), "not \"weist\", though that is more usual and a letter away")
        assertEquals("Fuß ", typed("fuss "))
        assertEquals("heißen ", typed("heissen "))
        assertEquals("Straßenbahn ", typed("strassenbahn "))
    }

    @Test
    fun aWordTheListKnowsAsTheSwissWriteItIsTheFarMoreUsualOne() {
        assertEquals("groß", words.withSharpS("gross"))
        assertEquals("Straße", words.withSharpS("Strasse"))
        assertEquals("die Straße ist groß ", typed("die strasse ist gross "))
        assertEquals("Groß ", typed("Gross "), "with the capital that was typed")
    }

    @Test
    fun aWordOfItsOwnStays() {
        assertNull(words.withSharpS("masse"), "\"Masse\" and \"Maße\" are two words")
        assertNull(words.withSharpS("floss"))
        assertNull(words.withSharpS("muss"))
        assertNull(words.withSharpS("wasser"))
        assertEquals("die Masse ", typed("die masse "))
        assertEquals("du muss ", typed("du muss "))
        assertEquals("Wasser ", typed("wasser "))
        assertEquals("floss ", typed("floss "))
    }

    @Test
    fun takenBackItStays() {
        assertEquals("groß ", typed("gross "))
        model.tap(model.rows.flatten().first { it.id == "key-backspace" }, 0)
        assertEquals("gross", field.value)
        type(" ")
        assertEquals("gross ", typed("gross "), "who writes as the Swiss do says so once a word")
    }

    @Test
    fun englishHasNoSharpS() {
        model.language = KeyboardLanguage.English
        assertEquals("the pass ", typed("the pass "))
        assertEquals("the gross ", typed("the gross "))
        assertNull(english.withSharpS("pass"))
    }

    @Test
    fun theRealListPutsEverydayWordsRight() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val german = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        fun written(typed: String) = german.withSharpS(typed) ?: german.correction(typed, german.corrections(typed, keys, 4))?.word ?: typed
        val meant = mapOf(
            "weisst" to "weißt", "heisst" to "heißt", "fuss" to "Fuß", "süss" to "süß", "gruss" to "Gruß", "draussen" to "draußen",
            "ausserdem" to "außerdem", "heissen" to "heißen", "strassenbahn" to "Straßenbahn", "grossartig" to "großartig", "spass" to "Spaß",
            "gross" to "groß", "strasse" to "Straße", "weiss" to "weiß", "heiss" to "heiß", "ausser" to "außer", "schliesslich" to "schließlich",
        )
        for ((typed, word) in meant) assertEquals(word, written(typed), typed)
        val own = listOf("wasser", "essen", "tasse", "klasse", "muss", "dass", "lassen", "passt", "wissen", "fluss", "besser", "masse", "busse", "floss", "schoss", "kuss", "nass")
        for (typed in own) assertNull(german.withSharpS(typed), typed)
    }
}
