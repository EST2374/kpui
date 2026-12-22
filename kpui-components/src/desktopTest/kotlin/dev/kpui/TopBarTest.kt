package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The bar at a screen's top: title, a way back, a subtitle, something before the title, actions. */
class TopBarTest {
    private class Screen(
        val title: String = "Archived",
        val back: Boolean = true,
        val subtitle: String? = null,
        val picture: Boolean = false,
    ) : View() {
        var backs by state(0)
        var searches by state(0)

        override fun render(): Element = surface {
            col()
            topBar(
                title,
                onBack = if (back) ({ backs++ }) else null,
                subtitle = subtitle,
                leading = { if (picture) div { id("picture"); size(36.px); roundedFull(); bg(theme.palette.accent) } },
            ) {
                iconButton(Icons.Search, "Search") { id("search"); onClick { searches++ } }
            }
            div { flex1(); text("The screen") }
        }
    }

    private class Styled(val themes: Themes) : View() {
        override fun render(): Element = surface(themes) { col(); topBar("Styled", onBack = {}) }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Screen, width: Int = 360): HeadlessWindow {
        val window = HeadlessWindow(width, 160) { view }
        host = window
        window.renderFrame()
        return window
    }

    private fun HeadlessWindow.picture(name: String) {
        val dir = File("build/top-bar").apply { mkdirs() }
        File(dir, "$name.png").writeBytes(renderPng())
    }

    @Test
    fun theBackButtonAndTheActionsAnswerAndTheBarIsSixtyHigh() {
        val view = Screen()
        val window = open(view)
        window.picture("back")
        window.click("back")
        window.click("search")
        assertEquals(1, view.backs)
        assertEquals(1, view.searches)
        val back = window.boundsOf("back")
        val search = window.boundsOf("search")
        assertEquals(44f, back.width)
        assertEquals(30f, back.y + back.height / 2, "centred in the 60 px bar")
        assertEquals(30f, search.y + search.height / 2)
        assertTrue(back.x < 16f, "near the edge, where the thumb finds it")
        assertTrue(search.x + search.width > 340f, "the actions at the end")
        val title = window.find { it.text == "Archived" }.single().bounds
        assertTrue(title.x > back.x + back.width && title.x + title.width < search.x, "the title between them")
        assertTrue(window.find { it.text == "The screen" }.single().bounds.y >= 60f, "the screen below the bar")
    }

    @Test
    fun aMainPageHasNoWayBackAndALargerTitle() {
        val window = open(Screen(title = "Messages", back = false))
        window.picture("main")
        assertTrue(window.find { it.id?.toString()?.endsWith("back") == true }.isEmpty(), "no back button")
        val title = window.find { it.text == "Messages" }.single().bounds
        assertEquals(20f, title.x, "where the page's content starts")
        val inner = open(Screen(title = "Messages")).find { it.text == "Messages" }.single().bounds
        assertTrue(title.height > inner.height, "24 px on a main page, 20 px below it")
    }

    @Test
    fun aLongTitleEndsInAnEllipsisAndTheActionsKeepTheirRoom() {
        val long = "A conversation with a name far too long for the phone's narrow screen"
        val window = open(Screen(title = long, subtitle = "+43 660 1234567", picture = true), width = 320)
        window.picture("long")
        val search = window.boundsOf("search")
        assertEquals(search.x + search.width, 312f, "the action is whole at the end")
        val title = window.find { it.text?.startsWith("A conversation") == true }.single().bounds
        assertTrue(window.find { it.text == long }.isEmpty(), "cut short")
        assertTrue(title.x + title.width <= search.x, "the title shrinks instead")
        val back = window.boundsOf("back")
        assertTrue(title.x >= back.x + back.width + 36f, "the picture keeps its 36 px before the title")
        val subtitle = window.find { it.text == "+43 660 1234567" }.single().bounds
        assertTrue(subtitle.y > title.y, "the subtitle under the title")
    }

    @Test
    fun aScreenReaderHearsAHeadingAndABackButton() {
        val window = open(Screen())
        val nodes = window.window.semantics().nodes
        assertTrue(nodes.any { it.role == Role.Heading && it.label == "Archived" }, nodes.joinToString { "${it.role} ${it.label}" })
        assertTrue(nodes.any { it.role == Role.Button && it.label == "Back" })
        assertFalse(nodes.any { it.role == Role.Heading && it.label == "+43" })
    }

    @Test
    fun styleRulesReachTheBarTheTitleAndTheBackButton() {
        val styled = Themes(
            light = Theme.light().styled {
                rule("topbar") { bg(Color.Black) }
                rule("topbar.title") { textSize(30.px) }
                rule("topbar.back") { size(52.px) }
            },
            dark = Theme.dark(),
            mode = ThemeMode.Light,
        )
        val window = HeadlessWindow(360, 120) { Styled(styled) }
        host = window
        window.renderFrame()
        assertEquals(52f, window.boundsOf("back").width)
        val big = window.find { it.text == "Styled" }.single().bounds
        assertTrue(big.height >= 30f, "the title's size from its rule: ${big.height}")
    }
}
