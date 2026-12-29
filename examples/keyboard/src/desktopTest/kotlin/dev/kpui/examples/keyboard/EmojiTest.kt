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

/** W10 of APPS-ROADMAP.md: the keyboard's emoji, by part, by name, used last and in skin tones. */
class EmojiTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val grin = "\uD83D\uDE00"
    private val joy = "\uD83D\uDE02"
    private val thumb = "\uD83D\uDC4D"
    private val pizza = "\uD83C\uDF55"
    private val point = "\u261D\uFE0F"
    private val austria = "\uD83C\uDDE6\uD83C\uDDF9"

    // As keyboard_emoji.py writes them.
    private val list = EmojiList.parse(
        listOf(
            "0\t0\t$grin\tgrinning face|cheerful happy smile\tgrinsendes Gesicht|froh lachen",
            "0\t0\t$joy\tface with tears of joy|laugh lol\tGesicht mit Freudentränen|lachen Tränen",
            "1\t1\t$thumb\tthumbs up|good like yes\tDaumen hoch|gut super",
            "1\t1\t$point\tindex pointing up|finger hand\tnach oben weisender Zeigefinger|Finger Hand",
            "4\t0\t$pizza\tpizza|cheese slice\tPizza|Käse Pizzastück",
            "9\t0\t$austria\tflag: Austria|AT flag\tFlagge: Österreich|AT Flagge",
            "2\t0\t\uD83C\uDFFB\tlight skin tone|skin\thelle Hautfarbe|Haut",
            "broken line",
        ).joinToString("\n"),
    )

    private var pointerTime = 0L

    private fun KeyboardModel.tapKey(id: String) {
        pointerTime += 400
        down(0, rows.flatten().first { it.id == id }, 0f, pointerTime)
        up(0)
    }

    private fun KeyboardModel.typeKeys(text: String) {
        for (c in text) tapKey(if (c == ' ') "key-space" else "key-$c")
    }

    private fun emoji(text: String): Emoji = assertNotNull(list.find(text))

    @Test
    fun theListHasItsPartsAndFindsByNameInBothLanguages() {
        assertEquals(6, list.all.size, "a part that is no emoji's and a broken line are left out")
        assertEquals(listOf(grin, joy), list.of(EmojiGroup.Smileys).map { it.text })
        assertEquals(listOf(austria), list.of(EmojiGroup.Flags).map { it.text })
        assertTrue(list.of(EmojiGroup.Recent).isEmpty())
        assertEquals(listOf(pizza), list.search("piz", 8).map { it.text })
        assertEquals(listOf(grin, joy), list.search("lach", 8).map { it.text }, "a search word in German")
        assertEquals(listOf(joy), list.search("tears joy", 8).map { it.text }, "every word typed must be found")
        assertEquals(listOf(thumb), list.search("Daumen", 8).map { it.text }, "in any case")
        assertEquals(listOf(austria), list.search("österreich", 8).map { it.text })
        assertEquals(listOf(point), list.search("hand", 8).map { it.text })
        assertEquals(listOf(thumb, point), list.search("up", 8).map { it.text }, "called so comes before found so")
        assertTrue(list.search("xyz", 8).isEmpty() && list.search("  ", 8).isEmpty())
        assertEquals("Daumen hoch", emoji(thumb).name(KeyboardLanguage.German))
        assertEquals("thumbs up", emoji(thumb).name(KeyboardLanguage.English))
        assertEquals("$thumb\uD83C\uDFFD", emoji(thumb).toned(3))
        assertEquals("\u261D\uD83C\uDFFF", emoji(point).toned(5), "the tone takes the place of the sign for the coloured form")
        assertEquals(grin, emoji(grin).toned(3), "a face has none")
        assertEquals(listOf(grin, pizza), list.only { it == grin || it == pizza }.all.map { it.text }, "what the phone cannot draw is left out")
    }

    @Test
    fun anEmojiIsWrittenIntoTheFieldAndKeptAsUsedLast() {
        val settings = SettingsStore.inMemory()
        val model = KeyboardModel(settings)
        model.emoji = list
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.typeKeys("gut")
        model.tapKey("key-layer-emoji")
        assertEquals(Layer.Emoji, model.layer)
        assertEquals(EmojiGroup.Smileys, model.emojiGroup, "nothing used yet")
        assertEquals(listOf(grin, joy), model.emojiShown.map { it.text })
        model.typeEmoji(emoji(joy))
        assertEquals("gut$joy", field.value)
        assertEquals("", model.composing, "the word before it is kept as it is")
        model.showEmoji(EmojiGroup.People)
        model.typeEmoji(emoji(thumb))
        model.typeEmoji(emoji(joy))
        model.showEmoji(EmojiGroup.Recent)
        assertEquals(listOf(joy, thumb), model.emojiShown.map { it.text }, "the newest first, each once")
        assertEquals(listOf(joy, thumb), settings.lines("keyboard.emoji.recent"), "kept on the phone")
        model.tapKey("key-space")
        model.tapKey("key-backspace")
        model.tapKey("key-backspace")
        assertEquals("gut$joy$thumb", field.value, "the emoji's row has a space and a backspace, which takes an emoji whole")
        model.tapKey("key-layer-letters")
        assertEquals(Layer.Letters, model.layer)
        model.tapKey("key-layer-emoji")
        assertEquals(EmojiGroup.Recent, model.emojiGroup, "those used last come up first from then on")
        model.typeEmoji(emoji(thumb))
        assertEquals(listOf(joy, thumb), model.emojiShown.map { it.text }, "one written from among them keeps its place under the finger")
        model.tapKey("key-backspace")

        model.start(KeyboardField(capitals = Capitals.None, learns = false), field)
        model.typeEmoji(emoji(pizza))
        assertTrue(field.value.endsWith(pizza))
        assertEquals(listOf(joy, thumb), settings.lines("keyboard.emoji.recent"), "a field that asks for privacy leaves no trace")
        assertEquals(listOf(joy, thumb), KeyboardModel(settings).also { it.emoji = list; it.showEmoji(EmojiGroup.Recent) }.emojiShown.map { it.text })
        model.forgetAll()
        assertTrue(settings.lines("keyboard.emoji.recent").isEmpty() && model.recentEmojiCount == 0)
    }

    @Test
    fun onlyAFieldOfTextHasTheEmojiKey() {
        val model = KeyboardModel()
        model.start(KeyboardField(), FakeField())
        assertTrue(model.rows.last().any { it.id == "key-layer-emoji" })
        for (kind in listOf(FieldKind.Email, FieldKind.Url, FieldKind.Password, FieldKind.Code, FieldKind.Number, FieldKind.Phone)) {
            model.start(KeyboardField(kind = kind), FakeField())
            assertTrue(model.rows.flatten().none { it.id == "key-layer-emoji" }, "$kind")
        }
    }

    @Test
    fun theLettersSearchForAnEmojiAndWriteNothingIntoTheField() {
        val model = KeyboardModel()
        model.emoji = list
        val field = FakeField()
        model.start(KeyboardField(), field)
        model.typeKeys("ok ")
        model.tapKey("key-layer-emoji")
        model.typeEmoji(emoji(thumb))
        model.tapKey("key-emojisearch")
        assertEquals(Layer.Letters, model.layer, "the letters come up")
        assertEquals("", model.emojiQuery)
        assertEquals(ShiftState.Off, model.shift, "names are searched in small letters")
        assertEquals(listOf(thumb), model.emojiFound.map { it.text }, "those used last while nothing is typed")
        model.typeKeys("piz")
        assertEquals("piz", model.emojiQuery)
        assertEquals(listOf(pizza), model.emojiFound.map { it.text })
        assertEquals("Ok $thumb", field.value, "nothing of it reaches the field")
        assertTrue(model.suggestions.isEmpty())
        model.typeEmoji(model.emojiFound.first())
        assertEquals("Ok $thumb$pizza", field.value)
        assertEquals("piz", model.emojiQuery, "the search stays for another")
        model.tapKey("key-backspace")
        assertEquals("pi", model.emojiQuery)
        // A long press's alternate goes into the search too.
        model.down(0, model.rows.flatten().first { it.id == "key-o" }, 0f, 0)
        clock.advance(400)
        model.up(0)
        assertEquals("piö", model.emojiQuery)
        repeat(3) { model.tapKey("key-backspace") }
        assertEquals("", model.emojiQuery)
        model.tapKey("key-backspace")
        assertNull(model.emojiQuery, "a backspace with nothing left ends the search")
        assertEquals(Layer.Emoji, model.layer, "and the emoji are back")
        assertEquals("Ok $thumb$pizza", field.value)

        model.tapKey("key-emojisearch")
        model.typeKeys("lachen")
        // Held, the backspace empties the search and stops there: the field keeps its text.
        model.down(0, model.rows.flatten().first { it.id == "key-backspace" }, 0f, 0)
        clock.advance(5_000)
        model.up(0)
        assertEquals("", model.emojiQuery)
        assertEquals("Ok $thumb$pizza", field.value)
        model.typeKeys("la")
        model.tapKey("key-action")
        assertNull(model.emojiQuery, "the action key ends it as well")
        assertEquals(Layer.Emoji, model.layer)
        assertTrue(field.actions.isEmpty(), "and does nothing in the field")
        model.tapKey("key-emojisearch")
        model.start(KeyboardField(), field)
        assertNull(model.emojiQuery, "another field starts with its letters")
    }

    @Test
    fun theEmojiInTheWindowAreAsTallAsTheLettersAndATapWritesOne() {
        val model = KeyboardModel()
        model.emoji = list
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val letters = host.window.contentHeight(390f)
        val key = host.boundsOf("key-layer-emoji")
        host.window.touchDown(0, key.x + key.width / 2, key.y + key.height / 2, 0)
        host.window.touchUp(0, key.x + key.width / 2, key.y + key.height / 2, 30)
        host.renderFrame()
        assertEquals(Layer.Emoji, model.layer)
        assertEquals(letters, host.window.contentHeight(390f), "the keyboard does not jump")
        assertEquals(56f, assertNotNull(host.window.inputMethodArea()).y)
        host.click("emoji-$joy")
        assertEquals(joy, field.value)
        host.click("emoji-tab-food")
        host.renderFrame()
        assertEquals(EmojiGroup.Food, model.emojiGroup)
        host.click("emoji-$pizza")
        assertEquals("$joy$pizza", field.value)
        host.click("emoji-tab-recent")
        host.renderFrame()
        assertEquals(listOf(pizza, joy), host.find { it.text == pizza || it.text == joy }.map { it.text })
        // The row of keys below the emoji takes fingers as the letters' keys do.
        val back = host.boundsOf("key-backspace")
        host.window.touchDown(0, back.x + back.width / 2, back.y + back.height / 2, 100)
        host.window.touchUp(0, back.x + back.width / 2, back.y + back.height / 2, 130)
        assertEquals(joy, field.value)

        host.click("key-emojisearch")
        host.renderFrame()
        assertTrue(host.shows("Search emoji"))
        for (c in "piz") host.click("key-$c")
        host.renderFrame()
        assertTrue(host.find { it.text == "piz" }.isNotEmpty(), "what was typed shows in the row above the keys")
        host.click("found-$pizza")
        assertEquals("$joy$pizza", field.value)
        host.click("emoji-search-close")
        host.renderFrame()
        assertEquals(Layer.Emoji, model.layer)
        host.dispose()
    }

    /** Held sideways, the camera is at one side of the keys: no tone lies under it. */
    @Test
    fun theSkinTonesKeepClearOfTheSides() {
        val safe = SystemAppearance.safeArea
        SystemAppearance.safeArea = Edges(top = 0f, right = 48f, bottom = 0f, left = 30f)
        val model = KeyboardModel(SettingsStore.inMemory())
        model.emoji = list
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        model.tapKey("key-layer-emoji")
        model.showEmoji(EmojiGroup.People)
        val host = HeadlessWindow(780, 360, clock = clock) { KeyboardView(model) }
        try {
            host.renderFrame()
            host.drag("emoji-$thumb", 0f, 0f, millis = 0, holdMillis = 700)
            host.renderFrame()
            val first = host.boundsOf("emoji-tone-0")
            assertTrue(first.x >= 30f, "$first beside the camera")
        } finally {
            host.dispose()
            SystemAppearance.safeArea = safe
        }
    }

    @Test
    fun aLongPressOffersTheSkinTonesAndTheOneChosenIsKept() {
        val settings = SettingsStore.inMemory()
        val model = KeyboardModel(settings)
        model.emoji = list
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.tapKey("key-layer-emoji")
        model.showEmoji(EmojiGroup.People)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        host.drag("emoji-$thumb", 0f, 0f, millis = 0, holdMillis = 700)
        host.renderFrame()
        val tones = assertNotNull(model.emojiTones, "held, the thumb offers its tones")
        assertEquals(6, tones.choices.size)
        assertEquals("", field.value, "and writes nothing yet")
        val first = host.boundsOf("emoji-tone-0")
        val last = host.boundsOf("emoji-tone-5")
        assertTrue(first.y >= 56f && first.x >= 0f && last.x + last.width <= 390f, "within the keys: $first to $last")
        host.click("emoji-tone-3")
        host.renderFrame()
        val brown = "$thumb\uD83C\uDFFD"
        assertEquals(brown, field.value)
        assertNull(model.emojiTones)
        assertTrue(host.find { it.text == brown }.isNotEmpty(), "the grid shows it so from then on")
        host.click("emoji-$thumb")
        assertEquals(brown + brown, field.value, "and a tap writes it so")
        assertEquals(listOf("$thumb\t3"), settings.lines("keyboard.emoji.tones"), "kept on the phone")

        host.drag("emoji-$thumb", 0f, 0f, millis = 0, holdMillis = 700)
        host.renderFrame()
        assertNotNull(model.emojiTones)
        host.click("emoji-tones-away")
        host.renderFrame()
        assertNull(model.emojiTones, "a tap elsewhere puts them away")
        assertEquals(brown + brown, field.value)
        host.drag("emoji-$thumb", 0f, 0f, millis = 0, holdMillis = 700)
        host.click("emoji-tone-0")
        assertEquals(brown + brown + thumb, field.value, "the first is the emoji without a tone")
        assertTrue(settings.lines("keyboard.emoji.tones").isEmpty())
        host.dispose()
    }

    /** A drag over the emoji scrolls them and writes none; only the rows in view are built. */
    @Test
    fun theGridScrollsUnderAFingerAndBuildsOnlyWhatShows() {
        val file = File("../keyboard-android/src/main/assets/keyboard/emoji.txt")
        if (!file.exists()) return
        val model = KeyboardModel()
        model.emoji = EmojiList.parse(file.readText())
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.tapKey("key-layer-emoji")
        model.showEmoji(EmojiGroup.People)
        val people = model.emojiShown
        assertTrue(people.size > 300)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val wave = "\uD83D\uDC4B"
        // An emoji of the fifth row, which stays in view.
        val fifth = people[4 * 8].text
        val before = host.boundsOf("emoji-$fifth")
        val built = host.find { found -> people.any { it.text == found.text } }.size
        assertTrue(built in 40..90, "the rows in view and a few around them, not all ${people.size}: $built")
        host.drag("emoji-$wave", 0f, -150f)
        host.renderFrame()
        assertEquals("", field.value, "a drag writes nothing")
        assertTrue(host.boundsOf("emoji-$fifth").y < before.y - 100f, "the grid moved with the finger")
        val shown = host.find { found -> people.any { it.text == found.text } }
        host.click(shown[shown.size / 2])
        assertEquals(1, Graphemes.count(field.value), "a tap after it writes the emoji under it: ${field.value}")
        // Another part starts at its top.
        host.click("emoji-tab-food")
        host.renderFrame()
        assertTrue(host.find { it.text == model.emojiShown.first().text }.isNotEmpty())
        host.dispose()
    }

    /** The real list, when `keyboard_emoji.py` made it: every part filled, the tones right, found by name. */
    @Test
    fun theRealListIsWholeAndASearchFindsWhatPeopleLookFor() {
        val file = File("../keyboard-android/src/main/assets/keyboard/emoji.txt")
        if (!file.exists()) return
        val started = System.nanoTime()
        val real = EmojiList.parse(file.readText())
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(real.all.size >= 1800, "${real.all.size} emoji")
        assertTrue(millis < 1_000, "parsed in $millis ms")
        for (group in EmojiGroup.entries) if (group != EmojiGroup.Recent) assertTrue(real.of(group).size >= 50, "$group")
        assertEquals(grin, real.of(EmojiGroup.Smileys).first().text)
        assertEquals(pizza, real.search("pizza", 4).first().text)
        assertEquals(thumb, real.search("daumen hoch", 4).first().text)
        assertEquals("\u2764\uFE0F", real.search("rotes herz", 4).first().text)
        assertEquals(austria, real.search("österreich", 4).first().text)
        assertTrue(real.search("herz", 4).all { it.name(KeyboardLanguage.German).startsWith("Herz") }, "a name that starts so comes first")
        assertTrue(real.search("lach", 48).any { it.text == joy })
        assertTrue(real.search("katze", 48).size >= 5)
        val toned = real.all.filter { it.tones }
        assertTrue(toned.size >= 300 && toned.all { it.group == EmojiGroup.People || it.group == EmojiGroup.Activities }, "${toned.size} with tones")
        // Every emoji, and each in every tone, is one character to a reader: a backspace takes it whole.
        for (emoji in real.all) for (tone in 0..5) {
            val text = emoji.toned(tone)
            assertEquals(0, Graphemes.backspace(text, text.length), "$text is one character")
        }
        val searched = System.nanoTime()
        repeat(100) { real.search("gesicht mit", 48) }
        assertTrue((System.nanoTime() - searched) / 100_000_000 < 20, "a search takes no frame")
    }
}
