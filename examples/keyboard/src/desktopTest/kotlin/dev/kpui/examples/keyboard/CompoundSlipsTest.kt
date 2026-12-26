package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: German writes words together, and no list has them all. One that the
 * list lacks stays as it was typed where it reads as its words, and a slip in one of them is
 * put right as it is in a word by itself.
 */
class CompoundSlipsTest {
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
            "Hausaufgaben" to 120, "Heft" to 99, "Winter" to 124, "Wolter" to 75, "Jacke" to 79, "Tee" to 110, "Tasse" to 100, "Terrasse" to 120,
            "Wolle" to 90, "Mütze" to 85, "Schnee" to 130, "Hose" to 96, "Hofe" to 86, "Fahrrad" to 150, "Helm" to 80, "hell" to 113,
            "Post" to 87, "Kasten" to 89, "Karten" to 130, "Postkarten" to 100, "das" to 215, "ist" to 220, "url" to 86, "alt" to 120,
        ),
    )
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)
    private val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
    private var field = FakeField()

    /** What becomes of [text], typed into an empty field letter by letter. */
    private fun typed(text: String, on: KeyboardModel = model): String {
        field = FakeField()
        on.start(KeyboardField(capitals = Capitals.None), field)
        for (c in text) on.tap(on.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }, 0)
        clock.advance(50)
        return field.value
    }

    private fun offered(on: KeyboardModel = model) = on.suggestions.filter { !it.typed }.map { it.word }

    @Test
    fun twoLettersTheWrongWayRoundArePutRight() {
        val meant = assertNotNull(words.compound("hausaufgabenhfet", keys))
        assertEquals("Hausaufgabenheft", meant.word, "with the capital of its last word, a noun")
        assertTrue(meant.sure)
        assertEquals("das ist das Hausaufgabenheft ", typed("das ist das hausaufgabenhfet "))
        assertEquals("Hausaufgabenheft ", typed("huasaufgabenheft "), "the slip in the first word")
    }

    @Test
    fun theKeyBesideIsPutRight() {
        assertEquals("Winterjacke ", typed("winterjscke "))
        assertEquals("Winterjacke ", typed("wonterjacke "), "the name \"Wolter\" is as near, and far rarer")
        assertEquals("Wintermütze ", typed("wintermützr "), "\"Mütze\" is in the list, \"Wintermütze\" is not")
    }

    @Test
    fun aCompoundThatIsRightStaysAsItWasTyped() {
        for (right in listOf("winterjacke", "wollmütze", "teetasse", "postkasten", "schneehose", "fahrradhelm", "hausaufgabenheft")) {
            assertNull(words.compound(right, keys), right)
            assertEquals("$right ", typed("$right "), "nor is it taken for a word of the list")
        }
        assertEquals("Terrasse ", typed("terrassr "), "a word of the list is still put right")
        assertEquals("Postkarten ", typed("postkarzen "))
    }

    @Test
    fun wordsOfThreeLettersCountOnlyWhereTheyAreUsualOnes() {
        assertTrue(words.isJoined("teetasse"))
        assertTrue(words.isJoined("wintertee"))
        assertFalse(words.isJoined("urltasse"), "the list has many letters that are no word")
        assertFalse(words.isJoined("winter"), "one word is none put together")
        assertTrue(words.isJoined("wollmützenschnee"), "three, the first without its ending and an n after the second")
    }

    @Test
    fun whereTwoWordsFitItIsOnlyOffered() {
        // "Hose" and "Hofe" are both one key from it.
        val meant = assertNotNull(words.compound("schneehode", keys))
        assertFalse(meant.sure)
        assertEquals("schneehode", typed("schneehode"))
        assertTrue("Schneehose" in offered(), "${model.suggestions}")
        assertEquals("schneehode ", typed("schneehode "))
    }

    @Test
    fun aWordThatIsNoNounKeepsItsSmallLetter() {
        assertEquals("schneehell", words.compound("schneehrll", keys)?.word)
        assertEquals("Schneehelm", words.compound("schneehekm", keys)?.word)
    }

    @Test
    fun aKeyHitInItsMiddleIsNoSlip() {
        val typed = "winterjscke"
        val middle = List(typed.length) { Landing(0f, 0f, 35f, 56f) }
        val meant = assertNotNull(words.compound(typed, keys, middle))
        assertEquals("Winterjacke", meant.word)
        assertFalse(meant.sure, "it may be a word the list lacks: offered, not written")
        // The s was hit at its left edge, where the a begins.
        val edge = middle.mapIndexed { at, landing -> if (typed[at] == 's') Landing(-16f, 0f, 35f, 56f) else landing }
        assertTrue(assertNotNull(words.compound(typed, keys, edge)).sure)
    }

    @Test
    fun whatIsNoCompoundIsLeftAlone() {
        assertNull(words.compound("winter", keys), "a word of the list")
        assertNull(words.compound("jscke", keys), "one word with a slip is the other correction's")
        assertNull(words.compound("xqwvbnmjscke", keys), "neither part is a word")
        assertNull(words.compound("winter-jscke", keys))
        assertNull(words.compound("winterjsxye", keys), "two slips in a word are none it knows")
    }

    @Test
    fun onlyGermanPutsItsWordsTogether() {
        val english = WordList(listOf("winter" to 150, "the" to 222, "is" to 210, "jacket" to 120, "have" to 200, "I" to 200))
        val both = KeyboardModel(SettingsStore.inMemory(), background = clock, phoneLanguage = KeyboardLanguage.English).also {
            it.wordLists = mapOf(KeyboardLanguage.German to words, KeyboardLanguage.English to english)
        }
        assertEquals("I have the winterjscke ", typed("i have the winterjscke ", both))
    }

    @Test
    fun theRealListPutsRightWhatItLacks() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val real = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to list) }
        val slips = listOf(
            "hausaufgabenhfet" to "Hausaufgabenheft", "gebrutstagskuchen" to "Geburtstagskuchen", "regenjakce" to "Regenjacke",
            "wochenendausfulg" to "Wochenendausflug", "zahnarztternin" to "Zahnarzttermin", "winterjscke" to "Winterjacke",
            "kinoabemd" to "Kinoabend", "tomatensupoe" to "Tomatensuppe", "schreibtischlamoe" to "Schreibtischlampe",
        )
        for ((slip, meant) in slips) {
            assertTrue(list.frequency(meant) < 0, "$meant is in the list now: take another")
            assertEquals("$meant ", typed("$slip ", real))
        }
        // Words the list lacks, some with a part it lacks too.
        val right = listOf(
            "teetasse", "schneehose", "osternest", "postkasten", "wollmütze", "steinalt", "brandneu", "regenjacke", "kinoabend",
            "federpennal", "jausenbox", "schnellhefter", "frittatensuppe", "topfengolatsche", "katzenklo", "geodreieck", "netflixabo",
        )
        for (word in right) assertEquals("$word ", typed("$word ", real))
    }
}
