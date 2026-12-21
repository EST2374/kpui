package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.settings.Grant
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.statusbar.Backdrop
import dev.kpui.examples.apps.statusbar.BarNotification
import dev.kpui.examples.apps.statusbar.BarStatus
import dev.kpui.examples.apps.statusbar.Cutout
import dev.kpui.examples.apps.statusbar.ShadePanelView
import dev.kpui.examples.apps.statusbar.StatusBarModel
import dev.kpui.examples.apps.statusbar.StatusBarPlatform
import dev.kpui.examples.apps.statusbar.StatusBarSwitch
import dev.kpui.examples.apps.statusbar.StatusBarView
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** kpui's status bar and its panel, pulled and swiped with a finger on a phone-sized window. */
class StatusBarTest {
    private val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.WriteSettings, Grant.DoNotDisturb))
    private val done = ArrayList<String>()
    private var host: HeadlessWindow? = null

    private val platform = object : StatusBarPlatform {
        override fun showPanel(shown: Boolean) { done += if (shown) "show" else "hide" }
        override fun open(notification: BarNotification) { done += "open ${notification.key}" }
        override fun act(notification: BarNotification, index: Int) { done += "act ${notification.key} $index" }
        override fun dismiss(notification: BarNotification) { done += "dismiss ${notification.key}" }
        override fun setTorch(on: Boolean) { done += "torch $on" }
        override fun openSystemPanel() { done += "system" }
        override fun openSettings() { done += "settings" }
        override fun requestNotificationAccess() { done += "access" }
    }

    /** The bar and the panel over a stand-in for an app, as their two windows lie on a phone. */
    private class Phone(val model: StatusBarModel, themes: Themes) : View() {
        private val bar = StatusBarView(model, themes)
        private val panel = ShadePanelView(model, themes)

        override fun render(): Element = div {
            relative(); sizeFull(); bg(rgb(0x7A8F86))
            div { absolute(); left(0.px); right(0.px); top(0.px); child(bar) }
            if (model.showing) div { id("panel"); absolute(); inset(0.px); child(panel) }
        }
    }

    private fun open(mode: ThemeMode = ThemeMode.Dark): Pair<StatusBarModel, HeadlessWindow> {
        val model = StatusBarModel(phone, platform)
        model.status = BarStatus("09:41", "Mon, 21 December", battery = 78, wifi = 3, mobile = 4)
        model.torch = false
        model.cutout = Cutout(180f, 210f)
        model.screenHeight = 844f
        model.notifications = listOf(
            BarNotification("a", "kpui Messages", "Anna", "Are you coming to the market later? We meet at six by the big tree.", "now", actions = listOf("Mark as read")),
            BarNotification("b", "Calendar", "Dentist", "Tomorrow, 08:30", "12 min"),
            BarNotification("c", "Files", "Copying 214 photos", "61 %", clearable = false),
        )
        val window = HeadlessWindow(390, 844, scale = 2f, clock = VirtualClock()) { Phone(model, kpuiThemes(mode)) }
        window.renderPng()
        host = window
        return model to window
    }

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun HeadlessWindow.settle() {
        renderFrame(); advance(400); renderPng()
    }

    @Test
    fun overTheHomeScreenTheWallpaperShowsThroughAndTheSignsFollowIt() {
        val (model, window) = open()
        fun shot(name: String): java.awt.image.BufferedImage {
            window.settle()
            val file = File("build/statusbar/$name.png")
            window.screenshot(file)
            return javax.imageio.ImageIO.read(file)
        }
        // Between the clock and the cutout there is only the bar itself.
        fun java.awt.image.BufferedImage.luminance(x: Int, y: Int): Int =
            getRGB(x, y).let { ((it shr 16 and 0xFF) + (it shr 8 and 0xFF) + (it and 0xFF)) / 3 }
        fun java.awt.image.BufferedImage.clock(): List<Int> =
            (36 until 110).flatMap { x -> (0 until (model.barHeight * 2).toInt()).map { y -> luminance(x, y) } }
        val behind = (0x7A + 0x8F + 0x86) / 3

        assertTrue(shot("bar-app").luminance(300, 6) < 40)

        model.backdrop = Backdrop(light = true)
        val light = shot("bar-light-wallpaper")
        assertEquals(behind, light.luminance(300, 6))
        assertTrue(light.clock().min() < 60, "dark signs on a light wallpaper")
        assertTrue(light.clock().max() <= behind + 2)

        model.backdrop = Backdrop(light = false)
        assertTrue(shot("bar-dark-wallpaper").clock().max() > 200, "white signs on a dark wallpaper")

        model.backdrop = null
        window.renderFrame()
        assertTrue(shot("bar-app").luminance(300, 6) < 40)
    }

    @Test
    fun aPullOnTheBarOpensThePanelAndItsEdgeFollowsTheFinger() {
        val (model, window) = open()
        window.screenshot(File("build/statusbar/bar.png"))
        assertTrue(window.shows("09:41"))
        assertFalse(model.showing)
        window.window.touchDown(1, 100f, 10f, 1000)
        window.window.touchMove(1, 100f, 200f, 1100)
        window.window.touchMove(1, 100f, 422f, 1400)
        assertEquals(0.5f, model.pull, 0.01f)
        assertEquals(listOf("show"), done)
        window.renderPng()
        window.screenshot(File("build/statusbar/half.png"))
        window.window.touchUp(1, 100f, 422f, 1900)
        window.settle()
        assertTrue(model.open)
        assertTrue(window.shows("Dentist"))
        window.screenshot(File("build/statusbar/panel-dark.png"))
    }

    @Test
    fun aShortSlowPullFallsBackAndAFlickOpens() {
        val (model, window) = open()
        window.drag(100f, 10f, 100f, 80f, millis = 600, holdMillis = 300)
        window.settle()
        assertFalse(model.showing)
        assertEquals(listOf("show", "hide"), done)
        window.drag(100f, 10f, 100f, 90f, millis = 80)
        window.settle()
        assertTrue(model.open)
    }

    @Test
    fun aFingerUpTheHandleAndBackCloseIt() {
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.drag("shade-handle", 0f, -400f)
        window.settle()
        assertFalse(model.showing)
        model.openPanel(); window.settle()
        assertTrue(window.window.back())
        window.settle()
        assertFalse(model.showing)
        model.openPanel(); window.settle()
        window.click("shade-handle"); window.settle()
        assertFalse(model.showing)
        // Opened again while it closes, it stays.
        model.openPanel(); window.settle()
        model.close(); window.advance(80); model.openPanel(); window.settle()
        assertTrue(model.showing)
        assertFalse(phone.watched.not(), "the settings are followed while it shows")
        model.hideNow()
        assertFalse(phone.watched)
    }

    @Test
    fun swipingTakesANotificationAwayButNotARunningOne() {
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.drag("note-b", 220f, 0f); window.settle()
        assertEquals(listOf("a", "c"), model.notifications.map { it.key })
        assertTrue("dismiss b" in done)
        window.drag("note-c", 220f, 0f); window.settle()
        window.drag("note-a", 40f, 0f, holdMillis = 300); window.settle()
        assertEquals(listOf("a", "c"), model.notifications.map { it.key })
        assertFalse(done.any { it.startsWith("open") }, "a swipe is no tap")
        window.click("act-0")
        assertTrue("act a 0" in done)
        window.click("clear-all"); window.settle()
        assertEquals(listOf("c"), model.notifications.map { it.key })
        window.click("note-c"); window.settle()
        assertTrue("open c" in done)
        assertFalse(model.showing)
    }

    @Test
    fun theTilesSwitchWhatAnAppMayAndLeaveForTheRest() {
        val (model, window) = open(ThemeMode.Light)
        model.openPanel(); window.settle()
        window.screenshot(File("build/statusbar/panel-light.png"))
        val quiet = model.settings.doNotDisturb == true
        window.click("tile-Quiet"); window.settle()
        assertEquals(!quiet, model.settings.doNotDisturb)
        window.click("tile-Torch")
        assertTrue("torch true" in done)
        val before = model.settings.brightness
        window.drag("brightness", 60f, 0f); window.settle()
        assertTrue(model.settings.brightness != before)
        assertTrue(model.showing, "the slider's drag is not the panel's")
        window.click("tile-Wifi"); window.settle()
        assertEquals(listOf(PhoneSetting.Wifi), phone.opened)
        assertFalse(model.showing)
    }

    @Test
    fun aTileWithoutItsGrantAsksForItOnTheSystemsPage() {
        phone.granted.clear()
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.click("tile-Rotate"); window.settle()
        assertEquals(listOf(Grant.WriteSettings), phone.unlocked)
        assertFalse(model.showing)
    }

    @Test
    fun itIsOffUntilTurnedOnInTheLaunchersSettings() {
        assertFalse(StatusBarSwitch.isOn(SettingsStore.inMemory()))
        val model = LauncherModel(SampleCatalog().apply { lockAccess = false }, LauncherClock { "09:41" to "Monday" }, store = MemoryStore())
        val window = HeadlessWindow(390, 844, scale = 2f, clock = VirtualClock()) { LauncherView(model) }
        host = window
        window.renderPng()
        assertEquals(false, model.statusBar)
        model.openSettings(); window.settle()
        window.click("status-bar-on"); window.settle()
        assertEquals(true, model.statusBar)
        // Without its service the settings say what is missing.
        assertTrue(window.find { it.key == "allow-status-bar" }.isNotEmpty())
        window.screenshot(File("build/statusbar/launcher-settings.png"))
        window.click("status-bar-off"); window.settle()
        assertEquals(false, model.statusBar)
    }
}
