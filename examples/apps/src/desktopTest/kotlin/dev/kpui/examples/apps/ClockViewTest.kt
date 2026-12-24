package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.RingingView
import dev.kpui.examples.apps.clock.SetClockTime
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W1 of APPS-ROADMAP.md: the clock, driven through what it shows. */
class ClockViewTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Saturday, 5 December 2026, 9:41 UTC.
    private val time = SetClockTime(SampleDates.DEC_6_2026_NOON - 86_400_000L - (2 * 60 + 19) * 60_000L, TimeZone.getTimeZone("UTC"))
    private val platform = RecordedClockPlatform()
    private val model = ClockModel(SettingsStore.inMemory(), time, platform, RecordedNotifications())

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model.release()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun window(view: () -> View = { ClockView(model) }): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock(), root = view).also { host = it; it.advance(0) }

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong())

    @Test
    fun anAlarmIsSetOnTheDialAndTurnedOff() {
        val window = window()
        assertTrue(window.shows("No alarm is on"))
        window.click("alarm-new")
        window.slide()
        assertTrue(window.shows("New alarm"))
        // The hours first; letting go turns the dial to the minutes.
        window.clickText("7")
        window.advance(0)
        window.clickText("45")
        window.advance(0)
        window.click("day-0")
        window.click("day-2")
        window.advance(0)
        window.click("edit-save")
        window.slide()
        assertEquals(listOf(Alarm(1, 7, 45, days = 0b101)), model.alarms)
        assertTrue(window.shows("7:45"))
        assertTrue(window.shows("Mon, Wed"))
        assertTrue(window.shows("Alarm in 1 d 22 h"), "Monday 7:45")
        assertEquals(model.alarms.single().next(time.millis, time.zone), platform.alarmAt)

        window.click("alarm-1-on")
        window.advance(0)
        assertFalse(model.alarms.single().on)
        assertNull(platform.alarmAt)
        assertTrue(window.shows("No alarm is on"))
    }

    @Test
    fun anInnerRingHourAndDeletingFromTheEditor() {
        model.requestAlarm(6, 0, skipUi = true)
        val window = window()
        window.clickText("6:00")
        window.slide()
        window.clickText("19")
        window.advance(0)
        window.clickText("30")
        window.advance(0)
        assertEquals(19, model.draft?.hour)
        assertEquals(30, model.draft?.minute)
        window.click("edit-delete")
        window.renderFrame()
        assertTrue(model.alarms.isNotEmpty(), "asked first")
        window.click("confirm-delete")
        window.slide()
        assertTrue(model.alarms.isEmpty())
    }

    @Test
    fun theTimerIsTypedAndStarted() {
        val window = window()
        window.click("tab-timer")
        window.advance(0)
        for (key in listOf("2", "0", "0")) window.click("timer-key-$key")
        window.advance(0)
        assertEquals(120_000L, model.timerLength)
        window.click("timer-start")
        window.advance(0)
        assertEquals(120_000L, model.timerRemaining)
        assertTrue(window.shows("Pause"))
        window.click("timer-toggle")
        window.advance(0)
        assertTrue(window.shows("Paused"))
        window.click("timer-cancel")
        window.advance(0)
        assertTrue(window.shows("Start"))
    }

    @Test
    fun theWorldClockAddsACityFromTheSearch() {
        val window = window()
        window.click("tab-world")
        window.advance(0)
        window.click("city-new")
        window.slide()
        window.click("city-search")
        window.window.textInput("Tokyo")
        window.advance(0)
        window.click("add-Asia/Tokyo")
        window.slide()
        assertEquals(listOf("Asia/Tokyo"), model.cities)
        assertTrue(window.shows("Tokyo"))
        assertTrue(window.shows("18:41"))
        assertTrue(window.shows("Today, +9 h"))
    }

    @Test
    fun aRingingAlarmIsSnoozedFromItsScreen() {
        model.requestAlarm(9, 42, label = "Tea", skipUi = true)
        time.millis += 60_000L
        model.fire()
        val window = window { RingingView(model) }
        assertTrue(window.shows("Tea"))
        window.click("ring-snooze")
        window.advance(0)
        assertNull(model.ringing)
        assertEquals(time.millis + ClockModel.SNOOZE_MINUTES * 60_000L, platform.alarmAt)
    }

    @Test
    fun theLongestTimeRingsOnOneLine() {
        // Noon by a 12-hour clock, on a small phone.
        val noon = SetClockTime(SampleDates.DEC_6_2026_NOON + 43 * 60_000L, TimeZone.getTimeZone("UTC"), is24Hour = false)
        val model = ClockModel(SettingsStore.inMemory(), noon, platform, RecordedNotifications())
        model.requestAlarm(12, 44, label = "Tea", skipUi = true)
        noon.millis += 60_000L
        model.fire()
        val window = HeadlessWindow(320, 640, clock = VirtualClock()) { RingingView(model) }.also { host = it }
        window.advance(0)
        val time = window.find { it.text == "12:44" }.single().bounds
        val half = window.find { it.text == "PM" }.single().bounds
        assertTrue(time.x >= 24f && half.x > time.x + time.width && half.x + half.width <= 320f - 24f, "$time $half")
        assertTrue(half.y > time.y && half.y + half.height <= time.y + time.height, "on one line: $time $half")
        model.release()
    }

    /** Android's question for the notifications, as a user who [answer]s it so. */
    private class Asked(var state: PermissionState, var answer: PermissionState) : PlatformAsker {
        var settingsOpened = 0

        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            val permissions = request as PermissionRequest
            if (permissions.ask) state = answer
            // Only a request tells a refusal for good from a plain one.
            val told = if (!permissions.ask && state == PermissionState.DeniedForGood) PermissionState.Denied else state
            return PermissionAnswer(permissions.permissions.associateWith { told }) as A
        }

        override suspend fun openSettings() {
            settingsOpened++
            state = PermissionState.Granted
        }
    }

    @Test
    fun anAlarmThatCouldNotBeStoppedOnTheScreenAsksForNotifications() {
        val asker = Asked(PermissionState.Denied, answer = PermissionState.DeniedForGood)
        val access = AccessModel(Need(listOf("notifications")), asker)
        val window = window { ClockView(model, notifications = access) }
        access.check()
        window.advance(0)
        val words = "Allow notifications."
        assertFalse(window.shows(words), "nothing would ring yet")
        model.requestAlarm(7, 45, days = 0, label = "", vibrate = true, skipUi = true)
        window.advance(0)
        assertTrue(window.shows(words))
        window.click("tab-timer")
        window.advance(0)
        assertFalse(window.shows(words), "no timer runs")
        window.click("timer-key-5")
        window.advance(0)
        window.click("timer-start")
        window.advance(0)
        assertTrue(window.shows(words))
        // Refused for good: from then on the button leads to the settings.
        window.click("clock-allow")
        window.advance(0)
        assertEquals(Access.DeniedForGood, access.access)
        assertTrue(window.shows("Settings"))
        window.click("clock-allow")
        window.advance(0)
        assertEquals(1, asker.settingsOpened)
        assertFalse(window.shows(words))
        access.release()
    }

    @Test
    fun leavingAChangedAlarmAsksFirst() {
        val window = window()
        window.click("alarm-new")
        window.slide()
        window.click("edit-cancel")
        window.slide()
        assertNull(model.draft, "nothing changed, nothing to ask")
        window.click("alarm-new")
        window.slide()
        window.click("day-0")
        window.advance(0)
        assertTrue(window.window.back())
        window.advance(0)
        assertTrue(window.shows("Discard your changes?"))
        window.clickText("Keep editing")
        window.slide()
        assertEquals(1, model.draft?.days)
        window.click("edit-cancel")
        window.advance(0)
        window.click("confirm-delete")
        window.slide()
        assertNull(model.draft)
        assertTrue(model.alarms.isEmpty())
    }
}
