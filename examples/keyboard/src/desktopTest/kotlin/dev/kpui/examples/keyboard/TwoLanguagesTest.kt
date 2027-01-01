package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: English on the German letters, and the other way round. Words of the
 * other language are not taken for slips, and where it is written its words are the ones offered.
 */
class TwoLanguagesTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val german = WordList(
        listOf(
            "ich" to 200, "habe" to 180, "haben" to 185, "nicht" to 205, "gehen" to 150, "ging" to 150, "Luke" to 90, "die" to 225, "das" to 215,
            "ist" to 220, "Nacht" to 140, "gut" to 160, "Meeting" to 90, "Haus" to 160, "Handy" to 130, "Hand" to 160, "wir" to 200, "war" to 200,
        ),
    )
    private val english = WordList(
        listOf(
            "I" to 200, "have" to 200, "going" to 180, "like" to 185, "night" to 160, "the" to 222, "good" to 180, "to" to 215, "is" to 210, "was" to 205,
            "tomorrow" to 150, "happy" to 160, "hand" to 170, "handle" to 130, "don't" to 170, "did" to 180, "it" to 210,
        ),
    )
    private val settings = SettingsStore.inMemory()
    private val model = keyboard()
    private var field = FakeField()

    private fun keyboard(phone: KeyboardLanguage = KeyboardLanguage.German) = KeyboardModel(settings, background = clock, phoneLanguage = phone).also {
        it.wordLists = mapOf(KeyboardLanguage.German to german, KeyboardLanguage.English to english)
    }

    /** What becomes of [text], typed into an empty field letter by letter. */
    private fun typed(text: String, on: KeyboardModel = model, learns: Boolean = false): String {
        field = FakeField()
        on.start(KeyboardField(capitals = Capitals.None, learns = learns), field)
        for (c in text) on.tap(on.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }, 0)
        clock.advance(50)
        return field.value
    }

    @Test
    fun aWordOfTheOtherLanguageIsNoSlip() {
        assertEquals("have ", typed("have "), "not \"habe\", the v beside the b")
        assertEquals("ich habe going ", typed("ich habe going "), "one English word among German ones")
        model.bothLanguages = false
        assertEquals("habe ", typed("have "), "the English words are asked for")
    }

    @Test
    fun aSlipIsPutRightInTheLanguageThatIsWritten() {
        assertEquals("I did going the ", typed("i did going thr "))
        assertEquals("the ", typed("thr "), "also where the first word does not tell which that is")
        assertEquals("wir haben nicht ", typed("wir haben nivht "))
    }

    @Test
    fun theWordsOfferedAreThoseOfTheLanguageWritten() {
        typed("i like the han")
        assertEquals(listOf("hand", "handle"), model.suggestions.filter { !it.typed }.map { it.word }.take(2), "small, as English writes it")
        typed("das ist die han")
        assertEquals(listOf("Hand", "Handy"), model.suggestions.filter { !it.typed }.map { it.word }.take(2))
        // The English ones come after.
        typed("ich habe das tomo")
        assertEquals("tomorrow", model.suggestions.first { !it.typed }.word)
    }

    @Test
    fun oneForeignWordDoesNotTurnTheLanguage() {
        assertTrue(leaning("das ist nicht good ", german, english) < LEANS)
        assertTrue(leaning("i have good ", german, english) > LEANS)
        assertEquals(0f, leaning("", german, english))
        assertEquals(0f, leaning("Zoltan 17 ", german, english), "a word neither knows says nothing")
    }

    @Test
    fun aWordOfTheOtherLanguageIsNotLearnedAsTheUsersOwn() {
        repeat(3) { typed("tomorrow ", learns = true) }
        assertEquals(emptyList(), model.learnedWords)
        assertEquals(1, model.ownFrequencies)
    }

    @Test
    fun englishOnAnEnglishPhoneStaysAlone() {
        settings.set("keyboard.language", KeyboardLanguage.English.name)
        val english = keyboard(phone = KeyboardLanguage.English)
        assertFalse(english.bothLanguages, "who has all in English may know no German")
        assertTrue(keyboard(phone = KeyboardLanguage.German).bothLanguages)
        english.bothLanguages = true
        assertTrue(keyboard(phone = KeyboardLanguage.English).bothLanguages, "chosen, and kept")
    }

    @Test
    fun theSettingsSwitchIt() {
        val host = HeadlessWindow(390, 1700, clock = clock) { KeyboardSettingsView(model) }
        host.renderFrame()
        assertTrue(host.shows("English words too"))
        host.click("keyboard-both-languages")
        assertFalse(model.bothLanguages)
        host.renderPng()
        host.screenshot(File("build/keyboard/settings-two-languages.png"))
        host.dispose()
    }

    @Test
    fun aMessageInEnglishStaysAsItWasTyped() {
        fun list(name: String, language: KeyboardLanguage) = WordList.parse(File("../keyboard-android/src/main/assets/keyboard/$name.txt").readText()).plus(EverydayWords.of(language))
        model.wordLists = mapOf(KeyboardLanguage.German to list("de", KeyboardLanguage.German), KeyboardLanguage.English to list("en", KeyboardLanguage.English))
        val english = "we could go to the lake or watch a movie at my place let me know what works for you "
        assertEquals(english, typed(english))
        val german = "wir könnten an den see fahren oder bei mir einen film schauen "
        assertEquals("wir könnten an den See fahren oder bei mir einen Film schauen ", typed(german))
        assertEquals("ich muss noch den code pushen please ", typed("ich muss noch den code pushen please ").replace("Code", "code"))
    }
}
