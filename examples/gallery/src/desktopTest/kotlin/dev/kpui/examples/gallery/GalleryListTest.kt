package dev.kpui.examples.gallery

import dev.kpui.VirtualClock
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The gallery's list of 100,000 rows goes where the wheel takes it, and the page around it stays. */
class GalleryListTest {
    @Test
    fun theListScrollsUnderTheWheel() {
        val window = HeadlessWindow(1100, 760, clock = VirtualClock()) { GalleryView() }
        window.settle()
        val row = window.find { it.text == "Row 3" }.single().center
        window.window.scroll(row.x, row.y, 0f, 5_000f)
        window.settle()
        assertFalse(window.shows("Row 3"))
        assertTrue(window.find { it.text?.startsWith("#1") == true && it.text!!.length >= 4 }.isNotEmpty(), "a row past the hundredth shows")
        assertTrue(window.shows("Virtual list"), "the page itself did not move")
        window.dispose()
    }
}
