package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** I4 of ROADMAP.md: touch gestures told apart in common code, driven with synthetic times. */
class TouchTest {
    private class Content(private val content: () -> Element) : View() {
        override fun render(): Element = content()
    }

    private val log = ArrayList<String>()
    private val host = FakeHost()

    private fun window(content: () -> Element): Window {
        val window = Window(host, Content(content))
        window.testNanos = 0L
        window.draw(200f, 400f)
        return window
    }

    /** Moves the window's clock and draws, as a host's frame would after that much time. */
    private fun Window.after(millis: Long) {
        testNanos += millis * 1_000_000L
        draw(200f, 400f)
    }

    /** A list of 40 rows of 40 points in a box of 200, which [handle] reads. */
    private fun list(handle: ScrollHandle, onRow: Div.(Int) -> Unit = {}): Element = div {
        div {
            size(200.px); overflowYScroll(); trackScroll(handle)
            for (i in 0 until 40) div { h(40.px); onRow(i) }
        }
    }

    @Test
    fun aTapClicksAndSaysItWasAFinger() {
        val kinds = ArrayList<PointerKind>()
        val window = window { div { size(100.px); onClick { kinds += it.pointer; log += "click" } } }
        window.touchDown(0, 10f, 10f, 0)
        window.touchUp(0, 12f, 11f, 80)
        assertEquals(listOf("click"), log)
        assertEquals(listOf(PointerKind.Touch), kinds)
        // A mouse is still a mouse.
        window.mouseDown(10f, 10f)
        window.mouseUp(10f, 10f)
        assertEquals(PointerKind.Mouse, kinds.last())
    }

    @Test
    fun aDragOverAListScrollsItAndClicksNothing() {
        val handle = ScrollHandle()
        val window = window { list(handle) { onClick { log += "row" } } }
        window.touchDown(0, 50f, 150f, 0)
        window.touchMove(0, 50f, 145f, 10)
        assertEquals(0f, handle.scrollY, "within the slop nothing moves")
        window.touchMove(0, 50f, 100f, 20)
        assertTrue(window.isTouchScrolling)
        window.draw(200f, 400f)
        // From where the finger was when it became a scroll: the slop moves nothing.
        assertEquals(45f, handle.scrollY)
        // Lifted after a pause: no fling, no click.
        window.touchUp(0, 50f, 100f, 400)
        assertFalse(window.isFlinging)
        assertEquals(emptyList(), log)
    }

    @Test
    fun aSidewaysDragOnASliderInAListStaysADrag() {
        val handle = ScrollHandle()
        val moves = ArrayList<Boolean>()
        val window = window {
            list(handle) { i -> if (i == 3) onMouseMove { moves += it.isDragging } }
        }
        window.touchDown(0, 50f, 130f, 0)
        window.touchMove(0, 90f, 132f, 16)
        window.touchMove(0, 120f, 133f, 32)
        assertFalse(window.isTouchScrolling)
        assertEquals(0f, handle.scrollY)
        // The finger arriving is a plain move; after it, the press drags.
        assertEquals(listOf(false, true, true), moves)
        window.touchUp(0, 120f, 133f, 48)
    }

    @Test
    fun aHandlerOnlyForWheelsLeavesTheFingerADrag() {
        // A map: the wheel zooms, a finger moves it.
        val moves = ArrayList<Boolean>()
        val window = window {
            div {
                size(200.px)
                onScrollWheel(fingers = false) { log += "wheel ${it.deltaY}" }
                onMouseMove { moves += it.isDragging }
            }
        }
        window.touchDown(0, 100f, 150f, 0)
        window.touchMove(0, 100f, 120f, 16)
        window.touchMove(0, 100f, 80f, 32)
        assertFalse(window.isTouchScrolling, "nothing scrolls under the finger")
        assertEquals(listOf(false, true, true), moves)
        window.touchUp(0, 100f, 80f, 48)
        assertEquals(emptyList(), log, "the handler heard nothing of the finger")
        // The wheel still reaches it.
        window.scroll(100f, 100f, 0f, 40f)
        assertEquals(listOf("wheel 40.0"), log)

        // The same handler for fingers too takes the drag as a scroll: what the map did before.
        log.clear()
        val taken = window {
            div { size(200.px); onScrollWheel { log += "scroll" } }
        }
        taken.touchDown(0, 100f, 150f, 0)
        taken.touchMove(0, 100f, 120f, 16)
        assertTrue(taken.isTouchScrolling)
        assertEquals(listOf("scroll"), log)
        taken.touchUp(0, 100f, 120f, 32)
    }

    @Test
    fun aFingerOverAHandlerOnlyForWheelsScrollsTheListAroundIt() {
        val handle = ScrollHandle()
        val window = window { list(handle) { i -> if (i == 3) onScrollWheel(fingers = false) { log += "wheel" } } }
        window.touchDown(0, 50f, 150f, 0)
        window.touchMove(0, 50f, 100f, 16)
        assertTrue(window.isTouchScrolling)
        window.draw(200f, 400f)
        assertEquals(50f, handle.scrollY)
        window.touchUp(0, 50f, 100f, 32)
        assertEquals(emptyList(), log)
    }

    @Test
    fun aFastLiftFlingsSlowerAndSlowerUntilItStops() {
        val handle = ScrollHandle()
        val window = window { list(handle) }
        // 30 points every 10 ms: 3000 points a second upwards.
        var y = 190f
        window.touchDown(0, 50f, y, 0)
        for (t in 1..5) {
            y -= 30f
            window.touchMove(0, 50f, y, t * 10L)
        }
        window.touchUp(0, 50f, y, 50)
        assertTrue(window.isFlinging)
        val afterDrag = handle.scrollY
        window.after(16)
        val steps = ArrayList<Float>()
        var last = handle.scrollY
        repeat(20) {
            // Each frame of the fling asks for the next one, as an animation does.
            val frames = host.frames
            window.after(16)
            assertTrue(host.frames > frames, "frame ${steps.size} asked for no next one")
            steps += handle.scrollY - last
            last = handle.scrollY
        }
        assertTrue(steps.first() > 30f, "it goes on at the finger's speed: $steps")
        assertTrue(steps.zipWithNext().all { (a, b) -> b <= a }, "slowing down: $steps")
        assertTrue(handle.scrollY > afterDrag)
        repeat(200) { window.after(16) }
        assertFalse(window.isFlinging, "it stops")
        // About its starting speed over the friction: 3000 / 2.6 points.
        assertEquals(afterDrag + 3000f / 2.6f, handle.scrollY, 60f)
    }

    @Test
    fun aTouchStopsAFling() {
        val handle = ScrollHandle()
        val window = window { list(handle) { onClick { log += "row" } } }
        window.touchDown(0, 50f, 190f, 0)
        for (t in 1..5) window.touchMove(0, 50f, 190f - 30f * t, t * 10L)
        window.touchUp(0, 50f, 40f, 50)
        window.after(16)
        window.after(16)
        assertTrue(window.isFlinging)
        window.touchDown(0, 50f, 100f, 100)
        assertFalse(window.isFlinging)
        val stopped = handle.scrollY
        window.after(16)
        assertEquals(stopped, handle.scrollY)
        window.touchUp(0, 50f, 100f, 150)
    }

    @Test
    fun aFingerThatStaysIsALongPressAndItsLiftNoClick() {
        val moves = ArrayList<Boolean>()
        val handle = ScrollHandle()
        val window = window {
            list(handle) { i ->
                if (i == 2) {
                    onLongPress { log += "long ${it.pointer}" }
                    onClick { log += "click" }
                    onMouseMove { moves += it.isDragging }
                }
            }
        }
        window.touchDown(0, 50f, 100f, 0)
        window.after(300)
        assertEquals(emptyList(), log, "not yet")
        assertEquals(emptyList(), host.haptics)
        window.after(150)
        assertEquals(listOf("long Touch"), log)
        assertEquals(listOf(Haptic.LongPress), host.haptics, "a long press that was taken is felt")
        // What follows is a drag of what was pressed, even over the list that could scroll.
        window.touchMove(0, 50f, 160f, 500)
        assertEquals(0f, handle.scrollY)
        assertTrue(moves.last())
        window.touchUp(0, 50f, 160f, 600)
        assertEquals(listOf("long Touch"), log, "no click after a long press")
    }

    @Test
    fun aFingerThatMovesOrAnElementWithoutTheHandlerHasNoLongPress() {
        val window = window {
            div {
                div { h(40.px); onLongPress { log += "long" } }
                div { h(40.px); onClick { log += "click" } }
            }
        }
        window.touchDown(0, 50f, 20f, 0)
        window.touchMove(0, 80f, 20f, 100)
        window.after(600)
        window.touchUp(0, 80f, 20f, 700)
        assertEquals(emptyList(), log)
        // Held long on an element that does not want it: still a click.
        window.touchDown(0, 50f, 60f, 1000)
        window.after(800)
        window.touchUp(0, 50f, 60f, 1800)
        assertEquals(listOf("click"), log)
        assertEquals(emptyList(), host.haptics, "nothing to feel where no long press was taken")
    }

    @Test
    fun twoQuickTapsAreADoubleTap() {
        val counts = ArrayList<Int>()
        val window = window {
            div { w(100.px); h(200.px); onClick { counts += it.clickCount }; onDoubleTap { log += "double" } }
        }
        window.touchDown(0, 10f, 10f, 0)
        window.touchUp(0, 10f, 10f, 50)
        window.touchDown(0, 20f, 14f, 200)
        window.touchUp(0, 20f, 14f, 250)
        assertEquals(listOf(1, 2), counts)
        assertEquals(listOf("double"), log)
        // Too late for a third to make another.
        window.touchDown(0, 20f, 14f, 1000)
        window.touchUp(0, 20f, 14f, 1050)
        assertEquals(listOf("double"), log)
        // Too far apart.
        window.touchDown(0, 10f, 10f, 2000)
        window.touchUp(0, 10f, 10f, 2050)
        window.touchDown(0, 10f, 10f + 150f, 2100)
        window.touchUp(0, 10f, 10f + 150f, 2150)
        assertEquals(listOf("double"), log)
    }

    @Test
    fun twoFingersPinch() {
        val events = ArrayList<PinchEvent>()
        val window = window {
            div { size(200.px); onPinch { events += it }; onClick { log += "click" } }
        }
        window.touchDown(0, 80f, 100f, 0)
        window.touchDown(1, 120f, 100f, 10)
        window.touchMove(0, 60f, 100f, 20)
        window.touchMove(1, 140f, 100f, 20)
        window.touchMove(0, 60f, 120f, 30)
        window.touchMove(1, 140f, 120f, 30)
        window.touchUp(1, 140f, 120f, 40)
        window.touchUp(0, 60f, 120f, 50)
        assertEquals(listOf(GesturePhase.Start, GesturePhase.Move, GesturePhase.Move, GesturePhase.Move, GesturePhase.Move, GesturePhase.End), events.map { it.phase })
        // The span went from 40 to 80: the product of the steps is the whole zoom.
        val zoom = events.fold(1f) { z, e -> z * e.scale }
        assertEquals(2f, zoom, 0.001f)
        // Both fingers moved 20 down: so did the point between them.
        assertEquals(20f, events.sumOf { it.panY.toDouble() }.toFloat(), 0.001f)
        assertEquals(Point(100f, 120f), events.last().position)
        assertEquals(emptyList(), log, "a pinch is no click")
    }

    @Test
    fun aPinchGoesToTheElementAsItIsShownNow() {
        // A controlled zoom, written as every input is: from the value the view was rendered with.
        val boxes = ArrayList<Rect>()
        val phases = ArrayList<GesturePhase>()
        val view = object : View() {
            var zoom by state(1f)
            override fun render(): Element {
                val shown = zoom
                return div {
                    div {
                        id("picture"); mt((10f * shown).px); size(150.px)
                        onPinch { event ->
                            phases += event.phase
                            boxes += event.bounds
                            if (event.phase == GesturePhase.Move) zoom = shown * event.scale
                        }
                    }
                }
            }
        }
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(200f, 400f)
        window.touchDown(0, 50f, 100f, 0)
        window.touchDown(1, 90f, 100f, 10)
        for ((step, x) in listOf(130f, 146f, 170f).withIndex()) {
            window.touchMove(1, x, 100f, 20L + step * 16)
            window.draw(200f, 400f)
        }
        window.touchUp(1, 170f, 100f, 80)
        window.touchUp(0, 50f, 100f, 90)
        // The fingers went from 40 to 120 apart.
        assertEquals(3f, view.zoom, 0.001f)
        assertEquals(listOf(GesturePhase.Start, GesturePhase.Move, GesturePhase.Move, GesturePhase.Move, GesturePhase.End), phases)
        assertEquals(30f, boxes.last().y, 0.01f, "where the element is now, not where the pinch began")
    }

    @Test
    fun aPinchSaysHowFarTheFingersTurn() {
        val events = ArrayList<PinchEvent>()
        val window = window { div { size(200.px); onPinch { events += it } } }
        // The second finger goes once round the first and a quarter more, clockwise, in steps
        // of ten degrees: past where an angle jumps from 180 to -180 as well.
        fun x(degrees: Int) = 100f + 50f * cos(degrees * PI / 180).toFloat()
        fun y(degrees: Int) = 100f + 50f * sin(degrees * PI / 180).toFloat()
        window.touchDown(0, 100f, 100f, 0)
        window.touchDown(1, x(0), y(0), 10)
        for (step in 1..45) window.touchMove(1, x(step * 10), y(step * 10), 10L + step * 16)
        assertEquals(0f, events.first().turn, "where it starts nothing has turned")
        assertTrue(events.drop(1).all { abs(it.turn - 10f) < 0.01f }, "${events.map { it.turn }}")
        assertEquals(1f, events.fold(1f) { z, e -> z * e.scale }, 0.001f, "the distance stayed")
        // Back the other way, and through the first finger's own place, which is no direction.
        events.clear()
        window.touchMove(1, x(80), y(80), 1_000)
        assertEquals(-10f, events.single().turn, 0.01f)
        window.touchMove(1, 100f, 100f, 1_016)
        assertEquals(0f, events.last().turn)
        window.touchMove(1, x(70), y(70), 1_032)
        assertEquals(-10f, events.last().turn, 0.01f)
        window.touchUp(1, x(70), y(70), 1_050)
        assertEquals(GesturePhase.End, events.last().phase)
        assertEquals(0f, events.last().turn)
        window.touchUp(0, 100f, 100f, 1_060)
    }

    @Test
    fun aSecondFingerWhereNothingPinchesChangesNothing() {
        val handle = ScrollHandle()
        val window = window { list(handle) }
        window.touchDown(0, 50f, 150f, 0)
        window.touchDown(1, 100f, 150f, 5)
        window.touchMove(0, 50f, 100f, 20)
        window.draw(200f, 400f)
        assertEquals(50f, handle.scrollY, "the first finger still scrolls")
        window.touchUp(1, 100f, 150f, 30)
        window.touchUp(0, 50f, 100f, 400)
    }

    @Test
    fun aCancelledTouchEndsWithoutEffect() {
        val window = window { div { size(100.px); onClick { log += "click" }; onLongPress { log += "long" } } }
        window.touchDown(0, 10f, 10f, 0)
        window.touchCancel()
        window.after(600)
        window.touchUp(0, 10f, 10f, 700)
        assertEquals(emptyList(), log)
    }

    /** A box the size of the window that keeps the speeds of its lifts. */
    private fun liftLog(lifts: MutableList<Point>, longPress: Boolean = false): Element = div {
        w(200.px); h(400.px)
        onMouseUp { lifts += Point(it.velocityX, it.velocityY) }
        if (longPress) onLongPress { log += "long" }
    }

    @Test
    fun aDragHandsTheSpeedItLiftsAtToItsMouseUp() {
        val lifts = ArrayList<Point>()
        val window = window { liftLog(lifts) }
        // A short flick up: 50 points in 50 ms.
        window.touchDown(0, 100f, 300f, 0)
        for (k in 1..4) window.touchMove(0, 100f, 300f - 10f * k, 10L * k)
        window.touchUp(0, 100f, 250f, 50)
        assertEquals(1, lifts.size)
        assertEquals(0f, lifts[0].x, 1f)
        assertEquals(-1000f, lifts[0].y, 1f, "up is negative")
    }

    @Test
    fun aDragThatStopsBeforeLiftingATapAndAMouseHaveNoSpeed() {
        val lifts = ArrayList<Point>()
        val window = window { liftLog(lifts) }
        window.touchDown(0, 100f, 300f, 0)
        for (k in 1..4) window.touchMove(0, 100f, 300f - 10f * k, 10L * k)
        // Held still for a moment: the last moves are too old to count.
        window.touchUp(0, 100f, 260f, 300)
        // A tap whose finger slid a little within the slop.
        window.touchDown(0, 100f, 300f, 1000)
        window.touchMove(0, 100f, 296f, 1010)
        window.touchUp(0, 100f, 294f, 1020)
        // A mouse's drag.
        window.mouseDown(100f, 300f)
        window.mouseMove(100f, 200f)
        window.mouseUp(100f, 200f)
        assertEquals(listOf(Point(0f, 0f), Point(0f, 0f), Point(0f, 0f)), lifts)
    }

    @Test
    fun aDragAfterALongPressHasItsSpeedTooAndNoneIsAboveTheFastestFling() {
        val lifts = ArrayList<Point>()
        val window = window { liftLog(lifts, longPress = true) }
        window.touchDown(0, 100f, 100f, 0)
        window.after(500)
        assertEquals(listOf("long"), log)
        // 200 points sideways in 10 ms would be 20000 a second.
        window.touchMove(0, 200f, 100f, 500)
        window.touchMove(0, 300f, 100f, 505)
        window.touchUp(0, 400f, 100f, 510)
        assertEquals(window.touchSettings.maxFlingVelocity, lifts.single().x, 1f)
        assertEquals(0f, lifts.single().y, 1f)
    }
}
