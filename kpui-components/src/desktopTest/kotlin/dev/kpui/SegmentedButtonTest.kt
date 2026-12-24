package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The segmented button: one choice out of a few, as segments of one bar. */
class SegmentedButtonTest {
    private enum class Unit(val label: String) { Celsius("°C"), Fahrenheit("°F"), Kelvin("K") }

    private class Units(val width: Px? = null, val height: Px? = null, val enabled: Boolean = true) : View() {
        var unit by state(Unit.Celsius)
        var changes by state(0)

        override fun render(): Element = surface {
            col(); p(16.px); itemsStart()
            segmentedButton(Unit.entries, unit, label = { it.label }, enabled = enabled, style = { width?.let { w(it) }; height?.let { h(it) } }) {
                unit = it; changes++
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Units): HeadlessWindow {
        val window = HeadlessWindow(400, 200) { view }
        host = window
        window.renderFrame()
        return window
    }

    @Test
    fun aTapChoosesASegment() {
        val view = Units()
        val window = open(view)
        window.clickText("°F")
        window.renderFrame()
        assertEquals(Unit.Fahrenheit, view.unit)
        window.clickText("°F")
        window.renderFrame()
        assertEquals(1, view.changes, "the chosen one asks for nothing")
    }

    @Test
    fun segmentsShareAGivenWidthAndFitTheirLabelsWithoutOne() {
        val window = open(Units(width = 300.px))
        val segments = (0..2).map { window.boundsOf(it) }
        for (segment in segments) assertEquals(100f, segment.width, 1.5f)
        host?.dispose()
        val narrow = open(Units())
        val widths = (0..2).map { narrow.boundsOf(it).width }
        assertTrue(widths.sum() < 300f, "as wide as the labels: $widths")
        assertTrue(widths.all { it > 28f }, "each label fits: $widths")
    }

    @Test
    fun segmentsFillABarOfAnyHeight() {
        for (height in listOf(24f, 44f, 60f)) {
            val window = open(Units(height = height.px))
            for (i in 0..2) assertEquals(height - 2f, window.boundsOf(i).height, 0.01f, "inside the border of $height")
            host?.dispose()
        }
        val usual = open(Units())
        assertEquals(theme.metrics.controlHeight.value - 2f, usual.boundsOf(0).height, 0.01f)
    }

    @Test
    fun theArrowsChooseLikeRadioButtons() {
        val view = Units()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        fun key(name: String) {
            window.window.keyDown(name)
            window.renderFrame()
        }
        key(Keys.Right)
        assertEquals(Unit.Fahrenheit, view.unit)
        key(Keys.End)
        assertEquals(Unit.Kelvin, view.unit)
        key(Keys.Right)
        assertEquals(Unit.Kelvin, view.unit, "the last stays the last")
        key(Keys.Home)
        assertEquals(Unit.Celsius, view.unit)
        key(Keys.Left)
        assertEquals(3, view.changes)
    }

    @Test
    fun aScreenReaderHearsRadioButtons() {
        val window = open(Units())
        val nodes = window.window.semantics().nodes.filter { it.role == Role.RadioButton }
        assertEquals(listOf("°C" to true, "°F" to false, "K" to false), nodes.map { it.label to it.checked })
    }

    @Test
    fun aDisabledBarTakesNoInput() {
        val view = Units(enabled = false)
        val window = open(view)
        window.clickText("K")
        window.renderFrame()
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Right)
        window.renderFrame()
        assertEquals(0, view.changes)
    }
}
