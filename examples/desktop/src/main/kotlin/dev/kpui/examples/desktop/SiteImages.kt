package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.gallery.SiteDemos
import java.io.File

/**
 * What to press in a demo for a second picture, `<name>-open`, of what it is about: a dialog and
 * a command palette are closed until somebody asks for them, and a card of the components'
 * overview that shows one lone button says nothing. The first picture stays as the demo starts,
 * since a page shows it in the canvas's place until kpui draws there.
 */
private val opened = mapOf("dialogs" to "Open a dialog", "command-palette" to "Open the palette")

/**
 * Renders every demo of the project's site, light and dark, at the size its canvas has on a
 * page (640 × 320, at twice the resolution). Run it with `./gradlew :examples:desktop:siteImages`
 * after changing a demo, and commit the pictures with it.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "site/components/images")
    directory.mkdirs()
    for ((name, create) in SiteDemos.all) {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val window = HeadlessWindow(640, 320, scale = 2f, clock = VirtualClock()) { create() }
            window.window.themes = Themes(mode = mode)
            window.renderPng()
            val file = File(directory, "$name-${mode.name.lowercase()}.png")
            window.screenshot(file)
            println("wrote ${file.absolutePath}")
            opened[name]?.let { button ->
                window.clickText(button)
                // Until it has come in.
                window.settle()
                window.renderPng()
                val open = File(directory, "$name-open-${mode.name.lowercase()}.png")
                window.screenshot(open)
                println("wrote ${open.absolutePath}")
            }
            window.dispose()
        }
    }
}
