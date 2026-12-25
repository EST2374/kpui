package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Div.onSizeChange]: an element's size for the code that needs it. */
class SizeChangeTest {
    private val host = FakeHost()

    /** A panel of a fixed width beside a box that takes the rest and shows how much that is. */
    private class Panels : View() {
        var panel by state(100f)
        var inset by state(0f)
        var room by state(Size.Zero)
        var renders = 0
        val heard = ArrayList<Size>()
        override fun render(): Element {
            renders++
            return div {
                row(); w(100.percent); h(100.percent)
                div { w(panel.px); h(20.px); shrink(0f) }
                div {
                    id("rest"); grow(); ml(inset.px)
                    onSizeChange { heard.add(it); room = it }
                    // Half the room, which only the size can say.
                    div { id("half"); w((room.width / 2).px); h(10.px); onClick { } }
                }
            }
        }
    }

    @Test
    fun theFirstFrameShownKnowsTheSize() {
        val view = Panels()
        val window = Window(host, view)
        window.draw(400f, 200f)
        assertEquals(listOf(Size(300f, 200f)), view.heard)
        assertEquals(2, view.renders)
        assertEquals(150f, window.boundsOf("half").width)
    }

    @Test
    fun itAsksForNoFrameMoreAndIsHeardOnce() {
        val view = Panels()
        val window = Window(host, view)
        window.draw(400f, 200f)
        host.frames = 0
        window.draw(400f, 200f)
        window.draw(400f, 200f)
        assertEquals(1, view.heard.size)
        assertEquals(2, view.renders)
        assertEquals(0, host.frames)
    }

    @Test
    fun aNeighbourAndTheWindowChangeIt() {
        val view = Panels()
        val window = Window(host, view)
        window.draw(400f, 200f)
        view.panel = 200f
        window.draw(400f, 200f)
        assertEquals(Size(200f, 200f), view.heard.last())
        assertEquals(100f, window.boundsOf("half").width)
        window.draw(300f, 100f)
        assertEquals(Size(100f, 100f), view.heard.last())
        assertEquals(50f, window.boundsOf("half").width)
        assertEquals(3, view.heard.size)
    }

    /** A view that does not render again is laid out again when its place changes size. */
    @Test
    fun aKeptViewHearsOfIt() {
        class Inner : View() {
            var renders = 0
            val heard = ArrayList<Size>()
            override fun render(): Element {
                renders++
                return div { w(100.percent); h(20.px); onSizeChange { heard.add(it) } }
            }
        }
        val inner = Inner()
        val outer = object : View() {
            var width by state(100f)
            override fun render() = div { div { w(width.px); child(inner) } }
        }
        val window = Window(host, outer)
        window.draw(400f, 200f)
        outer.width = 250f
        window.draw(400f, 200f)
        assertEquals(listOf(Size(100f, 20f), Size(250f, 20f)), inner.heard)
        assertEquals(1, inner.renders)
    }

    @Test
    fun movingTurningAndHidingSayNothing() {
        val heard = ArrayList<Size>()
        val view = object : View() {
            var x by state(0f)
            var there by state(true)
            override fun render() = div {
                div {
                    id("box"); w(40.px); h(30.px); ml(x.px); rotate(x)
                    if (!there) hidden()
                    onSizeChange { heard.add(it) }
                }
            }
        }
        val window = Window(host, view)
        window.draw(400f, 200f)
        view.x = 50f
        window.draw(400f, 200f)
        view.there = false
        window.draw(400f, 200f)
        view.there = true
        window.draw(400f, 200f)
        assertEquals(listOf(Size(40f, 30f)), heard)
    }

    /** One that is taken out and comes back is a new one. */
    @Test
    fun anElementThatComesBackIsHeardAgain() {
        val heard = ArrayList<Size>()
        val view = object : View() {
            var there by state(true)
            override fun render() = div {
                if (there) div { id("box"); w(40.px); h(30.px); onSizeChange { heard.add(it) } }
            }
        }
        val window = Window(host, view)
        window.draw(400f, 200f)
        view.there = false
        repeat(3) { window.draw(400f, 200f) }
        view.there = true
        window.draw(400f, 200f)
        assertEquals(2, heard.size)
    }

    /** What never comes to rest must not hang the frame: it goes on in later ones. */
    @Test
    fun aSizeThatFollowsItselfDoesNotHang() {
        val view = object : View() {
            var width by state(10f)
            override fun render() = div {
                div { w(width.px); h(10.px); onSizeChange { width = it.width + 1f } }
            }
        }
        val window = Window(host, view)
        host.frames = 0
        window.draw(400f, 200f)
        assertTrue(view.width < 20f)
        assertEquals(1, host.frames)
        val before = view.width
        window.draw(400f, 200f)
        assertTrue(view.width > before)
    }
}
