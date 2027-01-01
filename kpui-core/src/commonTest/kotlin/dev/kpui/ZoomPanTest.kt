package dev.kpui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the zoom container's test view keeps: the pager's page and what gestures pressed. */
private class ZoomView(private val content: ZoomView.(ZoomView) -> Element) : View() {
    var page by state(0)

    /** The pages a release reported, in order. */
    val changes = ArrayList<Int>()

    /** Whether the box the test watches was pressed. */
    var pressed = false

    override fun render(): Element = content(this)
}

class ZoomPanTest {
    private fun window(content: ZoomView.(ZoomView) -> Element): Triple<Window, ZoomView, FakeHost> {
        val host = FakeHost()
        val view = ZoomView(content)
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(200f, 200f, 1f, 0L)
        return Triple(window, view, host)
    }

    /** Draws at [millis]; settles and other animations run on the time the frame is drawn with. */
    private fun Window.redraw(millis: Long = 0L): Scene {
        testNanos = millis * 1_000_000L
        return draw(200f, 200f, 1f, millis * 1_000_000L)
    }

    /** The box the block of [color] paints at. */
    private fun Scene.block(color: Color): Rect =
        ops.filterIsInstance<DrawOp.Quad>().first { it.fill == color }.bounds

    private fun Scene.textXs(): Map<String, Float> =
        ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to it.x }

    private val red = rgba(204, 0, 0, 1f)
    private val blue = rgba(0, 0, 204, 1f)
    private val green = rgba(0, 204, 0, 1f)

    /** Two 100 by 200 px boxes side by side, what the zoom's numbers are read off of. They
     * fill the container's height, so a zoomed frame's drawing still reaches the window: a
     * kept frame whose drawing lies wholly outside the clip is left out of the scene (the
     * picture a zoom shows always covers its box, so a real content does not run into this). */
    private fun blocks(): Div.() -> Unit = {
        row()
        div { w(100.px); h(200.px); bg(red) }
        div { w(100.px); h(200.px); bg(blue) }
    }

    // -----------------------------------------------------------------------------------------
    // The pinch
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPinchZoomsAboutThePointBetweenTheFingers() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()

        // Fingers 20 px apart at (90..110, 100), opened to 60 px about the same middle: the
        // content point the fingers held stays under them, so the boxes grow by three and the
        // middle moves to keep the point where it was.
        window.touchDown(0, 90f, 100f, 0L)
        window.touchDown(1, 110f, 100f, 16L)
        window.touchMove(0, 70f, 100f, 32L)
        window.touchMove(1, 130f, 100f, 48L)
        val scene = window.redraw(48L)

        // Zoom 3: the boxes are thrice as wide, and the content point the fingers held (the
        // middle of the two boxes) stands where their middle is, at (100, 100).
        val redBox = scene.block(red)
        val blueBox = scene.block(blue)
        assertEquals(300f, redBox.width, "the red box is thrice as wide")
        assertEquals(-200f, redBox.x)
        assertEquals(100f, blueBox.x, "the held point stays between the fingers")
    }

    @Test
    fun aPinchStopsAtItsTopAndAtItsBottom() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()

        // Opened far past the top: the zoom stops at 5, the boxes grow to 500.
        window.touchDown(0, 90f, 100f, 0L)
        window.touchDown(1, 110f, 100f, 16L)
        window.touchMove(0, 0f, 100f, 32L)
        window.touchMove(1, 200f, 100f, 48L)
        assertEquals(500f, window.redraw(48L).block(red).width)

        window.touchUp(0, 0f, 100f, 64L)
        window.touchUp(1, 200f, 100f, 64L)
        window.redraw(300L)

        // Closed far past the bottom: the zoom stops at 1, nothing shows smaller than laid out.
        window.touchDown(0, 0f, 100f, 400L)
        window.touchDown(1, 200f, 100f, 416L)
        window.touchMove(0, 90f, 100f, 432L)
        window.touchMove(1, 110f, 100f, 448L)
        val scene = window.redraw(448L)
        assertEquals(100f, scene.block(red).width)
        assertEquals(0f, scene.block(red).x, "at a zoom of 1 the content paints as it is laid out")
    }

    @Test
    fun aDoubleTapZoomsAboutTheTapAndASecondGoesBack() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()

        // Two taps at (120, 120): the zoom goes to 2.5, holding the tapped point, whose pan the
        // range's edge may clamp.
        window.touchDown(0, 120f, 120f, 0L)
        window.touchUp(0, 120f, 120f, 16L)
        window.touchDown(0, 120f, 120f, 32L)
        window.touchUp(0, 120f, 120f, 48L)
        val zoomed = window.redraw(600L)

        // The tap was 20 px right and down of the middle: pan 30 each way towards the top left.
        assertEquals(250f, zoomed.block(red).width, "the zoom is 2.5")
        assertEquals(-180f, zoomed.block(red).x)
        assertEquals(-180f, zoomed.block(red).y)

        // A second double tap, well after the first, glides back to the laid-out size.
        window.touchDown(0, 120f, 120f, 1_000L)
        window.touchUp(0, 120f, 120f, 1_016L)
        window.touchDown(0, 120f, 120f, 1_032L)
        window.touchUp(0, 120f, 120f, 1_048L)
        val back = window.redraw(1_600L)
        assertEquals(0f, back.block(red).x)
        assertEquals(0f, back.block(red).y)
        assertEquals(100f, back.block(red).width)
    }

    // -----------------------------------------------------------------------------------------
    // The mouse
    // -----------------------------------------------------------------------------------------

    private val ctrl = Modifiers(control = true)

    @Test
    fun theWheelWithCtrlZoomsAboutThePointer() {
        val reported = ArrayList<Float>()
        val (window, _, _) = window { _ -> zoomPan(maxZoom = 3f, onZoomChange = { reported += it }, block = { h(200.px) }, content = blocks()) }
        window.redraw()

        // A notch away from the user, the pointer 20 px right and down of the middle: a quarter
        // more, glided to, and the point under the pointer stays there.
        assertTrue(window.scroll(120f, 120f, 0f, -48f, ctrl))
        val half = window.redraw(40L)
        assertTrue(half.block(red).width > 100f && half.block(red).width < 125f, "it glides: ${half.block(red).width}")
        val zoomed = window.redraw(600L)
        assertTrue(abs(zoomed.block(red).width - 125f) < 0.01f, "${zoomed.block(red).width}")
        assertTrue(abs(zoomed.block(red).x + 30f) < 0.01f && abs(zoomed.block(red).y + 30f) < 0.01f, "${zoomed.block(red)}")
        assertTrue(abs(reported.single() - 1.25f) < 0.001f, "$reported")

        // Notches that come faster than the glide add up, however large a platform makes one.
        window.scroll(120f, 120f, 0f, -48f, ctrl)
        window.redraw(610L)
        window.scroll(120f, 120f, 0f, -120f, ctrl)
        val more = window.redraw(1_200L)
        // The scene has whole pixels.
        assertTrue(abs(more.block(red).width - 195.3f) < 0.6f, "${more.block(red).width}")
        assertTrue(abs(more.block(red).x + 120f * 0.953f) < 0.6f, "the same point still: ${more.block(red).x}")

        // It stops at the container's most and at the size laid out, where the content lies as at first.
        repeat(5) { window.scroll(120f, 120f, 0f, -48f, ctrl) }
        assertEquals(300f, window.redraw(2_000L).block(red).width)
        repeat(9) { window.scroll(120f, 120f, 0f, 48f, ctrl) }
        val back = window.redraw(3_000L)
        assertEquals(100f, back.block(red).width)
        assertEquals(0f, back.block(red).x)
        assertEquals(1f, reported.last())
    }

    @Test
    fun aTouchpadsPinchZoomsAsTheFingersMove() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()
        // As a browser sends it: the wheel with Ctrl, in steps of a few pixels. No glide: the
        // content is where the fingers are in the same frame.
        repeat(5) { window.scroll(100f, 100f, 0f, -10f, ctrl) }
        val scene = window.redraw()
        assertTrue(abs(scene.block(red).width - 100f * 1.6487f) < 0.6f, "e to the half: ${scene.block(red).width}")
        assertTrue(abs(scene.block(red).x + 64.87f) < 0.6f, "about the middle: ${scene.block(red).x}")
    }

    @Test
    fun theWheelAloneMovesWhatIsZoomedAndIsOthersBeyond() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()
        assertTrue(!window.scroll(100f, 100f, 0f, 48f), "at the size laid out the wheel is not the container's")

        // Zoomed to 2.5 at the middle: the pan's range is 150 each way.
        window.mouseDown(100f, 100f)
        window.mouseUp(100f, 100f)
        window.mouseDown(100f, 100f, clickCount = 2)
        window.mouseUp(100f, 100f, clickCount = 2)
        val zoomed = window.redraw(600L)
        assertEquals(250f, zoomed.block(red).width, "a mouse's double click zooms as a double tap does")
        assertEquals(-150f, zoomed.block(red).y)

        // The wheel scrolls down and to the side, to the content's end and no further.
        assertTrue(window.scroll(100f, 100f, 0f, 48f))
        assertTrue(window.scroll(100f, 100f, 20f, 0f))
        val moved = window.redraw(600L)
        assertEquals(-198f, moved.block(red).y)
        assertEquals(-170f, moved.block(red).x)
        repeat(3) { window.scroll(100f, 100f, 0f, 48f) }
        assertEquals(-300f, window.redraw(600L).block(red).y)
        assertTrue(!window.scroll(100f, 100f, 0f, 48f), "at its end the wheel is again what is around's")

        // A second double click goes back.
        window.mouseDown(100f, 100f)
        window.mouseUp(100f, 100f)
        window.mouseDown(100f, 100f, clickCount = 2)
        window.mouseUp(100f, 100f, clickCount = 2)
        assertEquals(100f, window.redraw(1_200L).block(red).width)
    }

    @Test
    fun aDoubleClickStillClicksWhatIsInside() {
        var clicks = 0
        val (window, _, _) = window { _ ->
            zoomPan(block = { h(200.px) }) { div { size(200.px); bg(red); onClick { clicks += it.clickCount } } }
        }
        window.redraw()
        window.mouseDown(100f, 100f)
        window.mouseUp(100f, 100f)
        window.mouseDown(100f, 100f, clickCount = 2)
        window.mouseUp(100f, 100f, clickCount = 2)
        assertEquals(3, clicks, "a click and a second one")
        assertEquals(500f, window.redraw(600L).block(red).width)
    }

    // -----------------------------------------------------------------------------------------
    // The pan
    // -----------------------------------------------------------------------------------------

    @Test
    fun aDragPansRubberBandsAndGlidesBack() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()

        // Zoomed by a double tap at the middle: pan 0, zoom 2.5, the pan's range 150 each way.
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        window.redraw(600L)

        // A drag from the right edge to the left: 190 px, 40 past the range of 150. The rubber
        // band follows at a third of what is past: the pan stands 13 1/3 beyond.
        window.mouseDown(190f, 100f)
        window.mouseMove(0f, 100f)
        val dragged = window.redraw()
        assertEquals(250f, dragged.block(red).width, "the pan does not change the zoom")
        assertTrue(abs(dragged.block(red).x + 313.33f) < 0.5f, "the pan rubber-bands past its edge")

        // The lift glides the pan back to where the content covers the box.
        window.mouseUp(0f, 100f)
        val back = window.redraw(1_100L)
        assertEquals(-300f, back.block(red).x, "the pan glides back to its edge")
    }

    @Test
    fun theRubberBandFollowsAFingerThatMovesInSteps() {
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }, content = blocks()) }
        window.redraw()
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        window.redraw(600L)

        // A drag up of 190 px, 40 past the range of 150, in the many small moves a finger
        // makes: the band stands a third of those 40 beyond, as after one large move, and stays
        // there under a finger that rests.
        window.mouseDown(100f, 190f)
        for (y in 185 downTo 0 step 5) window.mouseMove(100f, y.toFloat())
        window.mouseMove(100f, 0f)
        window.mouseMove(100f, 0f)
        val dragged = window.redraw()
        assertTrue(abs(dragged.block(red).y + 313.33f) < 0.5f, "the band is ${dragged.block(red).y}, not a step's worth")

        // Back within the range the pan follows the finger again, pixel for pixel.
        window.mouseMove(100f, 50f)
        assertTrue(abs(window.redraw().block(red).y + 290f) < 0.5f)
        window.mouseUp(100f, 50f)
    }

    // -----------------------------------------------------------------------------------------
    // What belongs to the pager around it
    // -----------------------------------------------------------------------------------------

    @Test
    fun atZoomOneTheDragBelongsToThePagerAroundIt() {
        val (window, view, _) = window { view ->
            pager(count = 3, page = view.page, onPageChange = { view.changes.add(it) }, block = { h(200.px) }) { index ->
                zoomPan(block = { h(200.px) }) { text("P$index") }
            }
        }
        window.redraw()

        // At a zoom of 1 the container takes nothing: the drag pans the pager's page.
        window.mouseDown(100f, 100f)
        window.mouseMove(60f, 100f)
        val dragged = window.redraw()
        // Without the 3 px that made the press a drag.
        assertEquals(-37f, dragged.textXs()["P0"], "the page follows the finger")
        assertEquals(163f, dragged.textXs()["P1"])
        window.mouseUp(60f, 100f)
        window.redraw(300L)
        assertEquals(emptyList<Int>(), view.changes, "a slow drag back turns no page")
    }

    @Test
    fun zoomedADragPastTheEdgeHandsThePressToThePager() {
        val (window, view, _) = window { view ->
            pager(count = 3, page = view.page, onPageChange = { view.page = it; view.changes.add(it) }, block = { h(200.px) }) { index ->
                zoomPan(block = { h(200.px) }) { text("P$index") }
            }
        }
        window.redraw()

        // Zoomed by a double tap at the middle.
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        window.redraw(600L)

        // Dragged left: first the pan follows within its range, then the content's edge gives
        // the press over. The pager takes it where the finger is: the page stands where it
        // was, and follows from there, without the jump to where the whole drag would put it.
        window.touchDown(0, 190f, 100f, 0L)
        window.touchMove(0, 90f, 100f, 16L)
        window.touchMove(0, 20f, 100f, 32L)
        val handed = window.redraw(32L)
        assertEquals(200f, handed.textXs()["P1"], "the pager adopted the drag without a jump")

        window.touchMove(0, 0f, 100f, 48L)
        assertEquals(180f, window.redraw(48L).textXs()["P1"], "the page follows the finger from there")

        // The flick the drag ends with turns the page, as a page's own drag would.
        window.touchUp(0, 0f, 100f, 64L)
        assertEquals(listOf(1), view.changes)
        assertEquals(0f, window.redraw(800L).textXs()["P1"])
    }

    @Test
    fun aZoomOnALaterPageZoomsWhereThePageIs() {
        val (window, view, _) = window { view ->
            pager(count = 3, page = view.page, onPageChange = { view.page = it }, block = { h(200.px) }) { _ ->
                zoomPan(block = { h(200.px) }, content = blocks())
            }
        }
        window.redraw()
        window.redraw()

        // The second page, shown: its blocks paint where the first page's did.
        view.page = 1
        val shown = window.redraw()
        val red = shown.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == this.red }.map { it.bounds.x }
        assertTrue(0f in red, "the second page's red block stands at the left edge: $red")

        // A double tap in the middle zooms the page about it, as on the first page.
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        val zoomed = window.redraw(600L)
        val reds = zoomed.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == this.red }.map { it.bounds }
        assertTrue(reds.any { it.x == -150f && it.width == 250f }, "zoomed 2.5 about the middle: $reds")
    }

    private class Blocks : View() {
        override fun render(): Element = div { row(); div { w(100.px); h(200.px); bg(rgba(204, 0, 0, 1f)) }; div { w(100.px); h(200.px); bg(rgba(0, 0, 204, 1f)) } }
    }

    @Test
    fun aViewInsideTheZoomZoomsWithIt() {
        // A view kept in its cache cannot move a picture painted at another scale into place:
        // under the zoom its elements paint, and back at 1 they paint as laid out again.
        val blocks = Blocks()
        val (window, _, _) = window { _ -> zoomPan(block = { h(200.px) }) { child(blocks) } }
        window.redraw()
        window.redraw()
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        assertEquals(Rect(-150f, -150f, 250f, 500f), window.redraw(600L).block(red))
        assertEquals(Rect(-150f, -150f, 250f, 500f), window.redraw(700L).block(red), "and stays zoomed")

        window.touchDown(0, 100f, 100f, 800L)
        window.touchUp(0, 100f, 100f, 816L)
        window.touchDown(0, 100f, 100f, 832L)
        window.touchUp(0, 100f, 100f, 848L)
        window.redraw(1_400L)
        assertEquals(Rect(0f, 0f, 100f, 200f), window.redraw(1_500L).block(red), "back at the zoom of 1")
    }

    @Test
    fun aPagerInsideAZoomMovesByZoomedPages() {
        val (window, view, _) = window { view ->
            zoomPan(block = { h(200.px) }) {
                pager(count = 3, page = view.page, onPageChange = { view.page = it }, block = { h(200.px) }) { index ->
                    div { w(200.px); h(200.px); bg(if (index == 1) green else blue) }
                }
            }
        }
        window.redraw()
        window.redraw()
        window.touchDown(0, 100f, 100f, 0L)
        window.touchUp(0, 100f, 100f, 16L)
        window.touchDown(0, 100f, 100f, 32L)
        window.touchUp(0, 100f, 100f, 48L)
        window.redraw(600L)
        view.page = 1
        val scene = window.redraw(700L)
        // The second page, zoomed 2.5 about the middle, covers the window as the first did.
        assertEquals(Rect(-150f, -150f, 500f, 500f), scene.block(green))
    }

    // -----------------------------------------------------------------------------------------
    // What a press grabs
    // -----------------------------------------------------------------------------------------

    @Test
    fun aHitboxFollowsWhatIsPainted() {
        val (window, view, _) = window { view ->
            zoomPan(block = { h(200.px) }) {
                div {
                    ml(60.px); mt(60.px); w(40.px); h(40.px); bg(green)
                    onMouseDown { view.pressed = true }
                }
            }
        }
        window.redraw()

        // Before the zoom the box lies at (60..100); a press at (5, 5) grabs nothing.
        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
        assertEquals(false, view.pressed)

        // Zoomed 2.5 about (120, 120), the box paints at (-30..70): the same press now grabs it.
        window.touchDown(0, 120f, 120f, 100L)
        window.touchUp(0, 120f, 120f, 116L)
        window.touchDown(0, 120f, 120f, 132L)
        window.touchUp(0, 120f, 120f, 148L)
        window.redraw(700L)

        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
        assertEquals(true, view.pressed, "the hitbox moved with the paint")
    }

    // -----------------------------------------------------------------------------------------
    // The translate style
    // -----------------------------------------------------------------------------------------

    @Test
    fun theTranslateStyleMovesThePaintAndTheHitbox() {
        val (window, view, _) = window { view ->
            div {
                div {
                    translate(10.px, 20.px); w(40.px); h(40.px); bg(green)
                    onMouseDown { view.pressed = true }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(10f, scene.block(green).x)
        assertEquals(20f, scene.block(green).y)

        // The box is painted at (10..50, 20..60): a press there grabs it, one where it was
        // laid out does not.
        window.mouseDown(15f, 25f)
        window.mouseUp(15f, 25f)
        assertEquals(true, view.pressed)
        view.pressed = false
        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
        assertEquals(false, view.pressed)
    }

    @Test
    fun anAnimatedTranslateMovesTheBoxAndNotOnlyWhatIsInIt() {
        val blue = rgb(0x0000CC)
        val (window, view, _) = window { view ->
            div {
                div {
                    w(40.px); h(40.px); bg(green)
                    animate(1f, 0) { t -> translate((10f * t).px, (20f * t).px) }
                    onMouseDown { view.pressed = true }
                    div { w(5.px); h(5.px); bg(blue) }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(10f to 20f, scene.block(blue).x to scene.block(blue).y)
        assertEquals(10f to 20f, scene.block(green).x to scene.block(green).y, "the box is where its content is")
        window.mouseDown(45f, 55f)
        window.mouseUp(45f, 55f)
        assertEquals(true, view.pressed, "and takes presses there")
    }

    @Test
    fun theTranslateStyleMovesAText() {
        val (window, _, _) = window { _ -> div { text("T").translate(30.px, 0.px) } }
        assertEquals(30f, window.redraw().textXs()["T"])
    }

    private class Filling : View() {
        override fun render(): Element = div { flex1(); bg(rgba(0, 204, 0, 1f)) }
    }

    @Test
    fun whatAPageAndAZoomHoldFillsThem() {
        // Pages and the zoom are columns: content with flex1() takes their whole box.
        val (window, view, _) = window { view ->
            pager(count = 2, page = view.page, onPageChange = { view.page = it }, block = { h(200.px) }) { _ ->
                zoomPan(block = { flex1() }) { child(Filling()) }
            }
        }
        window.redraw()
        assertEquals(Rect(0f, 0f, 200f, 200f), window.redraw().block(green))
    }

    @Test
    fun aRightPressDoesNotStopTheGlideOfADoubleClick() {
        val (window, _, _) = window { _ -> zoomPan(maxZoom = 2f, block = { h(200.px) }, content = blocks()) }
        fun widthAfter(press: Boolean): Float {
            window.mouseDown(100f, 100f, clickCount = 2)
            window.mouseUp(100f, 100f, clickCount = 2)
            window.redraw(48L)
            if (press) {
                window.mouseDown(100f, 100f, MouseButton.Right)
                window.mouseUp(100f, 100f, MouseButton.Right)
            }
            return window.redraw(2_000L).block(red).width
        }
        window.redraw()
        assertEquals(200f, widthAfter(press = true))
    }
}
