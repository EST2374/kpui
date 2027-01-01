package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the sheet's test view keeps: where the sheet is asked to be, and what it reported. */
private class SheetView(private val content: SheetView.(SheetView) -> Element) : View() {
    var stop by state(0)
    var open by state(true)

    /** The stops a release reported, in order. */
    val reports = ArrayList<Int>()

    /** When true, a report becomes the stop and a throw closes; when false, the view refuses both. */
    var takes = true

    /** How often a finger threw the sheet away. */
    var thrown = 0

    /** What was clicked. */
    val clicks = ArrayList<String>()

    fun report(to: Int) {
        reports += to
        if (takes) stop = to
    }

    fun dismiss() {
        thrown++
        if (takes) open = false
    }

    override fun render(): Element = content(this)
}

/**
 * A sheet 200 px tall at the foot of a window of 200 by 300: its top edge is at 100 when it is
 * all out, at 200 with half of it showing and at 260 with its 40 px of header.
 */
class StandingSheetTest {
    @AfterTest
    fun reset() {
        SystemAppearance.motion = MotionPreference.Full
    }

    private val red = rgba(204, 0, 0, 1f)

    private fun window(content: SheetView.(SheetView) -> Element): Pair<Window, SheetView> {
        val view = SheetView(content)
        val window = Window(FakeHost(), view)
        window.testNanos = 0L
        window.draw(200f, 300f, 1f, 0L)
        return window to view
    }

    private fun Window.redraw(millis: Long): Scene {
        testNanos = millis * 1_000_000L
        return draw(200f, 300f, 1f, millis * 1_000_000L)
    }

    /** Where the sheet's top edge is at [millis], or `null` when nothing of it is painted. */
    private fun Window.top(millis: Long): Float? =
        redraw(millis).ops.filterIsInstance<DrawOp.Quad>().firstOrNull { it.fill == red }?.bounds?.y

    /** Where it is once it stands still, a second after [millis]. */
    private fun Window.rest(millis: Long): Float? {
        redraw(millis)
        return top(millis + 1_000)
    }

    private fun near(expected: Float, actual: Float?, what: String) {
        assertTrue(actual != null && kotlin.math.abs(actual - expected) <= 0.5f, "$what: expected $expected, was $actual")
    }

    /** The sheet with three stops, behind it a box that says when it is clicked. */
    private fun three(onDismiss: Boolean = false, inside: Div.(SheetView) -> Unit = {}) = window { view ->
        div {
            relative(); w(200.px); h(300.px)
            div { absolute(); inset(0.px); onClick { view.clicks += "behind" } }
            standingSheet(
                stops = listOf(40.px, 50.percent, 100.percent), stop = view.stop, onStopChange = { view.report(it) },
                open = view.open, onDismiss = if (onDismiss) ({ view.dismiss() }) else null,
                block = { h(200.px) },
            ) {
                bg(red)
                inside(view)
            }
        }
    }

    /** A finger down at [from], moved to [to] and let go there after a rest: no flick. */
    private fun Window.pull(from: Float, to: Float, at: Long) {
        touchDown(0, 100f, from, at)
        touchMove(0, 100f, (from + to) / 2f, at + 200)
        touchMove(0, 100f, to, at + 400)
        redraw(at + 400)
        touchUp(0, 100f, to, at + 900)
    }

    /** A finger down at [from] that flicks by [by] pixels and lifts at once. */
    private fun Window.flick(from: Float, by: Float, at: Long) {
        touchDown(0, 100f, from, at)
        touchMove(0, 100f, from + by / 2f, at + 16)
        touchMove(0, 100f, from + by, at + 32)
        redraw(at + 32)
        touchUp(0, 100f, from + by, at + 33)
    }

    // -----------------------------------------------------------------------------------------
    // Where it rests
    // -----------------------------------------------------------------------------------------

    @Test
    fun itRestsAtTheStopItIsAskedFor() {
        val (window, view) = three()
        near(260f, window.rest(0), "its header shows")
        view.stop = 1
        near(200f, window.rest(2_000), "half of it")
        view.stop = 2
        near(100f, window.rest(4_000), "all of it")
        view.stop = 7
        near(100f, window.rest(6_000), "a stop it does not have is its last")
    }

    @Test
    fun itComesUpFromBelowTheEdge() {
        val (window, _) = three()
        near(300f, window.top(0), "the first frame has it below the edge")
        val onTheWay = window.top(100)!!
        assertTrue(onTheWay > 260f && onTheWay < 300f, "then it rises: $onTheWay")
        near(260f, window.top(1_000), "to its stop")
    }

    @Test
    fun withoutMotionItIsThereAtOnce() {
        SystemAppearance.motion = MotionPreference.None
        val (window, view) = three()
        near(260f, window.top(0), "at its stop in the first frame")
        view.stop = 2
        near(100f, window.top(16), "and at the next one in the frame after it was asked for")
    }

    @Test
    fun aStopSetFromOutsideGlidesThere() {
        val (window, view) = three()
        window.rest(0)
        view.stop = 2
        window.redraw(2_000)
        val onTheWay = window.top(2_080)!!
        assertTrue(onTheWay > 100f && onTheWay < 260f, "on its way: $onTheWay")
        near(100f, window.top(3_000), "and there")
    }

    @Test
    fun itNeedsAStopAndOneThatSaysHowMuchShows() {
        assertFailsWith<IllegalArgumentException> { standingSheet(emptyList(), 0, {}) {} }
        assertFailsWith<IllegalArgumentException> { standingSheet(listOf(auto), 0, {}) {} }
    }

    // -----------------------------------------------------------------------------------------
    // Under a finger
    // -----------------------------------------------------------------------------------------

    @Test
    fun itFollowsTheFingerFromWhereItStands() {
        val (window, _) = three()
        window.rest(0)
        window.touchDown(0, 100f, 280f, 2_000)
        near(260f, window.top(2_000), "a finger that rests moves nothing")
        // The 8 px that made the press a drag are left out: no jump.
        window.touchMove(0, 100f, 270f, 2_016)
        near(258f, window.top(2_016), "it starts where it stood")
        window.touchMove(0, 100f, 200f, 2_032)
        near(188f, window.top(2_032), "and follows")
    }

    @Test
    fun letGoItGoesToTheNearestStop() {
        val (window, view) = three()
        window.rest(0)
        // 62 px up: 102 px of it show, which is nearest to the half.
        window.pull(280f, 210f, 2_000)
        assertEquals(listOf(1), view.reports)
        near(200f, window.rest(3_000), "half of it shows")
        // A little down from there: still nearest to the half, and nothing to report.
        window.pull(220f, 240f, 5_000)
        assertEquals(listOf(1), view.reports)
        near(200f, window.rest(6_000), "back at the half")
    }

    @Test
    fun aFlickGoesToTheNextStopItsWay() {
        val (window, view) = three()
        window.rest(0)
        window.flick(280f, -60f, 2_000)
        assertEquals(listOf(1), view.reports, "a short flick up takes it one stop up")
        near(200f, window.rest(3_000), "half of it shows")
        window.flick(220f, -60f, 5_000)
        assertEquals(listOf(1, 2), view.reports)
        near(100f, window.rest(6_000), "all of it")
        window.flick(120f, 60f, 8_000)
        assertEquals(listOf(1, 2, 1), view.reports, "and one down takes it one stop down")
        near(200f, window.rest(9_000), "half of it again")
    }

    @Test
    fun aStopTheCallerRefusesIsLeftAgain() {
        val (window, view) = three()
        view.takes = false
        window.rest(0)
        window.pull(280f, 210f, 2_000)
        assertEquals(listOf(1), view.reports, "it asked")
        near(260f, window.rest(3_000), "and went back to the stop it is held at")
    }

    @Test
    fun pastItsStopsItGivesOnlyALittle() {
        val (window, view) = three()
        window.rest(0)
        // Down from its lowest stop: the finger goes 200 px, the sheet less than 20.
        window.touchDown(0, 100f, 270f, 2_000)
        window.touchMove(0, 100f, 290f, 2_016)
        window.touchMove(0, 100f, 470f, 2_032)
        val low = window.top(2_032)!!
        assertTrue(low > 262f && low < 280f, "its header stays: $low")
        window.touchUp(0, 100f, 470f, 2_600)
        near(260f, window.rest(3_000), "let go, it is back")
        assertEquals(emptyList(), view.reports)
        assertEquals(0, view.thrown)
        // Up from its highest: nothing is left of it to show.
        view.stop = 2
        window.rest(5_000)
        window.touchDown(0, 100f, 150f, 7_000)
        window.touchMove(0, 100f, 130f, 7_016)
        window.touchMove(0, 100f, 40f, 7_032)
        near(100f, window.top(7_032), "all out is all there is")
    }

    @Test
    fun aCancelledDragTakesItBack() {
        val (window, view) = three()
        window.rest(0)
        window.touchDown(0, 100f, 280f, 2_000)
        window.touchMove(0, 100f, 260f, 2_016)
        window.touchMove(0, 100f, 150f, 2_032)
        near(138f, window.top(2_032), "under the finger")
        window.cancelPress()
        near(260f, window.rest(3_000), "back where it rested")
        assertEquals(emptyList(), view.reports)
    }

    // -----------------------------------------------------------------------------------------
    // Thrown away
    // -----------------------------------------------------------------------------------------

    @Test
    fun withADismissItIsThrownDownOutOfTheBox() {
        val (window, view) = three(onDismiss = true)
        window.rest(0)
        // Its 40 px of header pulled 30 down and let go of slowly.
        window.pull(270f, 308f, 2_000)
        assertEquals(1, view.thrown)
        assertFalse(view.open)
        window.redraw(3_000)
        assertEquals(null, window.top(4_000), "below the edge nothing of it is painted")
        // Opened, it comes up again.
        view.open = true
        near(260f, window.rest(6_000), "back at its stop")
    }

    @Test
    fun aFlickDownFromItsLowestStopThrowsIt() {
        val (window, view) = three(onDismiss = true)
        window.rest(0)
        window.flick(270f, 60f, 2_000)
        assertEquals(1, view.thrown)
        assertEquals(null, window.rest(3_000))
    }

    @Test
    fun aSlipOfTheFingerThrowsNothing() {
        val (window, view) = three(onDismiss = true)
        window.rest(0)
        window.pull(270f, 290f, 2_000)
        assertEquals(0, view.thrown)
        near(260f, window.rest(3_000), "back at its stop")
    }

    @Test
    fun aThrowTheCallerRefusesBringsItBack() {
        val (window, view) = three(onDismiss = true)
        view.takes = false
        window.rest(0)
        window.pull(270f, 308f, 2_000)
        assertEquals(1, view.thrown, "it asked")
        near(260f, window.rest(3_000), "and stays, since it was not closed")
    }

    @Test
    fun closedFromOutsideItLeavesAndKeepsWhatItHolds() {
        val handle = ScrollHandle()
        val (window, view) = three {
            div {
                h(200.px); overflowYScroll(); trackScroll(handle)
                for (i in 0 until 20) div { h(40.px); shrink0() }
            }
        }
        view.stop = 2
        window.rest(0)
        handle.scrollToY(120f)
        window.rest(2_000)
        view.open = false
        window.redraw(4_000)
        val leaving = window.top(4_080)!!
        assertTrue(leaving > 100f && leaving < 300f, "on its way out: $leaving")
        assertEquals(null, window.top(5_000), "then gone")
        view.open = true
        near(100f, window.rest(7_000), "and back")
        assertEquals(120f, handle.scrollY, "its list is where it was")
    }

    // -----------------------------------------------------------------------------------------
    // What is in it and what is around it
    // -----------------------------------------------------------------------------------------

    @Test
    fun whatIsAboveItStaysUsable() {
        val (window, view) = three()
        window.rest(0)
        // The sheet shows its header; where the rest of it would be, the box behind is clicked.
        window.click(100f, 150f)
        assertEquals(listOf("behind"), view.clicks)
        view.stop = 2
        window.rest(2_000)
        window.click(100f, 150f)
        assertEquals(listOf("behind"), view.clicks, "all out, the sheet is in front there")
    }

    @Test
    fun aDragDoesNotClickWhatItBeganOn() {
        val (window, view) = three { view ->
            div { h(40.px); onClick { view.clicks += "header" } }
        }
        window.rest(0)
        window.pull(280f, 210f, 2_000)
        assertEquals(emptyList(), view.clicks, "the header was dragged, not tapped")
        window.rest(3_000)
        window.touchDown(0, 100f, 210f, 5_000)
        window.touchUp(0, 100f, 211f, 5_050)
        assertEquals(listOf("header"), view.clicks, "a tap is a tap")
    }

    /** A header of 40 px over a list of 20 rows. */
    @Test
    fun aPagerInItLeavesTheWayUpAndDownToTheSheet() {
        val turned = ArrayList<Int>()
        val (window, view) = three {
            pager(count = 3, page = 0, onPageChange = { turned += it }, block = { h(200.px) }) { index -> text("Page $index") }
        }
        view.stop = 1
        near(200f, window.rest(0), "at its middle stop")
        // Up on a page: the sheet rises.
        window.pull(250f, 190f, 2_000)
        near(100f, window.rest(3_000), "risen")
        assertEquals(listOf(2), view.reports)
        assertEquals(emptyList(), turned)
        // To the side: the page turns and the sheet stays.
        window.touchDown(0, 150f, 200f, 5_000)
        window.touchMove(0, 100f, 202f, 5_020)
        window.touchMove(0, 20f, 204f, 5_040)
        window.touchUp(0, 20f, 204f, 5_400)
        near(100f, window.rest(5_400), "where it was")
        assertEquals(listOf(1), turned)
        assertEquals(listOf(2), view.reports)
    }

    private fun withList(handle: ScrollHandle) = three {
        div { h(40.px); shrink0() }
        div {
            flex1(); minH(0.px); overflowYScroll(); trackScroll(handle)
            for (i in 0 until 20) div { h(40.px); shrink0() }
        }
    }

    @Test
    fun itRisesBeforeItsListScrolls() {
        val handle = ScrollHandle()
        val (window, view) = withList(handle)
        view.stop = 1
        window.rest(0)
        // A finger on the list, moving up: the sheet can still rise, so it does.
        window.touchDown(0, 100f, 280f, 2_000)
        window.touchMove(0, 100f, 268f, 2_016)
        window.touchMove(0, 100f, 200f, 2_032)
        assertFalse(window.isTouchScrolling)
        near(128f, window.top(2_032), "the sheet follows")
        assertEquals(0f, handle.scrollY)
        window.touchUp(0, 100f, 200f, 2_600)
        assertEquals(listOf(2), view.reports)
        near(100f, window.rest(3_000), "all out")
        // From there the list scrolls.
        window.touchDown(0, 100f, 280f, 5_000)
        window.touchMove(0, 100f, 268f, 5_016)
        window.touchMove(0, 100f, 230f, 5_032)
        assertTrue(window.isTouchScrolling)
        window.touchUp(0, 100f, 230f, 5_600)
        near(100f, window.rest(6_000), "the sheet stays")
        assertTrue(handle.scrollY > 0f, "the list went: ${handle.scrollY}")
    }

    @Test
    fun itsListScrollsBackBeforeItIsLowered() {
        val handle = ScrollHandle()
        val (window, view) = withList(handle)
        view.stop = 2
        window.rest(0)
        handle.scrollToY(100f)
        window.rest(2_000)
        // Down on a list that is scrolled: the list.
        window.touchDown(0, 100f, 200f, 4_000)
        window.touchMove(0, 100f, 212f, 4_016)
        window.touchMove(0, 100f, 240f, 4_032)
        assertTrue(window.isTouchScrolling)
        window.touchUp(0, 100f, 240f, 4_600)
        near(100f, window.rest(5_000), "the sheet stays")
        // Down on a list at its top: the sheet.
        handle.scrollToY(0f)
        window.rest(7_000)
        window.pull(200f, 290f, 9_000)
        assertEquals(listOf(1), view.reports)
        near(200f, window.rest(10_000), "lowered to its half")
    }

    @Test
    fun theMouseDragsItToo() {
        val (window, view) = three()
        window.rest(0)
        window.mouseDown(100f, 280f)
        window.mouseMove(100f, 270f)
        window.mouseMove(100f, 130f)
        val dragged = window.top(2_000)!!
        assertTrue(dragged < 140f, "under the pointer: $dragged")
        window.mouseUp(100f, 130f)
        assertEquals(listOf(2), view.reports)
        near(100f, window.rest(3_000), "all out")
    }

    @Test
    fun asTallAsWhatItHoldsUnlessToldOtherwise() {
        val (window, _) = window { view ->
            div {
                relative(); w(200.px); h(300.px)
                standingSheet(listOf(100.percent), 0, { view.report(it) }) {
                    bg(red)
                    div { h(120.px) }
                }
            }
        }
        near(180f, window.rest(0), "a sheet of 120 px stands on the foot of its box")
    }
}
