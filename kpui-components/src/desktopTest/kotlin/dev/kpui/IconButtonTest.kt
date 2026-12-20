package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The icon button: a round button with an icon and no text, sized by the theme or the caller. */
class IconButtonTest {
    private class Toolbar : View() {
        var backs by state(0)
        var starred by state(false)
        var deletes by state(0)

        override fun render(): Element = surface {
            row(); gap(8.px); p(16.px)
            iconButton(BACK, "Back") { id("back"); onClick { backs++ } }
            iconButton(STAR, "Star", selected = starred, filled = true) {
                id("star"); size(48.px); p(12.px)
                onClick { starred = !starred }
            }
            iconButton(BACK, "Delete", enabled = false) { id("delete"); onClick { deletes++ } }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    @Test
    fun itIsASquareAsTallAsAButtonUnlessTheCallerSizesIt() {
        val toolbar = Toolbar()
        val window = HeadlessWindow(400, 200) { toolbar }
        host = window
        window.renderFrame()
        val back = window.boundsOf("back")
        assertEquals(Theme.light().metrics.controlHeight.value, back.height)
        assertEquals(back.height, back.width)
        val star = window.boundsOf("star")
        assertEquals(48f, star.width)
        assertEquals(48f, star.height)
    }

    @Test
    fun itClicksTogglesAndIgnoresClicksWhileDisabled() {
        val toolbar = Toolbar()
        val window = HeadlessWindow(400, 200) { toolbar }
        host = window
        window.renderFrame()
        window.click("back")
        assertEquals(1, toolbar.backs)
        window.click("star")
        window.renderFrame()
        assertEquals(true, toolbar.starred)
        // A disabled element may not be found by its id, so the click goes where it is drawn:
        // after the 48 pixel star and the gap, 32 pixels square from the top padding.
        val star = window.boundsOf("star")
        window.click(star.x + star.width + 8f + 16f, 16f + 16f)
        assertEquals(0, toolbar.deletes, "a disabled button takes no clicks")
    }

    private companion object {
        const val BACK = "M15 5l-7 7 7 7"
        const val STAR = "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z"
    }
}
