package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the pager's pages were built from, and what the test's view made of the reports. */
private class PagerView(private val content: PagerView.(PagerView) -> Element) : View() {
    var page by state(0)

    /** The pages a release reported, in order. */
    val changes = ArrayList<Int>()

    /** When true, a report becomes the page; when false, the view refuses it. */
    var takesReports = true

    override fun render(): Element = content(this)
}

class PagerTest {
    private fun window(content: PagerView.(PagerView) -> Element): Triple<Window, PagerView, FakeHost> {
        val host = FakeHost()
        val view = PagerView(content)
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(200f, 200f, 1f, 0L)
        return Triple(window, view, host)
    }

    /** Draws at [millis]; the pager's settles run on the time the frame is drawn with. */
    private fun Window.redraw(millis: Long = 0L): Scene {
        testNanos = millis * 1_000_000L
        return draw(200f, 200f, 1f, millis * 1_000_000L)
    }

    /**
     * Draws a frame every 16 ms for as long as the window asks for one, as a host does, and
     * answers the last frame drawn: what stays on the screen once the pager is still.
     */
    private fun Window.settleAsAHostDraws(host: FakeHost, from: Long): Scene {
        var t = from
        var scene = redraw(t)
        var frames = 0
        while (frames++ < 100) {
            val asked = host.frames
            t += 16L
            val next = redraw(t)
            scene = next
            if (host.frames == asked) break
        }
        return scene
    }

    private fun Scene.pageXs(): Map<String, Float> =
        ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to it.x }

    private class PageView(private val index: Int) : View() {
        override fun render(): Element = div { text("V$index") }
    }

    @Test
    fun aPageThatIsAViewFollowsTheDrag() {
        // A view kept in its cache is placed where the pager's row paints it.
        val pages = List(3) { PageView(it) }
        val (window, _, _) = window { view ->
            pager(count = 3, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                child(pages[index])
            }
        }
        window.redraw()
        window.redraw()
        window.mouseDown(100f, 100f)
        window.mouseMove(60f, 100f)
        val dragged = window.redraw()
        // The 3 px that made the press a drag are left out.
        assertEquals(-37f, dragged.pageXs()["V0"], "a kept view moves with the drag")
        assertEquals(163f, dragged.pageXs()["V1"])
        window.mouseMove(40f, 100f)
        val further = window.redraw()
        assertEquals(-57f, further.pageXs()["V0"], "and keeps moving")
    }

    @Test
    fun aPagerRenderedAgainBuildsItsPagesFromTheNewContent() {
        var label = "A"
        val (window, view, _) = window { view ->
            val shown = label
            pager(count = 3, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                text("$shown$index")
            }
        }
        assertEquals(0f, window.redraw().pageXs()["A0"])
        label = "B"
        view.notify()
        val again = window.redraw().pageXs()
        assertEquals(0f, again["B0"], "the pages show what the new render says: $again")
        assertEquals(null, again["A0"])
    }

    @Test
    fun aSwipeDoesNotClickWhatItBeganOn() {
        val clicks = ArrayList<Int>()
        val (window, view, _) = window { view ->
            pager(count = 3, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                div { size(200.px); onClick { clicks += index }; text("Page $index") }
            }
        }
        // The page follows the finger, so what it pressed is still under it when it lifts after a rest.
        fun swipe(from: Float, to: Float, at: Long) {
            window.touchDown(0, from, 30f, at)
            window.redraw(at)
            window.touchMove(0, (from + to) / 2f, 30f, at + 200)
            window.redraw(at + 200)
            window.touchMove(0, to, 30f, at + 400)
            window.redraw(at + 400)
            window.touchUp(0, to, 30f, at + 900)
        }
        swipe(150f, 20f, 1_000)
        assertEquals(1, view.page)
        assertEquals(emptyList(), clicks, "a page that turned was not tapped")
        window.redraw(3_000)
        window.redraw(4_000)
        swipe(100f, 40f, 5_000)
        assertEquals(1, view.page)
        assertEquals(emptyList(), clicks, "nor one that was let go of halfway")
        window.redraw(7_000)
        window.redraw(8_000)
        swipe(30f, 33f, 9_000)
        assertEquals(listOf(1), clicks, "a finger that trembles taps")
    }

    private fun turning() = window { view ->
        pager(count = 9, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index -> text("Page $index") }
    }

    @Test
    fun whereTheFingerLiftsCountsWithoutAMoveThere() {
        val (window, view, _) = turning()
        window.touchDown(0, 180f, 30f, 1_000)
        window.touchMove(0, 120f, 30f, 1_300)
        window.touchUp(0, 40f, 30f, 2_500)
        assertEquals(1, view.page, "past the middle where it lifted")
        window.redraw(3_000)
        window.redraw(4_000)
        // Nothing at all between the touch and the lift.
        window.touchDown(0, 180f, 30f, 5_000)
        window.touchUp(0, 40f, 30f, 6_500)
        assertEquals(2, view.page)
    }

    @Test
    fun aFlickThatCatchesThePagerOnItsWayTurnsTheNextPage() {
        val (window, view, _) = turning()
        fun flick(by: Float, at: Long) {
            window.touchDown(0, 100f, 30f, at)
            for (step in 1..3) window.touchMove(0, 100f + by * step / 3f, 30f, at + step * 10)
            window.touchUp(0, 100f + by, 30f, at + 30)
            window.redraw(at + 31)
        }
        window.redraw(1_000)
        // A short way each time, begun long before the page before it is in place.
        for (n in 0 until 4) flick(-30f, 1_000L + n * 60)
        assertEquals(4, view.page)
        for (n in 0 until 3) flick(30f, 1_300L + n * 60)
        assertEquals(1, view.page, "and back")
    }

    // -----------------------------------------------------------------------------------------
    // What is shown and what is built
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPagerShowsItsPageAndBuildsOnlyThePagesNearIt() {
        val built = mutableSetOf<Int>()
        val (window, _, _) = window { view ->
            pager(count = 10_000, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                built.add(index)
                text("Page $index")
            }
        }
        val scene = window.redraw()
        assertTrue(built.all { it in 0..1 } && built.isNotEmpty(), "built $built at first")
        val xs = scene.pageXs()
        assertEquals(0f, xs["Page 0"])
        assertEquals(200f, xs["Page 1"], "the next page stands beside this one, out of sight")

        built.clear()
        window.redraw()
        assertEquals(0, built.size, "pages that stay in the window are kept, with their layout")
    }

    @Test
    fun aPagerNarrowerThanTheWindowTakesItsOwnWidth() {
        // Beside something, and with a page that fills its width: the pages were built as wide as
        // the window before the first paint, and have to be laid out again at the pager's width.
        val widths = HashMap<String, Float>()
        val (window, _, host) = window { view ->
            div {
                row(); sizeFull()
                div { w(60.px); hFull() }
                pager(5, view.page, onPageChange = { view.page = it }, block = { flex1(); hFull() }) { index ->
                    row()
                    for (half in 0..1) div { id("half-$half"); flex1(); canvas({ sizeFull() }) { widths["$index-$half"] = width } }
                }
            }
        }
        window.settleAsAHostDraws(host, 0L)
        assertEquals(70f, widths["0-0"])
        assertEquals(70f, widths["0-1"])
    }

    @Test
    fun aControlledPageJumpsAndBuildsOnlyItsWindow() {
        val built = mutableSetOf<Int>()
        val (window, view, _) = window { view ->
            pager(count = 10_000, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                built.add(index)
                text("Page $index")
            }
        }
        window.redraw()
        built.clear()
        view.page = 9_000
        val scene = window.redraw()
        assertTrue(built.all { it in 8_999..9_001 }, "built $built for page 9000")
        assertEquals(0f, scene.pageXs()["Page 9000"])
    }

    // -----------------------------------------------------------------------------------------
    // The drag
    // -----------------------------------------------------------------------------------------

    @Test
    fun aDragFollowsTheFingerAndASlowReleaseGoesBack() {
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw()
        window.mouseDown(100f, 100f)
        window.mouseMove(60f, 100f)
        // Page 1 has come as far towards the pager's left edge as the mouse went since the
        // press became a drag, 3 px after it.
        assertEquals(163f, window.redraw().pageXs()["Page 1"])
        window.mouseUp(60f, 100f)
        // Without a flick the pager keeps the page the position is less than half into, and
        // glides back within its settle time.
        assertEquals(200f, window.redraw(360L).pageXs()["Page 1"])
        assertEquals(0f, window.redraw(360L).pageXs()["Page 0"])
        assertEquals(emptyList<Int>(), view.changes, "going back reports nothing")
    }

    @Test
    fun aReleaseToAnotherPageIsFeltAndGoingBackIsNot() {
        val (window, view, host) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw()
        window.mouseDown(100f, 100f)
        window.mouseMove(60f, 100f)
        window.mouseUp(60f, 100f)
        window.redraw(200L)
        assertEquals(emptyList(), host.haptics, "back to the same page")
        window.mouseDown(150f, 100f)
        window.mouseMove(40f, 100f)
        window.mouseUp(40f, 100f)
        assertEquals(listOf(Haptic.Tick), host.haptics)
    }

    @Test
    fun aDragPastHalfTurnsThePageWhenTheCallerTakesIt() {
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw()
        // Dragged a hundred and ten of the two hundred pixels: the position is 0.55, past half.
        window.mouseDown(150f, 100f)
        window.mouseMove(40f, 100f)
        window.mouseUp(40f, 100f)
        assertEquals(listOf(1), view.changes)
        // The caller took the report: the settle lands on page 1 and stays there.
        assertEquals(0f, window.redraw(300L).pageXs()["Page 1"])
    }

    @Test
    fun aReleaseTheCallerRefusesSnapsBack() {
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw()
        // Dragged past half, as above: the release reports the page it decided on.
        window.mouseDown(150f, 100f)
        window.mouseMove(40f, 100f)
        window.mouseUp(40f, 100f)
        assertEquals(listOf(1), view.changes, "the release reported the page")
        // The view kept page 0: the pager goes back to what it was told.
        val back = window.redraw(300L).pageXs()
        assertEquals(0f, back["Page 0"])
        assertEquals(200f, back["Page 1"])
        assertEquals(0, view.page, "the view's page is the pager's to read, not to write")
    }

    @Test
    fun aFlickTurnsThePageHoweverShortItWas() {
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw(0L)
        // A finger that flicks left: down, two quick moves, up within 48 ms.
        window.touchDown(0, 100f, 100f, 0L)
        window.touchMove(0, 90f, 100f, 16L)
        window.touchMove(0, 50f, 100f, 32L)
        window.touchUp(0, 40f, 100f, 48L)
        assertEquals(listOf(1), view.changes)
        // The settle glides the rest of the way, and is over within its longest time.
        val midway = window.redraw(60L).pageXs()["Page 1"]!!
        assertTrue(midway in 0f..200f, "page 1 gliding at $midway")
        assertEquals(0f, window.redraw(400L).pageXs()["Page 1"])
    }

    @Test
    fun aPageGoesOnAsFastAsTheFingerWas() {
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw(0L)
        window.mouseDown(150f, 100f)
        window.mouseMove(40f, 100f)
        assertEquals(93f, window.redraw(16L).pageXs()["Page 1"])
        window.withReleaseVelocity(-500f, 0f) { window.mouseUp(40f, 100f) }
        // 4 px in 8 ms are the finger's. A glide of a fixed length began four times as fast.
        val moved = 93f - window.redraw(24L).pageXs()["Page 1"]!!
        assertTrue(moved in 3.5f..8f, "moved $moved px")
        assertEquals(0f, window.redraw(400L).pageXs()["Page 1"])
    }

    @Test
    fun aFlickForwardLandsOnItsPageWhenTheWindowMovesAtTheEnd() {
        // From page 2 the pages built are 1 to 3; the glide to page 3 ends with the window
        // moved to 2 to 4 in its last frame, which must lay the kept pages out again.
        val (window, view, host) = window { view ->
            pager(count = 10, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        view.page = 2
        window.redraw(0L)
        assertEquals(0f, window.redraw(0L).pageXs()["Page 2"])
        window.touchDown(0, 100f, 100f, 0L)
        window.touchMove(0, 90f, 100f, 16L)
        window.touchMove(0, 50f, 100f, 32L)
        window.touchUp(0, 40f, 100f, 48L)
        assertEquals(listOf(3), view.changes)
        val xs = window.settleAsAHostDraws(host, from = 48L).pageXs()
        assertEquals(0f, xs["Page 3"], "page 3 where the pager is: $xs")
    }

    @Test
    fun aFlickForwardLandsOnAPageOfViewsInAZoom() {
        val pages = List(10) { PageView(it) }
        val (window, view, host) = window { view ->
            pager(count = 10, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                zoomPan(block = { flex1() }) { child(pages[index]) }
            }
        }
        view.page = 2
        window.redraw(0L)
        window.redraw(0L)
        window.touchDown(0, 100f, 100f, 0L)
        window.touchMove(0, 90f, 100f, 16L)
        window.touchMove(0, 50f, 100f, 32L)
        window.touchUp(0, 40f, 100f, 48L)
        assertEquals(listOf(3), view.changes)
        val xs = window.settleAsAHostDraws(host, from = 48L).pageXs()
        assertEquals(0f, xs["V3"], "page 3 where the pager is: $xs")
    }

    @Test
    fun atTheEdgesThePagerStays() {
        val (window, view, _) = window { view ->
            pager(count = 2, page = view.page, onPageChange = { view.report(it) }, block = { h(200.px) }) { index ->
                text("Page $index")
            }
        }
        window.redraw()
        // Dragged right on the first page: there is nothing before it.
        window.mouseDown(100f, 100f)
        window.mouseMove(160f, 100f)
        assertEquals(0f, window.redraw().pageXs()["Page 0"])
        window.mouseUp(160f, 100f)
        window.redraw(300L)
        assertEquals(emptyList<Int>(), view.changes)

        // Flicked right on the first page: the flick has no page to go to either.
        window.touchDown(1, 100f, 100f, 0L)
        window.touchMove(1, 120f, 100f, 16L)
        window.touchUp(1, 150f, 100f, 32L)
        assertEquals(emptyList<Int>(), view.changes, "a flick at the edge reports nothing")
        assertEquals(0f, window.redraw(300L).pageXs()["Page 0"])
    }

    // -----------------------------------------------------------------------------------------
    // The pages' elements
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPageIsBuiltOnceWhileItStaysNearThePosition() {
        val builds = HashMap<Int, Int>()
        val (window, view, _) = window { view ->
            pager(count = 6, page = view.page, onPageChange = { view.take(it) }, block = { h(200.px) }) { index ->
                builds[index] = (builds[index] ?: 0) + 1
                text("Page $index")
            }
        }
        window.redraw()
        // Drags that go back to page 0 render nothing: the pages the pager has stay built,
        // however far the row moves and however often it is laid out and painted.
        window.mouseDown(150f, 100f)
        window.mouseMove(120f, 100f)
        window.redraw()
        window.mouseMove(60f, 100f)
        window.redraw()
        window.mouseMove(140f, 100f)
        window.mouseUp(140f, 100f)
        window.redraw(300L)
        assertEquals(1, builds[0], "page 0 was built ${builds[0]} times")
        assertEquals(1, builds[1], "page 1 was built ${builds[1]} times")

        // A page from outside renders the view again: its pager builds the pages of its window
        // from its own content, once each.
        builds.clear()
        view.page = 3
        window.redraw(300L)
        window.redraw(300L)
        assertEquals(setOf(2, 3, 4), builds.keys)
        assertTrue(builds.values.all { it == 1 }, "built $builds")
    }

    // -----------------------------------------------------------------------------------------
    // A wheel and a touchpad
    // -----------------------------------------------------------------------------------------

    private fun wheelWindow(page: Div.(Int) -> Unit = { text("Page $it") }) = window { view ->
        pager(count = 4, page = view.page, onPageChange = { if (view.takesReports) view.take(it) else view.report(it) }, block = { h(200.px) }, content = page)
    }

    /** Scrolls sideways by each of [steps], one every 16 ms from [at] on; answers when the last came. */
    private fun Window.wheel(at: Long, vararg steps: Float): Long {
        var t = at
        for (step in steps) {
            t += 16L
            redraw(t)
            scroll(100f, 100f, step, 0f)
        }
        return t
    }

    @Test
    fun twoFingersSidewaysTurnOnePage() {
        val (window, view, host) = wheelWindow()
        window.redraw()
        // The pages follow what is not a page yet.
        var t = window.wheel(0L, 20f)
        assertEquals(-20f, window.redraw(t).pageXs()["Page 0"])
        t = window.wheel(t, 20f, 20f)
        assertEquals(1, view.page)
        // The rest of a long swipe turns no other.
        t = window.wheel(t, 60f, 80f, 80f, 60f, 40f, 20f, 5f)
        assertEquals(listOf(1), view.changes)
        assertEquals(0f, window.settleAsAHostDraws(host, t).pageXs()["Page 1"])
        // The next one does, and one to the left goes back.
        t = window.wheel(t + 400L, 30f, 30f)
        assertEquals(2, view.page)
        t = window.wheel(t + 400L, -30f, -30f)
        assertEquals(listOf(1, 2, 1), view.changes)
        assertEquals(0f, window.settleAsAHostDraws(host, t).pageXs()["Page 1"])
    }

    @Test
    fun aSecondSwipeCatchesThePageOnItsWay() {
        val (window, view, host) = wheelWindow()
        window.redraw()
        window.wheel(0L, 60f)
        assertEquals(1, view.page)
        val t = window.wheel(210L, 60f)
        assertEquals(2, view.page)
        assertEquals(0f, window.settleAsAHostDraws(host, t).pageXs()["Page 2"])
    }

    @Test
    fun aLittleSidewaysGoesBackByItself() {
        val (window, view, host) = wheelWindow()
        window.redraw()
        val t = window.wheel(0L, 30f)
        assertEquals(-30f, window.redraw(t).pageXs()["Page 0"])
        assertEquals(0f, window.settleAsAHostDraws(host, t).pageXs()["Page 0"], "nobody lifts a finger from a wheel")
        assertEquals(emptyList(), view.changes)
        // Once it stands still it asks for no more frames.
        val asked = host.frames
        window.redraw(5_000L)
        window.redraw(5_016L)
        assertEquals(asked, host.frames)
    }

    @Test
    fun aRefusedWheelSeesThePagesGoBack() {
        val (window, view, host) = wheelWindow()
        view.takesReports = false
        window.redraw()
        val t = window.wheel(0L, 60f)
        assertEquals(listOf(1), view.changes)
        assertEquals(0, view.page)
        view.notify()
        assertEquals(0f, window.settleAsAHostDraws(host, t).pageXs()["Page 0"])
    }

    @Test
    fun aWheelAtTheEndIsForWhatIsAround() {
        val (window, view, _) = wheelWindow()
        window.redraw()
        assertFalse(window.scroll(100f, 100f, -60f, 0f), "there is no page before the first")
        assertFalse(window.scroll(100f, 100f, 0f, 60f), "up and down is not the pager's")
        assertTrue(window.scroll(100f, 100f, 60f, 0f))
        assertEquals(listOf(1), view.changes)
    }

    @Test
    fun aListOnThePageScrollsAfterFingersThatDriftSideways() {
        val (window, view, _) = wheelWindow {
            div { id("list"); h(200.px); overflowYScroll(); div { h(1000.px); shrink0() } }
        }
        window.redraw()
        assertTrue(window.scroll(100f, 100f, 4f, 1f))
        assertTrue(window.scroll(100f, 100f, 1f, 30f))
        // From here on the gesture is the list's, and drifting far does not turn the page.
        repeat(4) { window.scroll(100f, 100f, 30f, 10f) }
        window.redraw()
        assertEquals(emptyList(), view.changes)
    }

    @Test
    fun whatScrollsSidewaysOnThePageKeepsItsGestureAtItsEnd() {
        val (window, view, _) = wheelWindow {
            div { id("wide"); row(); h(200.px); overflowXScroll(); div { w(260.px); shrink0() } }
        }
        window.redraw()
        val t = window.wheel(0L, 40f, 40f, 40f, 40f, 40f)
        assertEquals(emptyList(), view.changes, "the page was not meant")
        window.wheel(t + 600L, 40f, 40f)
        assertEquals(listOf(1), view.changes, "a new gesture at the end is")
    }

    @Test
    fun aRightPressDoesNotStopThePagesOnTheirWay() {
        val (window, view, host) = window { view ->
            div {
                pager(count = 3, page = view.page, onPageChange = { view.take(it) }, block = { h(100.px) }) { index -> text("p$index") }
            }
        }
        window.mouseDown(150f, 50f)
        window.mouseMove(20f, 50f)
        window.mouseUp(20f, 50f)
        assertEquals(1, view.page)
        window.redraw(16L)
        window.redraw(48L)
        window.mouseDown(100f, 50f, MouseButton.Right)
        // Let go of below the pager, which does not hear of it.
        window.mouseUp(100f, 150f, MouseButton.Right)
        assertEquals(0f, window.settleAsAHostDraws(host, 48L).pageXs()["p1"])
    }

    // -----------------------------------------------------------------------------------------
    // The snap's rule, on its own
    // -----------------------------------------------------------------------------------------

    @Test
    fun theSnapTakesTheFlickFirstAndTheDistanceSecond() {
        assertEquals(0, snapTarget(0.2f, 0f, 50f, 10))
        assertEquals(1, snapTarget(0.6f, 0f, 50f, 10))
        assertEquals(4, snapTarget(3.0f, -100f, 50f, 10), "a flick left turns one page")
        assertEquals(2, snapTarget(3.0f, 100f, 50f, 10), "a flick right goes back one page")
        assertEquals(9, snapTarget(9.0f, -100f, 50f, 10), "the last page is not passed")
        assertEquals(0, snapTarget(0.0f, 100f, 50f, 10), "the first page is not passed")
        assertEquals(5, snapTarget(4.6f, -100f, 50f, 10), "a flick from a dragged position turns one page")
        assertEquals(4, snapTarget(4.6f, 100f, 50f, 10), "a flick back from a dragged position goes to the page before")
    }

    private fun PagerView.report(page: Int) {
        changes.add(page)
    }

    private fun PagerView.take(page: Int) {
        changes.add(page)
        this.page = page
    }
}
