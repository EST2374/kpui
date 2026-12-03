package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the launcher on a phone-sized [HeadlessWindow] the way a finger would: presses, drags
 * and long presses go through the window's mouse input, as Android's touches do, and the long
 * press waits on the window's [VirtualClock].
 */
class LauncherTest {
    private val catalog = SampleCatalog()
    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel
    private val window: Window get() = host.window
    private val staleReads = ArrayList<StaleRead>()

    @BeforeTest
    fun open() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        // The model starts no coroutine (nothing here calls startClock), and the view's long
        // press starts its own once the window has installed its clock.
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" })
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
    }

    @AfterTest
    fun close() {
        host.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun centerOf(id: String): Point {
        val b = window.boundsOf(id)
        return Point(b.x + b.width / 2, b.y + b.height / 2)
    }

    @Test
    fun aSwipeUpOpensTheDrawerAndBackClosesIt() {
        assertTrue(window.shows("09:41"))
        window.mouseDown(195f, 500f, touch = true)
        window.mouseMove(195f, 470f)
        host.renderPng()
        assertFalse(model.drawerOpen, "30 px is not a swipe yet")
        window.mouseMove(195f, 400f)
        window.mouseUp(195f, 400f)
        host.renderPng()
        assertTrue(model.drawerOpen)
        assertTrue(window.shows("Search apps"))

        assertTrue(window.back())
        host.renderPng()
        assertFalse(model.drawerOpen)
        assertTrue(window.shows("09:41"))
    }

    @Test
    fun aTapLaunchesTheAppAndTheLauncherComesBackHome() {
        window.clickText("All apps")
        host.renderPng()
        window.clickText("Maps")
        host.renderPng()
        assertEquals(listOf("sample.maps"), catalog.launched)
        assertFalse(model.drawerOpen)
    }

    @Test
    fun theSearchFiltersAndEnterLaunchesTheFirstMatch() {
        model.openDrawer()
        host.renderPng()
        window.clickText("Search apps")
        window.textInput("cal")
        host.renderPng()
        assertTrue(window.shows("Calculator"))
        assertTrue(window.shows("Calendar"))
        assertFalse(window.shows("Maps"))
        window.keyDown(Keys.Enter)
        assertEquals(listOf("sample.calculator"), catalog.launched)
        host.renderPng()
        assertEquals("", model.query, "the drawer forgets the search when it closes")
    }

    @Test
    fun aLongPressOpensTheMenuWithoutLaunchingAndPinsTheAppToTheDock() {
        model.openDrawer()
        host.renderPng()
        val maps = centerOf("sample.maps")
        window.mouseDown(maps.x, maps.y, touch = true)
        host.advance(600)
        window.mouseUp(maps.x, maps.y)
        host.renderPng()
        assertTrue(window.shows("Add to dock"))
        assertEquals(emptyList(), catalog.launched)

        window.clickText("Add to dock")
        host.renderPng()
        assertNull(model.menu)
        // The dock was full: Maps takes the last place.
        assertEquals(
            listOf("sample.phone", "sample.messages", "sample.browser", "sample.camera", "sample.maps"),
            model.dockIds,
        )
    }

    @Test
    fun aPressThatMovesIsNoLongPress() {
        model.openDrawer()
        host.renderPng()
        val maps = centerOf("sample.maps")
        window.mouseDown(maps.x, maps.y, touch = true)
        window.mouseMove(maps.x + 30f, maps.y)
        host.advance(600)
        host.renderPng()
        assertNull(model.menu)
    }

    @Test
    fun aRightClickOpensTheMenuOnTheDesktop() {
        val phone = centerOf("sample.phone")
        window.mouseDown(phone.x, phone.y, MouseButton.Right)
        window.mouseUp(phone.x, phone.y, MouseButton.Right)
        host.renderPng()
        assertTrue(window.shows("Remove from dock"))
        window.clickText("Remove from dock")
        host.renderPng()
        assertFalse("sample.phone" in model.dockIds)
    }
}
