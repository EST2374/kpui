package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Chips: a row of choices, one selected, sized by the theme. */
class ChipTest {
    private class Units : View() {
        var chosen by state("Metres")

        override fun render(): Element = surface {
            row(); gap(6.px); p(16.px); itemsStart()
            for (unit in listOf("Metres", "Feet", "Miles")) {
                chip(unit, selected = unit == chosen) { id(unit); onClick { chosen = unit } }
            }
            chip("Light years", enabled = false) { id("far"); onClick { chosen = "Light years" } }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    @Test
    fun aChipIsAsTallAsAButtonAndAsWideAsItsLabel() {
        val view = Units()
        val window = HeadlessWindow(500, 120) { view }
        host = window
        window.renderFrame()
        val metres = window.boundsOf("Metres")
        val miles = window.boundsOf("Miles")
        assertEquals(Theme.light().metrics.controlHeight.value, metres.height)
        assertTrue(miles.width < metres.width, "a shorter label makes a narrower chip: ${miles.width} < ${metres.width}")
    }

    @Test
    fun aClickChoosesItAndADisabledOneTakesNone() {
        val view = Units()
        val window = HeadlessWindow(500, 120) { view }
        host = window
        window.renderFrame()
        window.clickText("Feet")
        window.renderFrame()
        assertEquals("Feet", view.chosen)
        window.clickText("Light years")
        window.renderFrame()
        assertEquals("Feet", view.chosen, "a disabled chip takes no clicks")
    }
}
