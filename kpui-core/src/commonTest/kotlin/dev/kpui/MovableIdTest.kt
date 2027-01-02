package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What goes with an element that [Div.movableId] names when its view puts it into another container. */
class MovableIdTest {
    /** A list and a field, beside each other or each in containers of its own, as two skins of an app show them. */
    private class Page(private val movable: Boolean = true) : View() {
        var deep by state(false)
        var away by state(false)
        var other by state(0)
        var name by state("")
        var renders = 0
        val inner = Inner()
        val heard = ArrayList<String>()

        private fun Div.named(key: String) { if (movable) movableId(key) else id(key) }

        private fun Div.rows() = div {
            named("rows"); w(100.px); h(100.px); overflowYScroll()
            for (i in 0 until 20) div { h(40.px); bg(rgb(i)) }
        }

        private fun Div.field() = div {
            named("field")
            textInput(name, { name = it }) { id("input"); w(100.px); h(20.px) }
        }

        private fun Div.part() = div { named("part"); child(inner) }

        override fun render(): Element {
            renders++
            return if (!deep) {
                div { size(full); row(); rows(); field(); part() }
            } else {
                div {
                    size(full)
                    div { onKeyDown { heard.add("bar"); it.propagate() }; div { part(); field() } }
                    div { text("$other") }
                    div { if (away) hidden(); div { rows() } }
                }
            }
        }
    }

    private class Inner : View() {
        var renders = 0
        val field = FocusHandle()

        override fun render(): Element {
            renders++
            return div {
                div {
                    id("lines"); w(50.px); h(50.px); overflowYScroll()
                    for (i in 0 until 9) div { h(40.px); bg(rgb(100 + i)) }
                }
                div { id("box"); size(10.px); focusable(); trackFocus(field) }
            }
        }
    }

    private fun window(view: View) = Window(FakeHost(), view).also { it.testNanos = 0L; it.draw(400f, 400f) }

    private fun Window.redraw(): Scene { draw(400f, 400f); return draw(400f, 400f) }

    private fun Scene.at(fill: Int): Rect = ops.filterIsInstance<DrawOp.Quad>().first { it.fill == rgb(fill) }.bounds

    /** How far the rows that start with [fill] are scrolled: they are 40 tall, the second one is always drawn here. */
    private fun Window.offset(key: String): Float {
        var found: Float? = null
        for (box in find { it.key == key }) found = box.bounds.y
        val top = found ?: error("no $key")
        return scene.at(if (key == "rows") 2 else 101).y - top - (if (key == "rows") 80f else 40f)
    }

    @Test
    fun aScrollPositionGoesAlongIntoAnotherContainer() {
        val page = Page()
        val window = window(page)
        window.scroll(10f, 10f, 0f, 70f)
        window.redraw()
        assertEquals(-70f, window.offset("rows"))
        page.deep = true
        window.redraw()
        assertEquals(-70f, window.offset("rows"))
        page.deep = false
        window.redraw()
        assertEquals(-70f, window.offset("rows"))
    }

    @Test
    fun withAnOrdinaryIdItStartsAnewThere() {
        val page = Page(movable = false)
        val window = window(page)
        window.scroll(10f, 10f, 0f, 70f)
        page.deep = true
        window.redraw()
        assertEquals(0f, window.offset("rows"))
    }

    @Test
    fun aFieldKeepsItsFocusAndItsCaretAndItsKeysGoToTheContainersItIsInNow() {
        val page = Page()
        val window = window(page)
        window.click("input")
        window.textInput("abc")
        window.redraw()
        window.keyDown(Keys.Left)
        window.redraw()
        assertTrue(page.heard.isEmpty())

        page.deep = true
        window.redraw()
        window.textInput("-")
        window.redraw()
        assertEquals("ab-c", page.name)
        window.keyDown(Keys.Escape)
        assertEquals(listOf("bar"), page.heard, "the key goes outwards through the new container")
    }

    @Test
    fun aViewInAMovedElementKeepsItsStateAndKnowsWhereItIs() {
        val page = Page()
        val window = window(page)
        val lines = window.boundsOf("lines")
        window.scroll(lines.x + 5f, lines.y + 5f, 0f, 30f)
        window.click("box")
        window.redraw()
        assertEquals(-30f, window.offset("lines"))

        page.deep = true
        window.redraw()
        assertEquals(-30f, window.offset("lines"))
        assertTrue(window.focused.toString().endsWith("box"))
        window.keyDown(Keys.Escape)
        assertEquals(listOf("bar"), page.heard)

        // Where nothing moves, the view is kept as any other is.
        val renders = page.inner.renders
        page.other = 1
        window.redraw()
        page.other = 2
        window.redraw()
        assertEquals(renders, page.inner.renders)
    }

    @Test
    fun aHiddenContainerHoldsWhatMovedIntoIt() {
        val page = Page()
        val window = window(page)
        window.scroll(10f, 10f, 0f, 70f)
        window.redraw()
        page.deep = true
        window.redraw()
        page.away = true
        repeat(4) { window.redraw() }
        page.away = false
        window.redraw()
        assertEquals(-70f, window.offset("rows"))
    }

    @Test
    fun whatIsGoneIsForgotten() {
        val showing = object {
            var rows = true
        }
        class Sometimes : View() {
            var turn by state(0)
            override fun render(): Element = div {
                size(full)
                if (showing.rows) div {
                    movableId("rows"); w(100.px); h(100.px); overflowYScroll()
                    for (i in 0 until 20) div { h(40.px); bg(rgb(i)) }
                } else text("$turn")
            }
        }
        val view = Sometimes()
        val window = window(view)
        window.scroll(10f, 10f, 0f, 70f)
        window.redraw()
        showing.rows = false
        repeat(3) { view.turn++; window.redraw() }
        showing.rows = true
        view.turn++
        window.redraw()
        assertEquals(0f, window.offset("rows"))
    }

    @Test
    fun twoViewsInOneWindowHaveTheirOwn() {
        val first = Page()
        val second = Page()
        class Both : View() {
            override fun render(): Element = div {
                size(full)
                div { w(400.px); h(200.px); child(first) }
                div { w(400.px); h(200.px); child(second) }
            }
        }
        val window = window(Both())
        window.scroll(10f, 10f, 0f, 70f)
        window.redraw()
        fun tops() = window.find { it.key == "rows" }.map { it.bounds.y }
        fun rows() = window.scene.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == rgb(2) }.map { it.bounds.y }
        assertEquals(tops()[0] + 10f, rows()[0])
        assertEquals(tops()[1] + 80f, rows()[1])
        first.deep = true
        window.redraw()
        assertEquals(tops()[0] + 10f, rows()[0])
        assertEquals(tops()[1] + 80f, rows()[1])
    }

    @Test
    fun aWindowMadeAgainFindsItInTheArrangementItHasThen() {
        val first = window(Page())
        first.scroll(10f, 10f, 0f, 70f)
        first.redraw()
        val saved = SavedState.decode(first.saveState().encode())!!
        first.dispose()

        val page = Page().also { it.deep = true }
        val second = Window(FakeHost(), page)
        second.restoreState(saved)
        second.redraw()
        assertEquals(-70f, second.offset("rows"))
    }

    @Test
    fun theLastNameCounts() {
        class Renamed : View() {
            override fun render(): Element = div { div { movableId("a"); id("b"); size(10.px); onClick { } } }
        }
        val window = window(Renamed())
        val id = window.find { it.key == "b" }.single().id!!
        assertFalse(id.isInMoving)
    }
}
