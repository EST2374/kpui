package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a hidden element holds of the views inside it: their element state, so that they find
 * their place again, but not the views themselves once the window dropped them.
 */
class HiddenStatesTest {
    /** A list whose id changes with every visit, as a pager's that starts anew each time. */
    private class Strip : View() {
        var visits by state(0)

        override fun render(): Element = div {
            id("strip-$visits"); size(100.px); overflowYScroll()
            for (i in 0 until 10) div { h(40.px) }
        }
    }

    private class Page : View() {
        var open by state(true)
        var visits by state(0)

        override fun render(): Element = div {
            div {
                id("drawer")
                if (!open) hidden()
                child("strip", { Strip() }) { it.visits = visits }
            }
        }
    }

    @Test
    fun aHiddenElementDoesNotKeepTheViewsThatWereInsideIt() {
        val page = Page()
        val window = Window(FakeHost(), page)
        window.testNanos = 0L
        fun frames() = repeat(4) { window.draw(200f, 200f) }
        frames()
        // Closed, as a drawer is most of the time; what is in it is built again all the same.
        page.open = false
        frames()
        for (visit in 1..5) {
            page.visits = visit
            frames()
            assertEquals(0, window.statesOfDroppedViews(), "after visit $visit")
        }
    }
}
