package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class PlumbingView(private val content: PlumbingView.() -> Element) : View() {
    var dialog by state(false)
    val log = ArrayList<String>()

    /** The popover a test opens and closes by hand; set while the view renders. */
    var popover: Popover? = null

    override fun render(): Element = content()
}

/**
 * What menus need from the window beyond a popover (roadmap A2): keys that reach an element
 * from anywhere ([Div.onAccessKey]), a popover that shows by itself and can be opened by a key
 * as well ([Popover.show]), and marks in a text ([Text.underline], [Text.highlight]).
 */
class MenuPlumbingTest {
    private val green = rgb(0x00AA00)
    private val host = FakeHost()
    private var now = 1_000_000_000L
    private lateinit var window: Window
    private lateinit var view: PlumbingView

    @AfterTest
    fun reset() {
        if (::window.isInitialized) window.dispose()
    }

    private fun start(content: PlumbingView.() -> Element) {
        view = PlumbingView(content)
        window = Window(host, view)
        frame()
    }

    private fun frame(afterMillis: Long = 0L): Scene {
        now += afterMillis * 1_000_000L
        window.testNanos = now
        return window.draw(200f, 200f, 1f, now)
    }

    /** Whether the popover's box is in the frame painted last, at its full strength or on its way. */
    private fun shows(): Boolean = window.find { it.key == "inside" }.isNotEmpty()

    // -----------------------------------------------------------------------------------------
    // Access keys
    // -----------------------------------------------------------------------------------------

    private fun form(): PlumbingView.() -> Element = {
        div {
            sizeFull(); col()
            div { id("file"); h(20.px); onAccessKey("alt-f") { log.add("file") } }
            div { id("off"); h(20.px); enabled(false); onAccessKey("alt-o") { log.add("off") } }
            div { id("slash"); h(20.px); onAccessKey("/") { log.add("search") } }
            textInput("", { log.add("typed $it") }) { id("field") }
            div {
                id("list"); h(20.px); focusable()
                onKeyDown { event -> if (event.key == "f" && event.modifiers.alt) log.add("list took it") else event.propagate() }
            }
            popover(dialog, onClose = { dialog = false }, placement = Placement.Center, modal = true) {
                size(60.px)
                div { id("inside"); h(20.px); onAccessKey("alt-i") { log.add("inside") } }
            }.motion(PopoverMotion.None)
        }
    }

    @Test
    fun anAccessKeyReachesItsElementWhereverFocusIs() {
        start(form())
        assertTrue(window.keyDown("f", Modifiers(alt = true)), "with no focus at all")
        window.focus(id("field"))
        assertTrue(window.keyDown("f", Modifiers(alt = true)), "from a text field")
        assertEquals(listOf("file", "file"), view.log)
        assertFalse(window.keyDown("g", Modifiers(alt = true)), "a key nobody asked for is left to the host")
    }

    @Test
    fun whatHasFocusComesBeforeAnAccessKey() {
        start(form())
        window.focus(id("list"))
        window.keyDown("f", Modifiers(alt = true))
        assertEquals(listOf("list took it"), view.log)
    }

    @Test
    fun aKeyThatTypesIntoTheFocusedFieldIsNoAccessKey() {
        start(form())
        window.keyDown("/")
        assertEquals(listOf("search"), view.log, "nothing has focus: the key is free")
        window.focus(id("field"))
        assertFalse(window.keyDown("/"), "the field types it")
        assertEquals(listOf("search"), view.log)
    }

    @Test
    fun aDisabledElementAndOneBehindAModalPopoverGetNoAccessKey() {
        start(form())
        assertFalse(window.keyDown("o", Modifiers(alt = true)))
        view.dialog = true
        frame()
        assertFalse(window.keyDown("f", Modifiers(alt = true)), "the page is behind the dialog")
        assertTrue(window.keyDown("i", Modifiers(alt = true)), "what is in the dialog can be reached")
        assertEquals(listOf("inside"), view.log)
    }

    // -----------------------------------------------------------------------------------------
    // Popovers that show by themselves, opened and closed by a handler
    // -----------------------------------------------------------------------------------------

    /** An entry with such a popover, a second entry below it and room beside both. */
    private fun entries(lingerMillis: Long = 0): PlumbingView.() -> Element = {
        div {
            sizeFull(); col(); itemsStart()
            div {
                id("entry"); w(60.px); h(20.px); focusable()
                popover = popoverOnHover(delayMillis = 100, placement = Placement.RightStart, gap = 0f, lingerMillis = lingerMillis) {
                    w(60.px); h(60.px); bg(green)
                    div { id("inside"); h(20.px); focusable() }
                }.motion(PopoverMotion.None)
            }
            div { id("other"); w(60.px); h(20.px); hover { bg(rgb(0xEEEEEE)) } }
        }
    }

    private fun id(key: String): ElementId = window.find { it.key == key }.single().id!!

    @Test
    fun aHandlerOpensAndClosesAPopoverThatShowsByItself() {
        start(entries())
        assertFalse(shows())
        view.popover!!.show(window)
        frame()
        assertTrue(shows(), "without the pointer and without the delay")
        assertTrue(view.popover!!.isShowing)
        frame(1000)
        assertTrue(shows(), "it stays")
        view.popover!!.hide(window)
        frame()
        assertFalse(shows())
        assertFalse(view.popover!!.isShowing)
    }

    @Test
    fun shownWithFocusItTakesFocusAndGivesItBack() {
        start(entries())
        window.focus(id("entry"))
        frame()
        view.popover!!.show(window, focus = true)
        frame()
        assertTrue(window.isFocused(id("inside")), "focus is on the first element inside")
        view.popover!!.hide(window)
        frame()
        assertTrue(window.isFocused(id("entry")), "and back where it was")
    }

    @Test
    fun askedForFocusWhileThePointerHasItOpenItStillTakesFocus() {
        start(entries())
        window.focus(id("entry"))
        window.mouseMove(10f, 10f)
        frame()
        frame(150)
        assertTrue(shows(), "the pointer opened it")
        assertTrue(window.isFocused(id("entry")), "which moves no focus")
        view.popover!!.show(window, focus = true)
        frame()
        assertTrue(window.isFocused(id("inside")))
    }

    @Test
    fun aPointerThatMovesOnLetsGoOfWhatAKeyOpened() {
        start(entries())
        window.mouseMove(150f, 150f)
        frame()
        view.popover!!.show(window)
        frame()
        frame(500)
        assertTrue(shows(), "the pointer rests far away: that says nothing")
        window.mouseMove(10f, 30f)
        frame()
        assertFalse(shows(), "on another entry now")
    }

    @Test
    fun thePointerInsideKeepsWhatAKeyOpened() {
        start(entries())
        view.popover!!.show(window)
        frame()
        window.mouseMove(70f, 30f)
        frame()
        assertTrue(shows(), "inside the popover")
        window.mouseMove(10f, 10f)
        frame()
        assertTrue(shows(), "on its entry")
    }

    @Test
    fun hiddenUnderThePointerItStaysHiddenUntilThePointerMoves() {
        start(entries())
        window.mouseMove(10f, 10f)
        frame()
        frame(150)
        assertTrue(shows())
        view.popover!!.hide(window)
        frame()
        frame(500)
        assertFalse(shows(), "the pointer still rests on the entry, and the key's word holds")
        window.mouseMove(10f, 30f)
        frame()
        window.mouseMove(10f, 10f)
        frame()
        assertFalse(shows(), "back on the entry it waits as it always does")
        frame(150)
        assertTrue(shows())
    }

    @Test
    fun itLingersAfterThePointerLeftAndStaysWhenThePointerComesBack() {
        start(entries(lingerMillis = 200))
        window.mouseMove(10f, 10f)
        frame()
        frame(150)
        assertTrue(shows())
        // Over the other entry, on the way to the popover.
        window.mouseMove(10f, 30f)
        frame()
        frame(100)
        assertTrue(shows(), "still there half-way through its time")
        window.mouseMove(70f, 50f)
        frame()
        frame(500)
        assertTrue(shows(), "the pointer arrived inside: it stays")
        window.mouseMove(10f, 30f)
        frame()
        frame(250)
        assertFalse(shows(), "left for good")
    }

    @Test
    fun withoutLingeringItClosesWhenThePointerLeaves() {
        start(entries())
        window.mouseMove(10f, 10f)
        frame()
        frame(150)
        assertTrue(shows())
        window.mouseMove(10f, 30f)
        frame()
        assertFalse(shows())
    }

    @Test
    fun aPopoverBesideAnEntryGoesOnTheWayThePopoverAroundItWent() {
        val blue = rgb(0x0000AA)
        fun cascade(atRight: Boolean): PlumbingView.() -> Element = {
            div {
                sizeFull(); col(); if (atRight) itemsEnd() else itemsStart()
                div {
                    w(60.px); h(20.px)
                    popover(true, onClose = {}, placement = Placement.RightStart, gap = 0f) {
                        w(60.px); h(60.px); bg(green)
                        div {
                            id("inside"); h(20.px)
                            popover(true, onClose = {}, placement = Placement.RightStart, gap = 0f) { w(40.px); h(20.px); bg(blue) }
                                .motion(PopoverMotion.None)
                        }
                    }.motion(PopoverMotion.None)
                }
            }
        }
        // With room on the right both open to the right, one after the other.
        start(cascade(atRight = false))
        assertEquals(60f, quads(green).single().x)
        assertEquals(120f, quads(blue).single().x)
        window.dispose()
        // At the right edge the first turns left; the second has room on the right, over the
        // entry the first hangs from, and goes left all the same.
        start(cascade(atRight = true))
        assertEquals(80f, quads(green).single().x, "left of its entry")
        assertTrue(quads(blue).single().right <= quads(green).single().x + 0.5f, "left again: ${quads(blue).single()}")
    }

    // -----------------------------------------------------------------------------------------
    // Marks in a text
    // -----------------------------------------------------------------------------------------

    private val red = rgb(0xCC0000)
    private val yellow = rgb(0xFFEE00)

    private fun quads(fill: Color): List<Rect> = window.scene.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == fill }.map { it.bounds }

    @Test
    fun anUnderlineGoesUnderItsLettersAndAHighlightBehindThem() {
        start {
            div {
                p(10.px)
                // The fake text system makes every letter 6 wide at 10 px, a line 12 high.
                text("Rename") { size(10.px); color(red); underline(2, 3); highlight(0, 2, yellow) }
            }
        }
        val line = quads(red).single()
        assertEquals(10f + 2 * 6f, line.x)
        assertEquals(6f, line.width)
        assertEquals(1f, line.height)
        assertTrue(line.y > 10f + 6f && line.bottom <= 10f + 12f, "in the lower half of the line: $line")
        assertEquals(Rect(10f, 10f, 12f, 12f), quads(yellow).single())
        val ops = window.scene.ops
        val text = ops.indexOfFirst { it is DrawOp.Text }
        assertTrue(ops.indexOfFirst { it is DrawOp.Quad && it.fill == yellow } < text, "the highlight is behind the text")
        assertTrue(ops.indexOfFirst { it is DrawOp.Quad && it.fill == red } > text, "the underline over it")
    }

    @Test
    fun marksAreCutToTheTextAndAnUnderlineTakesAColourOfItsOwn() {
        start {
            div {
                text("abc") { size(10.px); underline(1, 99, yellow); underline(5, 9); highlight(-3, 0, red) }
            }
        }
        val line = quads(yellow).single()
        assertEquals(6f, line.x)
        assertEquals(12f, line.width)
        assertTrue(quads(red).isEmpty(), "a mark with nothing in it paints nothing")
    }

    @Test
    fun aMarkedTextPaintsTheSameAgainWithoutAskingForItsBoxes() {
        start {
            div { id("box"); onClick {}; text("Rename") { size(10.px); underline(0, 1, red) } }
        }
        val first = quads(red).single()
        window.invalidate(id("box"))
        frame()
        assertEquals(first, quads(red).single())
    }
}
