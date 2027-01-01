package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Controls as tall as a finger needs them on a phone, and a desktop's on a desktop (docs/DESIGN-STANDARDS.md, section 3). */
class ControlHeightsTest {
    private val windows = ArrayList<HeadlessWindow>()

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        SystemAppearance.keyboardHeight = 0f
        AppLook.keepIn(SettingsStore.inMemory())
    }

    private fun open(width: Int, height: Int, view: View): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { view }.also { windows += it; it.advance(0); it.renderFrame() }

    private class Controls(private val themes: Themes) : View() {
        var rendered = 0
        var seen: Theme? = null
        private var open by state(false)

        override fun render(): Element = surface(themes) {
            rendered++
            seen = theme
            col(); itemsStart(); gap(8.px); p(8.px)
            button("Save") { id("button") }
            textField("", style = { id("field") }) { }
            select(listOf("One", "Two"), "One", open, { open = it }, style = { id("select") }) { }
            chip("Chip") { id("chip") }
            segmentedButton(listOf("Dial", "Wheels"), "Dial", style = { id("segmented") }) { }
        }
    }

    private fun HeadlessWindow.heights() = listOf("button", "field", "select", "chip", "segmented").map { boundsOf(it).height }

    private val finger = listOf(44f, 44f, 44f, 36f, 40f)
    private val desktop = List(5) { 32f }

    @Test
    fun aPhonesWindowHasControlsForAFingerAndALargerOneThoseOfADesktop() {
        assertEquals(finger, open(390, 800, Controls(kpuiThemes(ThemeMode.Light))).heights(), "held upright")
        assertEquals(finger, open(844, 390, Controls(kpuiThemes(ThemeMode.Light))).heights(), "held sideways")
        assertEquals(desktop, open(1100, 700, Controls(kpuiThemes(ThemeMode.Light))).heights(), "a desktop")
    }

    @Test
    fun theyFollowTheWindowsSizeAndEveryLook() {
        val window = open(390, 800, Controls(kpuiThemes(ThemeMode.Dark)))
        window.resize(1100, 700)
        window.renderFrame()
        assertEquals(desktop, window.heights())
        window.resize(390, 800)
        for (shape in AppShape.entries) {
            AppLook.choose(shape)
            window.renderFrame()
            assertEquals(finger, window.heights(), "$shape")
        }
    }

    /** Every component asks for the theme: it is made once for each kind of window, and the keyboard changes nothing. */
    @Test
    fun oneThemeForEachKindOfWindow() {
        val themes = kpuiThemes(ThemeMode.Light)
        val small = Controls(themes)
        val large = Controls(themes)
        val phone = open(390, 800, small)
        val desk = open(1100, 700, large)
        val first = small.seen
        small.notify(); phone.renderFrame()
        large.notify(); desk.renderFrame()
        small.notify(); phone.renderFrame()
        assertSame(first, small.seen)
        val before = small.rendered
        SystemAppearance.keyboardHeight = 300f
        phone.renderFrame()
        assertEquals(44f, phone.boundsOf("button").height)
        SystemAppearance.keyboardHeight = 0f
        phone.renderFrame()
        assertEquals(before, small.rendered, "a view does not render for the keyboard because of its theme")
    }

    @Test
    fun anAppWithAHeightOfItsOwnKeepsIt() {
        val themes = kpuiThemes(ThemeMode.Light) { it.copy(metrics = it.metrics.copy(controlHeight = 38.px)) }
        assertEquals(38f, open(390, 800, Controls(themes)).boundsOf("button").height)
        assertEquals(44f, open(390, 800, Controls(chatThemes(ThemeMode.Light))).boundsOf("button").height, "the messenger's are the suite's")
    }

    @Test
    fun saveIsAsTallInEveryEditor() {
        val nobody = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        val noon = SampleDates.DEC_6_2026_NOON
        val editors = mapOf(
            "editor-save" to PhoneView(PhoneModel(nobody).apply { tab = PhoneTab.Contacts; resume(); edit(null) }),
            "edit-save" to ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { newAlarm() }),
            "edit-save " to CalendarView(CalendarModel(MemoryCalendars.sample(noon / 86_400_000L), nobody, SetClockTime(noon)).apply { resume(); newEvent() }),
        )
        for ((key, view) in editors) {
            val window = open(390, 800, view)
            window.advance(600)
            window.renderFrame()
            assertEquals(44f, window.boundsOf(key.trim()).height, "$view")
        }
    }
}
