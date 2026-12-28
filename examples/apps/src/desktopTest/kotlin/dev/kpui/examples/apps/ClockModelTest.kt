package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.RecordedNotifications
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.apps.clock.ClockScreen
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.Ringing
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.clock.daysText
import dev.kpui.examples.apps.clock.digitsToMillis
import dev.kpui.examples.apps.clock.durationText
import dev.kpui.examples.apps.clock.secondsToDigits
import dev.kpui.examples.apps.clock.stopwatchText
import dev.kpui.examples.apps.clock.untilText
import java.util.Calendar
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClockModelTest {
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    /** The moment the clock in Vienna shows [hour]:[minute] on [year]-[month]-[day]. */
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance(vienna).run {
        clear()
        set(year, month - 1, day, hour, minute)
        timeInMillis
    }

    private val clock = SetClockTime(at(2026, 12, 5, 9), vienna) // Saturday
    private val platform = RecordedClockPlatform()
    private val notifications = RecordedNotifications()
    private val settings = SettingsStore.inMemory()

    private fun model() = ClockModel(settings, clock, platform, notifications)

    private fun ClockModel.add(hour: Int, minute: Int, days: Int = 0, label: String = "") {
        requestAlarm(hour, minute, days, label, skipUi = true)
    }

    private fun ClockModel.moveTo(millis: Long) {
        clock.millis = millis
        tick()
    }

    @Test
    fun theScreensComeBackButNotAnAlarmBeingEdited() {
        // Issue #28: an editor's changes lived only in the model that is gone.
        val model = model()
        model.openAddCity()
        val withCity = model.stateSaver()
        val fresh = model()
        withCity.saveInto(fresh.stateSaver())
        assertEquals(listOf(ClockScreen.Pages, ClockScreen.AddCity), fresh.nav.stack)

        model.nav.pop()
        model.newAlarm()
        val other = model()
        model.stateSaver().saveInto(other.stateSaver())
        assertEquals(listOf<ClockScreen>(ClockScreen.Pages), other.nav.stack)

        // The model of the process outlived the activity: it keeps its own screens.
        withCity.saveInto(model.stateSaver())
        assertEquals(ClockScreen.EditAlarm, model.nav.top)
    }

    @Test
    fun anAlarmOnWeekdaysRingsMondayNotSaturday() {
        val wednesday = Alarm(1, 7, 0, Alarm.WEEKDAYS)
        assertEquals(at(2026, 12, 7, 7), wednesday.next(at(2026, 12, 5, 6), vienna), "Saturday morning: Monday")
        assertEquals(at(2026, 12, 8, 7), wednesday.next(at(2026, 12, 7, 7), vienna), "Monday at 7: Tuesday")
        assertEquals(at(2026, 12, 7, 7), wednesday.next(at(2026, 12, 7, 6, 59), vienna))
        val once = Alarm(2, 6, 30)
        assertEquals(at(2026, 12, 6, 6, 30), once.next(at(2026, 12, 5, 9), vienna), "once: the next 6:30")
        assertNull(once.copy(on = false).next(at(2026, 12, 5, 9), vienna))
    }

    @Test
    fun summerTimeDoesNotMoveTheAlarm() {
        val daily = Alarm(1, 7, 0, Alarm.EVERY_DAY)
        // Clocks go from 2:00 to 3:00 on 29 March 2026 in Vienna.
        val saturday = at(2026, 3, 28, 7)
        val sunday = daily.next(saturday, vienna)!!
        assertEquals(at(2026, 3, 29, 7), sunday)
        assertEquals(23 * 3_600_000L, sunday - saturday, "the night is an hour shorter")
        // And back from 3:00 to 2:00 on 25 October.
        val before = at(2026, 10, 24, 7)
        assertEquals(25 * 3_600_000L, daily.next(before, vienna)!! - before)
        // 2:30 does not exist on 29 March: it rings when the clock jumps, at 3:00 summer time.
        val skipped = Alarm(2, 2, 30).next(at(2026, 3, 29, 1), vienna)!!
        assertEquals(at(2026, 3, 29, 3), skipped)
        assertEquals(at(2026, 3, 29, 1) + 3_600_000L, skipped, "an hour after 1:00 winter time")
    }

    @Test
    fun alarmsAreSavedAndTheNextOneIsWoken() {
        val model = model()
        model.add(7, 0, Alarm.WEEKDAYS, "Work")
        model.add(10, 30)
        assertEquals(at(2026, 12, 5, 10, 30), platform.alarmAt, "today's single alarm first")
        assertEquals("Alarm in 1 h 30 min", untilText(model.now, model.nextAlarm!!.second))
        model.setOn(model.alarms.first { it.hour == 10 }, false)
        assertEquals(at(2026, 12, 7, 7), platform.alarmAt)

        val again = model()
        assertEquals(listOf("7:00 Work on", "10:30  off"), again.alarms.map { "${again.timeText(it.hour, it.minute)} ${it.label} ${if (it.on) "on" else "off"}" })
        assertEquals("Weekdays", daysText(again.alarms[0].days))
    }

    @Test
    fun aDueAlarmRingsAndSnoozesAndADismissedSingleAlarmTurnsOff() {
        val model = model()
        model.add(9, 30, label = "Tea")
        model.moveTo(at(2026, 12, 5, 9, 30))
        model.fire()
        val ringing = assertIs<Ringing.AlarmRings>(model.ringing)
        assertEquals("Tea", ringing.alarm.label)
        assertEquals("default", platform.ringing)
        val shown = notifications.shown.single { it.id == ClockModel.RING_ID }
        assertTrue(shown.fullScreen)
        assertEquals(listOf("snooze", "dismiss"), shown.actions.map { it.id })

        model.respond(NotificationResponse(ClockModel.RING_ID, ClockModel.ringingChannel.id, action = ClockModel.SNOOZE))
        assertNull(model.ringing)
        assertNull(platform.ringing)
        assertEquals(at(2026, 12, 5, 9, 40), platform.alarmAt, "ten minutes later")
        assertEquals("Rings again at 9:40", notifications.shown.single { it.id == ClockModel.snoozedId(1) }.text)

        model.moveTo(at(2026, 12, 5, 9, 40, ))
        model.fire()
        assertIs<Ringing.AlarmRings>(model.ringing)
        model.dismiss()
        assertFalse(model.alarms.single().on, "an alarm for once turns off")
        assertNull(platform.alarmAt)
        assertTrue(notifications.shown.none { it.id == ClockModel.snoozedId(1) || it.id == ClockModel.RING_ID })
    }

    @Test
    fun aRepeatingAlarmStaysOnAndALateSecondWakeDoesNotRingItTwice() {
        val model = model()
        model.add(9, 30, Alarm.EVERY_DAY)
        model.moveTo(at(2026, 12, 5, 9, 31))
        model.fire()
        assertIs<Ringing.AlarmRings>(model.ringing, "a minute late still rings")
        model.dismiss()
        assertTrue(model.alarms.single().on)
        assertEquals(at(2026, 12, 6, 9, 30), platform.alarmAt)
        model.moveTo(at(2026, 12, 5, 9, 33))
        model.fire()
        assertNull(model.ringing, "rung already")
    }

    @Test
    fun anAlarmUnansweredCountsAsMissed() {
        val model = model()
        model.add(9, 30)
        model.moveTo(at(2026, 12, 5, 9, 30))
        model.fire()
        model.moveTo(at(2026, 12, 5, 9, 40))
        model.ringTimedOut()
        assertNull(model.ringing)
        assertNull(platform.ringing)
        assertEquals("Missed alarm", notifications.shown.single { it.id == ClockModel.missedId(1) }.title)
    }

    @Test
    fun theTimerRunsPausesAndRingsAtItsEnd() {
        val model = model()
        "130".forEach { model.timerKey(it.toString()) }
        assertEquals(90_000L, model.timerLength)
        model.timerStart()
        assertEquals(clock.millis + 90_000L, platform.timerAt)
        model.moveTo(clock.millis + 30_000L)
        assertEquals("1:00", durationText(model.timerRemaining))
        model.timerPause()
        assertNull(platform.timerAt)
        model.moveTo(clock.millis + 600_000L)
        assertEquals("1:00", durationText(model.timerRemaining), "paused, the time stands")
        model.timerStart()
        val end = clock.millis + 60_000L
        assertEquals(end, platform.timerAt)

        // The process ends; a new one reads the same end.
        val again = model()
        again.moveTo(end)
        again.fire()
        assertIs<Ringing.TimerEnds>(again.ringing)
        assertEquals("Time's up", notifications.shown.single { it.id == ClockModel.RING_ID }.title)
        again.timerAddMinute()
        assertNull(again.ringing)
        assertEquals(end + 60_000L, platform.timerAt)
        again.moveTo(end + 60_000L)
        again.fire()
        again.dismiss()
        assertNull(again.ringing)
        assertFalse(again.timerSet)
        assertEquals("130", again.timerDigits, "the length stays for the next time")
    }

    @Test
    fun theStopwatchCountsLapsAndOutlivesTheProcess() {
        val model = model()
        model.stopwatchToggle()
        model.moveTo(clock.millis + 61_230L)
        model.lap()
        model.moveTo(clock.millis + 5_000L)
        assertEquals("01:06.23", stopwatchText(model.stopwatchTime))
        val again = model()
        again.moveTo(clock.millis)
        assertEquals(66_230L, again.stopwatchTime)
        assertEquals(listOf(61_230L), again.laps)
        again.stopwatchToggle()
        again.moveTo(clock.millis + 10_000L)
        assertEquals(66_230L, again.stopwatchTime, "stopped")
        again.stopwatchReset()
        assertEquals(0L, again.stopwatchTime)
        assertTrue(again.laps.isEmpty())
    }

    @Test
    fun aRunningTimerAndStopwatchAreNotificationsWhileTheAppIsAway() {
        val model = model()
        model.resume()
        "5".forEach { model.timerKey(it.toString()) }
        model.timerStart()
        model.stopwatchToggle()
        assertTrue(notifications.shown.isEmpty(), "on screen, the app shows them itself")
        model.pause()
        val timer = notifications.shown.single { it.id == ClockModel.TIMER_ID }
        assertEquals(NotificationStyle.Chronometer(clock.millis + 5_000L, countDown = true), timer.style)
        val watch = notifications.shown.single { it.id == ClockModel.STOPWATCH_ID }
        assertEquals(NotificationStyle.Chronometer(clock.millis), watch.style)
        model.moveTo(clock.millis + 2_000L)
        model.respond(NotificationResponse(ClockModel.STOPWATCH_ID, ClockModel.running.id, action = ClockModel.STOPWATCH_TOGGLE))
        assertEquals("Stopwatch paused", notifications.shown.single { it.id == ClockModel.STOPWATCH_ID }.title)
        model.respond(NotificationResponse(ClockModel.TIMER_ID, ClockModel.running.id, action = ClockModel.TIMER_CANCEL))
        assertTrue(notifications.shown.none { it.id == ClockModel.TIMER_ID })
        model.resume()
        assertTrue(notifications.shown.isEmpty())
        model.release()
    }

    @Test
    fun otherAppsSetAlarmsAndTimers() {
        val model = model()
        model.requestAlarm(6, 45, label = "Train")
        assertEquals(6, model.draft?.hour, "without skipping the editor opens")
        model.saveDraft()
        model.requestAlarm(6, 45, label = "Train", skipUi = true)
        assertEquals(1, model.alarms.size, "the same alarm is not made twice")
        model.requestTimer(300)
        assertEquals(ClockTab.Timer, model.tab)
        assertEquals(clock.millis + 300_000L, platform.timerAt)
        assertEquals("500", secondsToDigits(300))
        model.timerCancel()

        // On the S24 a 20 s timer from a locked phone rang after 5 s: the clock had not ticked
        // since the screen went off. A request counts from the real now.
        clock.millis += 15_000L
        model.requestTimer(20)
        assertEquals(clock.millis + 20_000L, platform.timerAt)
        clock.millis += 30_000L
        model.snooze() // nothing rings: no change
        model.requestAlarm(7, 0, skipUi = true)
        assertEquals(clock.millis, model.now, "what writes the wakes takes the time first")
        assertEquals(5_400_000L, digitsToMillis(secondsToDigits(5400)))
    }

    @Test
    fun aSavedTimerLengthThatIsNoneIsNoLength() {
        // What a restored backup or another version left under the key: each of these ended the clock when its
        // timer page was drawn.
        for (saved in listOf(",2", "0l", "2:", "-1", "1e9", "١٢٣", "1234567", " ", "😀")) {
            settings["timer-digits"] = saved
            val model = model()
            assertEquals("", model.timerDigits, "\"$saved\"")
            assertEquals(0L, model.timerLength)
        }
        settings["timer-digits"] = "130"
        assertEquals(90_000L, model().timerLength)
    }

    @Test
    fun digitsThatAreNoneCountAsNought() {
        assertEquals(90_000L, digitsToMillis("130"))
        assertEquals(0L, digitsToMillis(""))
        assertEquals(2_000L, digitsToMillis(",2"))
        assertEquals(20_000L, digitsToMillis("2:"))
        assertEquals(digitsToMillis("234567"), digitsToMillis("1234567"), "of more than six the last count")
        assertEquals(0L, digitsToMillis("x".repeat(5000)))
    }

    @Test
    fun showingAPageClosesWhatWasOpen() {
        // On the S24 the launcher's tap on the time found the editor left open from before.
        val model = model()
        model.newAlarm()
        model.show(ClockTab.Timer)
        assertEquals(ClockTab.Timer, model.tab)
        assertEquals(ClockScreen.Pages, model.nav.top)
        assertNull(model.draft)
        assertTrue(model.alarms.isEmpty(), "the unsaved alarm is gone")
    }

    @Test
    fun anAlarmSomebodyWasSettingOutlivesTheWayBackIn() {
        val model = model()
        model.newAlarm()
        model.changeDraft { it.copy(hour = 5, minute = 20) }
        model.show(ClockTab.Alarms)
        assertEquals(ClockScreen.EditAlarm, model.nav.top)
        assertEquals(5, model.draft?.hour)
        model.saveDraft()
        model.show(ClockTab.Timer)
        assertEquals(ClockScreen.Pages, model.nav.top)
    }

    @Test
    fun worldClockCities() {
        val model = model()
        model.cityQuery = "tokyo"
        assertEquals(listOf("Asia/Tokyo"), model.foundCities)
        model.addCity("Asia/Tokyo")
        model.addCity("America/New_York")
        assertEquals(listOf("Asia/Tokyo", "America/New_York"), model().cities)
        model.removeCity("Asia/Tokyo")
        assertEquals(listOf("America/New_York"), model().cities)
        assertTrue(ClockModel.allCities.contains("Europe/Vienna"))
        assertEquals("Ho Chi Minh", ClockModel.cityName("Asia/Ho_Chi_Minh"))
    }

    // -----------------------------------------------------------------------------------------
    // The calendar's alarms (W12)
    // -----------------------------------------------------------------------------------------

    private fun day(day: Int) = dev.kpui.CalendarDate(2026, 12, day).epochDay

    @Test
    fun theCalendarsAlarmsRingOnTheirDayAndGo() {
        val model = model()
        model.add(8, 0)
        model.setLinked(listOf(LinkedAlarm("e@1", day(8), 7, 15, "Maths test"), LinkedAlarm("e@2", day(9), 7, 15, "Maths test")))
        assertEquals(1, model.ownAlarms.size)
        assertEquals(listOf(day(8)), model.linkedAlarms.map { it.date }, "an event once, at its next time")
        model.setOn(model.ownAlarms.single(), false)
        assertEquals(at(2026, 12, 8, 7, 15), platform.alarmAt)
        // Kept over the process, and asked for again it is the same alarm, even in its own minute.
        val again = model()
        assertEquals(model.alarms, again.alarms)
        clock.millis = at(2026, 12, 8, 7, 15)
        again.setLinked(listOf(LinkedAlarm("e@2", day(9), 7, 15, "Maths test")))
        again.fire()
        assertEquals("Maths test", (again.ringing as Ringing.AlarmRings).alarm.label)
        again.setLinked(listOf(LinkedAlarm("e@2", day(9), 7, 15, "Maths test")))
        assertTrue(again.ringing != null, "planning anew does not silence it")
        again.dismiss()
        assertEquals(listOf("e@2"), again.alarms.filter { it.link.isNotEmpty() }.map { it.link })
        again.setLinked(emptyList())
        assertEquals(1, again.alarms.size, "the clock's own stays")
    }

    @Test
    fun aCalendarsAlarmTurnedOffStaysOffWhenItIsPlannedAnew() {
        val model = model()
        val wanted = listOf(LinkedAlarm("e@1", day(8), 7, 15, "Test"))
        model.setLinked(wanted)
        model.setOn(model.linkedAlarms.single(), false)
        assertNull(platform.alarmAt)
        model.setLinked(wanted)
        assertNull(platform.alarmAt)
        // Moved, it is another alarm.
        model.setLinked(listOf(LinkedAlarm("e@1", day(8), 8, 0, "Test")))
        assertEquals(at(2026, 12, 8, 8), platform.alarmAt)
    }

    @Test
    fun anAlarmOnADateHoldsInEveryZone() {
        for (id in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Europe/Vienna", "UTC")) {
            val zone = TimeZone.getTimeZone(id)
            val moment = Calendar.getInstance(zone).run { clear(); set(2027, 2, 28, 0, 5); timeInMillis }
            assertEquals(moment, Alarm.moment(dev.kpui.CalendarDate(2027, 3, 28).epochDay, 0, 5, zone), id)
        }
    }
}
