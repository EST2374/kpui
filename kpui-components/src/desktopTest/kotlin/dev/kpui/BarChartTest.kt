package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bar chart: values as bars from one ground line, one of which can be chosen. */
class BarChartTest {
    /** Two hundred pixels wide and bars a hundred high, so that a share is a height in pixels. */
    private class Week(
        first: List<Float> = listOf(5f, 10f, 0f, 2.5f),
        val labels: List<String> = listOf("Mon", "Tue", "Wed", "Thu"),
        val goal: Float? = null,
        val max: Float? = null,
        val closed: Int = -1,
        val choosable: Boolean = true,
        val room: Px? = null,
    ) : View() {
        var values by state(first)
        var day by state<Int?>(1)
        var changes = 0

        override fun render(): Element = surface {
            col(); p(16.px); itemsStart()
            // Keys and hover styles for the parts, by which the tests find them.
            val marked = theme.styled {
                rule("barchart.bar") { id("bar"); hover { opacity(0.9f) } }
                rule("barchart.goal") { id("goal"); hover { opacity(0.9f) } }
            }
            themed(marked) {
                barChart(
                    values, labels, day, goal, max, 100.px, selectable = { it != closed },
                    style = { id("chart"); w(200.px); room?.let { h(it) } },
                    onSelect = if (choosable) ({ day = it; changes++ }) else null,
                )
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Week): HeadlessWindow {
        host?.dispose()
        return HeadlessWindow(240, 240, clock = VirtualClock()) { view }.also { host = it; it.renderFrame() }
    }

    /** The bar itself, inside the column that is tapped. */
    private fun HeadlessWindow.bar(index: Int): Rect =
        find { it.key == "bar" && it.id?.parent?.key == index }.single().bounds

    @Test
    fun aBarIsAsHighAsItsShareOfTheHighest() {
        val window = open(Week())
        assertEquals(listOf(50f, 100f, 4f, 25f), (0..3).map { window.bar(it).height }, "nothing is a dot")
        assertEquals(1, (0..3).map { window.bar(it).bottom }.toSet().size, "all from one ground line")
        assertEquals(24f, window.bar(0).width, "a bar stays slim in a wide column")
    }

    @Test
    fun theTopIsWhatMaxSaysOrLeavesRoomAboveTheGoal() {
        assertEquals(50f, open(Week(max = 20f)).bar(1).height)
        assertEquals(100f, open(Week(max = 5f)).bar(1).height, "what is over the top ends there")
        assertEquals(100f / 1.15f, open(Week(goal = 10f)).bar(1).height, 0.5f)
    }

    @Test
    fun aBarThatReachesTheGoalEndsAtItsLine() {
        val window = open(Week(goal = 5f))
        assertEquals(window.boundsOf("goal").y, window.bar(0).y)
    }

    @Test
    fun whatIsNoNumberIsNothing() {
        val window = open(Week(listOf(Float.NaN, -3f, 4f, Float.POSITIVE_INFINITY)))
        assertEquals(listOf(4f, 4f, 100f, 4f), (0..3).map { window.bar(it).height })
        assertEquals(listOf(4f, 4f, 4f, 4f), open(Week(listOf(0f, 0f, 0f, 0f))).let { w -> (0..3).map { w.bar(it).height } })
        open(Week(emptyList(), emptyList()))
    }

    @Test
    fun theBarsTakeTheHeightThatIsLeft() {
        val window = open(Week(room = 60.px))
        val chart = window.boundsOf("chart")
        assertEquals(60f, chart.height)
        assertEquals(chart.y, window.bar(1).y, 0.01f)
        assertTrue(window.bar(1).height in 30f..50f, "${window.bar(1)}")
        assertEquals(window.bar(1).height / 2f, window.bar(0).height, 0.5f)
    }

    @Test
    fun aTapInAColumnChoosesItsBar() {
        val view = Week(closed = 3)
        val window = open(view)
        val low = window.bar(0)
        window.click(low.center.x, low.y - 30f)
        assertEquals(0, view.day, "above the bar counts too")
        window.click(low.center.x, low.center.y)
        assertEquals(1, view.changes, "the chosen one asks for nothing")
        val closed = window.bar(3)
        window.click(closed.center.x, closed.center.y)
        assertEquals(0, view.day)
    }

    @Test
    fun theArrowsMoveTheChoice() {
        val view = Week(closed = 2)
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        for ((key, day) in listOf(Keys.Right to 3, Keys.Right to 3, Keys.Left to 1, Keys.Home to 0, Keys.Left to 0, Keys.End to 3)) {
            window.window.keyDown(key)
            window.renderFrame()
            assertEquals(day, view.day, "after $key")
        }
    }

    @Test
    fun barsGlideToNewValues() {
        val view = Week()
        val window = open(view)
        // Up, on from nothing, and down to nothing.
        view.values = listOf(10f, 10f, 5f, 0f)
        repeat(4) { window.advance(16); window.renderFrame() }
        for ((bar, way) in listOf(0 to 51f..99f, 2 to 5f..49f, 3 to 5f..24f)) {
            assertTrue(window.bar(bar).height in way, "bar $bar on its way: ${window.bar(bar).height}")
        }
        repeat(10) { window.advance(16); window.renderFrame() }
        assertEquals(listOf(100f, 100f, 50f, 4f), (0..3).map { window.bar(it).height })
    }

    @Test
    fun aScreenReaderHearsEachBar() {
        val bars = open(Week()).semantics().nodes.filter { it.role == Role.RadioButton }
        assertEquals(listOf("Mon, 5", "Tue, 10", "Wed, 0", "Thu, 2.5"), bars.map { it.label })
        assertEquals(listOf<Boolean?>(false, true, false, false), bars.map { it.checked })
        val still = open(Week(labels = listOf("0:00", "12:00"), choosable = false)).semantics().nodes
        assertEquals(listOf<String?>("5", "10", "0", "2.5"), still.filter { it.role == Role.Image }.map { it.label })
    }
}
