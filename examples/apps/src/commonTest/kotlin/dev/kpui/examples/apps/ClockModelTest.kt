package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.kpuiTest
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
import dev.kpui.examples.platform.moment
import dev.kpui.examples.platform.zoneNamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The tests that show a page run in `kpuiTest`: the model then counts its seconds on a clock that stands,
// where a program without a JVM has no thread of the UI to count them on.
class ClockModelTest {
    private val vienna = zoneNamed("Europe/Vienna")

    /** The moment the clock in Vienna shows [hour]:[minute] on [year]-[month]-[day]. */
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        vienna.moment(dev.kpui.CalendarDate(year, month, day).epochDay * 86_400_000L + hour * 3_600_000L + minute * 60_000L)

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
    fun theScreensComeBackButNotAnAlarmBeingEdited() = kpuiTest {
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

    private fun ClockModel.ringingLabel(): String? = (ringing as? Ringing.AlarmRings)?.alarm?.label

    /** Moves to [millis] as the platform does: with the wake that is set for then, and only with it. */
    private fun ClockModel.wakeAt(millis: Long) {
        assertEquals(millis, platform.alarmAt, "the wake that is set")
        moveTo(millis)
        fire()
    }

    @Test
    fun twoAlarmsAtTheSameMinuteBothRing() {
        val model = model()
        model.add(7, 0, Alarm.EVERY_DAY, "Work")
        model.add(7, 0, label = "Train")
        model.wakeAt(at(2026, 12, 6, 7))
        assertEquals("Work", model.ringingLabel())
        val waits = notifications.shown.single { it.id == ClockModel.snoozedId(2) }
        assertEquals("Train · snoozed", waits.title)
        assertEquals("Rings again at 7:10", waits.text)
        model.moveTo(at(2026, 12, 6, 7, 1))
        model.dismiss()

        model.wakeAt(at(2026, 12, 6, 7, 10))
        assertEquals("Train", model.ringingLabel())
        assertTrue(notifications.shown.none { it.id == ClockModel.snoozedId(2) })
        model.dismiss()
        assertEquals(listOf(true, false), model.alarms.map { it.on }, "the one for once is done, the daily one stays")
        assertEquals(at(2026, 12, 7, 7), platform.alarmAt)
        model.moveTo(at(2026, 12, 6, 7, 11))
        model.fire()
        assertNull(model.ringing, "neither rings a second time")
    }

    @Test
    fun threeAlarmsAtTheSameMinuteRingOneAfterTheOther() {
        val model = model()
        for (label in listOf("A", "B", "C")) model.add(9, 30, label = label)
        val rung = ArrayList<String?>()
        for (minute in listOf(30, 40, 50)) {
            model.wakeAt(at(2026, 12, 5, 9, minute))
            rung += model.ringingLabel()
            model.moveTo(at(2026, 12, 5, 9, minute + 1))
            model.dismiss()
        }
        assertEquals(listOf<String?>("A", "B", "C"), rung)
        assertTrue(model.alarms.none { it.on })
        assertNull(platform.alarmAt)
    }

    @Test
    fun anAlarmOfTheCalendarAtTheSameMinuteRingsAsWell() {
        val model = model()
        model.add(7, 0, label = "Up")
        model.setLinked(listOf(LinkedAlarm("e@1", day(6), 7, 0, "Maths test")))
        model.wakeAt(at(2026, 12, 6, 7))
        assertEquals("Up", model.ringingLabel())
        model.dismiss()
        // The calendar plans anew after a ring, and does not ask for a time that has passed.
        model.setLinked(emptyList())
        model.wakeAt(at(2026, 12, 6, 7, 10))
        assertEquals("Maths test", model.ringingLabel())
        model.dismiss()
        assertEquals(listOf("Up"), model.alarms.map { it.label })
        assertFalse(model.alarms.single().on)
        assertNull(platform.alarmAt)
    }

    @Test
    fun aLateWakeRingsTheEarlierAlarmFirst() {
        val model = model()
        model.add(9, 32, label = "Later")
        model.add(9, 30, label = "Earlier")
        model.moveTo(at(2026, 12, 5, 9, 33))
        model.fire()
        assertEquals("Earlier", model.ringingLabel())
        model.dismiss()
        assertEquals(at(2026, 12, 5, 9, 43), platform.alarmAt)
    }

    @Test
    fun anAlarmTakesOverFromARingingTimer() {
        val model = model()
        model.add(9, 30, label = "Up")
        model.requestTimer(29 * 60)
        model.moveTo(at(2026, 12, 5, 9, 29))
        model.fire()
        assertIs<Ringing.TimerEnds>(model.ringing)

        model.wakeAt(at(2026, 12, 5, 9, 30))
        assertEquals("Up", model.ringingLabel())
        assertEquals("default", platform.ringing)
        assertEquals("Up", notifications.shown.single { it.id == ClockModel.RING_ID }.title)
        assertFalse(model.timerSet, "the timer has ended")
        model.dismiss()
        assertNull(model.ringing)
        assertNull(platform.ringing)
        assertNull(platform.timerAt)
        assertFalse(model.alarms.single().on)
    }

    @Test
    fun anAlarmAndTheTimerInTheSameMomentRingTheAlarm() {
        val model = model()
        model.add(9, 30, label = "Up")
        model.requestTimer(30 * 60)
        model.wakeAt(at(2026, 12, 5, 9, 30))
        assertEquals("Up", model.ringingLabel())
        assertFalse(model.timerSet)
        assertNull(platform.timerAt)
    }

    @Test
    fun anAlarmRingsAfterTheClockWasSetBackAcrossItsLastRing() {
        val model = model()
        model.add(9, 30, Alarm.EVERY_DAY)
        // Somebody tries it out with the phone's clock a day ahead, and sets the clock right again.
        model.moveTo(at(2026, 12, 6, 9, 30))
        model.fire()
        model.dismiss()
        clock.millis = at(2026, 12, 5, 9)
        model.refresh()
        model.wakeAt(at(2026, 12, 5, 9, 30))
        assertIs<Ringing.AlarmRings>(model.ringing)
    }

    @Test
    fun aClockSetBackByMomentsDoesNotRingTheSameAlarmTwice() {
        val model = model()
        model.add(9, 30, Alarm.EVERY_DAY)
        model.wakeAt(at(2026, 12, 5, 9, 30))
        model.dismiss()
        clock.millis = at(2026, 12, 5, 9, 30) - 3_000L
        model.refresh()
        model.moveTo(at(2026, 12, 5, 9, 30))
        model.fire()
        assertNull(model.ringing)
        assertEquals(at(2026, 12, 6, 9, 30), platform.alarmAt)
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
    fun aRunningTimerAndStopwatchAreNotificationsWhileTheAppIsAway() = kpuiTest {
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
    fun otherAppsSetAlarmsAndTimers() = kpuiTest {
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
    fun showingAPageClosesWhatWasOpen() = kpuiTest {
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
    fun anAlarmSomebodyWasSettingOutlivesTheWayBackIn() = kpuiTest {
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
    fun worldClockCities() = kpuiTest {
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
    // After the phone was off
    // -----------------------------------------------------------------------------------------

    /** The phone starts at [millis]: a new process, which looks at the alarms before anything else. */
    private fun startAt(millis: Long): ClockModel {
        clock.millis = millis
        return model().also { it.refresh() }
    }

    private fun missed() = notifications.shown.filter { it.title == "Missed alarm" }.map { it.text }

    @Test
    fun anAlarmThatFellIntoTheStartRingsAtOnce() {
        val before = model()
        before.refresh()
        before.add(7, 0, label = "Up")
        val model = startAt(at(2026, 12, 6, 7, 2))
        assertNull(model.ringing, "the start itself plays nothing")
        assertEquals(at(2026, 12, 6, 7), platform.alarmAt, "a wake that has passed comes at once")
        model.fire()
        assertEquals("Up", model.ringingLabel())
        assertEquals(emptyList(), missed())
        model.dismiss()
        assertFalse(model.alarms.single().on)
        assertNull(platform.alarmAt, "and it does not come again")
    }

    @Test
    fun anOlderAlarmIsMissedAndOneForOnceTurnsOff() {
        val before = model()
        before.refresh()
        before.add(7, 0, label = "Once")
        before.add(7, 0, Alarm.EVERY_DAY, "Daily")
        before.add(9, 0, label = "Later")
        val model = startAt(at(2026, 12, 6, 7, 30))
        assertEquals(listOf("7:00 · Once", "7:00 · Daily"), missed())
        assertEquals(at(2026, 12, 6, 7), notifications.shown.single { it.id == ClockModel.missedId(1) }.time)
        assertEquals(listOf(false, true, true), model.alarms.map { it.on })
        assertEquals(at(2026, 12, 6, 9), platform.alarmAt)
        model.fire()
        assertNull(model.ringing)

        // Said once, not at every start.
        for (alarm in model.alarms) notifications.cancel(ClockModel.missedId(alarm.id))
        startAt(at(2026, 12, 6, 7, 40))
        assertEquals(emptyList(), missed())
    }

    @Test
    fun severalDaysOffAreOneMissedAlarmAndTheOneDueNowRings() {
        val before = model()
        before.refresh()
        before.add(7, 0, Alarm.EVERY_DAY, "Daily")
        startAt(at(2026, 12, 9, 12))
        assertEquals(at(2026, 12, 9, 7), notifications.shown.single { it.title == "Missed alarm" }.time, "the last one")
        notifications.cancel(ClockModel.missedId(1))

        val model = startAt(at(2026, 12, 11, 7, 1))
        assertEquals(emptyList(), missed(), "it rings, which says enough")
        model.fire()
        assertEquals("Daily", model.ringingLabel())
    }

    @Test
    fun aSnoozeThatEndedWhileThePhoneWasOffIsMissed() {
        val before = model()
        before.refresh()
        before.add(9, 30, label = "Tea")
        before.wakeAt(at(2026, 12, 5, 9, 30))
        before.snooze()
        val model = startAt(at(2026, 12, 5, 10))
        assertEquals(listOf("9:30 · Tea"), missed())
        assertFalse(model.alarms.single().on)
        assertNull(platform.alarmAt)
        assertTrue(notifications.shown.none { it.id == ClockModel.snoozedId(1) })
    }

    @Test
    fun anAlarmOfTheCalendarThatFellIntoTheRestartIsMissed() {
        val before = model()
        before.refresh()
        before.setLinked(listOf(LinkedAlarm("e@1", day(6), 7, 0, "Maths test")))
        // The calendar plans anew after a start, and may come before the clock has looked itself.
        clock.millis = at(2026, 12, 6, 7, 30)
        val model = model()
        model.setLinked(emptyList())
        assertEquals(listOf("7:00 · Maths test"), missed())
        assertTrue(model.alarms.isEmpty())
    }

    @Test
    fun anAlarmSetAfterItsTimeOfDayWasNotMissed() = kpuiTest {
        val model = model()
        model.refresh()
        model.add(8, 58, label = "Set at 9:00")
        model.add(8, 0, Alarm.EVERY_DAY, "Turned on at 9:00")
        model.setOn(model.alarms.first { it.repeats }, false)
        model.setOn(model.alarms.first { it.repeats }, true)
        model.newAlarm()
        model.changeDraft { it.copy(hour = 8, minute = 59) }
        model.saveDraft()
        val again = startAt(at(2026, 12, 5, 9, 1))
        again.fire()
        assertNull(again.ringing)
        startAt(at(2026, 12, 5, 23))
        assertEquals(emptyList(), missed())
        assertTrue(again.alarms.all { it.on })
        assertEquals(at(2026, 12, 6, 8), platform.alarmAt)
    }

    @Test
    fun alarmsOfAVersionThatDidNotLookAreNotMissed() {
        // Set at 22:00 for the next morning by the version before; the update comes a little later.
        settings.setLines("alarms", listOf(Alarm(1, 7, 0, rungAt = at(2026, 12, 1, 7)).line(), Alarm(2, 8, 0).line()))
        val model = startAt(at(2026, 12, 5, 22, 30))
        assertEquals(emptyList(), missed())
        assertTrue(model.alarms.all { it.on })
        assertEquals(at(2026, 12, 6, 7), platform.alarmAt)
    }

    @Test
    fun aStartWithAWrongClockMissesNothing() {
        val before = model()
        before.refresh()
        settings.setLines("alarms", listOf(Alarm(1, 7, 0).line()))
        // An empty battery: the phone counts from 1970 until the network tells it the time.
        startAt(3_600_000L)
        val model = startAt(at(2026, 12, 6, 6, 30))
        assertEquals(emptyList(), missed())
        model.wakeAt(at(2026, 12, 6, 7))
        assertIs<Ringing.AlarmRings>(model.ringing)
    }

    @Test
    fun anotherZoneMakesNoMissedAlarms() {
        val newYork = zoneNamed("America/New_York")
        val before = model()
        before.refresh()
        // 10:00 in Vienna is 4:00 in New York, where 7:00 is still to come on the same day.
        before.moveTo(at(2026, 12, 5, 10))
        before.add(7, 0, label = "Tomorrow")
        val there = SetClockTime(at(2026, 12, 5, 15), newYork) // 9:00 there
        val model = ClockModel(settings, there, platform, notifications).also { it.refresh() }
        assertEquals(emptyList(), missed())
        assertTrue(model.alarms.single().on)
        assertEquals(at(2026, 12, 6, 13), platform.alarmAt, "7:00 in New York")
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

    /** What Java's calendar gave for 0:05 on 28 March 2027 in each zone, far east, far west and where the clocks change that night. */
    @Test
    fun anAlarmOnADateHoldsInEveryZone() {
        val day = dev.kpui.CalendarDate(2027, 3, 28).epochDay
        val inUtc = day * 86_400_000L + 5 * 60_000L
        for ((id, hours) in listOf("Pacific/Kiritimati" to 14, "Pacific/Pago_Pago" to -11, "Europe/Vienna" to 1, "UTC" to 0)) {
            assertEquals(inUtc - hours * 3_600_000L, Alarm.moment(day, 0, 5, zoneNamed(id)), id)
        }
    }

    @Test
    fun alarmsKeepToTheClockWhenItChanges() {
        // 28 March 2027, 1:00 UTC: Vienna's clocks go from 2:00 to 3:00. 31 October 2027, 1:00 UTC: from 3:00 back to 2:00.
        val spring = 1_806_195_600_000
        val autumn = 1_824_944_400_000
        val march = spring / 86_400_000
        // 2:30 is skipped, so the alarm rings when the clock jumps to 3:00.
        assertEquals(spring, Alarm.moment(march, 2, 30, vienna))
        assertEquals(spring - 60_000, Alarm.moment(march, 1, 59, vienna))
        assertEquals(spring, Alarm.moment(march, 3, 0, vienna))
        assertEquals(spring + 30 * 60_000, Alarm.moment(march, 3, 30, vienna))
        // 2:30 comes twice; the second one counts, by winter time, as in Java.
        assertEquals(autumn + 30 * 60_000, Alarm.moment(autumn / 86_400_000, 2, 30, vienna))
        // One set for 2:30 every day rings at the jump on that night, and at 2:30 on the night after.
        val alarm = Alarm(1, 2, 30, days = Alarm.EVERY_DAY)
        assertEquals(spring, alarm.next(spring - 3_600_000, vienna))
        assertEquals(spring + 23 * 3_600_000L + 30 * 60_000, alarm.next(spring, vienna))
        // Lord Howe's clocks go on by half an hour, from 2:00 to 2:30 (4 October 2026; 15:30 UTC on the day before).
        val island = zoneNamed("Australia/Lord_Howe")
        val jump = 1_791_041_400_000
        assertEquals(jump, Alarm.moment(dev.kpui.CalendarDate(2026, 10, 4).epochDay, 2, 15, island))
        assertEquals(jump + 15 * 60_000, Alarm.moment(dev.kpui.CalendarDate(2026, 10, 4).epochDay, 2, 45, island))
        assertEquals(0, Alarm.weekdayOf(dev.kpui.CalendarDate(2026, 12, 21).epochDay))
        assertEquals(3, Alarm.weekdayOf(0))
        assertEquals(2, Alarm.weekdayOf(-1))
    }
}
