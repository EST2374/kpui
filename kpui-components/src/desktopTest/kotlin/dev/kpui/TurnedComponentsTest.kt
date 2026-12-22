package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A slider on its side and a button turned by a quarter, in a box that gives them room. */
private class TurnedForm : View() {
    var level by state(0f)
    var clicks by state(0)

    override fun render(): Element = surface {
        size(320.px)
        // 200 by 24 px around (160, 160): turned, the slider runs from y = 60 down to 260.
        div {
            ml(60.px); mt(148.px); w(200.px); h(24.px); itemsCenter(); row()
            rotate(90f)
            slider(level, style = { id("level"); w(200.px) }) { level = it }
        }
        div {
            absolute(); left(240.px); top(20.px); rotate(-90f)
            button("Turned") { id("turned"); onClick { clicks++ } }
        }
    }
}

/**
 * Components inside a turned element: they know nothing of the turn, and are used where they
 * are drawn (`rotate`, "Turned elements" in docs/ARCHITECTURE.md).
 */
class TurnedComponentsTest {
    private val view = TurnedForm()
    private val host = HeadlessWindow(320, 320) { view }
    private val window = host.window

    private fun frame() { host.renderPng() }

    @AfterTest
    fun dispose() = host.dispose()

    @Test
    fun aSliderOnItsSideIsDraggedDownItsLength() {
        frame()
        val slider = host.boundsOf("level")
        assertTrue(slider.height > 190f && slider.width < 40f, "drawn on its side: $slider")
        // The middle of what is drawn is the middle of the range, as upright.
        window.mouseDown(160f, 160f)
        frame()
        assertEquals(0.5f, view.level, 0.01f)
        // Down the screen is along the slider.
        window.mouseMove(160f, 206f)
        frame()
        assertEquals(0.75f, view.level, 0.01f)
        // Sideways is across it and changes nothing; the drag goes on outside what is drawn.
        window.mouseMove(300f, 206f)
        frame()
        assertEquals(0.75f, view.level, 0.01f)
        window.mouseMove(300f, 20f)
        frame()
        assertEquals(0f, view.level)
        window.mouseUp(300f, 20f)
    }

    @Test
    fun aTurnedButtonIsFoundByItsLabelAndPressedWhereItIsDrawn() {
        frame()
        host.clickText("Turned")
        frame()
        assertEquals(1, view.clicks)
        val button = host.boundsOf("turned")
        assertTrue(button.height > button.width, "drawn on its side: $button")
        host.click(button.center.x, button.y + 4f)
        frame()
        assertEquals(2, view.clicks)
        // Hover styles follow the pointer: over where the button is drawn it looks hovered,
        // beside that, where its box is before the turn, it does not.
        window.mouseMove(button.center.x, button.center.y)
        val over = host.renderPng()
        window.mouseMove(button.x - 12f, button.center.y)
        val beside = host.renderPng()
        window.mouseMove(10f, 300f)
        val away = host.renderPng()
        assertTrue(!over.contentEquals(away), "the button shows the pointer over it")
        assertTrue(beside.contentEquals(away), "beside what is drawn, the pointer is not over it")
    }
}
