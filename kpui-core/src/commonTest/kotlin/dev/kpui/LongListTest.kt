package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Lists of ten million rows: 240 million pixels, where a `Float` counts in steps of sixteen.
 * Everything that scrolls has to be as exact there as at the top.
 */
class LongListTest {
    private val count = 10_000_000
    private var handle = ListHandle()
    private var scroll = ScrollHandle()
    private val clicked = ArrayList<Int>()

    private fun window(content: ParentElement.() -> Element): Window {
        val view = object : View() {
            override fun render(): Element = div { col(); sizeFull(); content() }
        }
        val window = Window(FakeHost(), view)
        window.testNanos = 0L
        window.draw(200f, 240f)
        window.redraw()
        return window
    }

    private fun Div.row(index: Int) {
        h(24.px); onClick { clicked += index }
        text("r$index")
    }

    /** Both lists after each other, whose rows are all alike: what holds for one holds for the other. */
    private fun eachList(check: (Window) -> Unit) {
        for (uniform in listOf(true, false)) {
            handle = ListHandle()
            scroll = ScrollHandle()
            check(window {
                if (uniform) uniformList(count, 24.px, { h(240.px); trackScroll(scroll) }, handle) { row(it) }
                else list(count, estimatedHeight = 24.px, handle = handle, block = { h(240.px); trackScroll(scroll) }) { row(it) }
            })
        }
    }

    // As a host does: a jump in a list takes a second frame, which it asks for.
    private fun Window.redraw() = repeat(3) { draw(200f, 240f) }

    /** Where the rows in view begin, by their number. */
    private fun Window.rows(): Map<Int, Float> =
        find { it.text?.startsWith("r") == true && it.isVisible }.associate { it.text!!.drop(1).toInt() to it.bounds.y }.toList().sortedBy { it.first }.toMap()

    /** That the rows in view follow each other, each as far below the one before as it is tall. */
    private fun Window.assertEven() {
        val rows = rows().toList()
        assertTrue(rows.size >= 10, "$rows")
        for ((above, below) in rows.zipWithNext()) {
            assertEquals(above.first + 1, below.first)
            assertEquals(24f, below.second - above.second, 0.01f, "$rows")
        }
    }

    @Test
    fun smallStepsAddUpFarDown() = eachList { window ->
        val top = window.rows().getValue(0)
        handle.scrollToItem(9_000_000)
        window.redraw()
        assertEquals(top, window.rows().getValue(9_000_000), 0.01f)
        repeat(100) {
            assertTrue(window.scroll(100f, 100f, 0f, 0.9f))
            window.draw(200f, 240f)
        }
        window.assertEven()
        // 90 pixels: three rows and 18 pixels of the fourth.
        assertEquals(9_000_003, handle.firstVisibleIndex)
        assertEquals(top + 24f * 4 - 90f, window.rows().getValue(9_000_004), 1f)
        repeat(100) {
            window.scroll(100f, 100f, 0f, -0.9f)
            window.draw(200f, 240f)
        }
        assertEquals(top, window.rows().getValue(9_000_000), 1f)
    }

    @Test
    fun aFingerTakesTheRowsWithItFarDown() = eachList { window ->
        handle.scrollToItem(8_000_000)
        window.redraw()
        val before = window.rows().getValue(8_000_005)
        window.touchDown(0, 100f, 200f, 0)
        window.touchMove(0, 100f, 180f, 16)
        for (step in 1..40) {
            window.touchMove(0, 100f, 180f - step * 0.5f, 16L + step * 16)
            window.draw(200f, 240f)
        }
        assertEquals(before - 40f, window.rows().getValue(8_000_005), 1f)
        window.touchUp(0, 100f, 160f, 2_000)
    }

    @Test
    fun aRowThatIsAskedForStandsWhereItWasAskedFor() = eachList { window ->
        val top = window.rows().getValue(0)
        for (index in listOf(699_051, 1_234_567, 9_999_000, 12)) {
            handle.scrollToItem(index)
            window.redraw()
            window.assertEven()
            assertEquals(index, handle.firstVisibleIndex)
            assertEquals(top, window.rows().getValue(index), 0.01f)
            // Only as far as needed: the last whole row of the ten in view, then the next one.
            handle.revealItem(index + 9)
            window.redraw()
            assertEquals(top, window.rows().getValue(index), 0.01f)
            handle.revealItem(index + 10)
            window.redraw()
            assertEquals(top, window.rows().getValue(index + 1), 0.01f)
        }
    }

    @Test
    fun theScrollbarAndTheEndReachTheLastRowWhole() = eachList { window ->
        val last = window.rows().getValue(9)
        fun atEnd() {
            window.redraw()
            window.assertEven()
            assertEquals(last, window.rows().getValue(count - 1), 0.01f)
            assertTrue(handle.isAtEnd && scroll.isAtBottom)
            assertTrue(!window.scroll(100f, 100f, 0f, 1f), "there is nothing below")
        }
        scroll.scrollToBottom()
        atEnd()
        // The thumb, from the top to the end and half the way back.
        scroll.scrollToTop()
        window.redraw()
        window.mouseMove(195f, 10f)
        window.redraw()
        window.mouseDown(195f, 10f)
        window.mouseMove(195f, 238f)
        atEnd()
        window.mouseMove(195f, 125f)
        window.redraw()
        window.assertEven()
        assertTrue(handle.firstVisibleIndex in 4_500_000..5_500_000, "${handle.firstVisibleIndex}")
        window.mouseUp(195f, 125f)
    }

    @Test
    fun aNotchOfTheWheelGoesToTheEndAndNoFurther() = eachList { window ->
        val last = window.rows().getValue(9)
        handle.scrollToItem(count - 20)
        window.redraw()
        // Off the whole pixels, as a touchpad leaves it.
        repeat(3) { window.scroll(100f, 100f, 0f, 0.1f) }
        window.redraw()
        assertTrue(window.scrollInFrames(100f, 100f, 0f, 1000f))
        assertFalse(window.scrollInFrames(100f, 100f, 0f, 48f), "on its way to the end already")
        for (millis in listOf(16L, 100L, 1000L, 1016L)) {
            window.testNanos = millis * 1_000_000L
            window.draw(200f, 240f)
        }
        assertEquals(last, window.rows().getValue(count - 1), 0.01f)
        assertTrue(handle.isAtEnd)
    }

    @Test
    fun aClickFarDownHitsTheRowThatIsShown() = eachList { window ->
        clicked.clear()
        handle.scrollToItem(7_654_321)
        window.redraw()
        window.clickText("r7654325")
        assertEquals(listOf(7_654_325), clicked)
    }
}
