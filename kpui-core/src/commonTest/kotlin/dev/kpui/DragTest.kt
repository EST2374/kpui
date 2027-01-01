package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `onDrag`: a drag as one gesture, with a finger and with the mouse, and who gets it. */
class DragTest {
    private class Content(private val content: () -> Element) : View() {
        override fun render(): Element = content()
    }

    private val log = ArrayList<String>()
    private val events = ArrayList<DragEvent>()

    private fun window(content: () -> Element): Window {
        val window = Window(FakeHost(), Content(content))
        window.testNanos = 0L
        window.draw(200f, 400f)
        return window
    }

    private fun Div.drags(name: String, axis: DragAxis = DragAxis.Both): Div = onDrag(axis) {
        events += it
        log += "$name ${it.phase}" + if (it.cancelled) " cancelled" else ""
    }

    /** One finger from ([x], [y]) by ([dx], [dy]) in two steps, lifted after a rest. */
    private fun Window.swipe(x: Float, y: Float, dx: Float, dy: Float) {
        touchDown(0, x, y, 0)
        touchMove(0, x + dx / 2, y + dy / 2, 50)
        touchMove(0, x + dx, y + dy, 100)
        touchUp(0, x + dx, y + dy, 600)
    }

    @Test
    fun aDragSaysWhereItBeganAndHowFarItWent() {
        val window = window {
            div { div { absolute(); left(20.px); top(30.px); size(100.px); drags("box"); onClick { log += "click" } } }
        }
        window.mouseDown(40f, 50f)
        window.mouseMove(42f, 50f)
        assertEquals(emptyList(), log, "a hand that shakes is not dragging yet")
        window.mouseMove(50f, 60f)
        window.mouseMove(55f, 58f)
        window.mouseUp(56f, 58f)

        assertEquals(listOf("box Start", "box Move", "box Move", "box End"), log, "and its release is no click")
        val (start, first, second, end) = events
        assertEquals(Point(40f, 50f), start.position)
        assertEquals(0f, start.movedX)
        assertEquals(listOf(10f, 10f), listOf(first.deltaX, first.deltaY), "the first step begins at the press")
        assertEquals(listOf(5f, -2f), listOf(second.deltaX, second.deltaY))
        assertEquals(listOf(15f, 8f), listOf(second.movedX, second.movedY))
        assertEquals(Point(40f, 50f), second.start)
        assertEquals(Point(35f, 28f), second.localPosition)
        assertEquals(listOf(1f, 0f), listOf(end.deltaX, end.deltaY))
        assertEquals(16f, end.movedX)
        assertFalse(end.cancelled)
    }

    @Test
    fun aPressThatStaysIsStillAClick() {
        val window = window { div { size(100.px); drags("box"); onClick { log += "click" } } }
        window.click(10f, 10f)
        window.touchDown(0, 10f, 10f, 0)
        window.touchMove(0, 14f, 12f, 40)
        window.touchUp(0, 14f, 12f, 80)
        assertEquals(listOf("click", "click"), log)
    }

    @Test
    fun aReleaseSaysWhetherThePressWasATap() {
        val dragged = ArrayList<Boolean>()
        val window = window { div { size(200.px); onDrag(DragAxis.Horizontal) { }; onMouseUp { dragged += it.isDragging } } }
        window.touchDown(0, 20f, 20f, 0)
        window.touchMove(0, 23f, 22f, 20)
        window.touchUp(0, 23f, 22f, 40)
        // Down, where nothing scrolls and nobody drags.
        window.swipe(20f, 20f, 0f, 60f)
        window.swipe(20f, 20f, 60f, 0f)
        window.click(20f, 20f)
        window.mouseDown(20f, 20f)
        window.mouseMove(20f, 80f)
        window.mouseUp(20f, 80f)
        assertEquals(listOf(false, true, true, false, true), dragged)
    }

    @Test
    fun aFingerLiftsWithItsSpeed() {
        val window = window { div { size(200.px); drags("box") } }
        window.touchDown(0, 20f, 100f, 0)
        for (i in 1..5) window.touchMove(0, 20f + 20f * i, 100f, 10L * i)
        window.touchUp(0, 120f, 100f, 50)
        val end = events.last()
        assertEquals(GesturePhase.End, end.phase)
        assertEquals(PointerKind.Touch, end.pointer)
        assertTrue(end.velocityX in 1800f..2200f, "${end.velocityX}")
        assertTrue(events.dropLast(1).all { it.velocityX == 0f })
    }

    @Test
    fun aDragThatIsTakenAwayEndsCancelled() {
        val window = window { div { size(200.px); drags("box"); onClick { log += "click" } } }
        window.touchDown(0, 20f, 100f, 0)
        window.touchMove(0, 60f, 100f, 20)
        window.touchCancel()
        window.touchMove(0, 80f, 100f, 40)
        window.touchUp(0, 80f, 100f, 60)
        assertEquals(listOf("box Start", "box Move", "box End cancelled"), log)
        assertEquals(40f, events.last().movedX)
    }

    @Test
    fun aButtonInsideIsNotClickedByADragThatBeganOnIt() {
        val window = window {
            div {
                size(200.px); drags("panel")
                div { size(80.px); onClick { log += "button" } }
            }
        }
        window.swipe(20f, 20f, 30f, 0f)
        assertEquals(listOf("panel Start", "panel Move", "panel Move", "panel End"), log)
        log.clear()
        window.click(20f, 20f)
        assertEquals(listOf("button"), log)
    }

    @Test
    fun theInnermostElementThatDragsThatWayGetsIt() {
        val window = window {
            div {
                size(200.px); drags("column", DragAxis.Vertical)
                div { size(150.px); drags("row", DragAxis.Horizontal) }
            }
        }
        window.swipe(20f, 20f, 60f, 10f)
        assertEquals("row Start", log.first())
        assertTrue(log.none { it.startsWith("column") })
        log.clear()
        window.swipe(20f, 20f, 10f, 60f)
        assertEquals("column Start", log.first())
        assertTrue(log.none { it.startsWith("row") })
    }

    @Test
    fun aPressThatBeganOneWayDoesNotBecomeADragWhenItBends() {
        val window = window { div { size(200.px); drags("row", DragAxis.Horizontal) } }
        window.mouseDown(20f, 20f)
        window.mouseMove(20f, 40f)
        window.mouseMove(120f, 40f)
        window.mouseUp(120f, 40f)
        assertEquals(emptyList(), log)
    }

    /** A list whose rows go by [axis]. */
    private fun list(handle: ScrollHandle, axis: DragAxis): Element = div {
        div {
            size(200.px); overflowYScroll(); trackScroll(handle)
            for (i in 0 until 40) div { h(40.px); drags("row", axis) }
        }
    }

    @Test
    fun aRowGoesAsideAndItsListStillScrolls() {
        val handle = ScrollHandle()
        val window = window { list(handle, DragAxis.Horizontal) }
        window.swipe(50f, 150f, 2f, -60f)
        assertEquals(emptyList(), log)
        assertTrue(handle.scrollY > 0f)
        val before = handle.scrollY
        window.swipe(50f, 150f, 60f, -20f)
        assertEquals("row Start", log.first())
        assertEquals(before, handle.scrollY)
    }

    @Test
    fun aDialInAListTurnsInsteadOfScrollingIt() {
        val handle = ScrollHandle()
        val window = window { list(handle, DragAxis.Both) }
        window.swipe(50f, 150f, 0f, -60f)
        assertEquals(listOf("row Start", "row Move", "row Move", "row End"), log)
        assertEquals(0f, handle.scrollY)
    }

    @Test
    fun aListInAPanelThatDragsScrollsAsLongAsItCan() {
        val handle = ScrollHandle()
        val window = window {
            div {
                size(200.px); drags("panel", DragAxis.Vertical)
                div {
                    size(200.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 40) div { h(40.px) }
                }
            }
        }
        window.swipe(50f, 150f, 0f, -60f)
        assertEquals(emptyList(), log)
        assertTrue(handle.scrollY > 0f)
        handle.scrollTo(0f, 0f)
        window.draw(200f, 400f)
        window.swipe(50f, 50f, 0f, 60f)
        assertEquals("panel Start", log.first(), "at its top the list has nothing to do with a pull down")
    }

    @Test
    fun aPressTakenInsideIsNotDraggedByTheElementsAround() {
        val window = window {
            div {
                size(200.px); drags("panel")
                div { id("slider"); size(80.px); onMouseDown { log += "slider" } }
                div { id("passing"); size(80.px); onMouseDown { log += "passing"; it.propagate() } }
            }
        }
        window.swipe(20f, 20f, 60f, 0f)
        assertEquals(listOf("slider"), log)
        log.clear()
        window.swipe(20f, 100f, 60f, 0f)
        assertEquals(listOf("passing", "panel Start"), log.take(2))
    }

    @Test
    fun aStartThatIsPassedOnGoesToTheElementAround() {
        val window = window {
            div {
                size(200.px); drags("outer")
                div { size(150.px); onDrag { log += "inner ${it.phase}"; it.propagate() } }
            }
        }
        window.swipe(20f, 20f, 60f, 0f)
        assertEquals(listOf("inner Start", "outer Start", "outer Move", "outer Move", "outer End"), log)
    }

    @Test
    fun aDragAfterALongPressIsOneToo() {
        val window = window { div { size(200.px); onLongPress { log += "long" }; drags("box") } }
        window.touchDown(0, 20f, 20f, 0)
        window.testNanos = window.testNanos!! + 1_000L * 1_000_000L
        window.draw(200f, 400f)
        window.touchMove(0, 60f, 20f, 1000)
        window.touchUp(0, 60f, 20f, 1100)
        assertEquals(listOf("long", "box Start", "box Move", "box End"), log)
    }

    @Test
    fun aTurnedElementDragsAlongItsOwnAxes() {
        val window = window {
            div { div { absolute(); left(50.px); top(50.px); size(100.px); rotate(90f); drags("box", DragAxis.Horizontal) } }
        }
        // Turned by a quarter, its right is the window's down.
        window.swipe(100f, 80f, 0f, 40f)
        assertEquals("box Start", log.first())
        val end = events.last()
        assertEquals(40f, end.movedX, 0.01f)
        assertEquals(0f, end.movedY, 0.01f)
        log.clear()
        window.swipe(80f, 100f, 40f, 0f)
        assertEquals(emptyList(), log)
    }

    @Test
    fun anElementThatLeavesWhileItIsDraggedHearsNoMore() {
        class Page : View() {
            var here by state(true)
            override fun render(): Element = div {
                if (here) div { size(100.px); onDrag { log += "${it.phase}"; if (it.movedX > 30f) here = false } }
            }
        }
        val window = Window(FakeHost(), Page())
        window.testNanos = 0L
        window.draw(200f, 400f)
        window.mouseDown(20f, 20f)
        window.mouseMove(40f, 20f)
        window.mouseMove(60f, 20f)
        window.draw(200f, 400f)
        window.mouseMove(80f, 20f)
        window.mouseUp(80f, 20f)
        assertEquals(listOf("Start", "Move", "Move"), log)
        // The next press is a new one.
        window.click(20f, 20f)
        assertEquals(3, log.size)
    }

    @Test
    fun anElementOfASheetDragsBeforeTheSheetDoes() {
        val window = window {
            div {
                size(200.px)
                popover(open = true, onClose = { log += "closed" }, placement = Placement.Bottom, modal = true) {
                    div { id("dial"); h(200.px); drags("dial") }
                }.motion(PopoverMotion.None)
            }
        }
        window.draw(200f, 400f)
        val dial = window.boundsOf("dial")
        window.swipe(dial.x + 50f, dial.y + 20f, 0f, 150f)
        assertEquals(listOf("dial Start", "dial Move", "dial Move", "dial End"), log)
    }

    @Test
    fun aClaimedPressIsNoClick() {
        val window = window {
            div { size(200.px); onMouseMove { if (it.isDragging) it.window.claimPress() }; onClick { log += "click" } }
        }
        window.mouseDown(20f, 20f)
        window.mouseMove(60f, 20f)
        window.mouseUp(60f, 20f)
        assertEquals(emptyList(), log)
        window.click(20f, 20f)
        assertEquals(listOf("click"), log)
    }

    // Everything a press can say to an element, into [log].
    private fun Div.tells(name: String): Div {
        onMouseDown { log += "$name down"; it.propagate() }
        onMouseUp { log += "$name up"; it.propagate() }
        return onPressCancel { log += "$name cancel" }
    }

    @Test
    fun theOtherElementsLetGoOfThePressWhenTheDragBegins() {
        val window = window {
            div {
                size(200.px); tells("around")
                div { size(150.px); tells("card"); drags("card"); div { size(80.px); tells("inside") } }
            }
        }
        window.swipe(20f, 20f, 60f, 0f)
        assertEquals(
            listOf(
                "inside down", "card down", "around down",
                "card Start", "inside cancel", "around cancel",
                // Its own press ends with it.
                "card Move", "card Move", "card End", "card up",
            ),
            log,
        )
    }

    @Test
    fun aDragTakenAwayIsToldOnceToEach() {
        val window = window { div { size(200.px); tells("around"); div { size(150.px); drags("card") } } }
        window.touchDown(0, 20f, 20f, 0)
        window.touchMove(0, 60f, 20f, 20)
        window.touchCancel()
        assertEquals(listOf("around down", "card Start", "around cancel", "card Move", "card End cancelled"), log)
    }

    @Test
    fun aDragLeavesFocusWhereItWas() {
        val window = window {
            div { textInput("", {}) { id("field"); h(30.px) }; div { size(100.px); drags("card") } }
        }
        window.click(10f, 10f)
        val field = window.focused
        assertTrue(field != null)
        window.swipe(20f, 60f, 60f, 0f)
        assertEquals("card End", log.last())
        assertEquals(field, window.focused, "the soft keyboard stays, as while a list scrolls")
        // A tap there takes it away, as before.
        window.touchDown(0, 20f, 60f, 2000)
        window.touchUp(0, 20f, 60f, 2020)
        assertEquals(null, window.focused)
    }

    // A text field that has focus above a stage of 100 by 100 pixels, which is at (0, 30).
    private fun focusedFieldAbove(stage: ParentElement.() -> Unit): Window {
        val window = window {
            div { textInput("", {}) { id("field"); h(30.px) }; div { id("stage"); size(100.px); stage() } }
        }
        window.click(10f, 10f)
        assertTrue(window.focused != null)
        return window
    }

    @Test
    fun aSwipeOverFreeSpaceLeavesFocusWhereItWas() {
        // Nothing here knows of drags: the finger just does not tap.
        val window = focusedFieldAbove { div { id("box"); size(80.px); onClick { log += "click" } } }
        val field = window.focused
        window.swipe(20f, 60f, 60f, 10f)
        assertEquals(field, window.focused)
        window.touchDown(0, 20f, 60f, 2000)
        window.touchUp(0, 20f, 60f, 2020)
        assertEquals(null, window.focused, "a tap there still takes it away")
    }

    @Test
    fun aSwipeOffAFocusableElementLeavesFocusWhereItWas() {
        val window = focusedFieldAbove {
            div { id("one"); size(40.px); focusable() }
            div { id("two"); size(40.px); focusable() }
        }
        val field = window.focused
        window.swipe(20f, 40f, 0f, 45f)
        assertEquals(field, window.focused)
        // A finger that slips a little on what it pressed means it.
        window.swipe(20f, 40f, 0f, 20f)
        assertEquals("one", window.focused?.key)
    }

    @Test
    fun aClaimedPressLeavesFocusWhereItWas() {
        val window = focusedFieldAbove {
            div { size(100.px); focusable(); onMouseMove { if (it.isDragging) it.window.claimPress() } }
        }
        val field = window.focused
        window.swipe(20f, 60f, 30f, 0f)
        assertEquals(field, window.focused)
    }

    private fun Window.pageX(): Float =
        draw(200f, 400f).ops.filterIsInstance<DrawOp.Text>().first { it.layout.text == "Page 0" }.x

    @Test
    fun aFlickOfAnElementOnAPageTurnsNoPage() {
        val window = window {
            div {
                pager(count = 3, page = 0, onPageChange = { log += "page $it" }, block = { size(200.px) }) { index ->
                    div { h(100.px); drags("card") }
                    text("Page $index")
                }
            }
        }
        assertEquals(0f, window.pageX())
        window.touchDown(0, 150f, 50f, 0)
        // The pager waits as long as nobody knows whose the press is.
        window.touchMove(0, 144f, 50f, 10)
        assertEquals(0f, window.pageX())
        window.touchMove(0, 100f, 50f, 30)
        window.touchUp(0, 60f, 50f, 50)
        window.testNanos += 400L * 1_000_000L
        window.draw(200f, 400f)
        assertEquals(0f, window.pageX(), "back on its page")
        assertEquals(listOf("card Start", "card Move", "card End"), log)
    }

    @Test
    fun aPageGoesBackToItsPlaceWhenAListOnItScrolls() {
        val window = window {
            div {
                pager(count = 3, page = 0, onPageChange = { log += "page $it" }, block = { size(200.px) }) { index ->
                    text("Page $index")
                    div { h(100.px); overflowYScroll(); for (i in 0 until 20) div { h(40.px); shrink0() } }
                }
            }
        }
        window.pageX()
        window.touchDown(0, 150f, 90f, 0)
        window.touchMove(0, 145f, 88f, 10)
        assertEquals(0f, window.pageX(), "the page waits for the press to become a drag")
        window.touchMove(0, 145f, 50f, 20)
        assertTrue(window.isTouchScrolling)
        window.testNanos += 400L * 1_000_000L
        window.draw(200f, 400f)
        assertEquals(0f, window.pageX())
    }

    @Test
    fun aDragUpOrDownOnAPageIsForWhatIsAroundThePager() {
        val window = window {
            div {
                div {
                    drags("around", DragAxis.Vertical)
                    pager(count = 3, page = 0, onPageChange = { log += "page $it" }, block = { size(200.px) }) { index ->
                        text("Page $index")
                    }
                }
            }
        }
        window.pageX()
        // A finger.
        window.touchDown(0, 100f, 50f, 0)
        window.touchMove(0, 102f, 80f, 20)
        window.touchMove(0, 104f, 120f, 40)
        assertEquals(0f, window.pageX(), "the pages stay")
        window.touchUp(0, 104f, 120f, 400)
        assertEquals(listOf("around Start", "around Move", "around Move", "around End"), log)
        // The mouse.
        log.clear()
        window.mouseDown(100f, 50f)
        window.mouseMove(100f, 90f)
        window.mouseUp(100f, 90f)
        assertEquals(listOf("around Start", "around Move", "around End"), log)
        // And to the side the press is the pager's as before.
        log.clear()
        window.touchDown(0, 150f, 50f, 0)
        window.touchMove(0, 110f, 52f, 20)
        assertEquals(-32f, window.pageX(), "the pages follow, without the way that made the press a drag")
        window.touchMove(0, 30f, 54f, 40)
        window.touchUp(0, 30f, 54f, 400)
        assertEquals(listOf("page 1"), log)
    }

    @Test
    fun aPressOnAPageIsAlsoThatOfWhatIsAroundThePager() {
        val window = window {
            div {
                div {
                    onMouseDown { log += "down" }
                    onMouseUp { log += "up" }
                    pager(count = 3, page = 0, onPageChange = { log += "page $it" }, block = { size(200.px) }) { index ->
                        div { size(100.px); onClick { log += "click $index" } }
                    }
                }
            }
        }
        window.click(50f, 50f)
        assertEquals(listOf("down", "up", "click 0"), log)
    }

    @Test
    fun aTapOnPagesOnTheirWayLetsThemGoOn() {
        val window = window {
            div {
                pager(count = 3, page = 0, onPageChange = { log += "page $it" }, block = { size(200.px) }) { index ->
                    text("Page $index")
                }
            }
        }
        window.pageX()
        window.touchDown(0, 150f, 50f, 0)
        window.touchMove(0, 100f, 50f, 20)
        window.touchMove(0, 60f, 50f, 40)
        window.touchUp(0, 60f, 50f, 400)
        // Let go of short of the middle: the pages glide back, and a tap catches them on the way.
        window.testNanos += 30L * 1_000_000L
        val caught = window.pageX()
        assertTrue(caught > -82f && caught < 0f, "on their way back at $caught")
        window.touchDown(0, 100f, 50f, 500)
        assertEquals(caught, window.pageX(), "the pages stand under the finger")
        window.touchUp(0, 100f, 50f, 520)
        window.testNanos += 600L * 1_000_000L
        assertEquals(0f, window.pageX(), "and go on to their page when it lifts")
        assertEquals(emptyList(), log)
    }

    /** A list whose rows are picked up by a long press and pushed aside without one. */
    private fun sortable(handle: ScrollHandle): Element = div {
        div {
            size(200.px); overflowYScroll(); trackScroll(handle)
            for (i in 0 until 40) div {
                h(40.px); onClick { log += "click" }; drags("aside", DragAxis.Horizontal)
                onDragAfterLongPress { events += it; log += "held ${it.phase}" + if (it.cancelled) " cancelled" else "" }
            }
        }
    }

    private fun Window.rest(millis: Long) {
        testNanos += millis * 1_000_000L
        draw(200f, 400f)
    }

    @Test
    fun whatIsCarriedToTheEdgeScrollsItsList() {
        val handle = ScrollHandle()
        val window = window {
            div {
                div {
                    size(200.px); overflowYScroll(); trackScroll(handle)
                    div {
                        h(1000.px); shrink0()
                        onDragAfterLongPress { if (it.phase == GesturePhase.Start) it.scrollAtEdges(50.px); events += it }
                    }
                }
            }
        }
        window.touchDown(0, 50f, 190f, 0)
        window.rest(500)
        repeat(20) { window.rest(16) }
        assertEquals(0f, handle.scrollY, "a finger that rests where it pressed scrolls nothing")
        window.touchMove(0, 50f, 175f, 1000)
        val moves = events.size
        repeat(30) { window.rest(16) }
        assertTrue(handle.scrollY > 40f, "half way into the zone it goes slowly: ${handle.scrollY}")
        assertTrue(events.size > moves + 20, "and says so to a finger that rests")
        val last = events.last()
        assertEquals(GesturePhase.Move, last.phase)
        assertEquals(handle.scrollY, last.scrolledY, 0.01f)
        assertEquals(-15f, last.movedY)
        assertEquals(0f, last.deltaY)
        // The place on what is dragged: its top went up, the finger did not.
        assertEquals(175f + handle.scrollY, last.localPosition.y, 0.01f)

        window.touchMove(0, 50f, 100f, 2000)
        val rested = handle.scrollY
        repeat(5) { window.rest(16) }
        assertEquals(rested, handle.scrollY, "not in the middle")
        window.touchMove(0, 50f, -40f, 3000)
        repeat(200) { window.rest(16) }
        assertEquals(0f, handle.scrollY, "back to the top, from beyond the edge")
        assertEquals(0f, events.last().scrolledY, 0.01f)
        window.testNanos += 16_000_000L
        val quiet = events.size
        repeat(5) { window.rest(16) }
        assertEquals(quiet, events.size, "nothing left to scroll")
        window.touchUp(0, 50f, -40f, 9000)
        assertEquals(GesturePhase.End, events.last().phase)
    }

    @Test
    fun theWheelCountsWhileSomethingIsCarried() {
        val handle = ScrollHandle()
        val window = window {
            div {
                div {
                    size(200.px); overflowYScroll(); trackScroll(handle)
                    div { h(1000.px); shrink0(); onDrag { if (it.phase == GesturePhase.Start) it.scrollAtEdges(); events += it } }
                }
            }
        }
        window.mouseDown(50f, 100f)
        window.mouseMove(50f, 110f)
        window.scroll(50f, 110f, 0f, 60f)
        assertEquals(60f, events.last().scrolledY)
        assertEquals(170f, events.last().localPosition.y)
        window.rest(16)
        window.mouseMove(50f, 111f)
        assertEquals(171f, events.last().localPosition.y, "and the same once the frame is drawn")
        window.mouseUp(50f, 111f)
    }

    @Test
    fun aDragThatDoesNotAskScrollsNothing() {
        val handle = ScrollHandle()
        val window = window {
            div { div { size(200.px); overflowYScroll(); trackScroll(handle); div { h(1000.px); shrink0(); drags("box") } } }
        }
        window.mouseDown(50f, 100f)
        window.mouseMove(50f, 199f)
        repeat(20) { window.rest(16) }
        assertEquals(0f, handle.scrollY)
        window.mouseUp(50f, 199f)
    }

    @Test
    fun aRowIsPickedUpByAFingerThatRestsAndScrollsUnderOneThatDoesNot() {
        val handle = ScrollHandle()
        val window = window { sortable(handle) }
        window.swipe(50f, 150f, 0f, -60f)
        window.rest(1000)
        assertEquals(emptyList(), log)
        val before = handle.scrollY
        assertTrue(before > 0f)

        window.touchDown(0, 50f, 150f, 2000)
        window.rest(500)
        assertEquals(listOf("held Start"), log, "before the finger has moved")
        window.touchMove(0, 50f, 100f, 2600)
        window.touchUp(0, 50f, 100f, 3000)
        assertEquals(listOf("held Start", "held Move", "held End"), log, "and no click")
        assertEquals(listOf(0f, -50f, 0f), events.map { it.deltaY })
        assertTrue(events.all { it.pointer == PointerKind.Touch })
        assertEquals(before, handle.scrollY)

        // A quick one aside is the other gesture, and one that lifts early a click.
        log.clear()
        window.swipe(50f, 150f, 60f, 0f)
        window.click(50f, 150f)
        assertEquals(listOf("aside Start", "aside Move", "aside Move", "aside End", "click"), log)
    }

    @Test
    fun aLongPressThatDragsNothingEndsWhereItBeganAndACancelledOneSaysSo() {
        val window = window { sortable(ScrollHandle()) }
        window.touchDown(0, 50f, 150f, 0)
        window.rest(500)
        window.touchUp(0, 50f, 150f, 600)
        assertEquals(listOf("held Start", "held End"), log)
        assertEquals(0f, events.last().movedY)

        log.clear()
        window.touchDown(0, 50f, 150f, 2000)
        window.rest(500)
        window.touchMove(0, 50f, 100f, 2600)
        window.touchCancel()
        assertEquals(listOf("held Start", "held Move", "held End cancelled"), log)
        assertEquals(PointerKind.Touch, events.last().pointer)
    }

    @Test
    fun aMousePicksUpWithoutWaiting() {
        val window = window { sortable(ScrollHandle()) }
        window.mouseDown(50f, 150f)
        window.mouseMove(50f, 100f)
        window.mouseUp(50f, 100f)
        assertEquals(listOf("held Start", "held Move", "held End"), log)
        log.clear()
        window.mouseDown(50f, 150f)
        window.mouseMove(100f, 150f)
        window.mouseUp(100f, 150f)
        assertEquals(listOf("aside Start", "aside Move", "aside End"), log)
    }

    @Test
    fun aHeldDragThatIsPassedOnIsTheLongPressOfTheElementAround() {
        val window = window {
            div {
                size(200.px); onLongPress { log += "around" }
                div { size(100.px); onDragAfterLongPress { log += "inside"; it.propagate() } }
            }
        }
        window.touchDown(0, 50f, 50f, 0)
        window.rest(500)
        window.touchUp(0, 50f, 50f, 600)
        assertEquals(listOf("inside", "around"), log)
    }
}
