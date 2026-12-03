package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WallpaperTone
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
    fun aSwipeDownWithTheListAtItsTopClosesTheDrawer() {
        model.openDrawer()
        host.renderPng()
        // Starting on an app, as a finger would: the press must not become a launch or a menu.
        val start = centerOf("sample.maps")
        window.mouseDown(start.x, start.y, touch = true)
        window.mouseMove(start.x, start.y + 40f)
        host.renderPng()
        assertTrue(model.drawerOpen, "40 px is not a swipe yet")
        window.mouseMove(start.x, start.y + 120f)
        window.mouseUp(start.x, start.y + 120f)
        host.advance(600)
        host.renderPng()
        assertFalse(model.drawerOpen)
        assertTrue(window.shows("09:41"))
        assertNull(model.menu)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun aSwipeDownWithTheListScrolledDoesNotCloseTheDrawer() {
        // Short enough that the 24 sample apps do not fit.
        host.resize(390, 480)
        model.openDrawer()
        host.renderPng()
        // Scrolled a little: a swipe down scrolls back (on a touch screen the window does that
        // instead of sending the drag), and a mouse drag there closes nothing either.
        assertTrue(window.scroll(195f, 300f, 0f, 120f))
        host.renderPng()
        window.mouseDown(195f, 150f)
        window.mouseMove(195f, 400f)
        window.mouseUp(195f, 400f)
        host.renderPng()
        assertTrue(model.drawerOpen)

        // A swipe up never closes it.
        window.scroll(195f, 300f, 0f, -1000f)
        host.renderPng()
        window.mouseDown(195f, 400f, touch = true)
        window.mouseMove(195f, 150f)
        window.mouseUp(195f, 150f)
        host.renderPng()
        assertTrue(model.drawerOpen)
    }

    @Test
    fun theTimeOpensTheClockAndTheDateTheCalendar() {
        window.clickText("09:41")
        window.clickText("Wednesday, 2 December")
        assertEquals(listOf("clock", "calendar"), catalog.launched)

        // Beside the time is wallpaper: a tap there opens nothing.
        val time = window.boundsOf("time")
        window.mouseDown(time.x + time.width + 40f, time.y + 10f)
        window.mouseUp(time.x + time.width + 40f, time.y + 10f)
        assertEquals(2, catalog.launched.size)
    }

    @Test
    fun aSwipeUpThatStartsOnTheClockOpensOnlyTheDrawer() {
        val time = centerOf("time")
        window.mouseDown(time.x, time.y, touch = true)
        window.mouseMove(time.x, time.y - 100f)
        window.mouseUp(time.x, time.y - 100f)
        host.renderPng()
        assertTrue(model.drawerOpen)
        assertEquals(emptyList(), catalog.launched)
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
        // The dock starts full, so make room first.
        model.toggleDock(model.dock.last())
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
        assertEquals(
            listOf("sample.phone", "sample.messages", "sample.browser", "sample.camera", "sample.maps"),
            model.dockIds,
        )
    }

    @Test
    fun theBarsFollowTheWallpaperOnTheHomeScreenAndStayLightOverTheDrawer() {
        assertEquals(true, window.contentIsDark, "a dark wallpaper wants light icons")

        model.wallpaperTone = WallpaperTone.Light
        host.renderPng()
        assertEquals(false, window.contentIsDark, "a light one dark icons")
        assertTrue(window.shows("09:41"))

        // The drawer darkens the wallpaper, whatever it is.
        model.openDrawer()
        host.renderPng()
        assertEquals(true, window.contentIsDark)
        model.closeDrawer()
        host.renderPng()
        assertEquals(false, window.contentIsDark)

        // A wallpaper that does not say gets light text and icons, over a shade.
        model.wallpaperTone = WallpaperTone.Unknown
        host.renderPng()
        assertEquals(true, window.contentIsDark)
    }

    private fun openMenuOn(id: String) {
        val at = centerOf(id)
        window.mouseDown(at.x, at.y, MouseButton.Right)
        window.mouseUp(at.x, at.y, MouseButton.Right)
        host.renderPng()
    }

    @Test
    fun theMenuListsTheAppsShortcutsAndStartsOne() {
        model.openDrawer()
        host.renderPng()
        openMenuOn("sample.maps")
        // Maps has five; the menu shows the first four, then the app's own entries.
        for (label in listOf("Home", "Work", "Saved places", "Share location", "App info")) {
            assertTrue(window.shows(label), label)
        }
        assertFalse(window.shows("Offline maps"))

        window.clickText("Work")
        host.renderPng()
        assertEquals(listOf("sample.maps#work"), catalog.launched)
        assertNull(model.menu)
        assertFalse(model.drawerOpen, "coming back shows the home screen, as after launching an app")
    }

    @Test
    fun onlyAppsTheUserInstalledCanBeUninstalled() {
        model.openDrawer()
        host.renderPng()
        openMenuOn("sample.camera")
        assertTrue(window.shows("Take a selfie"))
        assertFalse(window.shows("Uninstall"), "the camera came with the phone")
        assertTrue(window.back())
        host.renderPng()

        openMenuOn("sample.weather")
        assertFalse(window.shows("Take a selfie"), "the shortcuts are the menu's app's")
        window.clickText("Uninstall")
        host.renderPng()
        assertEquals(listOf("sample.weather"), catalog.uninstalled)
        assertNull(model.menu)
    }

    @Test
    fun aFullDockTakesNoMoreApps() {
        model.openDrawer()
        host.renderPng()
        val maps = centerOf("sample.maps")
        window.mouseDown(maps.x, maps.y, MouseButton.Right)
        window.mouseUp(maps.x, maps.y, MouseButton.Right)
        host.renderPng()
        assertTrue(window.shows("Dock is full"))
        assertFalse(window.shows("Add to dock"))
        val before = model.dockIds
        window.clickText("Dock is full")
        host.renderPng()
        assertEquals(before, model.dockIds, "a disabled entry does nothing")
        model.toggleDock(model.apps.first { it.id == "sample.maps" })
        assertEquals(before, model.dockIds, "nor does the model push an app out")
    }

    @Test
    fun theDockIsSavedAndComesBack() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        first.toggleDock(first.apps.first { it.id == "sample.phone" })
        first.toggleDock(first.apps.first { it.id == "sample.maps" })
        val expected = listOf("sample.messages", "sample.browser", "sample.camera", "sample.music", "sample.maps")
        assertEquals(expected, first.dockIds)

        val second = LauncherModel(catalog, clock, store = store)
        assertEquals(expected, second.dockIds)
    }

    @Test
    fun anEmptiedDockStaysEmpty() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        for (app in first.dock) first.toggleDock(app)
        assertEquals(emptyList(), LauncherModel(catalog, clock, store = store).dockIds)
    }

    @Test
    fun aBrokenOrForeignLayoutFallsBackToTheDefaultDock() {
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val default = LauncherModel(catalog, clock).dockIds
        for (text in listOf("", "garbage", "kpui-launcher\ndock a", "other 1\ndock sample.maps", "kpui-launcher 1\n")) {
            assertEquals(default, LauncherModel(catalog, clock, store = MemoryStore(text)).dockIds, "for \"$text\"")
        }
        // A newer layout with keys this launcher does not know still gives its dock.
        val newer = "kpui-launcher 7\npages 2\ndock sample.maps sample.notes\n"
        assertEquals(listOf("sample.maps", "sample.notes"), LauncherModel(catalog, clock, store = MemoryStore(newer)).dockIds)
    }

    @Test
    fun uninstalledAppsLeaveTheDock() {
        val apps = SampleCatalog()
        var gone = setOf<String>()
        val shrinking = object : AppCatalog by apps {
            override fun apps() = apps.apps().filter { it.id !in gone }
        }
        val store = MemoryStore("kpui-launcher 1\ndock sample.phone sample.unknown sample.maps\n")
        val m = LauncherModel(shrinking, LauncherClock { "09:41" to "today" }, store = store)
        assertEquals(listOf("sample.phone", "sample.maps"), m.dockIds, "an id no app has is dropped on load")

        gone = setOf("sample.phone")
        m.refresh()
        assertEquals(listOf("sample.maps"), m.dockIds)
        assertEquals(listOf("sample.maps"), LauncherLayout.parse(store.load())?.dock, "and saved without it")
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
