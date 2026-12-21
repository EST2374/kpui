package dev.kpui.examples.gallery

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertTrue

/** The gallery's switch that lays it out as for Arabic or Hebrew, and the start in that way. */
class GalleryRightToLeftTest {
    @Test
    fun theSwitchMirrorsTheGalleryAndBack() {
        val host = HeadlessWindow(390, 800) { GalleryView() }
        try {
            host.renderPng()
            val width = host.boundsOf("right-to-left").let { it.x + it.width / 2 }
            assertTrue(width > 195f, "left to right, the switch ends its row on the right: $width")
            host.click("right-to-left")
            host.renderPng()
            val mirrored = host.boundsOf("right-to-left").let { it.x + it.width / 2 }
            assertTrue(mirrored < 195f, "mirrored, it ends the row on the left: $mirrored")
            assertTrue(host.window.shows("Right to left"))
            host.click("right-to-left")
            host.renderPng()
            assertTrue(host.boundsOf("right-to-left").x > 195f, "and back")
        } finally {
            host.dispose()
        }
    }

    @Test
    fun itCanStartMirrored() {
        val host = HeadlessWindow(390, 800) { GalleryView(rightToLeft = true) }
        try {
            host.renderPng()
            assertTrue(host.boundsOf("right-to-left").x < 195f)
        } finally {
            host.dispose()
        }
    }
}
