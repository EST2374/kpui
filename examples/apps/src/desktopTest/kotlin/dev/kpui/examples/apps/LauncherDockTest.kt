package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.IconSize
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherSettings
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How many apps the dock takes, none at all included. */
class LauncherDockTest {
    private val catalog = SampleCatalog()
    private val store = MemoryStore()
    private val dock = listOf("phone", "messages", "browser", "camera", "music", "mail", "maps").map { "sample.$it" }
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun model() = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    private fun show(model: LauncherModel, width: Int = 390, height: Int = 844): HeadlessWindow {
        host?.dispose()
        return HeadlessWindow(width, height, 2f, clock = VirtualClock()) { LauncherView(model) }.also { host = it; it.renderPng() }
    }

    private fun LauncherModel.dockSize(size: Int) = changeSettings { it.copy(dockSize = size) }

    /** A launcher whose dock has [count] apps, and a home page with the clock and notes. */
    private fun saved(count: Int, size: Int): LauncherModel {
        store.save("kpui-launcher 3\ndock ${dock.take(count).joinToString(" ")}\npage sample.notes sample.clock\nwidgets\nset dock-size $size\n")
        return model()
    }

    @Test
    fun aLargerDockTakesMoreApps() {
        val model = saved(5, 5)
        val mail = model.apps.first { it.id == "sample.mail" }
        assertTrue(model.dockIsFull)
        model.toggleDock(mail)
        assertEquals(5, model.dockIds.size, "full")
        model.dockSize(6)
        model.toggleDock(mail)
        assertEquals(dock.take(6), model.dockIds)
        assertEquals(dock.take(6), model().dockIds, "kept")
    }

    @Test
    fun whatASmallerDockHasNoRoomForGoesToTheHomeScreen() {
        val model = saved(7, 7)
        model.addToHome(model.apps.first { it.id == "sample.maps" })
        model.dockSize(5)
        assertEquals(dock.take(5), model.dockIds)
        assertEquals(1, model.pages.flatten().count { it == "sample.mail" })
        assertEquals(1, model.pages.flatten().count { it == "sample.maps" }, "it was there already")
        assertTrue("sample.notes" in model.pages[0])
    }

    @Test
    fun aHiddenDockKeepsItsApps() {
        val model = saved(7, 7)
        val shown = show(model)
        assertTrue(shown.window.semantics().find("Phone") != null)
        model.dockSize(0)
        shown.renderPng()
        File("build/launcher-dock").apply { mkdirs() }.resolve("off.png").writeBytes(shown.renderPng())
        assertFalse(shown.window.semantics().find("Phone") != null, "gone from the screen")
        // Its room goes to the pages, also at the side of a phone on its side.
        val wide = show(model, 780, 360)
        assertTrue(wide.window.boundsOf("pager").right >= 779f)
        File("build/launcher-dock/off-side.png").writeBytes(wide.renderPng())
        val again = model()
        assertEquals(dock, again.dockIds, "and kept over a restart")
        again.dockSize(7)
        assertEquals(dock, again.dockIds)
        again.dockSize(0)
        again.dockSize(6)
        assertEquals(dock.take(6), again.dockIds)
        assertTrue("sample.maps" in again.pages.flatten())
    }

    @Test
    fun aValueThatIsNotOfferedKeepsTheUsualDock() {
        assertEquals(5, saved(7, 40).settings.dockSize)
        assertEquals(5, LauncherSettings.of(mapOf("dock-size" to "many")).dockSize)
    }

    @Test
    fun theDocksIconsKeepApartOnEveryPhone() {
        File("build/launcher-dock").mkdirs()
        for ((width, height) in listOf(320 to 640, 360 to 780, 412 to 915, 780 to 360)) for (count in 5..7) for (size in IconSize.entries) {
            val model = saved(count, count)
            model.changeSettings { it.copy(iconSize = size) }
            val shown = show(model, width, height)
            if (size == IconSize.Normal) File("build/launcher-dock/$width-$count.png").writeBytes(shown.renderPng())
            val boxes = dock.take(count).map { shown.window.boundsOf(it) }
            val first = shown.window.boundsOf("dock-slot-0")
            val last = shown.window.boundsOf("dock-slot-${count - 1}")
            for ((a, b) in boxes.zipWithNext()) {
                val gap = if (width < height) b.x - a.right else b.y - a.bottom
                assertTrue(gap >= 1f, "$width×$height, $count apps, $size: $gap between two icons")
            }
            assertTrue(boxes.all { it.x >= first.x && it.right <= last.right && it.y >= first.y - 6f && it.bottom <= last.bottom + 6f }, "$width×$height, $count, $size: inside")
        }
    }

    @Test
    fun theRowInTheSettingsChangesIt() {
        val model = saved(5, 5)
        val shown = show(model, height = 1200)
        model.openSettings()
        shown.renderPng()
        shown.window.click("dock-size-7")
        assertEquals(7, model.settings.dockSize)
        shown.window.click("dock-size-0")
        assertFalse(model.dockShown)
        File("build/launcher-dock").apply { mkdirs() }.resolve("settings.png").writeBytes(shown.renderPng())
    }
}
