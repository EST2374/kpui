package dev.kpui.examples.desktop

import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.gallery.GalleryView
import java.io.File

/**
 * Renders the gallery off-screen. Run it with `./gradlew :examples:desktop:screenshots` to see
 * what a change looks like without opening a window, in light and dark and at phone width.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "screenshots")

    fun shot(name: String, width: Int, height: Int, mode: ThemeMode, interact: (HeadlessWindow) -> Unit = {}) {
        ThemeManager.mode = mode
        val window = HeadlessWindow(width, height, scale = 2f) { GalleryView() }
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
        // Text in two directions in the name field, selected from inside the Latin into the
        // Hebrew: the highlight is two boxes, "c " and the first Hebrew letter at the right end.
        window.window.mouseDown(827f, 132f)
        window.window.mouseUp(827f, 132f)
        window.window.textInput("abc שלום def")
        window.window.keyDown(Keys.Home)
        repeat(6) { window.window.keyDown(Keys.Right, Modifiers(shift = true)) }
    }
    shot("gallery-interaction", 1100, 760, ThemeMode.Light) { window ->
        // Tab to the first control, activate it twice, then leave the pointer over a button.
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Enter)
        window.window.keyDown(Keys.Enter)
        window.advance(300)
    }
}
