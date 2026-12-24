package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The time on two wheels; how a wheel turns is `WheelTest`'s in kpui-core. */
class TimeWheelsTest {
    private class Alarm(val enabled: Boolean = true, val chained: Boolean = false) : View() {
        var hour by state(7)
        var minute by state(58)

        override fun render(): Element = surface {
            col(); p(16.px)
            val set = { h: Int, m: Int -> hour = h; minute = m }
            if (chained) child(dev.kpui.timeWheels(hour, minute, enabled, onChange = set)) else timeWheels(hour, minute, enabled, onChange = set)
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Alarm): HeadlessWindow =
        HeadlessWindow(400, 300, clock = VirtualClock()) { view }.also { host = it; it.renderFrame() }

    @Test
    fun itShowsTheTimeBetweenTheNumbersAround() {
        val window = open(Alarm())
        for (text in listOf("06", "07", "08", "57", "58", "59", ":")) assertTrue(window.shows(text), text)
        val pixels = window.renderPng()
        window.dispose()
        assertTrue(pixels.contentEquals(open(Alarm(chained = true)).renderPng()), "the chain makes the same")
    }

    @Test
    fun aTurnOfTheMinutesPastTheHourLeavesTheHour() {
        val view = Alarm()
        val window = open(view)
        val minutes = window.boundsOf("minute")
        repeat(3) {
            window.click(minutes.center.x, minutes.bottom - 10f)
            window.advance(400)
            window.renderFrame()
        }
        assertEquals(listOf(7, 1), listOf(view.hour, view.minute))
        assertTrue(window.shows("00") && window.shows("02"))
    }

    @Test
    fun theKeyboardAndAScreenReaderSetIt() {
        val view = Alarm()
        val window = open(view)
        fun key(key: String) {
            window.window.keyDown(key)
            window.renderFrame()
        }
        key(Keys.Tab)
        key(Keys.Down)
        assertEquals(6, view.hour)
        key("1"); key("9")
        assertEquals(19, view.hour)
        key("7")
        assertEquals(7, view.hour, "97 is no hour, so 7 begins a new one")
        key(Keys.Tab)
        key("0"); key("5")
        assertEquals(5, view.minute)
        key(Keys.Up)
        assertEquals(6, view.minute)

        val nodes = window.window.semantics().nodes.filter { it.role == Role.Slider }
        assertEquals(listOf("Hours" to "07", "Minutes" to "06"), nodes.map { it.label to it.value })
        assertTrue(window.window.performAccessibilityAction(nodes[0].id, AccessibilityAction.Decrement))
        window.renderFrame()
        assertEquals(6, view.hour)
    }

    @Test
    fun disabledItTakesNoInput() {
        val minutes = open(Alarm()).boundsOf("minute")
        host?.dispose()
        val view = Alarm(enabled = false)
        val window = open(view)
        window.click(minutes.center.x, minutes.bottom - 10f)
        window.window.scroll(minutes.center.x, minutes.center.y, 0f, 48f)
        assertEquals(58, view.minute)
    }
}
