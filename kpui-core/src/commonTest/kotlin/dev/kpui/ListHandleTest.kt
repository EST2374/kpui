package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [ListHandle] on both kinds of list: where they are, as state, and going to an item. */
class ListHandleTest {
    private class Page(private val uniform: Boolean, private val before: (ListHandle) -> Unit = {}) : View() {
        val handle = ListHandle().also(before)
        var count by state(100)
        var sticky by state(false)
        var renders = 0
        val place = Place(handle)

        override fun render(): Element {
            renders++
            return div {
                col(); size(100.px, 120.px)
                child(place)
                val row: Div.(Int) -> Unit = { index -> h(20.px); id("row-$index"); onClick {}; text("Row $index") }
                if (uniform) uniformList(count, 20.px, block = { h(100.px); if (sticky) stickToBottom() }, handle = handle, item = row)
                else list(count, handle = handle, block = { h(100.px); if (sticky) stickToBottom() }, item = row)
            }
        }
    }

    /** What an app would show beside a list: it reads the handle and renders on its own. */
    private class Place(private val handle: ListHandle) : View() {
        val seen = ArrayList<String>()

        override fun render(): Element {
            val now = "${handle.firstVisibleIndex}-${handle.lastVisibleIndex}" + if (handle.isAtEnd) " end" else ""
            seen.add(now)
            return div { h(20.px); text(now) }
        }
    }

    private val windows = ArrayList<Window>()

    private fun open(page: Page): Window = Window(FakeHost(), page).also { windows.add(it); it.draw(100f, 400f) }

    private fun Window.settle() {
        repeat(4) { draw(100f, 400f) }
    }

    @AfterTest
    fun close() = windows.forEach { it.dispose() }

    private fun both(test: (uniform: Boolean) -> Unit) {
        test(true)
        test(false)
    }

    @Test
    fun aViewThatReadsTheHandleFollowsTheList() = both { uniform ->
        val page = Page(uniform)
        val window = open(page)
        window.settle()
        assertEquals("0-4", page.place.seen.last())
        val renders = page.renders
        val before = page.place.seen.size
        // Within the first row: other pixels, the same rows but one.
        window.scroll(50f, 60f, 0f, 10f)
        window.settle()
        assertEquals("0-5", page.place.seen.last(), "uniform $uniform, at ${page.handle.firstVisibleOffset}")
        window.scroll(50f, 60f, 0f, 5f)
        window.settle()
        assertEquals(before + 1, page.place.seen.size, "nothing changed that it shows")
        page.handle.scrollToEnd()
        window.settle()
        assertEquals("95-99 end", page.place.seen.last())
        assertEquals(renders, page.renders, "the list's own view does not render for it")
    }

    @Test
    fun aListGoesToAnItem() = both { uniform ->
        val page = Page(uniform)
        val window = open(page)
        val handle = page.handle
        handle.scrollToItem(40, 5f)
        window.settle()
        assertEquals(40 to 5f, handle.firstVisibleIndex to handle.firstVisibleOffset)
        assertEquals(45, handle.lastVisibleIndex)
        // As little as needed: not at all, to the bottom edge, to the top edge.
        handle.revealItem(42)
        window.settle()
        assertEquals(40 to 5f, handle.firstVisibleIndex to handle.firstVisibleOffset)
        handle.revealItem(50)
        window.settle()
        assertEquals(46 to 50, handle.firstVisibleIndex to handle.lastVisibleIndex)
        handle.revealItem(10)
        window.settle()
        assertEquals(10 to 14, handle.firstVisibleIndex to handle.lastVisibleIndex)
        assertTrue(window.shows("Row 10"))
        // Kept within the list.
        handle.scrollToItem(98)
        window.settle()
        assertEquals(95, handle.firstVisibleIndex)
        assertTrue(handle.isAtEnd)
        handle.scrollToTop()
        window.settle()
        assertEquals(0, handle.firstVisibleIndex)
        assertFalse(handle.isAtEnd)
    }

    @Test
    fun whatWasAskedBeforeTheFirstFrameShowsInIt() {
        for (ask in listOf<Pair<String, (ListHandle) -> Unit>>(
            "Row 50" to { it.scrollToItem(50) }, "Row 50" to { it.revealItem(50) }, "Row 99" to { it.scrollToEnd() },
        )) {
            val window = open(Page(uniform = true, before = ask.second))
            assertTrue(window.shows(ask.first), "${ask.first} in ${window.find { it.text != null && it.isVisible }}")
        }
    }

    @Test
    fun theEndIncludesWhatWasJustAdded() = both { uniform ->
        val page = Page(uniform)
        val window = open(page)
        window.settle()
        page.count = 120
        page.handle.scrollToEnd()
        window.settle()
        assertEquals(119, page.handle.lastVisibleIndex)
        page.count = 3
        window.settle()
        assertEquals("0-2 end", page.place.seen.last())
        page.count = 0
        window.settle()
        assertEquals(-1, page.handle.lastVisibleIndex)
    }

    @Test
    fun aListThatKeepsToItsEndGoesAwayFromItWhenAsked() = both { uniform ->
        val page = Page(uniform)
        page.sticky = true
        val window = open(page)
        window.settle()
        assertTrue(page.handle.isAtEnd)
        page.handle.scrollToItem(10)
        window.settle()
        assertEquals(10, page.handle.firstVisibleIndex)
        page.count = 130
        window.settle()
        assertEquals(10, page.handle.firstVisibleIndex)
    }

    /** Rows that all change their height at once. */
    private class Rows : View() {
        val handle = ListHandle()
        var height by state(20f)

        override fun render(): Element {
            val h = height
            return div {
                size(100.px, 100.px)
                list(100, handle = handle, block = { h(100.px) }) { index -> h(h.px); text("Row $index") }
            }
        }
    }

    @Test
    fun aListAtItsEndStaysThereWhenItsRowsBecomeLower() {
        // The range ends far above the rows that were laid out then, for one frame.
        for (lower in listOf(2f, 10f)) {
            val page = Rows()
            val window = Window(FakeHost(), page).also { windows.add(it); it.draw(100f, 400f) }
            page.handle.scrollToEnd()
            window.settle()
            assertEquals(99, page.handle.lastVisibleIndex)
            page.height = lower
            window.settle()
            assertTrue(page.handle.isAtEnd)
            assertEquals(99, page.handle.lastVisibleIndex, "rows of $lower")
            assertEquals(100 - (100 / lower).toInt(), page.handle.firstVisibleIndex, "rows of $lower")
        }
    }
}
