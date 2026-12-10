package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** U4 of APPS-ROADMAP.md: one stack of screens and one back for every app. */
class NavTest {
    private sealed interface Screen {
        data object Home : Screen
        data class Item(val n: Int) : Screen
    }

    private class Model : Entity() {
        val nav = Nav<Screen>(Screen.Home)
        var sheetOpen by state(false)
    }

    private class NavView(val model: Model) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
            col()
            navHost(model.nav) { screen ->
                when (screen) {
                    Screen.Home -> {
                        text("Home")
                        div { id("open-1"); h(44.px); onClick { model.nav.push(Screen.Item(1)) }; text("Open") }
                    }
                    is Screen.Item -> {
                        text("Item ${screen.n}")
                        div { id("next"); h(44.px); onClick { model.nav.push(Screen.Item(screen.n + 1)) }; text("Next") }
                        div { id("more"); h(44.px); onClick { model.sheetOpen = true }; text("More") }
                        sheet(model.sheetOpen, onClose = { model.sheetOpen = false }) { text("Sheet") }
                    }
                }
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(): Pair<HeadlessWindow, Model> {
        val model = Model()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NavView(model) }
        host = window
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.slide() = advance(NAV_SLIDE_MILLIS.toLong())

    @Test
    fun backPopsAndLeavesOnlyAtTheFirstScreen() {
        val (window, model) = open()
        assertFalse(window.window.handlesBack, "the first screen leaves back to the platform")
        window.click("open-1")
        window.slide()
        assertTrue(window.shows("Item 1"))
        assertFalse(window.shows("Home"), "the screen below is not drawn once the slide is over")
        assertTrue(window.window.handlesBack)
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Home"))
        assertFalse(window.shows("Item 1"))
        assertEquals(listOf<Screen>(Screen.Home), model.nav.stack)
        assertFalse(window.window.back(), "back at the first screen is the platform's: it leaves the app")
    }

    @Test
    fun aPushedScreenSlidesInOverTheOneBelow() {
        val (window, _) = open()
        window.click("open-1")
        window.advance(NAV_SLIDE_MILLIS / 2L)
        val half = window.boundsOf("next").x
        assertTrue(half > 0f && half < 390f, "half way in: $half")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below is drawn while the new one slides in")
        window.slide()
        assertEquals(0f, window.boundsOf("next").x)

        window.window.back()
        window.advance(NAV_SLIDE_MILLIS / 2L)
        assertTrue(window.shows("Item 1"), "the popped screen slides out over the one below")
        assertTrue(window.boundsOf("next").x > 0f)
        window.slide()
        assertFalse(window.shows("Item 1"))
    }

    @Test
    fun aDeepLinkLandsWithItsStackAndBackWalksItDown() {
        val (window, model) = open()
        model.nav.reset(listOf(Screen.Home, Screen.Item(1), Screen.Item(2)))
        window.advance(0)
        assertTrue(window.shows("Item 2"), "a deep link shows at once, without a slide")
        assertFalse(window.shows("Item 1"))
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Item 1"))
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Home"))
        assertFalse(window.window.back())
    }

    @Test
    fun backClosesAnOpenSheetFirst() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.click("more")
        window.slide()
        assertTrue(window.shows("Sheet"))
        assertTrue(window.window.back())
        window.advance(0)
        window.renderFrame()
        assertFalse(model.sheetOpen, "the sheet closed")
        assertEquals(Screen.Item(1), model.nav.top, "and the screen stayed")
        assertTrue(window.window.back())
        assertEquals(Screen.Home, model.nav.top)
    }

    @Test
    fun escapeGoesBackLikeTheSystemsBack() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.click("next")
        window.slide()
        assertEquals(Screen.Item(2), model.nav.top)
        assertTrue(window.window.keyDown(Keys.Escape))
        window.slide()
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun theTopScreenFollowsTheBackGestureAndPopsFromWhereItIs() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.5f, BackEdge.Left)
        window.advance(0)
        val moved = window.boundsOf("next").x
        assertTrue(moved > 0f && moved < 390f * 0.5f, "the top screen moved with the finger: $moved")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below shows during the gesture")
        assertTrue(window.boundsOf("open-1").x < 0f, "and comes in from the left")
        assertEquals(Screen.Item(1), model.nav.top, "nothing popped yet")

        assertTrue(window.window.back())
        window.renderFrame()
        window.advance(NAV_SLIDE_MILLIS / 4L)
        val leaving = window.boundsOf("next").x
        assertTrue(leaving > moved && leaving < 390f, "the pop goes on from where the gesture left the screen: $leaving")
        window.slide()
        assertFalse(window.shows("Item 1"))
        assertEquals(0f, window.boundsOf("open-1").x)
        assertEquals(null, model.nav.gesture)
    }

    @Test
    fun aCancelledGestureGlidesBack() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0.1f, BackEdge.Left)
        window.window.backProgressed(0.8f, BackEdge.Left)
        window.advance(0)
        val moved = window.boundsOf("next").x
        window.window.backCancelled()
        // The glide starts with the first frame drawn after the change.
        window.renderFrame()
        window.advance(NAV_SLIDE_MILLIS / 2L)
        val half = window.boundsOf("next").x
        assertTrue(half > 0f && half < moved, "half way back: $half")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below stays drawn until the top one is in place")
        window.slide()
        assertEquals(0f, window.boundsOf("next").x)
        assertTrue(window.find { it.key == "open-1" }.isEmpty())
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun aGestureFromTheRightEdgeLeavesToTheLeft() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0f, BackEdge.Right)
        window.window.backProgressed(0.5f, BackEdge.Right)
        window.advance(0)
        assertTrue(window.boundsOf("next").x < 0f, "the screen moves away from the right edge")
        assertTrue(window.boundsOf("open-1").x > 0f, "the one below shows on the right")
        window.window.back()
        window.renderFrame()
        window.advance(NAV_SLIDE_MILLIS / 2L)
        assertTrue(window.boundsOf("next").x < 0f, "and the popped screen leaves to the left")
        window.slide()
        assertEquals(Screen.Home, model.nav.top)
        assertEquals(1f, model.nav.exitSign, "the next pop leaves to the right again")
    }

    @Test
    fun aBackThatDoesNotPopEndsTheGesture() {
        val model = Model()
        var closed = 0
        val view = object : View() {
            override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
                col()
                // A model whose back first closes something of its own, as the gallery's selection.
                navHost(model.nav, back = { closed++; true }) { screen ->
                    div { id(if (screen == Screen.Home) "home" else "item"); h(44.px); onClick { }; text(screen.toString()) }
                }
            }
        }
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        model.nav.reset(listOf(Screen.Home, Screen.Item(1)))
        // The gesture goes to the onBack of the frame painted last.
        window.renderFrame()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.6f, BackEdge.Left)
        window.advance(0)
        assertTrue(window.boundsOf("item").x > 0f)
        assertTrue(window.window.back())
        assertEquals(1, closed)
        assertEquals(null, model.nav.gesture)
        window.slide()
        assertEquals(0f, window.boundsOf("item").x, "the screen glided back into place")
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun noGestureAtTheFirstScreen() {
        val (window, model) = open()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.5f, BackEdge.Left)
        window.advance(0)
        assertEquals(null, model.nav.gesture, "back leaves the app there; the platform animates it")
        assertEquals(0f, window.boundsOf("open-1").x)
    }

    @Test
    fun replaceAndResetDoNotSlide() {
        val (window, model) = open()
        model.nav.push(Screen.Item(1))
        window.slide()
        model.nav.replace(Screen.Item(5))
        window.advance(0)
        assertTrue(window.shows("Item 5"))
        assertFalse(window.shows("Item 1"))
        assertEquals(0f, window.boundsOf("next").x)
        assertEquals(listOf(Screen.Home, Screen.Item(5)), model.nav.stack)
        assertTrue(model.nav.popTo { it == Screen.Home })
        assertFalse(model.nav.popTo { it == Screen.Home }, "already there")
    }
}
