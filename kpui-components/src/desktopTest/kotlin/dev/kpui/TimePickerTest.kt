package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The time picker: hours and minutes on a dial, the time above it. */
class TimePickerTest {
    private class Alarm(val enabled: Boolean = true) : View() {
        var hour by state(7)
        var minute by state(30)
        var part by state(TimePart.Hours)
        var changes by state(0)

        override fun render(): Element = surface {
            col(); p(16.px)
            timePicker(hour, minute, part, onPartChange = { part = it }, enabled = enabled) { h, m ->
                hour = h; minute = m; changes++
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Alarm): HeadlessWindow {
        val window = HeadlessWindow(400, 520, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        return window
    }

    /** The point [of] sixtieths of the way round the dial, on the outer ring or the [inner] one. */
    private fun HeadlessWindow.onDial(of: Int, inner: Boolean = false): Point {
        val dial = boundsOf("dial")
        val radius = if (inner) 74f else 112f
        val angle = of / 60.0 * 2 * PI
        return Point(
            dial.x + dial.width / 2f + radius * sin(angle).toFloat(),
            dial.y + dial.height / 2f - radius * cos(angle).toFloat(),
        )
    }

    private fun HeadlessWindow.clickDial(of: Int, inner: Boolean = false) {
        val at = onDial(of, inner)
        click(at.x, at.y)
        renderFrame()
    }

    @Test
    fun aTapChoosesTheHourThenTheMinute() {
        val view = Alarm()
        val window = open(view)
        assertEquals(280f, window.boundsOf("dial").width)
        assertTrue(window.shows("07") && window.shows("30"))
        // Three o'clock is a quarter of the way round, on the outer ring.
        window.clickDial(15)
        assertEquals(3, view.hour)
        assertEquals(30, view.minute)
        assertEquals(TimePart.Minutes, view.part, "letting go of an hour turns the dial to the minutes")
        window.clickDial(45)
        assertEquals(45, view.minute)
        assertEquals(TimePart.Minutes, view.part)
        // Any minute, not only the twelve that are written on the dial.
        window.clickDial(7)
        assertEquals(7, view.minute)
        assertEquals(3, view.hour)
        assertTrue(window.shows("03") && window.shows("07"))
    }

    @Test
    fun theInnerRingHasTheAfternoonAndMidnight() {
        val view = Alarm()
        val window = open(view)
        window.clickDial(15, inner = true)
        assertEquals(15, view.hour)
        window.click("hour")
        window.renderFrame()
        assertEquals(TimePart.Hours, view.part, "a tap on the hours turns the dial back")
        window.clickDial(0, inner = true)
        assertEquals(0, view.hour)
        window.click("hour")
        window.renderFrame()
        window.clickDial(0)
        assertEquals(12, view.hour)
        window.click("minute")
        window.renderFrame()
        assertEquals(TimePart.Minutes, view.part)
    }

    @Test
    fun aDragFollowsTheFingerAndOnlyLettingGoTurnsTheDial() {
        val view = Alarm()
        val window = open(view)
        val from = window.onDial(5)
        val to = window.onDial(25)
        window.window.mouseDown(from.x, from.y)
        window.renderFrame()
        assertEquals(1, view.hour)
        window.window.mouseMove(to.x, to.y)
        window.renderFrame()
        assertEquals(5, view.hour)
        assertEquals(TimePart.Hours, view.part)
        window.window.mouseUp(to.x, to.y)
        window.renderFrame()
        assertEquals(5, view.hour)
        assertEquals(TimePart.Minutes, view.part)
        // Staying on the same number asks for no change.
        val changes = view.changes
        val at = window.onDial(30)
        window.window.mouseDown(at.x, at.y)
        window.window.mouseUp(at.x, at.y)
        window.renderFrame()
        assertEquals(30, view.minute)
        assertEquals(changes, view.changes)
    }

    @Test
    fun theHandTurnsUnderAFingerOnAPageThatScrolls() {
        val alarm = object : View() {
            var hour by state(9)
            var part by state(TimePart.Hours)
            override fun render(): Element = div().sizeFull().overflowYScroll()
                .child(timePicker(hour, 30, part, onPartChange = { part = it }) { h, _ -> hour = h })
                .child(div().h(900))
        }
        val phone = HeadlessWindow(360, 640, clock = VirtualClock()) { alarm }
        try {
            phone.renderFrame()
            val dial = phone.boundsOf("dial")
            // From three o'clock up to twelve: straight up at first, as a scroll begins.
            val path = listOf(Point(dial.right - 28f, dial.center.y), Point(dial.right - 30f, dial.center.y - 30f), Point(dial.center.x, dial.y + 28f))
            var time = 0L
            phone.window.touchDown(0, path[0].x, path[0].y, time)
            for (point in path.drop(1)) {
                time += 50
                phone.advance(50)
                phone.window.touchMove(0, point.x, point.y, time)
                phone.renderFrame()
            }
            assertEquals(12, alarm.hour)
            assertEquals(TimePart.Hours, alarm.part, "until the finger lifts")
            phone.window.touchUp(0, path.last().x, path.last().y, time)
            phone.renderFrame()
            assertEquals(12, alarm.hour)
            assertEquals(TimePart.Minutes, alarm.part)
            assertEquals(dial.y, phone.boundsOf("dial").y, "the page stayed")
        } finally {
            phone.dispose()
        }
    }

    @Test
    fun theKeyboardAndAScreenReaderChangeTheTimeByOne() {
        val view = Alarm()
        val window = open(view)
        view.hour = 23
        window.renderFrame()
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Up)
        window.renderFrame()
        assertEquals(0, view.hour, "the hours go round")
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals(22, view.hour)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals(29, view.minute)
        assertEquals(TimePart.Minutes, view.part, "changing the minutes shows them on the dial")

        val nodes = window.window.semantics().nodes.filter { it.role == Role.Slider }
        assertEquals(listOf("Hours" to "22", "Minutes" to "29"), nodes.map { it.label to it.value })
        assertTrue(window.window.performAccessibilityAction(nodes[0].id, AccessibilityAction.Increment))
        window.renderFrame()
        assertEquals(23, view.hour)
        assertEquals(TimePart.Hours, view.part)
    }

    @Test
    fun aDisabledPickerTakesNoInput() {
        // A disabled element is not found by its id: three o'clock is where a picker that takes
        // input has it.
        val three = open(Alarm()).onDial(15)
        host?.dispose()
        val view = Alarm(enabled = false)
        val window = open(view)
        window.click(three.x, three.y)
        window.renderFrame()
        window.clickText("30")
        window.renderFrame()
        assertEquals(7, view.hour)
        assertEquals(TimePart.Hours, view.part)
        assertEquals(0, view.changes)
    }

    @Test
    fun aRightClickOnTheDialChangesNothing() {
        val view = Alarm()
        val window = open(view)
        val at = window.onDial(15)
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        window.renderFrame()
        assertEquals(7, view.hour)
        assertEquals(0, view.changes)
        assertEquals(TimePart.Hours, view.part)
    }
}
