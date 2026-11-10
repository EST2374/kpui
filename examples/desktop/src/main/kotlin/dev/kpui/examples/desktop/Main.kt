package dev.kpui.examples.desktop

import dev.kpui.desktop.application
import dev.kpui.examples.gallery.GalleryView

fun main() = application {
    window(title = "kpui Gallery", width = 1100, height = 760) { GalleryView() }
}
