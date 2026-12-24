package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import java.io.File
import java.util.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R5 of UPDATES-ROADMAP.md: an app says once what an update brought, and never after an install. */
class WhatsNewTest {
    private val store = SettingsStore.inMemory()
    private val text = "Alarms ring louder over time.\nThe timer keeps its last length."
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.images.clear()
        // The object outlives a test: a first start leaves it with nothing to say.
        WhatsNew.start(1, null, SettingsStore.inMemory())
    }

    /** Version 1000 was used before and 1010 runs now. */
    private fun update() {
        WhatsNew.start(1000, "First version", store)
        WhatsNew.start(1010, text, store)
    }

    private fun show(name: String, width: Int = 390, height: Int = 800, view: () -> View): HeadlessWindow {
        val window = HeadlessWindow(width, height, clock = VirtualClock(), root = view)
        host = window
        window.advance(0)
        window.renderPng()
        // To look at; nothing compares them.
        window.screenshot(File("build/whats-new/$name.png").apply { parentFile.mkdirs() })
        return window
    }

    @Test
    fun theFirstStartAfterAnInstallSaysNothing() {
        WhatsNew.start(1000, "First version", store)
        assertNull(WhatsNew.news)
        // Nor the starts after it.
        WhatsNew.start(1000, "First version", store)
        assertNull(WhatsNew.news)
    }

    @Test
    fun anUpdateIsToldUntilItIsClosed() {
        update()
        assertEquals(text, WhatsNew.news)
        // The app was closed without a look at it.
        WhatsNew.start(1010, text, store)
        assertEquals(text, WhatsNew.news)

        WhatsNew.close()
        assertNull(WhatsNew.news)
        WhatsNew.start(1010, text, store)
        assertNull(WhatsNew.news)
        WhatsNew.start(1020, "More", store)
        assertEquals("More", WhatsNew.news)
    }

    @Test
    fun aVersionWithoutAChangelogSaysNothing() {
        WhatsNew.start(1000, "First version", store)
        WhatsNew.start(1010, null, store)
        assertNull(WhatsNew.news)
        WhatsNew.start(1020, " \n", store)
        assertNull(WhatsNew.news)
    }

    @Test
    fun theCalculatorShowsItAndClosesIt() {
        update()
        val window = show("calculator") { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        assertTrue(window.shows("What's new"))
        assertTrue(window.shows("Alarms ring louder over time."))
        assertTrue(window.shows("The timer keeps its last length."))
        window.click("whats-new-close")
        window.renderPng()
        assertFalse(window.shows("What's new"))
        WhatsNew.start(1010, text, store)
        assertNull(WhatsNew.news)
    }

    @Test
    fun theCalculatorOnItsSideHasNoRoomForIt() {
        update()
        val window = show("calculator-landscape", 800, 390) { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        assertFalse(window.shows("What's new"))
    }

    @Test
    fun theClockShowsItOverTheAlarms() {
        update()
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON, TimeZone.getTimeZone("UTC"))
        val model = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications())
        val window = show("clock") { ClockView(model) }
        assertTrue(window.shows("What's new"))
        window.click("whats-new-close")
        window.renderPng()
        assertFalse(window.shows("What's new"))
        model.release()
    }

    @Test
    fun thePhotosShowItUnderTheTitle() {
        update()
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMedia(), SampleDates(), EmptyCoroutineContext)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        host = window
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        model.resume()
        window.advance(0)
        window.renderPng()
        window.screenshot(File("build/whats-new/photos.png").apply { parentFile.mkdirs() })
        assertTrue(window.shows("What's new"))
        window.click("whats-new-close")
        window.renderPng()
        assertFalse(window.shows("What's new"))
    }

    @Test
    fun theLauncherShowsItInItsSettingsOnly() {
        update()
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        val window = show("launcher-home") { LauncherView(model) }
        assertFalse(window.shows("What's new"), "nothing comes between the user and the home screen")
        model.startEditing()
        model.openSettings()
        window.advance(400)
        window.renderPng()
        window.screenshot(File("build/whats-new/launcher-settings.png"))
        assertTrue(window.shows("What's new"))
        window.click("whats-new-close")
        window.renderPng()
        assertFalse(window.shows("What's new"))
    }
}
