package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.RingingView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.clock.TimeInput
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
        HeadlessWindow(390, 800, clock = VirtualClock.current ?: VirtualClock(), root = view).also { host = it; it.advance(0) }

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
        assertEquals(listOf(Alarm(1, 7, 45, days = 0b101, rungAt = time.millis)), model.alarms, "what was due before it was set is none of its rings")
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
    fun theWholeVibrateRowTakesTheTap() {
        val window = window()
        window.click("alarm-new")
        window.slide()
        assertEquals(true, model.draft?.vibrate)
        window.click("edit-vibrate-row")
        window.advance(0)
        assertEquals(false, model.draft?.vibrate)
        window.click("edit-vibrate")
        window.advance(0)
        assertEquals(true, model.draft?.vibrate, "the switch keeps its own tap")
    }

    @Test
    fun anAlarmIsSetOnWheelsAndTheChoiceIsKept() {
        val settings = SettingsStore.inMemory()
        val model = ClockModel(settings, time, platform, RecordedNotifications())
        model.requestAlarm(6, 58, skipUi = true)
        val window = window { ClockView(model) }
        window.clickText("6:58")
        window.slide()
        assertFalse(window.shows("57"), "the dial, until the user says otherwise")
        window.clickText("Wheels")
        window.advance(0)
        assertTrue(window.shows("57") && window.shows("59"))
        assertEquals(TimeInput.Wheels, ClockModel(settings, time, platform, RecordedNotifications()).timeInput)

        // A tap on the hour below, and a slow drag that brings the minutes round past the hour.
        val hours = window.boundsOf("hour")
        window.click(hours.center.x, hours.bottom - 20f)
        val minutes = window.boundsOf("minute")
        window.window.touchDown(0, minutes.center.x, minutes.center.y, 0)
        for (i in 1..4) window.window.touchMove(0, minutes.center.x, minutes.center.y - i * 72f, 100L * i)
        window.window.touchUp(0, minutes.center.x, minutes.center.y - 4 * 72f, 1_000)
        assertEquals(listOf(7, 2), listOf(model.draft?.hour, model.draft?.minute))
        window.advance(1_000)
        window.click("edit-save")
        window.slide()
        assertEquals(listOf(7 to 2), model.alarms.map { it.hour to it.minute })

        // The next alarm opens on the wheels again.
        window.click("alarm-new")
        window.slide()
        assertEquals(216f, window.boundsOf("hour").height)
        model.release()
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
        window.click("confirm-action")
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
    fun theCitySearchFollowsAWordAPhonesKeyboardStillComposes() {
        val window = window()
        window.click("tab-world")
        window.advance(0)
        window.click("city-new")
        window.slide()
        window.click("city-search")
        // A phone's keyboard composes a word until a space or its tick ends it, and none has.
        assertTrue(window.window.setComposition("Tokyo"))
        window.advance(0)
        window.click("add-Asia/Tokyo")
        window.slide()
        assertEquals(listOf("Asia/Tokyo"), model.cities)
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
    fun aCityIsTakenOffWithAMouseAndPutBack() {
        for (zone in listOf("Asia/Tokyo", "Europe/London")) model.addCity(zone)
        val window = window()
        window.click("tab-world")
        window.advance(0)
        // A mouse holds nothing: a click opens what a held finger does, and so does its right button.
        window.click("city-Asia/Tokyo")
        window.advance(0)
        window.clickText("Remove")
        window.advance(0)
        assertEquals(listOf("Europe/London"), model.cities)
        assertTrue(window.shows("Tokyo removed"))
        window.clickText("Undo")
        window.advance(0)
        assertEquals(listOf("Asia/Tokyo", "Europe/London"), model.cities)
        val at = window.boundsOf("city-Europe/London").center
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        window.advance(0)
        assertTrue(window.shows("Remove"))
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
        window.click("confirm-action")
        window.slide()
        assertNull(model.draft)
        assertTrue(model.alarms.isEmpty())
    }

    /** The time of day that goes on with [clock], from [start] on. */
    private class MovingTime(private val clock: VirtualClock, private val start: Long) : ClockTime {
        override val zone: TimeZone = TimeZone.getTimeZone("UTC")
        override val is24Hour: Boolean = true
        override fun now(): Long = start + clock.nowMillis
    }

    /** Lets [seconds] pass one by one, as a screen that is only looked at; the seconds in which something was drawn anew. */
    @OptIn(InternalKpuiApi::class)
    private fun HeadlessWindow.drawnIn(seconds: Int): Int {
        var rendered = 0
        window.onFrameStats = { rendered = it.viewsRendered }
        return (1..seconds).count {
            advance(1_000)
            renderFrame()
            rendered > 0
        }.also { window.onFrameStats = null }
    }

    @Test
    fun anUntouchedClockDrawsWhenItsMinutesChange() = kpuiTest { clock ->
        // 9:41:10, and no alarm yet.
        val model = ClockModel(SettingsStore.inMemory(), MovingTime(clock, time.millis + 10_000L), platform, RecordedNotifications())
        val window = window { ClockView(model) }
        model.resume()
        window.settle()
        for (page in listOf("tab-alarms", "tab-world", "tab-stopwatch", "tab-timer")) {
            window.click(page)
            window.settle()
            assertTrue(window.drawnIn(120) <= 2, "$page: two minutes, two pictures")
        }
        window.click("tab-world")
        window.settle()
        val minute = model.minuteOf(model.time.now())
        window.drawnIn(60)
        assertTrue(window.shows("9:${minute + 1}"), "the time still goes on")
        model.release()
    }

    @Test
    fun whatCountsSecondsStillShowsEachOfThem() = kpuiTest { clock ->
        val model = ClockModel(SettingsStore.inMemory(), MovingTime(clock, time.millis + 10_300L), platform, RecordedNotifications())
        val window = window { ClockView(model) }
        model.resume()
        window.settle()
        // On another page meanwhile, where nothing shows the seconds; back on its own the timer is right at once.
        model.requestTimer(300)
        window.click("tab-alarms")
        window.settle()
        assertTrue(window.drawnIn(40) <= 1)
        window.click("tab-timer")
        window.advance(0)
        window.renderFrame()
        assertEquals(model.timerEndsAt!! - model.time.now(), model.timerRemaining)
        window.settle()
        assertEquals(20, window.drawnIn(20))
        window.click("timer-toggle")
        window.settle()
        assertTrue(window.drawnIn(30) <= 1, "a paused timer stands")
        window.click("tab-stopwatch")
        window.settle()
        window.click("stopwatch-toggle")
        window.settle()
        assertEquals(5, window.drawnIn(5))
        window.click("stopwatch-toggle")
        window.settle()
        assertTrue(window.drawnIn(30) <= 1, "a stopped stopwatch stands")
        model.release()
    }

    @Test
    fun aSnoozedAlarmsMinutesCountFromItsOwnSecond() = kpuiTest { clock ->
        // Snoozed at 9:42:20, so it rings again at 9:52:20 and its minutes change at the twentieth second.
        val model = ClockModel(SettingsStore.inMemory(), MovingTime(clock, time.millis + 50_000L), platform, RecordedNotifications())
        model.requestAlarm(9, 42, label = "Tea", skipUi = true)
        val window = window { ClockView(model) }
        model.resume()
        window.advance(10_000)
        model.fire()
        window.advance(20_000)
        window.click("ring-snooze")
        window.settle()
        assertTrue(window.shows("Alarm in 10 min"))
        assertTrue(window.drawnIn(58) in 1..2)
        window.drawnIn(3)
        assertTrue(window.shows("Alarm in 9 min"), "not only when the clock's minute changes")
        model.release()
    }

    @Test
    fun aClockSetToAnotherTimeShowsItWithinASecond() = kpuiTest { clock ->
        // What an awoken laptop sees too: hours went by, and the clock's wait knows nothing of them.
        var skipped = 0L
        val moving = MovingTime(clock, time.millis)
        val jumping = object : ClockTime by moving {
            override fun now(): Long = moving.now() + skipped
        }
        val model = ClockModel(SettingsStore.inMemory(), jumping, platform, RecordedNotifications())
        val window = window { ClockView(model) }
        model.resume()
        window.click("tab-world")
        window.settle()
        assertTrue(window.shows("9:41"))
        skipped = 3 * 3_600_000L
        window.advance(1_000)
        assertTrue(window.shows("12:41"))
        model.release()
    }
}
