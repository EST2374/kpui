package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A view whose content the test gives; a new one stands for the view of an activity made again. */
private class PageView(private val content: PageView.() -> Element) : View() {
    var count by state(0)

    override fun render(): Element = content()
}

/** Two pages side by side, each the same class: neither can tell which saved state is its own. */
private class TwinsView(private val page: () -> View) : View() {
    override fun render(): Element = div { row(); child(page()); child(page()) }
}

/** Remembers what it was given, and saves [value]. */
private class Recorder(var value: String) : StateSaver {
    var restored: String? = null

    override fun save(into: SavedState) = into.putString("value", value)

    override fun restore(from: SavedState) {
        restored = from.getString("value")
    }
}

class SavedStateTest {
    private fun window(view: View): Window = Window(FakeHost(), view).also { it.draw(200f, 200f) }

    private fun Window.redraw(): Scene = draw(200f, 200f)

    private fun Scene.top(fill: Color): Float = ops.filterIsInstance<DrawOp.Quad>().first { it.fill == fill }.bounds.y

    // What a host keeps: the state goes through text, as on Android.
    private fun Window.saveAsText(): SavedState = SavedState.decode(saveState().encode())!!

    // A page with a scrolling column of 20 rows, 40 tall, of which [rows] are there.
    private fun scrollingPage(rows: () -> Int = { 20 }) = PageView {
        div {
            size(full)
            div {
                id("rows"); h(100.px); overflowYScroll()
                for (i in 0 until rows()) div { h(40.px); bg(rgb(i)) }
            }
        }
    }

    @Test
    fun aStateComesBackFromItsText() {
        val inner = SavedState()
        inner.putFloat("nan", Float.NaN)
        inner.putFloat("end", Float.POSITIVE_INFINITY)
        val state = SavedState()
        state.putString("plain", "Grüße / 3:4;5 \n\u0000")
        state.putString("empty", "")
        state.putInt("int", -7)
        state.putLong("long", Long.MAX_VALUE)
        state.putFloat("float", 12.5f)
        state.putBoolean("yes", true)
        state.putStrings("screens", listOf("list", "thread:42", ""))
        state.putState("inner", inner)
        state.putState("none", SavedState())

        val back = SavedState.decode(state.encode())!!
        assertEquals(state, back)
        assertEquals("Grüße / 3:4;5 \n\u0000", back.getString("plain"))
        assertEquals(listOf("list", "thread:42", ""), back.getStrings("screens"))
        assertTrue(back.getState("inner")!!.getFloat("nan")!!.isNaN())
        assertEquals(Float.POSITIVE_INFINITY, back.getState("inner")!!.getFloat("end"))
        assertNull(back.getInt("plain"), "a value of another type reads as none")
    }

    @Test
    fun textThatIsNotAStateReadsAsNone() {
        val text = SavedState().apply { putString("a", "b"); putInt("c", 1) }.encode()
        assertNull(SavedState.decode(""))
        assertNull(SavedState.decode("hello"))
        assertNull(SavedState.decode(text.dropLast(1)), "cut short")
        assertNull(SavedState.decode(text + "x"), "with more after it")
        assertNull(SavedState.decode(text.replaceFirst("1:2;", "1:-2;")), "a count below zero")
    }

    @Test
    fun aScrollContainerIsWhereItWasInAWindowMadeAgain() {
        val first = window(scrollingPage())
        first.scroll(10f, 10f, 0f, 130f)
        assertEquals(-130f, first.redraw().top(rgb(0)))
        val saved = first.saveAsText()
        first.dispose()

        val second = Window(FakeHost(), scrollingPage())
        second.restoreState(saved)
        assertEquals(-130f, second.draw(200f, 200f).top(rgb(0)))
    }

    @Test
    fun aRestoredOffsetWaitsForItsContent() {
        // The rows come from a model that reads them after the first frame.
        var rows = 0
        val first = window(scrollingPage())
        first.scroll(10f, 10f, 0f, 500f)
        val saved = first.saveAsText()

        val view = scrollingPage { rows }
        val second = Window(FakeHost(), view)
        second.restoreState(saved)
        second.redraw()
        rows = 5
        view.count++
        // Only 100 of the 500 fit: as far as there is.
        assertEquals(-100f, second.redraw().top(rgb(0)))
        // Saved again meanwhile (the activity made again twice), it still wants the end.
        val again = second.saveAsText()
        rows = 20
        view.count++
        assertEquals(-500f, second.redraw().top(rgb(0)))

        val third = Window(FakeHost(), scrollingPage())
        third.restoreState(again)
        assertEquals(-500f, third.redraw().top(rgb(0)))
    }

    @Test
    fun aScrollByTheUserEndsTheWaitForContent() {
        var rows = 5
        val first = window(scrollingPage())
        first.scroll(10f, 10f, 0f, 300f)
        val saved = first.saveAsText()

        val view = scrollingPage { rows }
        val second = Window(FakeHost(), view)
        second.restoreState(saved)
        assertEquals(-100f, second.redraw().top(rgb(0)))
        second.scroll(10f, 10f, 0f, -60f)
        assertEquals(-40f, second.redraw().top(rgb(0)))
        rows = 20
        view.count++
        assertEquals(-40f, second.redraw().top(rgb(0)), "the user's offset stays")
    }

    @Test
    fun aKeyedListFindsItsItemAgainAfterItemsCameAbove() {
        val items = ArrayList((0 until 100).toList())
        val handle = ListHandle()
        fun page(withHandle: Boolean) = PageView {
            div {
                val source = items.toList()
                list(count = source.size, key = { source[it].toLong() }, handle = if (withHandle) handle else null, block = { h(100.px) }) { index ->
                    h(30.px)
                    bg(rgb(0x1000 + source[index]))
                }
            }
        }
        val first = window(page(withHandle = true))
        handle.scrollToItem(30, offset = 5f)
        assertEquals(-5f, first.redraw().top(rgb(0x1000 + 30)))
        val saved = first.saveAsText()

        // While the app was gone, three items came above.
        items.addAll(0, listOf(200, 201, 202))
        val again = Window(FakeHost(), page(withHandle = false))
        again.restoreState(saved)
        again.redraw()
        assertEquals(-5f, again.redraw().top(rgb(0x1000 + 30)))
    }

    @Test
    fun aListThatKeepsToItsEndStartsThereAgain() {
        val messages = ArrayList((0 until 50).map { it })
        fun page() = PageView {
            div {
                count
                val source = messages.toList()
                list(count = source.size, block = { h(100.px); stickToBottom() }) { index ->
                    h(30.px)
                    bg(rgb(0x2000 + source[index]))
                }
            }
        }
        val first = window(page())
        assertEquals(70f, first.redraw().top(rgb(0x2000 + 49)))
        val saved = first.saveAsText()

        messages.add(50)
        val again = Window(FakeHost(), page())
        again.restoreState(saved)
        again.redraw()
        assertEquals(70f, again.redraw().top(rgb(0x2000 + 50)), "at the end, with what came meanwhile")
    }

    @Test
    fun aListScrolledUpIsNotTakenToItsEnd() {
        val handle = ListHandle()
        fun page(withHandle: Boolean) = PageView {
            div {
                list(count = 50, handle = if (withHandle) handle else null, block = { h(100.px); stickToBottom() }) { index ->
                    h(30.px)
                    bg(rgb(0x2000 + index))
                }
            }
        }
        val first = window(page(withHandle = true))
        handle.scrollToItem(10)
        assertEquals(0f, first.redraw().top(rgb(0x2000 + 10)))
        val saved = first.saveAsText()

        val again = Window(FakeHost(), page(withHandle = false))
        again.restoreState(saved)
        again.redraw()
        assertEquals(0f, again.redraw().top(rgb(0x2000 + 10)))
    }

    @Test
    fun saversGetTheirPartWhenRestoredOrWhenTheyCome() {
        val first = window(scrollingPage())
        first.keepState("screens", Recorder("thread:42"))
        first.keepState("other", Recorder("tab"))
        val saved = first.saveAsText()

        // Registered before the restore: given its part then. One that comes later gets it then.
        val second = window(scrollingPage())
        val screens = Recorder("")
        second.keepState("screens", screens)
        second.restoreState(saved)
        assertEquals("thread:42", screens.restored)
        // Not registered yet and saved again: what it had waits on for the next window.
        val third = window(scrollingPage())
        third.restoreState(second.saveAsText())
        val other = Recorder("")
        third.keepState("other", other)
        assertEquals("tab", other.restored)

        third.forgetState("other")
        assertNull(third.saveState().getState("kept")!!.getState("other"))
    }

    @Test
    fun twoViewsOfOneClassSideBySideAreNotRestored() {
        val first = window(TwinsView { scrollingPage() })
        first.scroll(10f, 10f, 0f, 120f)
        assertEquals(-120f, first.redraw().top(rgb(0)))
        val saved = first.saveAsText()
        assertTrue(saved.getState("elements")!!.isEmpty, "neither can be told from the other")
    }
}
