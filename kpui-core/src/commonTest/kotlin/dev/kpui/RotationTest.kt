package dev.kpui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the turned elements' test view keeps: an angle to turn by and what the handlers heard. */
private class TurnView(private val content: TurnView.() -> Element) : View() {
    var degrees by state(90f)
    var count by state(0)
    val log = ArrayList<String>()

    override fun render(): Element = content()
}

/** A view of its own with a button in it, which counts its renders and its presses. */
private class ButtonView(private val key: String, private val turnedBy: Float = 0f) : View() {
    var label by state("press")
    var presses = 0
    var renders = 0

    override fun render(): Element {
        renders++
        return div {
            w(100.px); h(20.px)
            if (turnedBy != 0f) rotate(turnedBy)
            id(key); onClick { presses++ }
            text(label)
        }
    }
}

/**
 * Elements painted turned with `rotate()`: what goes into the scene, and that a pointer finds
 * them where they are drawn and tells them where it is for them.
 *
 * The box the tests turn is 100 by 20 px at (50, 90), so its middle is (100, 100): turned by
 * a quarter, it is drawn from (90, 50) to (110, 150).
 */
class RotationTest {
    private fun window(content: TurnView.() -> Element): Pair<Window, TurnView> {
        val view = TurnView(content)
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f)
        return window to view
    }

    private fun Window.redraw() = draw(200f, 200f)

    private fun assertNear(expected: Float, actual: Float, what: String) =
        assertTrue(abs(expected - actual) < 0.01f, "$what: expected $expected, got $actual")

    /** The box at (50, 90), with [block] for what the test wants of it. */
    private fun Div.needle(block: Div.() -> Unit) = div {
        ml(50.px); mt(90.px); w(100.px); h(20.px)
        block()
    }

    @Test
    fun aTurnedElementIsWrittenUprightIntoALayerThatTurnsIt() {
        val (window, _) = window { div { needle { rotate(degrees); bg(Color.Black) } } }
        val ops = window.scene.ops
        val layer = ops.filterIsInstance<DrawOp.PushLayer>().single()
        assertEquals(90f, layer.rotation)
        assertEquals(100f, layer.originX)
        assertEquals(100f, layer.originY)
        assertEquals(1f, layer.opacity)
        assertEquals(1f, layer.scale)
        // What is in the layer lies as the layout has it: the layer turns it.
        assertEquals(Rect(50f, 90f, 100f, 20f), ops.filterIsInstance<DrawOp.Quad>().single().bounds)
        assertTrue(ops.indexOf(layer) < ops.indexOfFirst { it is DrawOp.Quad })
        assertEquals(DrawOp.PopLayer, ops.last())
    }

    @Test
    fun anElementThatIsNotTurnedHasNoLayer() {
        val (window, _) = window { div { needle { rotate(0f); bg(Color.Black) } } }
        assertTrue(window.scene.ops.none { it is DrawOp.PushLayer })
    }

    @Test
    fun aTurnedElementThatIsAlsoFadedHasOneLayerForBoth() {
        val (window, _) = window { div { needle { rotate(30f); opacity(0.5f); bg(Color.Black) } } }
        val layer = window.scene.ops.filterIsInstance<DrawOp.PushLayer>().single()
        assertEquals(30f, layer.rotation)
        assertEquals(0.5f, layer.opacity)
    }

    @Test
    fun aPressLandsOnATurnedElementWhereItIsDrawn() {
        val (window, view) = window { div { needle { rotate(degrees); id("needle"); onClick { log.add("needle") } } } }
        // Where the box is drawn, far from where it is laid out.
        window.click(100f, 60f)
        assertEquals(listOf("needle"), view.log)
        window.click(105f, 145f)
        assertEquals(listOf("needle", "needle"), view.log)
        // Where it is laid out, and nothing is drawn.
        window.click(60f, 100f)
        window.click(140f, 100f)
        assertEquals(2, view.log.size, "the upright box takes no press")
        // Upright again, it is where its layout has it.
        view.degrees = 0f
        window.redraw()
        window.click(60f, 100f)
        assertEquals(3, view.log.size)
        window.click(100f, 60f)
        assertEquals(3, view.log.size)
    }

    @Test
    fun aTurnedElementHearsWhereThePointerIsForIt() {
        var local: Point? = null
        var position: Point? = null
        var bounds: Rect? = null
        val (window, _) = window {
            div { needle { rotate(degrees); onClick { local = it.localPosition; position = it.position; bounds = it.bounds } } }
        }
        // 40 px above the middle is, a quarter turn back, 40 px left of it: 10 px into the box.
        window.click(100f, 60f)
        assertEquals(Rect(50f, 90f, 100f, 20f), bounds)
        assertNear(60f, position!!.x, "x")
        assertNear(100f, position!!.y, "y")
        assertNear(10f, local!!.x, "local x")
        assertNear(10f, local!!.y, "local y")
    }

    @Test
    fun theElementsAroundATurnedOneHearThePointerAsTheWindowHasIt() {
        val heard = ArrayList<Point>()
        val (window, _) = window {
            div {
                size(200.px); onClick { heard.add(it.position) }
                needle { rotate(degrees); onClick { heard.add(it.position); it.propagate() } }
            }
        }
        window.click(100f, 60f)
        assertEquals(2, heard.size)
        assertNear(60f, heard[0].x, "the turned element's x")
        assertNear(100f, heard[0].y, "the turned element's y")
        assertEquals(Point(100f, 60f), heard[1], "the element around it")
    }

    @Test
    fun whatIsInATurnedElementTurnsWithIt() {
        val (window, view) = window {
            div {
                needle {
                    rotate(degrees); row()
                    div { id("first"); w(50.px); h(20.px); onClick { log.add("first") } }
                    div { id("second"); w(50.px); h(20.px); onClick { log.add("second") } }
                }
            }
        }
        // The first half of the row is the upper half of what is drawn.
        window.click(100f, 75f)
        window.click(100f, 125f)
        assertEquals(listOf("first", "second"), view.log)
    }

    @Test
    fun turnsInsideTurnsAddUp() {
        var local: Point? = null
        val (window, view) = window {
            div {
                needle {
                    rotate(90f)
                    div {
                        id("inner"); w(40.px); h(20.px); rotate(90f)
                        onClick { log.add("inner"); local = it.localPosition }
                    }
                }
            }
        }
        // The inner box is the first 40 px of the needle, (50, 90) to (90, 110), middle (70, 100).
        // Its own quarter turn makes it (60, 80) to (80, 120); the needle's turn around
        // (100, 100) then takes that to (80, 60) to (120, 80): upside down, where the needle's
        // upper end is drawn but twice as wide and half as long.
        window.click(85f, 65f)
        assertEquals(listOf("inner"), view.log)
        // Half a turn in all: 5 px from the drawn box's left and top is 5 px from the box's
        // right and bottom.
        assertNear(35f, local!!.x, "local x")
        assertNear(15f, local!!.y, "local y")
        window.click(100f, 85f)
        assertEquals(1, view.log.size, "below the inner box, on the needle, which takes no press")
    }

    @Test
    fun aClipAroundATurnedElementCutsWhereItTakesAPress() {
        val (window, view) = window {
            div {
                // A window onto the middle of the needle: 60 px high around y = 100.
                div {
                    mt(70.px); w(200.px); h(60.px); overflowHidden()
                    div { ml(50.px); mt(20.px); w(100.px); h(20.px); rotate(degrees); id("needle"); onClick { log.add("needle") } }
                }
            }
        }
        window.click(100f, 100f)
        assertEquals(1, view.log.size)
        window.click(100f, 75f)
        assertEquals(2, view.log.size)
        // Drawn there without the clip, cut away with it.
        window.click(100f, 60f)
        window.click(100f, 145f)
        assertEquals(2, view.log.size, "what the clip cut away takes no press")
    }

    @Test
    fun aClipInsideATurnedElementLiesAsTheElementDoes() {
        val (window, view) = window {
            div {
                needle {
                    rotate(degrees); overflowHidden()
                    // Wider than the needle: only its first 100 px show.
                    div { w(300.px); h(20.px); onClick { log.add("long") } }
                }
            }
        }
        window.click(100f, 145f)
        assertEquals(1, view.log.size)
        window.click(100f, 160f)
        assertEquals(1, view.log.size, "beyond the needle's end")
    }

    @Test
    fun lookupsFindATurnedElementWhereItIsDrawn() {
        val (window, view) = window {
            div { needle { rotate(degrees); id("needle"); onClick { log.add("needle") }; text("North") } }
        }
        val bounds = window.boundsOf("needle")
        assertNear(90f, bounds.x, "x")
        assertNear(50f, bounds.y, "y")
        assertNear(20f, bounds.width, "width")
        assertNear(100f, bounds.height, "height")
        window.click("needle")
        assertEquals(listOf("needle"), view.log)
        assertTrue(window.shows("North"))
        window.clickText("North")
        assertEquals(listOf("needle", "needle"), view.log)
        // The text starts at the needle's left end, which is drawn at its top.
        val text = window.find { it.text == "North" }.single()
        assertTrue(text.bounds.height > text.bounds.width, "the line is drawn downwards: ${text.bounds}")
        assertTrue(text.center.y < 100f, "at the upper end: ${text.center}")
    }

    @Test
    fun hoverFollowsATurnedElement() {
        val (window, view) = window {
            div { needle { rotate(degrees); onHover { log.add(if (it) "in" else "out") } } }
        }
        window.mouseMove(60f, 100f)
        assertTrue(view.log.isEmpty(), "where it is laid out")
        window.mouseMove(100f, 60f)
        assertEquals(listOf("in"), view.log)
        window.mouseMove(130f, 60f)
        assertEquals(listOf("in", "out"), view.log)
    }

    @Test
    fun aDragOnATurnedElementMovesAlongItsOwnAxes() {
        val moves = ArrayList<Point>()
        val (window, _) = window {
            div { needle { rotate(degrees); onMouseDown { }; onMouseMove { if (it.isDragging) moves.add(it.position) } } }
        }
        window.mouseDown(100f, 60f)
        // Down the screen is along the needle; the drag goes on outside what is drawn.
        window.mouseMove(100f, 90f)
        window.mouseMove(100f, 190f)
        window.mouseUp(100f, 190f)
        assertEquals(2, moves.size)
        assertNear(90f, moves[0].x, "first x")
        assertNear(100f, moves[0].y, "first y")
        assertNear(190f, moves[1].x, "second x")
        assertNear(100f, moves[1].y, "second y")
    }

    @Test
    fun aWheelScrollsATurnedContainerAlongItsOwnAxes() {
        val (window, _) = window {
            div {
                needle {
                    rotate(degrees); id("list"); overflowXScroll(); row()
                    div { w(300.px); h(20.px); shrink(0f) }
                }
            }
        }
        // The container scrolls sideways; turned by a quarter, that is down the screen.
        window.scroll(100f, 100f, 0f, 40f)
        window.redraw()
        assertEquals(40f, window.scrollStateOf(window.find { it.key == "list" }.single().id!!)!!.scrollX)
        // Across the screen is across the container, which does not scroll that way.
        assertFalse(window.scroll(100f, 100f, 40f, 0f))
    }

    @Test
    fun aFingerOnATurnedElementIsWhereItIsForIt() {
        val touches = ArrayList<Point>()
        val (window, _) = window {
            div { needle { rotate(degrees); onTouch { touches.add(it.localPosition) } } }
        }
        window.touchDown(0, 100f, 60f, 0L)
        window.touchMove(0, 100f, 70f, 16L)
        window.touchUp(0, 100f, 70f, 32L)
        assertEquals(3, touches.size)
        assertNear(10f, touches[0].x, "down x")
        assertNear(10f, touches[0].y, "down y")
        assertNear(20f, touches[1].x, "move x")
        assertNear(20f, touches[2].x, "up x")
    }

    @Test
    fun aViewInATurnedElementKeepsItsPlaceWhenItIsShownFromItsCache() {
        val button = ButtonView("button")
        val (window, view) = window {
            div {
                needle { rotate(degrees); child(button) }
                div { id("other"); w(20.px); h(20.px); onClick { count++ } }
                text("count $count")
            }
        }
        window.click(100f, 60f)
        assertEquals(1, button.presses)
        // The view around renders again; the button is shown from what it painted before.
        window.click("other")
        window.redraw()
        assertEquals(1, button.renders)
        assertEquals(1, view.count)
        window.click(100f, 60f)
        assertEquals(2, button.presses)
        window.click(60f, 100f)
        assertEquals(2, button.presses)
        // Turned further with the view still cached: it follows.
        view.degrees = 180f
        window.redraw()
        assertEquals(1, button.renders)
        window.click(60f, 100f)
        assertEquals(3, button.presses)
        window.click(100f, 60f)
        assertEquals(3, button.presses)
    }

    @Test
    fun aViewThatTurnsItselfKeepsItsTurnWhileOtherViewsChange() {
        val turned = ButtonView("turned", turnedBy = 90f)
        val plain = ButtonView("plain")
        val (window, _) = window {
            div {
                div { ml(50.px); mt(90.px); child(turned) }
                child(plain)
            }
        }
        window.click(100f, 60f)
        assertEquals(1, turned.presses)
        // Only the other view changes, again and again: the view around both is put together
        // from what it has, and the turned view's hitboxes keep their turn.
        for (i in 1..3) {
            plain.label = "press $i"
            window.redraw()
            window.click(100f, 60f)
            assertEquals(1 + i, turned.presses, "after change $i")
            window.click(60f, 100f)
            assertEquals(1 + i, turned.presses, "the upright box, after change $i")
        }
        assertEquals(1, turned.renders)
        window.click("plain")
        assertEquals(1, plain.presses)
    }

    @Test
    fun aPopoverHangsFromTheUprightBoxAroundItsTurnedAnchor() {
        val (window, _) = window {
            div {
                needle {
                    rotate(degrees)
                    popover(open = true, onClose = {}) { id("menu"); w(30.px); h(10.px); onClick { } }
                }
            }
        }
        // Below the anchor as it is drawn, (90, 50) to (110, 150), not as it is laid out.
        val menu = window.boundsOf("menu")
        assertTrue(menu.y >= 150f, "below what is drawn: $menu")
        assertTrue(menu.x >= 80f && menu.x <= 110f, "under the drawn box: $menu")
    }

    @Test
    fun aCanvasTurnsPartOfWhatItDraws() {
        val (window, _) = window {
            div {
                div {
                    ml(50.px); mt(90.px); w(100.px); h(20.px)
                    canvas({ size(100.px, 20.px) }) {
                        quad(Rect(0f, 0f, 10f, 10f), Color.Black)
                        rotate(45f) { quad(Rect(40f, 0f, 20f, 20f), Color.Black) }
                        rotate(90f, Point(0f, 0f)) { quad(Rect(0f, 0f, 5f, 5f), Color.Black) }
                        rotate(0f) { quad(Rect(90f, 0f, 10f, 10f), Color.Black) }
                    }
                }
            }
        }
        val ops = window.scene.ops
        val kinds = ops.map { if (it is DrawOp.PushLayer) "[" else if (it is DrawOp.PopLayer) "]" else "q" }
        assertEquals("q[q][q]q", kinds.joinToString(""))
        val layers = ops.filterIsInstance<DrawOp.PushLayer>()
        // Around the canvas's middle unless told, and where the canvas is in the window.
        assertEquals(listOf(45f, 100f, 100f), listOf(layers[0].rotation, layers[0].originX, layers[0].originY))
        assertEquals(listOf(90f, 50f, 90f), listOf(layers[1].rotation, layers[1].originX, layers[1].originY))
        assertEquals(Rect(90f, 90f, 20f, 20f), (ops[2] as DrawOp.Quad).bounds)
    }

    @Test
    fun aKeptPictureWithATurnInItMovesItsTurnAlong() {
        // Scene.translate moves the point a layer turns around with what is in it.
        val scene = Scene()
        scene.pushLayer(1f, 1f, 100f, 100f, 45f)
        scene.popLayer()
        scene.translate(10f, 20f, 1f)
        val layer = scene.ops.filterIsInstance<DrawOp.PushLayer>().single()
        assertEquals(110f, layer.originX)
        assertEquals(120f, layer.originY)
        assertEquals(45f, layer.rotation)
    }

    @Test
    fun theHitboxesKnowWhichTurnTheyAreIn() {
        val boxes = HitboxList()
        val element = Div()
        fun add(name: String) = boxes.add(ElementId(null, name), element, Rect(0f, 0f, 10f, 10f), null, -1, 0)
        add("a")
        boxes.beginTurn(0f, 0f, 0f, 1f, null)
        add("b")
        boxes.beginTurn(0f, 0f, 0f, 1f, null)
        add("c")
        boxes.endTurn()
        add("d")
        // A turn nothing takes input in is forgotten.
        boxes.beginTurn(0f, 0f, 0f, 1f, null)
        boxes.endTurn()
        boxes.endTurn()
        add("e")
        assertEquals(2, boxes.turnCount)
        assertEquals(listOf(-1, 0, 1, 0, -1), (0 until boxes.size).map { boxes.turnOf(it) })
        // A view's copy of the part from "b" on, begun inside the first turn, has the second
        // as its own; appended elsewhere, that hangs from the turn open there.
        val view = HitboxList()
        view.assign(boxes, 1, 0, 1)
        assertEquals(1, view.turnCount)
        assertEquals(listOf(-1, 0, -1, -1), (0 until view.size).map { view.turnOf(it) })
        val target = HitboxList()
        target.beginTurn(5f, 5f, 1f, 0f, null)
        target.append(view, -1, 0)
        target.endTurn()
        assertEquals(listOf(0, 1, 0, 0), (0 until target.size).map { target.turnOf(it) })
    }
}
