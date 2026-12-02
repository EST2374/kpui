package dev.kpui.examples.desktop

import dev.kpui.DrawOp
import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.View
import dev.kpui.components.ThemeMode
import dev.kpui.components.Themes
import dev.kpui.components.themes
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.music.MusicModel
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.Page
import dev.kpui.examples.apps.music.musicThemes
import dev.kpui.examples.gallery.GalleryView
import java.io.File

/**
 * Renders the gallery and the example apps off-screen. Run it with `./gradlew :examples:desktop:screenshots` to see
 * what a change looks like without opening a window, in light and dark and at phone width.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "screenshots")

    fun shot(
        name: String,
        width: Int,
        height: Int,
        mode: ThemeMode,
        view: (ThemeMode) -> View = { GalleryView() },
        interact: (HeadlessWindow) -> Unit = {},
    ) {
        val window = HeadlessWindow(width, height, scale = 2f) { view(mode) }
        // Every shot has themes of its own: the gallery's are the window's, the apps bring
        // theirs and take the mode from `view`.
        window.window.themes = Themes(mode = mode)
        window.renderPng()
        interact(window)
        val file = File(directory, "$name.png")
        window.screenshot(file)
        window.dispose()
        println("wrote ${file.absolutePath}")
    }

    shot("gallery-light", 1100, 760, ThemeMode.Light)
    shot("gallery-dark", 1100, 760, ThemeMode.Dark)
    shot("gallery-phone", 390, 800, ThemeMode.Light)
    shot("gallery-text", 1100, 760, ThemeMode.Light) { window ->
        // The last card is below what fits: scroll the page to its end.
        window.window.scroll(550f, 400f, 0f, 2000f)
    }
    shot("gallery-selection", 1100, 760, ThemeMode.Light) { window ->
        // Text in two directions in the name field, and six steps to the right on screen from
        // its start with Shift held: through "abc ", into the Hebrew word at its left end and two
        // letters on. That selects the first six characters of the text, "abc " and the two
        // letters at the right end of the word: two highlights, with the caret between them.
        window.window.mouseDown(827f, 132f)
        window.window.mouseUp(827f, 132f)
        window.window.textInput("abc שלום def")
        window.window.keyDown(Keys.Home)
        repeat(6) { window.window.keyDown(Keys.Right, Modifiers(shift = true)) }
    }
    shot("gallery-composition", 1100, 760, ThemeMode.Light) { window ->
        // An input method composing in the name field, after text that was committed: the
        // composition underlined, with the input method's caret after its second character.
        window.window.mouseDown(827f, 132f)
        window.window.mouseUp(827f, 132f)
        window.window.textInput("東京で")
        window.window.setComposition("にほんご", cursor = 2)
    }
    shot("gallery-interaction", 1100, 760, ThemeMode.Light) { window ->
        // Tab to the first control, activate it twice, then leave the pointer over a button.
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Enter)
        window.window.keyDown(Keys.Enter)
        window.advance(300)
    }

    overlayShots(::shot)
    appShots(::shot)
}

/** Where the glyphs of [label] were drawn in the last frame, a little up and right of their baseline's start. */
private fun HeadlessWindow.pointAt(label: String): Pair<Float, Float> {
    val run = window.scene.ops.firstNotNullOf { op -> (op as? DrawOp.Glyphs)?.takeIf { it.text == label } }
    return run.x + 4f to run.y - 4f
}

private fun HeadlessWindow.clickOn(label: String) {
    val (x, y) = pointAt(label)
    window.mouseDown(x, y)
    window.mouseUp(x, y)
    renderPng()
}

/** The gallery's Overlays card, at its end: a menu, a dialog, a tooltip and a sheet, opened. */
private fun overlayShots(shot: Shot) {
    fun atEnd(window: HeadlessWindow) {
        window.window.scroll(window.width / 2f, 400f, 0f, 4000f)
        window.renderPng()
    }
    val menu: (HeadlessWindow) -> Unit = { window ->
        // Opened with the pointer, which then rests on the second entry.
        atEnd(window)
        window.clickOn("Menu")
        val (x, y) = window.pointAt("Duplicate")
        window.window.mouseMove(x, y)
        window.renderPng()
    }
    shot("gallery-menu", 1100, 760, ThemeMode.Light, { GalleryView() }, menu)
    shot("gallery-menu-dark", 1100, 760, ThemeMode.Dark, { GalleryView() }, menu)
    shot("gallery-dialog", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        atEnd(window)
        window.clickOn("Dialog")
    }
    shot("gallery-tooltip", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        atEnd(window)
        val (x, y) = window.pointAt("Hover me")
        window.window.mouseMove(x, y)
        window.renderPng()
        window.advance(600)
        window.renderPng()
    }
    val sheet: (HeadlessWindow) -> Unit = { window ->
        atEnd(window)
        window.clickOn("Sheet")
    }
    shot("gallery-sheet-phone", 390, 800, ThemeMode.Light, { GalleryView() }, sheet)
    shot("gallery-sheet-phone-dark", 390, 800, ThemeMode.Dark, { GalleryView() }, sheet)
}

private typealias Shot = (String, Int, Int, ThemeMode, (ThemeMode) -> View, (HeadlessWindow) -> Unit) -> Unit

/**
 * The chat and the music player. Their models keep their own time (`realTime = false`), so a
 * shot shows the same moment every run. Each brings its own themes, in the shot's mode.
 */
private fun appShots(shot: Shot) {
    shot("chat-light", 1200, 780, ThemeMode.Light, { ChatView(ChatModel(realTime = false), chatThemes(it)) }) {}
    shot("chat-dark", 1200, 780, ThemeMode.Dark, { ChatView(ChatModel(realTime = false), chatThemes(it)) }) {}
    val sent = ChatModel(realTime = false)
    shot("chat-typing", 1200, 780, ThemeMode.Light, { ChatView(sent, chatThemes(it)) }) { window ->
        // Into the composer at the bottom of the conversation, a message, Enter, and a second
        // and a half: the other side has read it and is typing.
        window.window.mouseDown(800f, 752f)
        window.window.mouseUp(800f, 752f)
        window.window.textInput("Is that the one by the lake?")
        window.window.keyDown(Keys.Enter)
        sent.advance(1_500)
        window.renderPng()
    }
    shot("chat-phone", 390, 800, ThemeMode.Light, { ChatView(ChatModel(realTime = false), chatThemes(it)) }) {}
    val phone = ChatModel(realTime = false).apply { select(1) }
    shot("chat-phone-open", 390, 800, ThemeMode.Dark, { ChatView(phone, chatThemes(it)) }) {}

    shot("music-dark", 1280, 800, ThemeMode.Dark, { MusicView(playingModel(), musicThemes(it)) }) {}
    val list = playingModel().apply { open(Page.OfPlaylist(1)) }
    shot("music-playlist", 1280, 800, ThemeMode.Dark, { MusicView(list, musicThemes(it)) }) {}
    val light = playingModel().apply { open(Page.OfPlaylist(3)) }
    shot("music-light", 1280, 800, ThemeMode.Light, { MusicView(light, musicThemes(it)) }) {}
    shot("music-phone", 390, 800, ThemeMode.Dark, { MusicView(playingModel(), musicThemes(it)) }) {}
    val phoneList = playingModel().apply { open(Page.OfPlaylist(1)) }
    shot("music-phone-playlist", 390, 800, ThemeMode.Dark, { MusicView(phoneList, musicThemes(it)) }) {}
}

/** A player 1:23 into the second song of the first playlist. */
private fun playingModel() = MusicModel(realTime = false).apply {
    play(1, 1)
    advance(83_000)
}
