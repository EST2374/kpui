package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.KidsMode
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.KidsState
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.PinPad
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WallpaperTone
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The launcher's kids mode, set up and left the way a parent would, on a phone-sized window. */
class LauncherKidsTest {
    private val catalog = SampleCatalog()
    private val store = MemoryStore()
    private var host: HeadlessWindow? = null
    private val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }

    private fun open(): Pair<LauncherModel, HeadlessWindow> {
        val model = LauncherModel(catalog, clock, store = store)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        window.renderPng()
        host = window
        return model to window
    }

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun HeadlessWindow.typePin(pin: String) {
        for (d in pin) click("pin-$d")
        renderPng()
    }

    /** Sets the kids mode up from the settings: Browser and Camera, PIN 1234. */
    private fun setUp(model: LauncherModel, window: HeadlessWindow) {
        model.openSettings()
        window.renderPng()
        window.scrollSettingsTo("kids-setup-open")
        window.click("kids-setup-open")
        window.renderPng()
        assertTrue(model.kids.setupOpen)
        assertFalse(window.shows("Choose PIN"), "no PIN before an app is picked")
        window.click("kids-app-sample.browser")
        window.click("kids-app-sample.camera")
        window.renderPng()
        window.screenshot(File("build/kids/kids-setup.png"))
        window.clickText("Choose PIN")
        window.renderPng()
        assertTrue(window.shows("Choose a PIN"))
        window.typePin("1234")
        assertTrue(window.shows("Enter the PIN again"))
        window.typePin("1234")
    }

    @Test
    fun aParentSetsItUpAndOnlyTheChosenAppsShow() {
        val (model, window) = open()
        setUp(model, window)
        assertTrue(model.kids.active)
        assertEquals(PinPad.Closed, model.kids.pad)
        assertEquals(listOf("Browser", "Camera"), model.kidsApps.map { it.label })
        assertTrue(window.shows("Browser"))
        assertTrue(window.shows("Camera"))
        assertFalse(window.shows("Phone"), "the dock is gone")
        assertFalse(window.shows("All apps"))

        window.clickText("Camera")
        assertEquals(listOf("sample.camera"), catalog.launched)

        // Nothing else of the launcher opens, whatever asks for it.
        model.openDrawer()
        model.startEditing()
        model.openSettings()
        assertFalse(model.drawerOpen)
        assertFalse(model.editing)
        assertFalse(model.settingsOpen)
        model.open(model.apps.first { it.label == "Phone" })
        assertEquals(listOf("sample.camera"), catalog.launched)
        window.screenshot(File("build/kids/kids-home.png"))
    }

    @Test
    fun theKidsScreenKeepsOutOfTheBarsOnceAndReadsOnALightWallpaper() {
        val (model, window) = open()
        setUp(model, window)
        val tilesTop = window.boundsOf("kids-tiles").y
        // A phone's status bar and gesture bar: the surface keeps its flow out of them, and the
        // kids screen must not add them a second time.
        SystemAppearance.safeArea = Edges(48f, 0f, 34f, 0f)
        try {
            window.renderPng()
            assertEquals(tilesTop + 48f, window.boundsOf("kids-tiles").y, 0.5f)
            assertEquals(800f - 34f - 16f, window.boundsOf("kids-leave").bottom, 0.5f)
            model.wallpaperTone = WallpaperTone.Light
            window.renderPng()
            window.screenshot(File("build/kids/kids-home-light.png"))
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    @Test
    fun aSecondPinThatDiffersStartsOver() {
        val (model, window) = open()
        model.openKidsSetup()
        window.renderPng()
        window.click("kids-app-sample.camera")
        window.renderPng()
        window.clickText("Choose PIN")
        window.renderPng()
        window.typePin("1234")
        window.typePin("4321")
        assertEquals(PinPad.Choose, model.kids.pad)
        assertTrue(window.shows("The PINs differ. Choose one again."))
        assertFalse(model.kids.active)
    }

    @Test
    fun theParentsPinEndsItAndWrongOnesWait() {
        val (model, window) = open()
        setUp(model, window)
        window.clickText("Parents")
        window.renderPng()
        assertTrue(window.shows("Enter the parents' PIN"))
        window.screenshot(File("build/kids/kids-pin.png"))

        window.typePin("0000")
        assertTrue(window.shows("Wrong PIN"))
        assertTrue(model.kids.active)
        repeat(KidsMode.MAX_TRIES - 1) { window.typePin("0000") }
        assertTrue(model.kids.waiting)
        assertTrue(window.shows("Too many tries. Wait 30 seconds."))
        window.typePin("1234")
        assertTrue(model.kids.active, "the pad takes no digits while it waits")

        window.advance(KidsMode.WAIT_MILLIS)
        window.renderPng()
        assertFalse(model.kids.waiting)
        window.typePin("1234")
        assertFalse(model.kids.active)
        assertTrue(window.shows("All apps"), "the launcher is back")
    }

    @Test
    fun itStaysOnAcrossRestarts() {
        val (model, window) = open()
        setUp(model, window)
        window.dispose()
        host = null

        val (again, _) = open()
        assertTrue(again.kids.active)
        assertEquals(listOf("sample.browser", "sample.camera"), again.kids.apps)
    }

    @Test
    fun anOlderLayoutHasNoKidsMode() {
        val layout = LauncherLayout.parse("kpui-launcher 2\ndock a b\n")
        assertEquals(KidsState(), layout?.kids)
        val written = LauncherLayout(dock = listOf("a"), kids = KidsState(true, "1234", listOf("x", "y"))).write()
        assertEquals(KidsState(true, "1234", listOf("x", "y")), LauncherLayout.parse(written)?.kids)
        // A PIN that is not four digits is not one: the mode cannot start without it.
        assertNull(LauncherLayout.parse("kpui-launcher 2\ndock a\nkids on 12 x\n")?.kids?.pin)
    }

    @Test
    fun uninstallingEveryKidsAppEndsIt() {
        var installed = SampleCatalog().apps()
        val shrinking = object : AppCatalog {
            override fun apps() = installed
            override fun launch(app: LauncherApp, from: Rect?) {}
        }
        val model = LauncherModel(shrinking, clock)
        model.kids.toggle("sample.camera")
        model.kids.choosePin()
        "12341234".forEach { model.kids.digit(it - '0') }
        assertTrue(model.kids.active)
        installed = installed.filter { it.id != "sample.camera" }
        model.refresh()
        assertFalse(model.kids.active, "an empty kids screen would trap the phone")
        assertEquals(emptyList(), model.kids.apps)
    }
}
