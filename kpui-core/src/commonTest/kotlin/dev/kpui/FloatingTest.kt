package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [floating] and [Div.keepClear] (issue #573): what floats is placed in what the system's bars,
 * the keyboard and the bars of the app along the window's edges leave, without numbers for any
 * of them.
 */
class FloatingTest {
    private class Screen(private val content: Screen.() -> Element) : View() {
        var tabs by state(false)
        var bar by state(true)
        var floats by state(true)
        var pressed = 0
        override fun render(): Element = content()
    }

    /** A view that stays as it is, around one that changes, so that its picture and hitboxes are kept. */
    private class Kept : View() {
        var renders = 0
        override fun render(): Element {
            renders++
            return div { id("foot"); h(56.px); keepClear() }
        }
    }

    private class Ticker : View() {
        var time by state(0)
        override fun render(): Element = div { text("$time") }
    }

    private val host = FakeHost()
    private lateinit var window: Window

    @BeforeTest
    fun still() {
        SystemAppearance.motion = MotionPreference.None
    }

    @AfterTest
    fun reset() {
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        SystemAppearance.motion = MotionPreference.Full
        if (::window.isInitialized) window.dispose()
    }

    private fun show(view: View): Window {
        window = Window(host, view)
        window.draw(400f, 800f)
        return window
    }

    /** A screen as the apps have it: content, then a bar at the foot, inside the safe area. */
    private fun Screen.phone(): Element = div {
        col(); sizeFull(); style.padding = SystemAppearance.safeArea
        if (tabs) div { id("tabs"); h(40.px); keepClear() }
        div { id("content"); flex1() }
        if (bar) div { id("bar"); h(64.px); keepClear() }
        if (floats) floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px); onClick { pressed++ } }
    }

    @Test
    fun aFloatingBoxIsPlacedByItsInsetsInTheWindowWithoutBars() {
        val window = show(Screen { div { sizeFull(); floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px) } } })
        assertEquals(Rect(16f, 800f - 16f - 48f, 368f, 48f), window.boundsOf("snack"))
    }

    @Test
    fun itStaysClearOfTheSystemsBarsAndOfABarAtTheFootThatKeepsClear() {
        SystemAppearance.safeArea = Edges(24f, 0f, 30f, 0f)
        val screen = Screen { phone() }
        val window = show(screen)
        // The bar ends where the navigation bar begins, 30 above the window's foot.
        assertEquals(800f - 30f - 64f - 16f - 48f, window.boundsOf("snack").y)
        screen.bar = false
        window.draw(400f, 800f)
        assertEquals(800f - 30f - 16f - 48f, window.boundsOf("snack").y, "without the bar, above the navigation bar")
    }

    @Test
    fun theKeyboardLiftsIt() {
        SystemAppearance.safeArea = Edges(24f, 0f, 30f, 0f)
        val screen = Screen { phone() }
        val window = show(screen)
        // The keyboard is part of the safe area; the bar that keeps clear rides on it.
        SystemAppearance.safeArea = Edges(24f, 0f, 300f, 0f)
        SystemAppearance.keyboardHeight = 270f
        window.draw(400f, 800f)
        assertEquals(800f - 300f - 64f - 16f - 48f, window.boundsOf("snack").y)
    }

    @Test
    fun barsAtTheTopAndAtTheSidesKeepItClearToo() {
        val window = show(
            Screen {
                div {
                    sizeFull(); row()
                    div { id("rail"); w(72.px); hFull(); keepClear() }
                    div {
                        flex1(); col()
                        div { id("top"); h(56.px); keepClear() }
                        div { id("tabs"); h(40.px); keepClear() }
                        div { flex1() }
                    }
                    floating { id("chip"); left(8.px); top(8.px); w(100.px); h(32.px) }
                }
            },
        )
        // The top bar spans only the part right of the rail and still counts for the top; the
        // tabs under it lie on it and count with it.
        assertEquals(Rect(72f + 8f, 56f + 40f + 8f, 100f, 32f), window.boundsOf("chip"))
    }

    @Test
    fun aBarThatDoesNotReachAnEdgeOrIsHiddenChangesNothing() {
        val screen = Screen {
            div {
                sizeFull(); col()
                div { flex1() }
                div { id("middle"); h(40.px); keepClear() }
                div { h(100.px) }
                div { id("bar"); h(64.px); keepClear(); if (!bar) hidden() }
                floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px) }
            }
        }
        screen.bar = false
        val window = show(screen)
        assertEquals(800f - 16f - 48f, window.boundsOf("snack").y)
        screen.bar = true
        window.draw(400f, 800f)
        // The bar comes, and the box in the middle, which now lies on nothing that reaches the
        // edge either, still changes nothing.
        assertEquals(800f - 64f - 16f - 48f, window.boundsOf("snack").y)
    }

    @Test
    fun aBarInAViewKeptFromTheLastFrameStillCounts() {
        val ticker = Ticker()
        val kept = Kept()
        val window = show(
            Screen {
                div {
                    sizeFull(); col()
                    div { flex1(); child(ticker) }
                    child(kept)
                    floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px) }
                }
            },
        )
        assertEquals(800f - 56f - 16f - 48f, window.boundsOf("snack").y)
        ticker.time = 1
        window.draw(400f, 800f)
        assertEquals(1, kept.renders, "the view with the bar was kept")
        assertEquals(800f - 56f - 16f - 48f, window.boundsOf("snack").y)
    }

    @Test
    fun itTakesPressesWhereItIsAndIsNoPopoverThatIsOpen() {
        var below = 0
        val screen = Screen {
            div {
                sizeFull()
                div { id("under"); sizeFull(); onClick { below++ } }
                if (floats) floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px); onClick { pressed++ } }
            }
        }
        val window = show(screen)
        assertFalse(window.hasOpenPopover, "a snackbar is no menu that Escape or back would close")
        assertFalse(window.handlesBack)
        window.click("snack")
        assertEquals(1, screen.pressed)
        assertEquals(0, below, "the press does not reach what is under it")
        window.click(200f, 100f)
        assertEquals(1, below)
        screen.floats = false
        window.draw(400f, 800f)
        window.click(200f, 800f - 40f)
        assertEquals(1, screen.pressed)
        assertEquals(2, below, "gone, it takes nothing")
    }

    @Test
    fun tabGoesOnFromItsButtonToTheRestOfTheWindow() {
        val screen = Screen {
            div {
                sizeFull(); col()
                div { id("first"); h(20.px); focusable() }
                div { id("second"); h(20.px); focusable() }
                floating { left(16.px); bottom(16.px); div { id("undo"); w(60.px); h(30.px); focusable() } }
            }
        }
        val window = show(screen)
        window.focusNext()
        window.draw(400f, 800f)
        window.focusNext()
        window.draw(400f, 800f)
        window.focusNext()
        window.draw(400f, 800f)
        assertEquals("undo", window.focused?.key, "after the rest of the window")
        window.focusNext()
        window.draw(400f, 800f)
        assertEquals("first", window.focused?.key, "not held in the floating box")
    }

    @Test
    fun aDialogCoversWhatFloats() {
        val screen = Screen {
            div {
                sizeFull()
                // The dialog's anchor comes first in the tree, the floating box after it.
                div {
                    popover(true, onClose = {}, placement = Placement.Center, modal = true, scrimColor = Color(0x80000000.toInt())) {
                        id("dialog"); w(200.px); h(100.px); bg(rgb(0x0000FF))
                    }
                }
                floating { id("snack"); left(16.px); right(16.px); bottom(16.px); h(48.px); bg(rgb(0x00FF00)) }
            }
        }
        val window = show(screen)
        val ops = window.draw(400f, 800f).ops
        val snack = ops.indexOfFirst { it is DrawOp.Quad && it.fill == rgb(0x00FF00) }
        val dialog = ops.indexOfFirst { it is DrawOp.Quad && it.fill == rgb(0x0000FF) }
        assertTrue(snack in 0 until dialog, "the floating box is painted first, at $snack, the dialog at $dialog")
        assertTrue(window.hasOpenPopover)
    }

    @Test
    fun itComesInAndGoesOutWithMotion() {
        SystemAppearance.motion = MotionPreference.Full
        val screen = Screen { phone() }
        screen.floats = false
        var now = 1_000_000_000L
        window = Window(host, screen)
        fun frame(afterMillis: Long = 16L): Scene {
            now += afterMillis * 1_000_000L
            window.testNanos = now
            return window.draw(400f, 800f, 1f, now)
        }
        fun asksForMore(): Boolean {
            val before = host.frames
            frame()
            return host.frames > before
        }
        frame()
        frame()
        screen.floats = true
        assertTrue(asksForMore(), "on its way in")
        repeat(20) { frame() }
        assertFalse(asksForMore(), "in place")
        screen.floats = false
        assertTrue(asksForMore(), "on its way out")
        repeat(20) { frame() }
        assertFalse(asksForMore(), "gone")
    }
}
