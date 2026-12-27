package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: a usual word typed for another, one key beside ("hast di" for "hast
 * du"), is a word, and no list tells the two apart. What the user wrote after the word before
 * so far does, together with where the finger landed.
 */
class PairSlipsTest {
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
            "hast" to 175, "du" to 200, "di" to 137, "und" to 213, "wie" to 178, "wir" to 200, "mit" to 198, "Tom" to 120, "Tim" to 120,
            "sehr" to 180, "schon" to 190, "schön" to 170, "das" to 215, "ist" to 220, "mir" to 175, "nur" to 190,
        ),
    )
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)
    private val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
    private var field = FakeField()
    private var now = 0L

    /** Fingers in the middle of their keys, but [x] beside it on the letter at [index]. */
    private fun landings(length: Int, index: Int, x: Float): List<Landing?> = List(length) { Landing(if (it == index) x else 0f, 0f, 35f, 56f) }

    /**
     * What becomes of [text], typed as a message of its own: every finger in the middle of its
     * key, but the one on the letter at [slip], which lands [x] beside it.
     */
    private fun typed(text: String, slip: Int = -1, x: Float = 0f, learns: Boolean = true): String {
        field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None, learns = learns), field)
        type(text, slip, x)
        return field.value
    }

    private fun type(text: String, slip: Int = -1, x: Float = 0f) {
        for ((i, c) in text.withIndex()) {
            now += 300
            val key = model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            if (c == ' ') model.down(0, key, 0f, now) else model.down(0, key, 0f, now, 0f, Landing(if (i == slip) x else 0f, 0f, 35f, 56f))
            model.up(0)
        }
        clock.advance(50)
    }

    private fun pairs(vararg written: Pair<String, Int>, after: String) = NextWords(SettingsStore.inMemory()).also { next ->
        for ((word, times) in written) repeat(times) { next.record(after, word) }
    }

    @Test
    fun theWordWrittenThereBeforeIsMeant() {
        repeat(10) { assertEquals("hast du ", typed("hast du ")) }
        // The i's key begins 17.5 to the left of its middle; the u is beyond.
        assertEquals("hast du ", typed("hast di ", slip = 6, x = -16f), "the finger was on the edge of the u")
        assertEquals("hast di ", typed("hast di ", slip = 6, x = 0f), "in the key's middle it was meant")
        assertEquals("hast di ", typed("hast di ", slip = 6, x = 16f), "and at its other edge")
        assertEquals("und di ", typed("und di ", slip = 5, x = -16f), "after another word nothing is known")
    }

    @Test
    fun theWordIsOfferedBesideWhatWasTyped() {
        repeat(10) { typed("hast du ") }
        typed("hast di", slip = 6, x = -16f)
        assertEquals(listOf("du", "di"), model.suggestions.take(2).map { it.word })
        assertTrue(model.suggestions[0].corrects)
    }

    @Test
    fun whereItIsNotPutInItIsOffered() {
        repeat(10) { typed("hast du ") }
        typed("hast di", slip = 6, x = 0f)
        assertEquals(listOf("di", "du"), model.suggestions.take(2).map { it.word }, "typed in the key's middle: it stays, the other is a tap away")
        assertFalse(model.suggestions.any { it.corrects })
        val next = pairs("du" to 4, "di" to 2, after = "hast")
        assertNull(next.near("hast", "di", keys, emptyList()), "not where what was typed is written there half as often")
        assertEquals("du", pairs("du" to 5, "di" to 2, after = "hast").near("hast", "di", keys, emptyList()))
        assertEquals("du", pairs("du" to 3, after = "hast").near("hast", "ud", keys, emptyList()), "two letters the other way round")
        assertNull(pairs("du" to 3, after = "hast").near("hast", "da", keys, emptyList()), "the a is nowhere near the u")
    }

    @Test
    fun aWordThatIsNoneIsTheOneWrittenThereBefore() {
        // "mur" is a key beside away from "nur" and from "mir" alike.
        assertEquals("mit nur ", typed("mit mur "), "the list's more usual word")
        repeat(10) { assertEquals("mit mir ", typed("mit mir ")) }
        assertEquals("mit mir ", typed("mit mur "), "after \"mit\" this user writes \"mir\"")
        assertEquals("und nur ", typed("und mur "), "and after another word the list's again")
        val near = listOf(Correction("nur", 0.55f, 190), Correction("mir", 0.55f, 175))
        val next = pairs("mir" to 10, "nur" to 2, after = "mit")
        assertEquals(listOf("mir", "nur"), next.likelier("mit", near).map { it.word })
        assertEquals(near, next.likelier("und", near), "nothing is known after \"und\"")
        assertEquals(near, pairs("mir" to 2, after = "mit").likelier("mit", near), "twice may be chance")
    }

    @Test
    fun theMoreOftenItWasWrittenTheFurtherFromTheEdge() {
        val ten = pairs("du" to 10, after = "hast")
        assertEquals("du", ten.meant("hast", "di", false, keys, landings(2, 1, -16f)))
        assertNull(ten.meant("hast", "di", false, keys, landings(2, 1, -12f)))
        val hundred = pairs("du" to 100, after = "hast")
        assertEquals("du", hundred.meant("hast", "di", false, keys, landings(2, 1, -12f)))
        assertNull(hundred.meant("hast", "di", false, keys, landings(2, 1, -6f)), "never from near the key's middle")
        assertNull(pairs("du" to 3, after = "hast").meant("hast", "di", false, keys, landings(2, 1, -17f)), "three times may be chance")
        assertEquals("Du", pairs("Du" to 10, after = "hast").meant("hast", "di", false, keys, landings(2, 1, -16f)), "as it was written")
    }

    @Test
    fun aWordWrittenThereTooStays() {
        val both = pairs("wie" to 20, "wir" to 5, after = "und")
        assertNull(both.meant("und", "wir", true, keys, landings(3, 2, -17f)), "\"und wir\" is written too")
        assertNull(both.meant("und", "wie", true, keys, landings(3, 2, 17f)))
        val one = pairs("wie" to 20, after = "und")
        assertEquals("wie", one.meant("und", "wir", true, keys, landings(3, 2, -17f)))
        // A word that is written everywhere follows nearly any word some day.
        assertNull(one.meant("und", "wir", true, keys, landings(3, 2, -13f)))
        assertEquals("wie", one.meant("und", "wir", false, keys, landings(3, 2, -13f)))
        assertTrue(words.isEverywhere("wir") && !words.isEverywhere("di") && !words.isEverywhere("tronk"))
    }

    @Test
    fun onlyAKeyBesideIsASlip() {
        val next = pairs("schön" to 30, "Tom" to 30, "wie" to 30, after = "sehr")
        assertNull(next.meant("sehr", "schon", true, keys, landings(5, 3, 0f)), "dots left out: a \"schon\" is hit like a \"schön\"")
        assertNull(next.meant("sehr", "tim", false, keys, List(3) { null }), "nothing is known of where the finger was")
        assertNull(next.meant("sehr", "tim", false, keys, emptyList()))
        assertNull(next.meant("sehr", "wei", false, keys, landings(3, 1, 0f)), "letters the wrong way round are not told by this")
        assertNull(next.meant("sehr", "wi", false, keys, landings(2, 1, 17f)), "nor a letter left out")
        assertEquals("Tom", next.meant("sehr", "tim", false, keys, landings(3, 1, 16f)))
    }

    @Test
    fun takenBackItStays() {
        repeat(10) { typed("hast du ") }
        assertEquals("hast du ", typed("hast di ", slip = 6, x = -16f))
        model.tap(model.rows.flatten().first { it.id == "key-backspace" }, 0)
        assertEquals("hast di", field.value, "the backspace right after brings back what was typed")
        type(" ")
        assertEquals("hast di ", typed("hast di ", slip = 6, x = -16f), "and it is kept from then on")
    }

    @Test
    fun aFieldThatDoesNotLearnShowsNothingOfWhatWasWritten() {
        repeat(10) { typed("hast du ") }
        assertEquals("hast di ", typed("hast di ", slip = 6, x = -16f, learns = false))
        assertFalse(model.suggestions.any { it.word == "du" })
    }

    @Test
    fun theRealListKnowsWhichWordsAreWrittenEverywhere() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val german = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        for (word in listOf("die", "dir", "den", "dem", "wie", "wir", "mir", "mit", "in", "im", "und", "uns")) assertTrue(german.isEverywhere(word), word)
        for (word in listOf("di", "dor", "ost", "gast", "saß", "wollmütze")) assertFalse(german.isEverywhere(word), word)
    }
}
