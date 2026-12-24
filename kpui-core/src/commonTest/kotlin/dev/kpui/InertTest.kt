package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [Div.inert]: what is drawn but takes no input, over something that does. */
class InertTest {
    /** A page with a button and a panel over all of it, in a view of its own so that its picture can be reused. */
    private class Page : View() {
        var leaving by state(false)
        var other by state(0)
        var releases = 0
        val log = ArrayList<String>()
        val panel = Panel(this)

        override fun render(): Element = div {
            relative(); sizeFull()
            onBack { log.add("page back") }
            text("$other")
            div { id("under"); absolute(); left(0.px); top(0.px); size(100.px); focusable(); onClick { log.add("under") } }
            div {
                id("cover"); absolute(); left(0.px); top(0.px); size(100.px)
                inert(leaving)
                child(panel)
            }
        }
    }

    private class Panel(private val page: Page) : View() {
        var renders = 0
        var menu by state(false)

        override fun render(): Element {
            renders++
            return div {
                size(100.px); occlude()
                onBack { page.log.add("panel back") }
                div {
                    id("over"); size(40.px); focusable()
                    onClick { page.log.add("over") }
                    onMouseUp { page.releases++ }
                    onAccessKey("alt-o") { page.log.add("alt-o") }
                    text("Over")
                    popover(open = menu, onClose = { menu = false }, takesFocus = false) {
                        div { id("entry"); size(20.px); onClick { page.log.add("entry") } }
                    }
                }
            }
        }
    }

    private val page = Page()
    private val window = Window(FakeHost(), page).also { it.draw(200f, 200f) }

    private fun redraw() {
        window.draw(200f, 200f)
    }

    private fun leave() {
        page.leaving = true
        redraw()
    }

    @AfterTest
    fun close() = window.dispose()

    @Test
    fun aPressReachesWhatIsBehindIt() {
        window.click(20f, 20f)
        leave()
        window.click(20f, 20f)
        page.leaving = false
        redraw()
        window.click(20f, 20f)
        assertEquals(listOf("over", "under", "over"), page.log)
    }

    @Test
    fun itStaysSoInAPictureThatIsUsedAgain() {
        leave()
        val renders = page.panel.renders
        page.other++
        redraw()
        redraw()
        assertEquals(renders, page.panel.renders, "the panel's view is reused")
        window.click(20f, 20f)
        assertEquals(listOf("under"), page.log)
    }

    @Test
    fun aPressThatBeganBeforeEndsThereButIsNoClick() {
        window.mouseDown(20f, 20f)
        leave()
        window.mouseUp(20f, 20f)
        assertEquals(1, page.releases)
        assertEquals(emptyList(), page.log, "neither there nor on what is behind it")
    }

    @Test
    fun focusLeavesItAndTabPassesItBy() {
        window.focus(window.find { it.key == "over" }.single().id!!)
        assertEquals("over", window.focused?.key)
        leave()
        assertNull(window.focused)
        window.focusNext()
        assertEquals("under", window.focused?.key)
        window.focusNext()
        assertEquals("under", window.focused?.key, "the only one there is")
    }

    @Test
    fun backAndAccessKeysPassItBy() {
        window.back()
        window.keyDown("o", Modifiers(alt = true))
        leave()
        window.back()
        window.keyDown("o", Modifiers(alt = true))
        assertEquals(listOf("panel back", "alt-o", "page back"), page.log)
    }

    @Test
    fun aBackHandlerInItAloneDoesNotTakeBackFromTheSystem() {
        val window = Window(FakeHost(), object : View() {
            var leaving by state(false)
            override fun render(): Element = div {
                div { id("panel"); size(20.px); inert(leaving); onBack { leaving = true } }
            }
        })
        window.draw(200f, 200f)
        assertTrue(window.handlesBack)
        window.back()
        window.draw(200f, 200f)
        assertFalse(window.handlesBack)
        assertFalse(window.back())
        window.dispose()
    }

    @Test
    fun screenReadersDoNotReadIt() {
        assertTrue(window.semantics().find("Over") != null)
        leave()
        assertNull(window.semantics().find("Over"))
    }

    @Test
    fun aPopoverOpenedFromItKeepsItsInput() {
        page.panel.menu = true
        redraw()
        leave()
        window.click("entry")
        assertEquals(listOf("entry"), page.log)
    }

    @Test
    fun lookupsLeaveItOutAndSayWhy() {
        leave()
        assertFalse(window.find().any { it.key == "over" })
        val error = assertFailsWith<NoSuchElementException> { window.click("over") }
        assertTrue("inert" in error.message!!, error.message)
        assertTrue(window.shows("Over"), "it is still drawn")
    }
}
