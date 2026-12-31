package dev.kpui

import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Five rows of 40 px in a list; swiping one to the left removes it, to the right marks it. */
private class SwipeRowsView(private val rightToLeft: Boolean = false, private val keeps: Boolean = false, private val ends: Boolean = true) : View() {
    var rows by state(listOf(0, 1, 2, 3, 4))
    val swiped = ArrayList<String>()
    val clicked = ArrayList<Int>()

    override fun render(): Element = div {
        if (rightToLeft) textDirection(TextDirection.Rtl)
        col(); w(200.px); h(120.px)
        list(count = rows.size, key = { rows[it] }, estimatedHeight = 40.px, block = { id("rows"); h(120.px) }) { index ->
            val row = rows[index]
            swipeRow(
                start = SwipeSide(leaves = false, behind = { bg(GREEN) }) { swiped += "read $row" },
                end = if (!ends) null else SwipeSide(behind = { bg(RED) }) {
                    swiped += "gone $row"
                    if (!keeps) rows = rows - row
                },
            ) {
                div { h(40.px); bg(rgba(row, 0, 255, 1f)); onClick { clicked += row } }
            }
        }
    }

    companion object {
        val RED = rgba(204, 0, 0, 1f)
        val GREEN = rgba(0, 153, 0, 1f)
    }
}

class SwipeRowTest {
    @AfterTest
    fun reset() {
        SystemAppearance.motion = MotionPreference.Full
    }

    private fun window(view: SwipeRowsView): Window {
        val window = Window(FakeHost(), view)
        window.testNanos = 0L
        window.draw(200f, 120f, 1f, 0L)
        return window
    }

    private fun Window.redraw(millis: Long): Scene {
        testNanos = millis * 1_000_000L
        return draw(200f, 120f, 1f, millis * 1_000_000L)
    }

    private fun Scene.quad(color: Color): Rect? = ops.filterIsInstance<DrawOp.Quad>().firstOrNull { it.fill == color }?.bounds

    private fun Scene.row(row: Int): Rect? = quad(rgba(row, 0, 255, 1f))

    /** How strong the layer around the coloured ground is. */
    private fun Scene.strength(): Float? = ops.filterIsInstance<DrawOp.PushLayer>().firstOrNull()?.opacity

    /** Frames every 16 ms from [from] to [to]; returns the last. */
    private fun Window.run(from: Long, to: Long): Scene {
        var scene = redraw(from)
        var at = from + 16
        while (at <= to) {
            scene = redraw(at)
            at += 16
        }
        return scene
    }

    /** A finger on the row at [y] goes [by] to the side and rests there. */
    private fun Window.push(y: Float, by: Float, at: Long): Scene {
        touchDown(0, 100f, y, at)
        touchMove(0, 100f + by / 2f, y, at + 100)
        touchMove(0, 100f + by, y, at + 200)
        return run(at + 200, at + 500)
    }

    private fun Window.lift(y: Float, by: Float, at: Long) = touchUp(0, 100f + by, y, at)

    @Test
    fun theRowFollowsTheFingerAndUncoversItsSide() {
        val window = window(SwipeRowsView())
        val pushed = window.push(60f, -50f, 100)
        val row = pushed.row(1)!!
        assertTrue(row.x < -30f && row.x >= -50f, "$row")
        assertEquals(40f, row.y)
        assertEquals(0f, pushed.row(0)!!.x, "the rows beside it stay")
        assertTrue(pushed.quad(SwipeRowsView.RED) != null && pushed.quad(SwipeRowsView.GREEN) == null, "only the side that is free is painted")
        assertTrue(pushed.strength()!! < 0.4f, "faint while letting go brings it back")
        window.lift(60f, -50f, 700)
        val back = window.run(700, 1_500)
        assertEquals(0f, back.row(1)!!.x)
        assertNull(back.quad(SwipeRowsView.RED))
    }

    @Test
    fun aScreenReaderFindsTheRowAndNothingBehindIt() {
        val view = object : View() {
            override fun render(): Element = div {
                swipeRow(
                    start = SwipeSide(leaves = false, behind = { text("Read") }) {},
                    end = SwipeSide(behind = { div { onClick {}; text("Archive") } }) {},
                ) {
                    div { id("row"); h(40.px); onClick {}; text("Anna") }
                }
            }
        }
        val window = Window(FakeHost(), view)
        window.testNanos = 0L
        window.draw(200f, 120f, 1f, 0L)
        fun heard() = window.semantics().let { tree -> tree.nodes.map { it.label } }
        assertEquals(listOf<String?>("Anna"), heard(), "at rest")
        // Not while it shows either: only a finger brings it out, and the same is in the row's menu.
        window.push(20f, -100f, 100)
        assertEquals(listOf<String?>("Anna"), heard(), "pushed aside")
        window.lift(20f, -100f, 700)
        window.run(700, 2_000)
        assertEquals(listOf<String?>("Anna"), heard(), "in its place again")
    }

    @Test
    fun letGoOfFarOutItLeavesAndItsPlaceCloses() {
        val view = SwipeRowsView()
        val window = window(view)
        assertEquals(1f, window.push(60f, -100f, 100).strength()!!, 0.01f)
        window.lift(60f, -100f, 700)
        window.redraw(700)
        assertEquals(emptyList(), view.swiped, "first it goes out")
        val places = ArrayList<Float>()
        var at = 716L
        while (view.swiped.isEmpty() && at < 2_000) {
            window.redraw(at).row(2)?.let { places += it.y }
            at += 16
        }
        assertEquals(listOf("gone 1"), view.swiped)
        assertTrue(places.any { it > 41f && it < 79f }, "the next row moves up: $places")
        assertTrue(places.zipWithNext().all { (before, after) -> after <= before + 0.01f }, "and never back: $places")
        val after = window.run(at, at + 200)
        assertNull(after.row(1))
        assertEquals(Rect(0f, 40f, 200f, 40f), after.row(2), "the next one stands in its place, whole and not pushed")
        assertEquals(listOf("gone 1"), view.swiped, "once")
    }

    @Test
    fun aSideThatOnlyChangesTheRowBringsItBack() {
        val view = SwipeRowsView()
        val window = window(view)
        window.push(20f, 100f, 100)
        window.lift(20f, 100f, 700)
        assertEquals(listOf("read 0"), view.swiped, "as the finger lifts")
        assertEquals(Rect(0f, 0f, 200f, 40f), window.run(700, 1_500).row(0))
    }

    @Test
    fun aRowThatIsKeptComesBack() {
        val view = SwipeRowsView(keeps = true)
        val window = window(view)
        window.push(60f, -100f, 100)
        window.lift(60f, -100f, 700)
        val after = window.run(700, 2_500)
        assertEquals(listOf("gone 1"), view.swiped)
        assertEquals(Rect(0f, 40f, 200f, 40f), after.row(1))
        assertEquals(80f, after.row(2)!!.y)
    }

    @Test
    fun aFlickIsEnoughAndOneBackTakesItBack() {
        val view = SwipeRowsView()
        val window = window(view)
        window.touchDown(0, 150f, 60f, 100)
        for (i in 1..4) window.touchMove(0, 150f - 14f * i, 60f, 100L + 10 * i)
        window.touchUp(0, 94f, 60f, 141)
        window.run(141, 1_200)
        assertEquals(listOf("gone 1"), view.swiped)

        window.push(60f, -100f, 2_000)
        for (i in 1..4) window.touchMove(0, 14f * i, 60f, 2_600L + 10 * i)
        window.touchUp(0, 56f, 60f, 2_641)
        window.run(2_641, 4_000)
        assertEquals(1, view.swiped.size, "thrown back")
    }

    @Test
    fun aSideWithNothingBehindGivesOnlyALittle() {
        val view = SwipeRowsView(ends = false)
        val window = window(view)
        val row = window.push(60f, -150f, 100).row(1)!!
        assertTrue(row.x < 0f && row.x > -SwipeRow.GIVE, "$row")
        window.lift(60f, -150f, 700)
        assertEquals(0f, window.run(700, 1_500).row(1)!!.x)
        assertEquals(emptyList(), view.swiped)
    }

    @Test
    fun fromTheRightTheSidesAreExchanged() {
        val view = SwipeRowsView(rightToLeft = true)
        val window = window(view)
        assertTrue(window.push(60f, -100f, 100).quad(SwipeRowsView.GREEN) != null)
        window.lift(60f, -100f, 700)
        assertEquals(listOf("read 1"), view.swiped)
        window.run(700, 1_500)
        window.push(60f, 100f, 2_000)
        window.lift(60f, 100f, 2_600)
        window.run(2_600, 4_000)
        assertEquals(listOf("read 1", "gone 1"), view.swiped)
    }

    @Test
    fun theListStillScrollsAndTheRowIsStillClicked() {
        val view = SwipeRowsView()
        val window = window(view)
        window.touchDown(0, 100f, 60f, 100)
        window.touchUp(0, 100f, 60f, 150)
        assertEquals(listOf(1), view.clicked)
        window.touchDown(0, 100f, 100f, 1_000)
        for (i in 1..5) window.touchMove(0, 100f, 100f - 12f * i, 1_000L + 50 * i)
        val scrolled = window.redraw(1_250)
        assertTrue(scrolled.row(1)!!.y < 20f, "${scrolled.row(1)}")
        assertEquals(0f, scrolled.row(1)!!.x)
        window.touchUp(0, 100f, 40f, 1_600)
        window.push(60f, -100f, 3_000)
        window.lift(60f, -100f, 3_600)
        window.run(3_600, 5_000)
        assertEquals(listOf(1), view.clicked, "a swipe is no click")
    }

    @Test
    fun withoutMotionItIsGoneAtOnce() {
        SystemAppearance.motion = MotionPreference.None
        val view = SwipeRowsView()
        val window = window(view)
        window.push(60f, -100f, 100)
        window.lift(60f, -100f, 700)
        val after = window.redraw(700)
        assertEquals(listOf("gone 1"), view.swiped)
        assertEquals(40f, after.row(2)!!.y)
        assertTrue(abs(after.row(2)!!.x) < 0.01f)
    }
}
