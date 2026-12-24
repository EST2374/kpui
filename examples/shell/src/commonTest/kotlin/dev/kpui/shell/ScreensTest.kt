package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlin.test.*

/** Two monitors, each with a bar of its own. */
class ScreensTest {
    private class FakeSystem : ShellSystem {
        val calls = ArrayList<String>()
        override fun focusWorkspace(id: Int) { calls.add("workspace $id") }
        override fun save(key: String, value: String) { calls.add("$key=$value") }
    }

    private val system = FakeSystem()
    private val model = ShellModel(system).apply {
        workspaces = listOf(Workspace(1, 1, screen = "left"), Workspace(3, 0, screen = "left"), Workspace(2, 2, screen = "right"), Workspace(-98, 1, screen = "right"))
        screens = listOf(ScreenState("left", 1, "Editor"), ScreenState("right", 2, "Browser"))
        focusedScreen = "right"
        activeWorkspace = 2
        windowTitle = "Browser"
    }

    private fun bar(screen: String) = HeadlessWindow(1200, 600) { BarView(model, shellThemes(ThemeMode.Dark), screen) }

    @Test
    fun aBarShowsTheWorkspacesOfItsMonitor() {
        assertEquals(listOf(1, 3), model.workspacesOn("left").map { it.id })
        // A special one, below zero, is none to go to.
        assertEquals(listOf(2), model.workspacesOn("right").map { it.id })
        assertEquals("Editor", model.titleOn("left"))
        // One that is empty and shown exists for nobody but its monitor.
        model.screens = listOf(ScreenState("left", 5), ScreenState("right", 2))
        assertEquals(listOf(1, 3, 5), model.workspacesOn("left").map { it.id })
        // Alone, a monitor shows the first few whether they exist or not.
        model.screens = listOf(ScreenState("left", 1))
        assertEquals(listOf(1, 2, 3, 4, 5), model.workspacesOn("left").map { it.id })
    }

    @Test
    fun theWheelStaysOnItsMonitor() {
        model.stepWorkspace(1, "left")
        model.stepWorkspace(1, "right")
        assertEquals(listOf("workspace 3"), system.calls)
    }

    @Test
    fun aPanelHangsFromTheBarItWasOpenedAt() {
        val left = bar("left")
        val right = bar("right")
        left.render(); right.render()
        left.click("clock")
        assertEquals("left", model.panelScreen)
        left.render(); right.render()
        assertTrue(left.shows("Today") || left.shows("Mo"))
        assertFalse(right.shows("Mo"))
        // The other bar's own button brings it there instead of closing it.
        right.click("clock")
        assertEquals("right", model.panelScreen)
        assertNotNull(model.panel)
        // A press on the free part of either closes it.
        left.render()
        left.click(600f, 500f)
        assertNull(model.panel)
        // A key opens it where one works.
        model.toggle(Panel.Launcher)
        assertEquals("right", model.panelScreen)
        left.dispose(); right.dispose()
    }

    @Test
    fun aMonitorCanHaveAWallpaperOfItsOwn() {
        val sea = Wallpaper("/w/sea.png")
        val forest = Wallpaper("/w/forest.png")
        model.chooseWallpaper(sea)
        model.chooseWallpaper(forest, on = "left")
        assertEquals(forest, model.wallpaperOn("left"))
        assertEquals(sea, model.wallpaperOn("right"))
        assertEquals("wallpapers=left=/w/forest.png", system.calls.last())
        model.chooseWallpaper(sea)
        assertEquals(sea, model.wallpaperOn("left"))
    }
}
