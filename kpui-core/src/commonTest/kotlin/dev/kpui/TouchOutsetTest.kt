package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [Div.touchOutset]: input around a box, and who gets a point that several could have. */
class TouchOutsetTest {
    private val log = ArrayList<String>()
    private var window: Window? = null

    @AfterTest
    fun close() {
        window?.dispose()
    }

    private fun show(root: View): Window = Window(FakeHost(), root).also {
        window = it
        it.draw(200f, 200f)
    }

    private fun show(block: Div.() -> Unit): Window = show(Plain(block))

    private class Plain(private val content: Div.() -> Unit) : View() {
        override fun render(): Element = div { relative(); sizeFull(); content() }
    }

    private fun ParentElement.box(name: String, x: Float, y: Float, side: Float, more: Div.() -> Unit = {}) = div {
        id(name); absolute(); left(x.px); top(y.px); size(side.px)
        onClick { log.add(name) }
        more()
    }

    private fun Window.clickedAt(x: Float, y: Float): String? {
        log.clear()
        mouseMove(x, y)
        mouseDown(x, y)
        mouseUp(x, y)
        draw(200f, 200f)
        return log.singleOrNull()
    }

    @Test
    fun aBoxTakesInputAroundItAndKeepsItsBounds() {
        var bounds: Rect? = null
        val window = show {
            box("small", 100f, 100f, 20f) { touchOutset(14.px, 5.px); onMouseDown { bounds = it.bounds; it.propagate() } }
        }
        assertEquals("small", window.clickedAt(110f, 110f))
        assertEquals("small", window.clickedAt(87f, 110f))
        assertEquals(Rect(100f, 100f, 20f, 20f), bounds, "the event says where the box is, not where it takes input")
        assertEquals("small", window.clickedAt(133f, 124f))
        assertNull(window.clickedAt(85f, 110f))
        assertNull(window.clickedAt(110f, 94f), "less above and below than beside it")
        assertEquals(Rect(100f, 100f, 20f, 20f), window.find { it.key == "small" }.single().bounds)
    }

    @Test
    fun aGapGoesToTheNearestAndABoxKeepsItsOwn() {
        val window = show {
            box("left", 0f, 0f, 40f) { touchOutset(30.px) }
            box("right", 50f, 0f, 40f) { touchOutset(30.px) }
            box("plain", 100f, 0f, 40f)
        }
        assertEquals("left", window.clickedAt(44f, 20f))
        assertEquals("right", window.clickedAt(46f, 20f))
        assertEquals("left", window.clickedAt(35f, 20f), "the box painted later reaches into this one, and does not take its points")
        assertEquals("right", window.clickedAt(95f, 20f))
        assertEquals("plain", window.clickedAt(105f, 20f), "nor those of one that takes nothing around it")
    }

    @Test
    fun whatLiesBehindGivesItsPointsUp() {
        val window = show {
            box("photo", 0f, 0f, 200f)
            div {
                id("card"); absolute(); left(20.px); top(20.px); size(100.px); onClick { log.add("card") }
                box("close", 70f, 10f, 20f) { touchOutset(12.px) }
            }
        }
        assertEquals("close", window.clickedAt(85f, 40f), "over the card, which is around the button")
        assertEquals("close", window.clickedAt(121f, 40f), "over the photo, which is only behind it")
        assertEquals("card", window.clickedAt(60f, 60f))
        assertEquals("photo", window.clickedAt(180f, 180f))
    }

    @Test
    fun aScrollContainerCutsTheOutsetAndOneOutOfSightHasNone() {
        val window = show {
            div {
                id("list"); absolute(); left(0.px); top(50.px); w(100.px); h(100.px); overflowYScroll()
                div { h(400.px); flexNone(); relative(); box("row", 0f, 0f, 20f) { touchOutset(10.px) } }
            }
        }
        assertEquals("row", window.clickedAt(10f, 75f))
        assertNull(window.clickedAt(10f, 45f), "above the list")
        window.scroll(10f, 60f, 0f, 25f)
        window.draw(200f, 200f)
        assertTrue(window.find { it.key == "row" }.none { it.isVisible })
        assertNull(window.clickedAt(10f, 51f), "the box is scrolled away, and what reaches into view is no button")
    }

    @Test
    fun aTurnedBoxAndAReusedViewKeepTheirOutsets() {
        class Row : View() {
            override fun render(): Element = div {
                relative(); size(200.px)
                div { absolute(); left(80.px); top(80.px); size(40.px); rotate(45f); box("turned", 0f, 0f, 40f) { touchOutset(10.px) } }
            }
        }
        class Page(val row: Row) : View() {
            var count by state(0)
            override fun render(): Element = div { relative(); sizeFull(); child(row); text("$count") }
        }
        val page = Page(Row())
        val window = show(page)
        // The corner of the square points up: 28 pixels above the middle, and the outset 10 on each side of it.
        for (round in 0..1) {
            assertEquals("turned", window.clickedAt(100f, 65f))
            assertEquals("turned", window.clickedAt(100f, 60f))
            assertNull(window.clickedAt(80f, 70f - 10f))
            page.count++
            window.draw(200f, 200f)
        }
    }
}
