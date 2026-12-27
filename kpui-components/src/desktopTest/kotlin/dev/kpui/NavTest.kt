package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The navigation library: one stack of screens and one back, as the example apps use it (U4 of APPS-ROADMAP.md). */
class NavTest {
    private sealed interface Screen {
        data object Home : Screen
        data class Item(val n: Int) : Screen
    }

    private class Model : Entity() {
        val nav = Nav<Screen>(Screen.Home)
        var sheetOpen by state(false)
    }

    private class NavView(val model: Model) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
            col()
            navHost(model.nav) { screen ->
                when (screen) {
                    Screen.Home -> {
                        text("Home")
                        div { id("open-1"); h(44.px); onClick { model.nav.push(Screen.Item(1)) }; text("Open") }
                    }
                    is Screen.Item -> {
                        text("Item ${screen.n}")
                        div { id("next"); h(44.px); onClick { model.nav.push(Screen.Item(screen.n + 1)) }; text("Next") }
                        div { id("more"); h(44.px); onClick { model.sheetOpen = true }; text("More") }
                        sheet(model.sheetOpen, onClose = { model.sheetOpen = false }) { text("Sheet") }
                    }
                }
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(): Pair<HeadlessWindow, Model> {
        val model = Model()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NavView(model) }
        host = window
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong())

    @Test
    fun backPopsAndLeavesOnlyAtTheFirstScreen() {
        val (window, model) = open()
        assertFalse(window.window.handlesBack, "the first screen leaves back to the platform")
        window.click("open-1")
        window.slide()
        assertTrue(window.shows("Item 1"))
        assertFalse(window.shows("Home"), "the screen below is not drawn once the slide is over")
        assertTrue(window.window.handlesBack)
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Home"))
        assertFalse(window.shows("Item 1"))
        assertEquals(listOf<Screen>(Screen.Home), model.nav.stack)
        assertFalse(window.window.back(), "back at the first screen is the platform's: it leaves the app")
    }

    @Test
    fun aPushedScreenSlidesInOverTheOneBelow() {
        val (window, _) = open()
        window.click("open-1")
        window.advance(Nav.SLIDE_MILLIS / 2L)
        val half = window.boundsOf("next").x
        assertTrue(half > 0f && half < 390f, "half way in: $half")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below is drawn while the new one slides in")
        window.slide()
        assertEquals(0f, window.boundsOf("next").x)

        window.window.back()
        window.advance(Nav.SLIDE_MILLIS / 2L)
        assertTrue(window.shows("Item 1"), "the popped screen slides out over the one below")
        assertTrue(window.boundsOf("next").x > 0f)
        window.slide()
        assertFalse(window.shows("Item 1"))
    }

    @Test
    fun aDeepLinkLandsWithItsStackAndBackWalksItDown() {
        val (window, model) = open()
        model.nav.reset(listOf(Screen.Home, Screen.Item(1), Screen.Item(2)))
        window.advance(0)
        assertTrue(window.shows("Item 2"), "a deep link shows at once, without a slide")
        assertFalse(window.shows("Item 1"))
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Item 1"))
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Home"))
        assertFalse(window.window.back())
    }

    @Test
    fun backClosesAnOpenSheetFirst() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.click("more")
        window.slide()
        assertTrue(window.shows("Sheet"))
        assertTrue(window.window.back())
        window.advance(0)
        window.renderFrame()
        assertFalse(model.sheetOpen, "the sheet closed")
        assertEquals(Screen.Item(1), model.nav.top, "and the screen stayed")
        assertTrue(window.window.back())
        assertEquals(Screen.Home, model.nav.top)
    }

    @Test
    fun escapeGoesBackLikeTheSystemsBack() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.click("next")
        window.slide()
        assertEquals(Screen.Item(2), model.nav.top)
        assertTrue(window.window.keyDown(Keys.Escape))
        window.slide()
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun theTopScreenFollowsTheBackGestureAndPopsFromWhereItIs() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.5f, BackEdge.Left)
        window.advance(0)
        val moved = window.boundsOf("next").x
        assertTrue(moved > 0f && moved < 390f * 0.5f, "the top screen moved with the finger: $moved")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below shows during the gesture")
        assertTrue(window.boundsOf("open-1").x < 0f, "and comes in from the left")
        assertEquals(Screen.Item(1), model.nav.top, "nothing popped yet")

        assertTrue(window.window.back())
        window.renderFrame()
        window.advance(Nav.SLIDE_MILLIS / 4L)
        val leaving = window.boundsOf("next").x
        assertTrue(leaving > moved && leaving < 390f, "the pop goes on from where the gesture left the screen: $leaving")
        window.slide()
        assertFalse(window.shows("Item 1"))
        assertEquals(0f, window.boundsOf("open-1").x)
        assertEquals(null, model.nav.gesture)
    }

    @Test
    fun aCancelledGestureGlidesBack() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0.1f, BackEdge.Left)
        window.window.backProgressed(0.8f, BackEdge.Left)
        window.advance(0)
        val moved = window.boundsOf("next").x
        window.window.backCancelled()
        // The glide starts with the first frame drawn after the change.
        window.renderFrame()
        window.advance(Nav.SLIDE_MILLIS / 2L)
        val half = window.boundsOf("next").x
        assertTrue(half > 0f && half < moved, "half way back: $half")
        assertTrue(window.find { it.key == "open-1" }.isNotEmpty(), "the screen below stays drawn until the top one is in place")
        window.slide()
        assertEquals(0f, window.boundsOf("next").x)
        assertTrue(window.find { it.key == "open-1" }.isEmpty())
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun aGestureFromTheRightEdgeLeavesToTheLeft() {
        val (window, model) = open()
        window.click("open-1")
        window.slide()
        window.window.backStarted(0f, BackEdge.Right)
        window.window.backProgressed(0.5f, BackEdge.Right)
        window.advance(0)
        assertTrue(window.boundsOf("next").x < 0f, "the screen moves away from the right edge")
        assertTrue(window.boundsOf("open-1").x > 0f, "the one below shows on the right")
        window.window.back()
        window.renderFrame()
        window.advance(Nav.SLIDE_MILLIS / 2L)
        assertTrue(window.boundsOf("next").x < 0f, "and the popped screen leaves to the left")
        window.slide()
        assertEquals(Screen.Home, model.nav.top)
        assertEquals(1f, model.nav.exitSign, "the next pop leaves to the right again")
    }

    @Test
    fun aBackThatDoesNotPopEndsTheGesture() {
        val model = Model()
        var closed = 0
        val view = object : View() {
            override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
                col()
                // A model whose back first closes something of its own, as the gallery's selection.
                navHost(model.nav, back = { closed++; true }) { screen ->
                    div { id(if (screen == Screen.Home) "home" else "item"); h(44.px); onClick { }; text(screen.toString()) }
                }
            }
        }
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        model.nav.reset(listOf(Screen.Home, Screen.Item(1)))
        // The gesture goes to the onBack of the frame painted last.
        window.renderFrame()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.6f, BackEdge.Left)
        window.advance(0)
        assertTrue(window.boundsOf("item").x > 0f)
        assertTrue(window.window.back())
        assertEquals(1, closed)
        assertEquals(null, model.nav.gesture)
        window.slide()
        assertEquals(0f, window.boundsOf("item").x, "the screen glided back into place")
        assertEquals(Screen.Item(1), model.nav.top)
    }

    @Test
    fun backClosesWhatIsOpenOverTheFirstScreen() {
        val nav = Nav<Screen>(Screen.Home)
        val view = object : View() {
            var searching by state(true)
            override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
                col()
                navHost(nav, back = { if (searching) { searching = false; true } else nav.pop() }, takesBack = nav.canPop || searching) {
                    div { id("home"); h(44.px); onClick { }; text(if (searching) "Search" else "Home") }
                }
            }
        }
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        // Nothing slides under the finger: there is no screen below.
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.5f, BackEdge.Left)
        assertEquals(null, nav.gesture)
        assertTrue(window.window.back())
        window.renderFrame()
        assertTrue(window.shows("Home"))
        assertEquals(false, window.window.back(), "now it is the platform's")
    }

    @Test
    fun noGestureAtTheFirstScreen() {
        val (window, model) = open()
        window.window.backStarted(0f, BackEdge.Left)
        window.window.backProgressed(0.5f, BackEdge.Left)
        window.advance(0)
        assertEquals(null, model.nav.gesture, "back leaves the app there; the platform animates it")
        assertEquals(0f, window.boundsOf("open-1").x)
    }

    @Test
    fun replaceAndResetDoNotSlide() {
        val (window, model) = open()
        model.nav.push(Screen.Item(1))
        window.slide()
        model.nav.replace(Screen.Item(5))
        window.advance(0)
        assertTrue(window.shows("Item 5"))
        assertFalse(window.shows("Item 1"))
        assertEquals(0f, window.boundsOf("next").x)
        assertEquals(listOf(Screen.Home, Screen.Item(5)), model.nav.stack)
        assertTrue(model.nav.popTo { it == Screen.Home })
        assertFalse(model.nav.popTo { it == Screen.Home }, "already there")
    }

    @Test
    fun aScreenBelowKeepsWhereItWasScrolledToAndAReplacedOneStartsAfresh() {
        val nav = Nav<Screen>(Screen.Home)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { ScrollingScreens(nav) }
        host = window
        window.advance(0)
        val top = window.boundsOf("row-5").y
        window.window.scroll(100f, 300f, 0f, 300f)
        assertEquals(top - 300f, window.boundsOf("row-5").y)

        nav.push(Screen.Item(1))
        window.renderFrame()
        window.slide()
        // Frames go by while the list is not drawn at all (FEEDBACK.md of the apps, 32).
        repeat(4) { window.renderFrame() }
        assertFalse(window.shows("Home"), "the screen below is not drawn")
        window.window.scroll(100f, 300f, 0f, 200f)
        assertEquals(top - 200f, window.boundsOf("row-5").y, "the item's own list scrolled")

        nav.replace(Screen.Item(2))
        repeat(4) { window.renderFrame() }
        assertEquals(top, window.boundsOf("row-5").y, "a screen put in place of another starts at the top")

        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Home"))
        assertEquals(top - 300f, window.boundsOf("row-5").y, "back on the first screen, its list is where it was left")

        nav.push(Screen.Item(3))
        window.renderFrame()
        window.slide()
        assertEquals(top, window.boundsOf("row-5").y, "a screen pushed where another was starts at the top")
    }

    @Test
    fun aScreensOwnStylesKeepItsBoxInPlace() {
        val nav = Nav<Screen>(Screen.Home)
        val view = StyledScreens(nav)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        window.advance(0)
        // relative() on the screen once replaced the box's absolute(): the screen shrank to its
        // content and the slide moved nothing (FEEDBACK.md of the apps, 53).
        assertEquals(800f, window.boundsOf("fill").height, "the screen fills the host")
        assertEquals(390f - 24f - 56f, window.boundsOf("fab").x, "the floating button keeps to the screen's right edge")
        assertEquals(800f - 24f - 56f, window.boundsOf("fab").y, "and to its bottom")
        nav.push(Screen.Item(1))
        window.renderFrame() // the frame in which the slide starts
        window.advance(Nav.SLIDE_MILLIS / 2L)
        assertTrue(window.boundsOf("item-fill").x > 0f, "the pushed screen slides in although it styles itself")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(0f, window.boundsOf("item-fill").x)
        assertEquals(800f, window.boundsOf("item-fill").height)
    }

    @Test
    fun theHostTakesStyleRulesAndAChainBuildsTheSame() {
        val nav = Nav<Screen>(Screen.Home)
        val sheet = StyleSheet.Empty.extend { rule("navhost.screen") { p(10.px) } }
        val view = ChainedHost(nav, sheet)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        window.advance(0)
        assertTrue(window.shows("Home"))
        assertEquals(390f - 2 * 10f, window.boundsOf("label").width, "the host fills the window's width")
        assertEquals(10f, window.boundsOf("label").x, "the theme's rule for the screen's box applied")
        nav.push(Screen.Item(1))
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Item 1"))
        assertTrue(window.window.back())
    }

    // Each screen is a title over a list that scrolls, with rows a test can find by id.
    private class ScrollingScreens(val nav: Nav<Screen>) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
            col()
            navHost(nav) { screen ->
                text(if (screen == Screen.Home) "Home" else "Item")
                div {
                    flex1(); minH(0.px); overflowYScroll()
                    for (i in 0 until 30) div { id("row-$i"); h(100.px); onClick { } }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Across the window being made again (issue #28)
    // -----------------------------------------------------------------------------------------

    private fun encode(screen: Screen): String? = when (screen) {
        Screen.Home -> "home"
        is Screen.Item -> "item:${screen.n}"
    }

    private fun decode(text: String): Screen? = when {
        text == "home" -> Screen.Home
        text.startsWith("item:") -> text.substringAfter(':').toIntOrNull()?.let { Screen.Item(it) }
        else -> null
    }

    // A window made again, as for an activity that Android recreated: a new model and view, the
    // saver registered as onCreate does, then the state given back before the first frame.
    private fun openAgain(saved: String, register: (Window, Model) -> Unit): Pair<HeadlessWindow, Model> {
        host?.dispose()
        val model = Model()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NavView(model) }
        host = window
        register(window.window, model)
        window.window.restoreState(SavedState.decode(saved)!!)
        window.advance(0)
        return window to model
    }

    @Test
    fun theStackComesBackInAWindowMadeAgain() {
        val (window, model) = open()
        window.window.keepState("nav", model.nav.saver(::encode, ::decode))
        window.click("open-1")
        window.slide()
        window.click("next")
        window.slide()
        assertEquals(listOf(Screen.Home, Screen.Item(1), Screen.Item(2)), model.nav.stack)
        val saved = window.window.saveState().encode()

        val (again, restored) = openAgain(saved) { w, m -> w.keepState("nav", m.nav.saver(::encode, ::decode)) }
        assertEquals(listOf(Screen.Home, Screen.Item(1), Screen.Item(2)), restored.nav.stack)
        assertTrue(again.shows("Item 2"))
        assertEquals(0f, again.boundsOf("next").x, "in place at once, without sliding in")
        assertTrue(again.window.handlesBack)
        assertTrue(again.window.back())
        again.slide()
        assertTrue(again.shows("Item 1"))
    }

    @Test
    fun screensThatCannotComeBackAreLeftOut() {
        val (window, model) = open()
        // Item 2 stands for a form that lived only in memory.
        window.window.keepState("nav", model.nav.saver({ if (it == Screen.Item(2)) null else encode(it) }, ::decode))
        model.nav.reset(listOf(Screen.Home, Screen.Item(1), Screen.Item(2)))
        val saved = window.window.saveState().encode()
        val (_, restored) = openAgain(saved) { w, m -> w.keepState("nav", m.nav.saver(::encode, ::decode)) }
        assertEquals(listOf(Screen.Home, Screen.Item(1)), restored.nav.stack)

        // Nothing that still exists: the stack stays as the model made it.
        val (_, fresh) = openAgain(saved) { w, m -> w.keepState("nav", m.nav.saver(::encode, { null })) }
        assertEquals(listOf<Screen>(Screen.Home), fresh.nav.stack)
    }

    @Test
    fun aModelOpensTheRestoredScreensItself() {
        val (window, model) = open()
        window.window.keepState("nav", model.nav.saver(::encode, ::decode))
        model.nav.reset(listOf(Screen.Home, Screen.Item(3)))
        val saved = window.window.saveState().encode()
        val opened = ArrayList<List<Screen>>()
        // The saver may come after the state, as when the host restores before the app registers.
        host?.dispose()
        val again = HeadlessWindow(390, 800, clock = VirtualClock()) { NavView(Model()) }
        host = again
        again.window.restoreState(SavedState.decode(saved)!!)
        val late = Model()
        again.window.keepState("nav", late.nav.saver(::encode, ::decode, restore = { opened += it; late.nav.reset(it) }))
        assertEquals(listOf(listOf(Screen.Home, Screen.Item(3))), opened)
        assertEquals(Screen.Item(3), late.nav.top)
    }

    @Test
    fun theTopScreenIsScrolledWhereItWas() {
        val first = Model()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { LongScreens(first.nav) }
        host = window
        window.window.keepState("nav", first.nav.saver(::encode, ::decode))
        first.nav.reset(listOf(Screen.Home, Screen.Item(1)))
        window.advance(0)
        val top = window.boundsOf("row-10").y
        window.window.scroll(100f, 300f, 0f, 400f)
        window.advance(0)
        assertEquals(top - 400f, window.boundsOf("row-10").y)
        val saved = window.window.saveState().encode()
        window.dispose()

        val second = Model()
        val again = HeadlessWindow(390, 800, clock = VirtualClock()) { LongScreens(second.nav) }
        host = again
        again.window.keepState("nav", second.nav.saver(::encode, ::decode))
        again.window.restoreState(SavedState.decode(saved)!!)
        again.advance(0)
        assertEquals(Screen.Item(1), second.nav.top)
        assertEquals(top - 400f, again.boundsOf("row-10").y)
    }

    // A long list on every screen; its rows take input so that boundsOf finds them.
    private class LongScreens(val nav: Nav<Screen>) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
            col()
            navHost(nav) { screen ->
                div {
                    id("rows"); flex1(); minH(0.px); overflowYScroll()
                    for (i in 0 until 40) div { id("row-$i"); h(48.px); onClick { }; text("$screen $i") }
                }
            }
        }
    }

    // The empty onClick handlers make the boxes findable: boundsOf sees elements that take input.
    private class StyledScreens(val nav: Nav<Screen>) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light(), dark = Theme.dark())) {
            col()
            navHost(nav) { screen ->
                relative(); p(0.px)
                when (screen) {
                    Screen.Home -> {
                        div { id("fill"); flex1(); onClick { } }
                        div { id("fab"); absolute(); right(24.px); bottom(24.px); w(56.px); h(56.px); onClick { } }
                    }
                    is Screen.Item -> div { id("item-fill"); flex1(); onClick { } }
                }
            }
        }
    }

    private class ChainedHost(val nav: Nav<Screen>, val sheet: StyleSheet) : View() {
        override fun render(): Element = surface(Themes(light = Theme.light().copy(styles = sheet), dark = Theme.dark())) {
            col()
            add(navHost(nav, key = "chained") { screen -> div { id("label"); onClick { }; text(if (screen == Screen.Home) "Home" else "Item 1") } })
        }
    }
}
