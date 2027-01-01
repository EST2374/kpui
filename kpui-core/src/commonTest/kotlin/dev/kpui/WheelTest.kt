package dev.kpui

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `wheel`: items on a wheel that a finger turns, one of them chosen. */
class WheelTest {
    private inner class Hours(val count: Int = 24, val endless: Boolean = true, val takes: Boolean = true, start: Int = 7) : View() {
        var hour by state(start)
        val reports = ArrayList<Int>()

        override fun render(): Element = div {
            sizeFull(); overflowYScroll(); id("page")
            wheel(count, hour, onIndexChange = { reports += it; if (takes) hour = it }, rowHeight = 40.px, endless = endless, block = { id("wheel"); w(100.px) }) {
                text("h$it")
            }
            div { h(900.px) }
        }
    }

    private val host = FakeHost()

    private fun window(view: View): Window = Window(host, view).also { it.testNanos = 0L; it.draw(200f, 300f) }

    /** Lets [millis] pass, a frame every 16. */
    private fun Window.pass(millis: Long) {
        val end = testNanos!! + millis * 1_000_000L
        while (testNanos!! < end) {
            testNanos = minOf(end, testNanos!! + 16_000_000L)
            draw(200f, 300f)
        }
    }

    /** The middle of every item in view, by its text; rounded, since text stands on whole pixels. */
    private fun Window.items(): Map<String, Float> {
        draw(200f, 300f)
        return scene.ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to (it.y + it.layout.height / 2f).roundToInt().toFloat() }
    }

    /** One finger from [y] by [dy] in ten steps over [millis], lifted at once. */
    private fun Window.swipe(y: Float, dy: Float, millis: Long) {
        touchDown(0, 50f, y, 0)
        for (i in 1..10) touchMove(0, 50f, y + dy * i / 10f, millis * i / 10)
        touchUp(0, 50f, y + dy, millis)
    }

    @Test
    fun theChosenItemIsInTheMiddleBetweenItsNeighbours() {
        val items = window(Hours(start = 23)).items()
        assertEquals(60f, items["h23"])
        assertEquals(20f, items["h22"])
        assertEquals(100f, items["h0"], "it goes round")
        val ends = window(Hours(endless = false, start = 23)).items()
        assertEquals(setOf("h22", "h23"), ends.filterValues { it in 0f..120f }.keys, "one that does not ends there")
    }

    @Test
    fun aDragTurnsItWithTheFingerAndComesToRestOnAnItem() {
        val view = Hours()
        val window = window(view)
        window.touchDown(0, 50f, 60f, 0)
        window.touchMove(0, 50f, 30f, 100)
        assertEquals(30f, window.items()["h7"], "under the finger")
        window.touchMove(0, 50f, -36f, 200)
        assertEquals(listOf(8, 9), view.reports, "every item that passes the middle")
        window.touchUp(0, 50f, -36f, 1_000)
        assertEquals(9, view.hour)
        assertTrue(window.items().getValue("h9") != 60f, "on its way")
        window.pass(400)
        assertEquals(60f, window.items()["h9"])
        assertEquals(listOf(8, 9), view.reports)
        assertEquals(listOf(Haptic.Tick, Haptic.Tick), host.haptics)
        assertEquals(0f, window.boundsOf("page").y, "the page around it did not scroll")
    }

    @Test
    fun aFlickSpinsOnAndSaysAtOnceWhereItWillEnd() {
        val view = Hours()
        val window = window(view)
        window.swipe(110f, -80f, 80)
        val chosen = view.hour
        assertTrue(chosen in 14..18, "about 1000 px/s for 0.3 s, 7 or 8 items on from 9: $chosen")
        window.pass(100)
        assertTrue(window.items()["h$chosen"] != 60f, "it takes a moment")
        window.pass(1_300)
        assertEquals(chosen, view.hour)
        assertEquals(60f, window.items()["h$chosen"])
        // Backwards past midnight.
        window.swipe(20f, 80f, 80)
        window.swipe(20f, 80f, 80)
        window.pass(1_300)
        assertEquals(60f, window.items()["h${view.hour}"])
    }

    @Test
    fun aPressStopsAWheelThatSpins() {
        val view = Hours()
        val window = window(view)
        window.swipe(110f, -80f, 80)
        val target = view.hour
        window.pass(64)
        window.touchDown(0, 50f, 100f, 2_000)
        val stopped = window.items()
        window.pass(200)
        assertEquals(stopped, window.items(), "it stands while the finger is down")
        window.touchUp(0, 50f, 100f, 2_200)
        window.pass(400)
        assertTrue(view.hour in 9 until target, "${view.hour} of $target")
        assertEquals(60f, window.items()["h${view.hour}"], "the nearest, not the one under the finger")
    }

    @Test
    fun aRightPressLeavesAWheelThatTurnsAlone() {
        val view = Hours()
        val window = window(view)
        window.scroll(50f, 60f, 0f, 48f)
        window.pass(48)
        assertTrue(window.items().getValue("h8") != 60f, "on its way")
        window.mouseDown(50f, 60f, MouseButton.Right)
        // Let go of outside: nothing tells the wheel.
        window.mouseUp(150f, 250f, MouseButton.Right)
        window.pass(600)
        assertEquals(60f, window.items()["h8"])
    }

    @Test
    fun aTapTakesTheItemUnderTheFinger() {
        val view = Hours()
        val window = window(view)
        window.click(50f, 100f)
        assertEquals(8, view.hour)
        window.pass(400)
        assertEquals(60f, window.items()["h8"])
        window.click(50f, 60f)
        assertEquals(listOf(8), view.reports, "the one in the middle is chosen already")
        window.click(50f, 10f)
        assertEquals(7, view.hour)
    }

    @Test
    fun aMousesWheelTurnsItByOneAndAWheelWithEndsStopsThere() {
        val view = Hours(count = 3, endless = false, start = 0)
        val window = window(view)
        window.scroll(50f, 60f, 0f, 48f)
        window.scroll(50f, 60f, 0f, 48f)
        window.scroll(50f, 60f, 0f, 48f)
        assertEquals(listOf(1, 2), view.reports)
        window.pass(400)
        window.swipe(20f, 95f, 40)
        window.pass(1_300)
        assertEquals(0, view.hour)
        assertEquals(60f, window.items()["h0"])
        assertTrue("h1" in window.items())
    }

    @Test
    fun anIndexFromOutsideTurnsItTheShorterWay() {
        val view = Hours(start = 23)
        val window = window(view)
        view.hour = 1
        window.draw(200f, 300f)
        window.pass(48)
        assertTrue(window.items().keys.any { it == "h0" }, "over midnight: ${window.items()}")
        window.pass(400)
        assertEquals(60f, window.items()["h1"])
        assertEquals(emptyList(), view.reports)
        assertEquals(emptyList(), host.haptics.toList(), "nobody turned it")
    }

    @Test
    fun aRefusedChoiceTurnsBack() {
        val view = Hours(takes = false)
        val window = window(view)
        window.click(50f, 100f)
        assertEquals(listOf(8), view.reports)
        window.pass(600)
        assertEquals(60f, window.items()["h7"])
    }
}
