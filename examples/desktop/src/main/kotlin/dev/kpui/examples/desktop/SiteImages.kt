package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.gallery.SiteDemos
import java.io.File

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
            window.dispose()
            println("wrote ${file.absolutePath}")
        }
    }
}
