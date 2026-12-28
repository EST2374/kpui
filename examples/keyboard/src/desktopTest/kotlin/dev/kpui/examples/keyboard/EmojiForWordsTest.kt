package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: a word that stands for a picture is offered it above the keys. */
class EmojiForWordsTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val slice = "\uD83C\uDF55"
    private val bee = "\uD83D\uDC1D"
    private val thumb = "\uD83D\uDC4D"
    private var loaded = 0
    private val settings = SettingsStore.inMemory()

    private val model = KeyboardModel(settings, background = clock, loadEmoji = {
        loaded++
        EmojiList.parse("4\t0\t$slice\tpizza\tPizza\n3\t0\t$bee\thoneybee\tBiene\n1\t1\t$thumb\tthumbs up\tDaumen hoch")
    }).also {
        it.wordLists = mapOf(
            KeyboardLanguage.German to WordList(listOf("Pizza" to 150, "Pizzeria" to 120, "super" to 170, "und" to 220, "Haus" to 160)),
            KeyboardLanguage.English to WordList(listOf("bee" to 100, "been" to 200, "beer" to 150, "beef" to 120)),
        )
    }
    private var field = FakeField()

    /** An empty field of [kind]. */
    private fun start(kind: KeyboardField = KeyboardField(capitals = Capitals.None)) {
        field = FakeField()
        model.start(kind, field)
    }

    private fun type(text: String) {
        for (c in text) model.tap(model.rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }, 0)
        clock.advance(50)
    }

    @Test
    fun aTapWritesItAfterTheWord() {
        start()
        type("pizz")
        assertNull(model.emojiOffered)
        assertEquals(0, loaded, "the list is not loaded before a word needs it")
        type("a")
        assertEquals(slice, model.emojiOffered?.text)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        host.screenshot(File("build/keyboard", "emoji-for-word.png"))
        val shown = host.find { it.key == "suggestion-emoji" }.single().bounds
        assertTrue(shown.x > 250f, "in the last place: $shown")
        host.click("suggestion-emoji")
        assertEquals("Pizza $slice", field.value, "the word ends as with a space, its capital with it")
        clock.advance(50)
        assertNull(model.emojiOffered, "written once")
        assertEquals(1, loaded)
        host.dispose()
    }

    @Test
    fun aMistypedWordIsPutRightAndTheEmojiGoesAsOneCharacter() {
        start()
        type("pizzs")
        assertEquals(slice, model.emojiOffered?.text)
        model.pickEmoji(assertNotNull(model.emojiOffered))
        assertEquals("Pizza $slice", field.value)
        model.tap(model.rows.flatten().first { it.id == "key-backspace" }, 0)
        clock.advance(50)
        assertEquals("Pizza ", field.value)
        assertEquals(slice, model.emojiOffered?.text, "offered again behind the word")
    }

    @Test
    fun afterTheSpaceItIsStillThereAndGoesWithTheNextWord() {
        start()
        type("pizza ")
        assertEquals(slice, model.emojiOffered?.text)
        type("u")
        assertNull(model.emojiOffered)
        type("nd ")
        assertNull(model.emojiOffered)
    }

    @Test
    fun aShortWordKeepsItsWordsUntilTheSpace() {
        model.language = KeyboardLanguage.English
        start()
        type("bee")
        assertNull(model.emojiOffered, "been and beer are likelier")
        type(" ")
        assertEquals(bee, model.emojiOffered?.text)
        model.pickEmoji(assertNotNull(model.emojiOffered))
        assertEquals("bee $bee", field.value)
    }

    @Test
    fun itComesInTheSkinToneChosen() {
        start()
        model.emoji = EmojiList.parse("1\t1\t$thumb\tthumbs up\tDaumen hoch")
        model.typeEmoji(assertNotNull(model.emoji?.find(thumb)), tone = 3)
        start()
        type("super")
        model.pickEmoji(assertNotNull(model.emojiOffered))
        assertEquals("super $thumb\uD83C\uDFFD", field.value)
    }

    @Test
    fun turnedOffOrWhereNoWordsAreOfferedThereIsNone() {
        start(KeyboardField(FieldKind.Email, capitals = Capitals.None))
        type("pizza")
        assertNull(model.emojiOffered)
        start()
        model.offersEmoji = false
        type("pizza ")
        assertNull(model.emojiOffered)
        assertEquals(0, loaded)
        model.offersEmoji = true
        clock.advance(50)
        assertEquals(slice, model.emojiOffered?.text, "turned on it is there at once")
        assertTrue(KeyboardModel(settings).offersEmoji)
    }

    /** A slip in the table would leave a word without its emoji and nobody would see why. */
    @Test
    fun everyEmojiOfTheTableIsInTheRealList() {
        val file = File("../keyboard-android/src/main/assets/keyboard/emoji.txt")
        if (!file.exists()) return
        val real = EmojiList.parse(file.readText())
        for (language in KeyboardLanguage.entries) {
            val all = EmojiWords.all(language)
            assertTrue(all.size > 250, "${all.size} words in $language")
            for ((word, emoji) in all) {
                assertNotNull(real.find(emoji), "$word: $emoji")
                assertEquals(word.lowercase(), word)
                assertTrue(word.all { it.isLetter() }, "\"$word\" is never a word before a space")
            }
        }
        assertEquals("\u2764\uFE0F", EmojiWords.of("Liebe", KeyboardLanguage.German))
        assertNull(EmojiWords.of("Liebe", KeyboardLanguage.English))
    }
}
