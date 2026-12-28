package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The snackbar: a message at the bottom with one action, controlled by the model. */
class SnackbarTest {
    private class Model : Entity() {
        var message: String? by state(null)
        var undone by state(0)
        var pressed by state(0)
    }

    private class Screen(val model: Model, val themes: Themes, val right: Float? = null) : View() {
        override fun render(): Element = surface(themes) {
            col()
            div {
                col(); flex1(); relative()
                div { id("under"); flex1(); onClick { model.pressed++ }; text("Content") }
                val message = model.message
                if (message != null) {
                    snackbar(message, action = "Undo", onAction = { model.undone++; model.message = null }, style = {
                        val r = right
                        if (r != null) right(r.px)
                    })
                }
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
    }

    /** A phone's screen: a list, a bar of tabs at its foot, and the snackbar added in the list's box. */
    private class TabsScreen(val model: Model) : View() {
        override fun render(): Element = surface {
            col()
            div {
                col(); flex1()
                text("Content")
                model.message?.let { snackbar(it, action = "Undo", onAction = { model.undone++ }) }
            }
            navigationBar {
                navigationItem("Notes", Icons.Search, selected = true) {}
                navigationItem("Folders", Icons.Search, selected = false) {}
            }
        }
    }

    @Test
    fun itFloatsAboveTheBarAtTheFootAndAboveTheKeyboardWithoutNumbersForEither() {
        SystemAppearance.safeArea = Edges(24f, 0f, 30f, 0f)
        val model = Model()
        model.message = "Note moved to trash"
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { TabsScreen(model) }
        host = window
        window.advance(200)
        val bar = window.boundsOf("snackbar")
        // The navigation bar is 60 high and ends where the system's begins.
        assertEquals(800f - 30f - 60f - 16f, bar.y + bar.height)
        assertEquals(16f, bar.x)
        // The keyboard comes up: the tabs go behind it, and the snackbar rides on it.
        SystemAppearance.safeArea = Edges(24f, 0f, 320f, 0f)
        SystemAppearance.keyboardHeight = 290f
        window.advance(200)
        assertEquals(800f - 320f - 16f, window.boundsOf("snackbar").let { it.y + it.height })
        window.clickText("Undo")
        assertEquals(1, model.undone)
    }

    @Test
    fun picturesOnAPhoneWithItsBarsAndTheKeyboard() {
        // For the eye: build/snackbar/, light and dark, over the tabs and over the keyboard.
        val folder = File("build/snackbar").apply { mkdirs() }
        for ((name, dark, keyboard) in listOf(Triple("tabs-light", false, false), Triple("tabs-dark", true, false), Triple("keyboard", false, true))) {
            SystemAppearance.safeArea = Edges(36f, 0f, if (keyboard) 320f else 24f, 0f)
            SystemAppearance.keyboardHeight = if (keyboard) 296f else 0f
            ThemeManager.mode = if (dark) ThemeMode.Dark else ThemeMode.Light
            val model = Model()
            model.message = "Shopping list moved to trash"
            val window = HeadlessWindow(390, 800, clock = VirtualClock()) { TabsScreen(model) }
            host?.dispose()
            host = window
            window.settle()
            window.screenshot(File(folder, "$name.png"))
        }
        ThemeManager.mode = ThemeMode.Light
    }

    @Test
    fun itComesInAndGoesOutWithTheThemesMotion() {
        val model = Model()
        val window = open(model)
        window.settle()
        model.message = "Exported"
        window.advance(16)
        window.renderFrame()
        assertTrue(window.frameRequested, "on its way in")
        assertTrue(window.shows("Exported"), "it takes presses from its first frame")
        window.settle()
        model.message = null
        window.advance(16)
        window.renderFrame()
        assertTrue(window.frameRequested, "on its way out")
        assertFalse(window.shows("Exported"), "going out it is a picture that takes nothing")
        window.settle()
    }

    private fun open(model: Model, themes: Themes = Themes(light = Theme.light(), dark = Theme.dark()), right: Float? = null): HeadlessWindow {
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { Screen(model, themes, right) }
        host = window
        window.advance(0)
        return window
    }

    @Test
    fun itShowsWhileTheModelHasAMessageAndItsActionCallsBack() {
        val model = Model()
        val window = open(model)
        assertFalse(window.shows("Note moved to trash"))
        model.message = "Note moved to trash"
        window.advance(200)
        assertTrue(window.shows("Note moved to trash"))
        window.clickText("Undo")
        window.advance(0)
        assertEquals(1, model.undone)
        assertFalse(window.shows("Note moved to trash"), "the model took it away")
    }

    @Test
    fun itFloatsAtTheBottomOfItsBoxAndLeavesTheRestUsable() {
        val model = Model()
        model.message = "3 files copied"
        val window = open(model)
        window.advance(200)
        val bar = window.boundsOf("snackbar")
        assertEquals(16f, bar.x)
        assertEquals(390f - 32f, bar.width)
        assertEquals(800f - 16f, bar.y + bar.height, "16 pixels above the foot of the window's room")
        assertTrue(bar.height >= 48f)
        window.click("under")
        assertEquals(1, model.pressed, "what lies beside it still takes clicks")
        window.click(bar.x + 24f, bar.y + bar.height / 2f)
        assertEquals(1, model.pressed, "a tap on the message does not reach what lies under it")
    }

    @Test
    fun theCallerMovesItAndTheThemesRulesStyleIt() {
        val model = Model()
        model.message = "Exported"
        val rules = StyleSheet.Empty.extend {
            rule("snackbar") { pl(30.px) }
            rule("snackbar.action") { id("theme-action") }
        }
        val light = Theme.light().let { it.copy(styles = rules) }
        val window = open(model, Themes(light = light, dark = Theme.dark(), mode = ThemeMode.Light), right = 96f)
        window.advance(200)
        val bar = window.boundsOf("snackbar")
        assertEquals(390f - 16f - 96f, bar.width, "the instance's right(96) wins over the default")
        assertEquals(bar.x + 30f, window.find { it.text == "Exported" }.single().bounds.x, "the theme's rule set the padding")
        window.click("theme-action")
        assertEquals(1, model.undone)
    }
}
