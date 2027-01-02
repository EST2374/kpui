package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.RecordedNotifications
import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.Ringing
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.clock.clockThemes
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.examples.platform.zoneNames
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.setenv
import platform.posix.unsetenv
import platform.posix.usleep

/** The clock as a program for Linux has it: its views drawn without Skia, its zones read without Java. */
class ClockTest {
    // Saturday, 5 December 2026, 9:41 UTC: 10:41 in Vienna.
    private val morning = 1_796_463_660_000

    @Test
    fun theWorldClockShowsTheTimeOfOtherCities() = kpuiTest {
        if ("Europe/Vienna" !in zoneNames) return@kpuiTest // a system without the zones' files
        for ((name, mode) in listOf("clock" to ThemeMode.Light, "clock-dark" to ThemeMode.Dark)) {
            val settings = SettingsStore.inMemory()
            val model = ClockModel(settings, SetClockTime(morning, zoneNamed("Europe/Vienna")), notifications = RecordedNotifications())
            model.addCity("Asia/Tokyo")
            model.addCity("America/New_York")
            model.addCity("Asia/Kathmandu")
            model.tab = ClockTab.World
            val host = HeadlessWindow(420, 820, scale = 2f) { ClockView(model, clockThemes(mode)) }
            model.resume()
            host.settle()
            assertTrue(host.shows("10:41"), "the time in Vienna")
            assertTrue(host.shows("Saturday, 5 December · Vienna"))
            assertTrue(host.shows("18:41") && host.shows("Tokyo"), "the time in Tokyo")
            assertTrue(host.shows("4:41") && host.shows("New York"), "the time in New York")
            assertTrue(host.shows("15:26") && host.shows("Kathmandu"), "the time in Kathmandu")
            picture(host, name)
            model.pause()
            model.release()
            host.dispose()
        }
    }

    @Test
    fun anAlarmRingsWhenItsTimeComesAndIsSilencedWhenDismissed() = kpuiTest { clock ->
        var played = 0
        val platform = LinuxClock(CoroutineScope(Kpui.uiDispatcher)) { played++ }
        val time = object : dev.kpui.examples.apps.clock.ClockTime {
            override fun now(): Long = systemClock.now()
            override val zone get() = LinuxTime.zone
            override val is24Hour: Boolean get() = true
        }
        val model = ClockModel(SettingsStore.inMemory(), time, platform, RecordedNotifications())
        platform.model = model
        // The timer, which needs no zone: a second from now.
        model.requestTimer(1)
        assertNull(model.ringing)
        // The platform looks at the real clock in steps of the UI thread's waits.
        val end = systemClock.now() + 5_000
        while (model.ringing == null && systemClock.now() < end) {
            usleep(200_000u)
            clock.advance(1_000)
        }
        assertIs<Ringing.TimerEnds>(model.ringing)
        assertTrue(played >= 1, "the sound was started $played times")
        model.dismiss()
        val before = played
        clock.advance(10_000)
        assertEquals(before, played)
        assertNull(model.ringing)
        platform.close()
        model.release()
    }

    @Test
    fun theTimeIsTheSystemsInTheZoneItIsSetTo() {
        val before = getenv("TZ")?.toKString()
        setenv("TZ", "CET-1CEST,M3.5.0,M10.5.0/3", 1)
        try {
            assertEquals(3_600_000, LinuxTime.zone.getOffset(morning))
            assertEquals(7_200_000, LinuxTime.zone.getOffset(morning + 200L * 86_400_000))
            assertTrue(LinuxTime.now() > morning)
            // An alarm at 7:00 is at 7:00 by that zone's clock: 6:00 UTC on the day after.
            assertEquals(morning - (9 * 60 + 41) * 60_000L + 30 * 3_600_000L, Alarm(1, 7, 0).next(morning, LinuxTime.zone))
        } finally {
            if (before == null) unsetenv("TZ") else setenv("TZ", before, 1)
        }
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
