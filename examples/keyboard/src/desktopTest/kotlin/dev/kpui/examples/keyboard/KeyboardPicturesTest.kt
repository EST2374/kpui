package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The keyboard and its settings as pictures in `build/keyboard/`, to look at after a change to
 * the keys: the gallery's screenshots do not show the keyboard, which is an app of its own.
 */
class KeyboardPicturesTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher
    private val out = File("build/keyboard")

    init {
        // The models wait on this clock: the words offered come a moment after their key.
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private fun words(): Map<KeyboardLanguage, WordList> {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return emptyMap()
        return mapOf(KeyboardLanguage.German to WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German)))
    }

    private fun picture(name: String, height: Int, mode: ThemeMode, width: Int = 390, before: (HeadlessWindow) -> Unit = {}, view: (Themes) -> View) {
        val host = HeadlessWindow(width, height, scale = 2f, background = if (mode == ThemeMode.Dark) rgb(0x2A2A2A) else rgb(0xDADADA), clock = clock) {
            view(keyboardThemes(mode))
        }
        // The words for what was typed are worked out by now.
        host.advance(50)
        host.renderFrame()
        before(host)
        host.screenshot(File(out, "$name.png"))
        host.dispose()
        assertTrue(File(out, "$name.png").length() > 0)
    }

    @Test
    fun wordsInASearch() {
        val model = KeyboardModel(background = clock)
        model.wordLists = words()
        model.start(KeyboardField(action = ActionKey.Search, capitals = Capitals.None, words = FieldWords.Offered), FakeField())
        for (c in "wettrr") model.tap(model.rows.flatten().first { it.id == "key-$c" }, 0)
        picture("keys-search", 388, ThemeMode.Light) { KeyboardView(model, it) }
    }

    @Test
    fun theKeysAndTheSettings() {
        val field = FakeField()
        val model = KeyboardModel(background = clock)
        model.wordLists = words()
        model.start(KeyboardField(capitals = Capitals.None), field)
        for (c in "haus") model.tap(model.rows.flatten().first { it.id == "key-$c" }, 0)
        picture("keys-light", 388, ThemeMode.Light) { KeyboardView(model, it) }
        picture("keys-dark", 388, ThemeMode.Dark) { KeyboardView(model, it) }
        model.numberRow = false
        picture("keys-without-digits", 332, ThemeMode.Light) { KeyboardView(model, it) }
        model.numberRow = true
        model.tap(model.rows.flatten().first { it.id == "key-layer-symbols" }, 0)
        picture("keys-symbols", 388, ThemeMode.Light) { KeyboardView(model, it) }
        model.tap(model.rows.flatten().first { it.id == "key-layer-moresymbols" }, 0)
        picture("keys-more-symbols", 388, ThemeMode.Light) { KeyboardView(model, it) }
        model.tap(model.rows.flatten().first { it.id == "key-layer-letters" }, 0)
        // Two thumbs down: a letter with its preview, and the action key, which darkens too.
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            picture("pressed-${mode.name.lowercase()}", 388, mode, before = { host ->
                val letter = host.boundsOf("key-g")
                val action = host.boundsOf("key-action")
                host.window.touchDown(0, letter.x + letter.width / 2, letter.y + letter.height / 2, 0)
                host.window.touchDown(1, action.x + action.width / 2, action.y + action.height / 2, 10)
                host.advance(50)
                host.renderFrame()
            }) { KeyboardView(model, it) }
            model.cancel(0)
            model.cancel(1)
            model.tap(model.rows.flatten().first { it.id == "key-backspace" }, 0)
        }
        // The backspace's finger is on its way to the left and takes words.
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            picture("wipe-${mode.name.lowercase()}", 388, mode, before = { host ->
                val key = host.boundsOf("key-backspace").center
                host.window.touchDown(0, key.x, key.y, 0)
                host.window.touchMove(0, key.x - 40f, key.y, 20)
                host.renderFrame()
            }) { KeyboardView(model, it) }
            model.cancel(0)
        }
        // The space bar moves the caret: the other keys step back.
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            var bar = Rect(0f, 0f, 0f, 0f)
            picture("caret-${mode.name.lowercase()}", 388, mode, before = { host ->
                bar = host.boundsOf("key-space")
                host.window.touchDown(0, bar.x + bar.width / 2, bar.y + bar.height / 2, 0)
                host.window.touchMove(0, bar.x + bar.width / 2 + 40f, bar.y + bar.height / 2, 20)
                host.renderFrame()
            }) { KeyboardView(model, it) }
            model.cancel(0)
        }
        // A finger on its way over the letters, and the word it drew.
        if (model.wordLists.isNotEmpty()) for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            model.start(KeyboardField(capitals = Capitals.None), FakeField())
            fun draw(host: HeadlessWindow, word: String) {
                var at = host.boundsOf("key-${word[0]}")
                host.window.touchDown(0, at.x + at.width / 2, at.y + at.height / 2, 0)
                for (c in word.drop(1)) {
                    val to = host.boundsOf("key-$c")
                    for (step in 1..12) host.window.touchMove(0, at.x + at.width / 2 + (to.x - at.x) * step / 12f, at.y + at.height / 2 + (to.y - at.y) * step / 12f, 8)
                    at = to
                }
                // The words it would write show in the strip.
                host.advance(100)
                host.renderFrame()
            }
            picture("swipe-${mode.name.lowercase()}", 388, mode, before = { draw(it, "freude") }) { KeyboardView(model, it) }
            model.up(0)
            picture("swiped-${mode.name.lowercase()}", 388, mode) { KeyboardView(model, it) }
        }
        for (action in ActionKey.entries) {
            model.start(KeyboardField(action = action, capitals = Capitals.None), FakeField())
            picture("action-${action.name.lowercase()}", 388, if (action.ordinal % 2 == 0) ThemeMode.Light else ThemeMode.Dark) { KeyboardView(model, it) }
        }
        picture("settings-light", 900, ThemeMode.Light) { KeyboardSettingsView(model, it) }
        picture("settings-dark", 900, ThemeMode.Dark) { KeyboardSettingsView(model, it) }
    }

    @Test
    fun theLooks() {
        val model = KeyboardModel()
        model.wordLists = words()
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        for (c in "haus") model.tap(model.rows.flatten().first { it.id == "key-$c" }, 0)
        for ((shape, color) in listOf(KeyShape.Leaf to "Red", KeyShape.Pill to "Blue", KeyShape.Square to "Yellow", KeyShape.Material to "Purple")) {
            model.look.choose(shape)
            model.look.choose(KeyColor.named.first { it.first == color }.second)
            for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
                picture("look-${shape.name.lowercase()}-${mode.name.lowercase()}", 388, mode) { KeyboardView(model, keyboardThemes(mode, model.look)) }
            }
        }
        picture("settings-look", 1100, ThemeMode.Light) { KeyboardSettingsView(model, keyboardThemes(ThemeMode.Light, model.look)) }
    }

    @Test
    fun theSlipsInTheSettings() {
        val model = KeyboardModel()
        model.wordLists = words()
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        val middle = Landing(4f, 6f, 35f, 56f)
        // Typed, taken back and typed right, the first of them twice.
        for (word in listOf("gbt<<ut ", "gbt<<ut ", "vlt<<ielleicht ", "nchit<<<<icht ", "morgen ", "zusammen ", "haus ", "kommen ")) for (c in word) {
            val id = if (c == ' ') "key-space" else if (c == '<') "key-backspace" else "key-$c"
            model.down(0, model.rows.flatten().first { it.id == id }, 0f, 0, landing = middle)
            model.up(0)
            clock.advance(100)
        }
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            picture("settings-slips-${mode.name.lowercase()}", 900, mode, before = { it.drag("keyboard-settings", 0f, -2000f) }) { KeyboardSettingsView(model, it) }
        }
    }

    @Test
    fun theEmoji() {
        val file = File("../keyboard-android/src/main/assets/keyboard/emoji.txt")
        if (!file.exists()) return
        val model = KeyboardModel()
        model.emoji = EmojiList.parse(file.readText())
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        fun tap(id: String) = model.tap(model.rows.flatten().first { it.id == id }, 0)
        tap("key-layer-emoji")
        picture("emoji-light", 388, ThemeMode.Light) { KeyboardView(model, it) }
        picture("emoji-dark", 388, ThemeMode.Dark) { KeyboardView(model, it) }
        model.showEmoji(EmojiGroup.People)
        val thumb = "\uD83D\uDC4D"
        picture("emoji-tones", 388, ThemeMode.Light, before = { it.drag("emoji-$thumb", 0f, 0f, millis = 0, holdMillis = 700) }) {
            KeyboardView(model, it)
        }
        model.dismissTones()
        model.showEmoji(EmojiGroup.Flags)
        picture("emoji-flags", 388, ThemeMode.Light, before = { it.drag("emoji-flags", 0f, -600f) }) { KeyboardView(model, it) }
        for (text in listOf("\uD83D\uDE02", thumb, "\u2764\uFE0F")) model.emoji?.find(text)?.let { model.typeEmoji(it) }
        tap("key-layer-letters")
        tap("key-layer-emoji")
        picture("emoji-recent", 388, ThemeMode.Light) { KeyboardView(model, it) }
        tap("key-emojisearch")
        for (c in "herz") tap("key-$c")
        picture("emoji-search", 388, ThemeMode.Light) { KeyboardView(model, it) }
        picture("emoji-search-dark", 388, ThemeMode.Dark) { KeyboardView(model, it) }
    }

    @Test
    fun heldSideways() {
        val model = KeyboardModel()
        model.wordLists = words()
        model.screen(780f, 360f)
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        fun tap(id: String) = model.tap(model.rows.flatten().first { it.id == id }, 0)
        for (c in "haus") tap("key-$c")
        // As tall as the phone's screen: what is above the keys is the app's.
        picture("sideways-light", 360, ThemeMode.Light, width = 780) { KeyboardView(model, it) }
        picture("sideways-dark", 360, ThemeMode.Dark, width = 780) { KeyboardView(model, it) }
        tap("key-layer-symbols")
        picture("sideways-symbols", 360, ThemeMode.Light, width = 780) { KeyboardView(model, it) }
        model.start(KeyboardField(FieldKind.Code, capitals = Capitals.None), FakeField())
        picture("sideways-code", 360, ThemeMode.Light, width = 780) { KeyboardView(model, it) }
        val emoji = File("../keyboard-android/src/main/assets/keyboard/emoji.txt")
        if (!emoji.exists()) return
        model.emoji = EmojiList.parse(emoji.readText())
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        tap("key-layer-emoji")
        picture("sideways-emoji", 360, ThemeMode.Light, width = 780) { KeyboardView(model, it) }
    }
}
