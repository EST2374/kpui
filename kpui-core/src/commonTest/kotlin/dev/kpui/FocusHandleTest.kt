package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Focus from code: [FocusHandle] and [Div.trackFocus]. */
class FocusHandleTest {
    /** A row of the page that renders by itself, so that the page's frames reuse its picture. */
    private class Side : View() {
        val handle = FocusHandle()
        var renders = 0

        override fun render(): Element {
            renders++
            return div { id("side"); w(60.px); h(20.px); trackFocus(handle) }
        }
    }

    private class Page : View() {
        val field = FocusHandle()
        val panelField = FocusHandle()
        val group = FocusHandle()
        val side = Side()
        val first = FocusHandle()
        val second = FocusHandle()
        var showsSecond by state(false)
        val moving = FocusHandle()
        var place by state(0)
        var panel by state(false)
        var menu by state(false)

        /** What the menu's entry does besides closing the menu. */
        var onPick: () -> Unit = {}
        val log = ArrayList<String>()

        override fun render(): Element = div {
            col(); sizeFull()
            div {
                id("button"); w(60.px); h(20.px); focusable()
                onClick { menu = !menu }
                onFocusChange { log.add("button $it") }
                popover(open = menu, onClose = { menu = false }) {
                    div { id("first"); w(60.px); h(20.px); focusable() }
                    div {
                        id("pick"); w(60.px); h(20.px); autoFocus()
                        onClick { menu = false; onPick() }
                    }
                }
            }
            div { id("field"); w(60.px); h(20.px); trackFocus(field); onFocusChange { log.add("field $it") } }
            div {
                id("group"); w(60.px); h(20.px); trackFocus(group)
                div { id("inner"); w(20.px); h(10.px); focusable() }
            }
            child(side)
            // Two files in one place, as a tab shows them: the same id, another handle.
            div { id("slot"); w(60.px); h(20.px); trackFocus(if (showsSecond) second else first) }
            // An element that changes its place in the tree, as a file's code does once it is read.
            div {
                id("place-$place"); w(60.px); h(20.px)
                div { id("moving"); w(40.px); h(10.px); trackFocus(moving); onFocusChange { log.add("moving $it") } }
                div { id("plain"); w(10.px); h(10.px); focusable() }
            }
            if (panel) div { id("panelField"); w(60.px); h(20.px); trackFocus(panelField); onFocusChange { log.add("panel $it") } }
        }
    }

    private val host = FakeHost()

    private fun window(page: Page = Page()): Pair<Window, Page> {
        val window = Window(host, page)
        window.draw(200f, 200f)
        return window to page
    }

    private fun Window.redraw() = draw(200f, 200f)

    private fun Window.focusedKey(): Any? = focused?.key

    @Test
    fun aHandleFocusesItsElementAndShowsIt() {
        val (window, page) = window()
        assertFalse(page.field.isFocused)
        val frames = host.frames
        page.field.focus()
        assertEquals("field", window.focusedKey(), "at once: the element is in the frame")
        assertTrue(page.field.isFocused)
        assertTrue(window.isFocusVisible(window.focused!!), "as Window.focus shows it")
        assertEquals(listOf("field true"), page.log)
        assertTrue(host.frames > frames, "the focus style needs a frame")
        // Asking again changes nothing.
        page.field.focus()
        assertEquals(listOf("field true"), page.log)
    }

    @Test
    fun aHandleFocusesAnElementOfAViewThatIsNotRenderedAgain() {
        val (window, page) = window()
        page.panel = true
        window.redraw()
        assertEquals(1, page.side.renders, "the row's picture is reused")
        page.side.handle.focus()
        assertEquals("side", window.focusedKey())
        window.redraw()
        assertEquals("side", window.focusedKey())
        assertTrue(page.side.handle.isFocused)
    }

    @Test
    fun focusOnAnElementThatIsNotShownYetWaitsForTheFrameThatPaintsIt() {
        val (window, page) = window()
        page.field.focus()
        // What a handler does that opens a panel and wants the caret in it.
        page.panel = true
        page.panelField.focus()
        assertEquals("field", window.focusedKey(), "not before it is there")
        assertFalse(page.panelField.isFocused)
        window.redraw()
        assertEquals("panelField", window.focusedKey())
        assertTrue(page.panelField.isFocused)
        assertEquals(listOf("field true", "field false", "panel true"), page.log)
        // Once: closing and opening the panel again does not take focus a second time.
        page.panel = false
        window.redraw()
        assertNull(window.focused, "its element is gone")
        page.panel = true
        window.redraw()
        assertNull(window.focused)
    }

    @Test
    fun aViewOpensWithFocusWhereItAskedBeforeItsFirstFrame() {
        val page = Page()
        page.field.focus()
        val (window, _) = window(page)
        assertEquals("field", window.focusedKey())
    }

    @Test
    fun aWaitingRequestIsDroppedOnceSomethingElseTookFocus() {
        val (window, page) = window()
        // The panel was there once, so its handle knows the window.
        page.panel = true
        window.redraw()
        page.panel = false
        window.redraw()
        page.panelField.focus()
        // The user clicks somewhere before the panel shows again.
        window.click("button")
        window.redraw()
        window.click("button")
        window.redraw()
        assertEquals("button", window.focusedKey())
        page.panel = true
        window.redraw()
        assertEquals("button", window.focusedKey(), "the click was later than the request")
        assertFalse(page.log.contains("panel true"))
    }

    @Test
    fun aHandleThatWasNeverPaintedFocusesItsElementWhenItFirstShows() {
        val (window, page) = window()
        page.panelField.focus()
        window.click("field")
        assertEquals("field", window.focusedKey())
        // It could not know of the click: like autoFocus, it takes focus when it appears.
        page.panel = true
        window.redraw()
        assertEquals("panelField", window.focusedKey())
    }

    @Test
    fun aWaitingRequestOutlivesFocusThatWasOnlyLost() {
        val (window, page) = window()
        page.panel = true
        window.redraw()
        page.panelField.focus()
        assertEquals("panelField", window.focusedKey())
        // The focused element goes, and a frame passes before the one asked for shows.
        page.panel = false
        window.redraw()
        assertNull(window.focused)
        page.panelField.focus()
        window.redraw()
        assertNull(window.focused, "still not there")
        page.panel = true
        window.redraw()
        assertEquals("panelField", window.focusedKey())
    }

    @Test
    fun blurTakesFocusFromItsElementOnlyAndDropsAWaitingRequest() {
        val (window, page) = window()
        page.field.focus()
        page.group.blur()
        assertEquals("field", window.focusedKey(), "another element's handle leaves it")
        page.field.blur()
        assertNull(window.focused)
        page.panelField.focus()
        page.panelField.blur()
        page.panel = true
        window.redraw()
        assertNull(window.focused)
    }

    @Test
    fun aHandleTellsWhetherFocusIsInsideItsElement() {
        val (window, page) = window()
        assertFalse(page.group.containsFocus)
        window.click("inner")
        assertEquals("inner", window.focusedKey())
        assertTrue(page.group.containsFocus)
        assertFalse(page.group.isFocused)
        page.group.focus()
        assertTrue(page.group.containsFocus)
        assertTrue(page.group.isFocused)
        page.field.focus()
        assertFalse(page.group.containsFocus)
    }

    @Test
    fun aHandleDoesNotCountAsFocusedOnceAnotherElementIsInItsPlace() {
        val (window, page) = window()
        page.first.focus()
        assertTrue(page.first.isFocused)
        page.showsSecond = true
        window.redraw()
        assertEquals("slot", window.focusedKey(), "the place keeps the focus")
        assertFalse(page.first.isFocused, "its element is gone")
        assertFalse(page.first.containsFocus)
        assertTrue(page.second.isFocused)
        // Asked for while the other is shown, it waits for its own element.
        page.second.blur()
        assertNull(window.focused)
        page.first.focus()
        assertNull(window.focused)
        page.showsSecond = false
        window.redraw()
        assertTrue(page.first.isFocused)
    }

    @Test
    fun focusStaysWithAHandlesElementWhenItMovesInTheTree() {
        val (window, page) = window()
        page.moving.focus()
        val before = window.focused
        page.place = 1
        window.redraw()
        assertEquals("moving", window.focusedKey())
        assertTrue(window.focused != before, "under another parent it has another id")
        assertTrue(page.moving.isFocused)
        assertEquals(listOf("moving true", "moving true"), page.log, "the new element hears that it has focus")
        // An element without a handle loses focus with its place, as before.
        window.click("plain")
        assertEquals("plain", window.focusedKey())
        page.place = 2
        window.redraw()
        assertNull(window.focused)
        // And a handle's element that is gone takes focus with it.
        page.panel = true
        window.redraw()
        page.panelField.focus()
        page.panel = false
        window.redraw()
        assertNull(window.focused)
    }

    @Test
    fun focusFromAMenusEntryStaysWhereTheEntryPutIt() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        assertEquals("button", window.focusedKey())
        window.keyDown(Keys.Enter)
        window.redraw()
        assertEquals("pick", window.focusedKey(), "the menu took focus")
        // The entry closes the menu and sends focus to the field, not back to the button.
        page.onPick = { page.field.focus() }
        window.keyDown(Keys.Enter)
        window.redraw()
        assertFalse(window.hasOpenPopover)
        assertEquals("field", window.focusedKey())
        window.redraw()
        assertEquals("field", window.focusedKey())
    }

    @Test
    fun focusFromAMenusEntryReachesAnElementThatShowsWithTheNextFrame() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.redraw()
        page.onPick = { page.panel = true; page.panelField.focus() }
        window.keyDown(Keys.Enter)
        window.redraw()
        assertFalse(window.hasOpenPopover)
        assertEquals("panelField", window.focusedKey())
    }

    @Test
    fun aMenuThatOpensOnAnElementThatAsksForFocusGivesItBackToWhereItWas() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.redraw()
        assertEquals("pick", window.focusedKey())
        assertTrue(window.keyDown(Keys.Escape))
        window.redraw()
        assertFalse(window.hasOpenPopover)
        assertEquals("button", window.focusedKey(), "not lost with the entry that had asked for it")
        assertEquals(listOf("button true", "button false", "button true"), page.log)
    }
}
