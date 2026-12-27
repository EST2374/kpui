package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: a thumb that misses the space bar hits nothing or the letter above
 * it. The space comes back where the two words are surely two, and is offered elsewhere.
 */
class MissedSpaceTest {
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
            "das" to 195, "ist" to 197, "ich" to 139, "bin" to 121, "auf" to 194, "geben" to 130, "Haus" to 150, "Tür" to 120,
            "gut" to 149, "noch" to 176, "wir" to 136, "Christ" to 100, "chr" to 95,
        ),
    )
    private val model = KeyboardModel().also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
    private var now = 0L

    /** Types [text]; a letter before `^` is hit at the lower edge of its key, next to the space bar. */
    private fun typed(text: String, field: FakeField = FakeField()): FakeField {
        model.start(KeyboardField(capitals = Capitals.None), field)
        for ((i, c) in text.withIndex()) {
            if (c == '^') continue
            val key = model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-${c.lowercase()}" }
            val low = text.getOrNull(i + 1) == '^'
            now += 100
            model.down(0, key, 0f, now, landing = Landing(0f, if (low) 26f else 0f, 35f, 56f))
            model.up(0)
        }
        return field
    }

    @Test
    fun aSpaceThatWasNotHitComesBackBetweenWordsThatStandAlone() {
        assertEquals("das ist ", typed("dasist ").value)
        assertEquals("ich bin gut ", typed("ichbin gut ").value)
        assertEquals("das Haus ", typed("dashaus ").value, "with the noun's capital")
        assertEquals("christ ", typed("christ ").value.lowercase(), "a word of the list is one word")
    }

    @Test
    fun wordsThatGermanWritesAsOneAreOnlyOffered() {
        assertEquals("aufgeben ", typed("aufgeben ").value)
        typed("aufgeben")
        assertTrue(model.suggestions.any { it.word == "auf geben" && !it.corrects }, "${model.suggestions}")
        assertEquals("Haustür ", typed("haustür ").value, "one word, and a noun")
    }

    @Test
    fun aLetterHitJustAboveTheBarWasTheSpace() {
        assertEquals("gut noch ", typed("gutb^noch ").value)
        assertEquals("gutbnoch ", typed("gutbnoch ").value, "in the middle of its key it was meant")
        assertEquals("gutrnoch ", typed("gutr^noch ").value, "no key above the bar")
    }

    @Test
    fun aBackspaceTakesTheSpaceBackAndTheWordIsKept() {
        val field = typed("dasist ")
        val key = model.rows.flatten().first { it.kind == KeyKind.Backspace }
        model.down(0, key, 0f, now + 100)
        model.up(0)
        assertEquals("dasist", field.value)
        assertEquals("dasist ", typed("dasist ").value, "kept once, it stays")
    }

    @Test
    fun theTwoAreLearnedAsWordsAndNotAsOne() {
        val field = typed("dasist gut ")
        assertEquals("das ist gut ", field.value)
        assertEquals(emptyList(), model.learnedWords)
        assertEquals("ist", typed("das ").let { model.suggestions.first().word }, "what followed it before")
        model.pick(Suggestion("auf geben"))
        assertEquals(emptyList(), model.learnedWords, "picked from the strip neither")
    }

    @Test
    fun withoutCorrectionsTheTwoAreOffered() {
        model.autoCorrect = false
        assertEquals("dasist ", typed("dasist ").value)
        typed("dasist")
        assertTrue(model.suggestions.any { it.word == "das ist" }, "${model.suggestions}")
    }

    /** With the real list: words it lacks are not torn apart, and no other word is made of two. */
    @Test
    fun theRealListTearsNoWordApart() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val keys = KeyNeighbours.of(KeyboardLanguage.German)
        val alone = LoneWords.of(KeyboardLanguage.German)
        fun two(typed: String) = list.split(typed, keys, alone, List(typed.length) { Landing(0f, 0f, 35f, 56f) })
        for (one in listOf("Handyakku", "Zahnarzttermin", "weiterlaufen", "Kinderwagenrad", "mitgekommen", "Neubauwohnung")) {
            assertTrue(two(one)?.sure != true, "$one: ${two(one)}")
        }
        assertNull(two("Straßenbahn"))
        for ((typed, meant) in listOf("dasist" to "das ist", "hastdu" to "hast du", "ichhabe" to "ich habe", "wennich" to "wenn ich")) {
            assertEquals(meant, two(typed)?.takeIf { it.sure }?.words)
        }
        model.wordLists = mapOf(KeyboardLanguage.German to list)
        assertEquals("derhund ", typed("derhund ").value, "not another word (it was Seehund)")
    }

    @Test
    fun aBeginningGoesOnToAWordOfAMessageBeforeItIsTwo() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val keyboard = KeyboardModel()
        keyboard.wordLists = mapOf(KeyboardLanguage.German to WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German)))
        for ((typed, meant) in listOf("zusa" to "zusammen", "wirk" to "wirklich", "eigent" to "eigentlich", "vielle" to "vielleicht", "hoff" to "hoffentlich")) {
            keyboard.start(KeyboardField(capitals = Capitals.None), FakeField())
            for (c in typed) keyboard.tap(keyboard.rows.flatten().first { it.id == "key-$c" }, 0)
            val words = keyboard.suggestions.filter { !it.typed }.map { it.word }
            assertTrue(meant in words, "$typed: $words")
            assertTrue(words.first().none { it == ' ' }, "$typed: $words")
        }
    }
}
