package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarGrid
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarWords
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.WallTime
import kotlinx.coroutines.runBlocking
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W12 of APPS-ROADMAP.md without its screens: how events repeat, change and ring. */
class CalendarTest {
    private fun day(year: Int, month: Int, day: Int): Long = CalendarDate(year, month, day).epochDay

    private fun Repeat.first(count: Int, start: Long): List<String> =
        occurrences(start).take(count).map { CalendarDate.ofEpochDay(it).toString() }.toList()

    // -----------------------------------------------------------------------------------------
    // Repeats
    // -----------------------------------------------------------------------------------------

    @Test
    fun weeksFallOnTheirDaysAndSkipTheOnesBetween() {
        // Wednesday, 2 December 2026.
        val start = day(2026, 12, 2)
        assertEquals(listOf("2026-12-02", "2026-12-09", "2026-12-16"), Repeat(RepeatUnit.Week).first(3, start))
        assertEquals(
            listOf("2026-12-02", "2026-12-04", "2026-12-14", "2026-12-16", "2026-12-18"),
            Repeat(RepeatUnit.Week, every = 2, days = 0b0010101).first(5, start),
            "the Monday before the start does not count, and the next week is left out",
        )
    }

    @Test
    fun aDayThatAMonthDoesNotHaveIsLeftOut() {
        assertEquals(
            listOf("2026-12-31", "2027-01-31", "2027-03-31", "2027-05-31"),
            Repeat(RepeatUnit.Month).first(4, day(2026, 12, 31)),
        )
        assertEquals(listOf("2024-02-29", "2028-02-29", "2032-02-29"), Repeat(RepeatUnit.Year).first(3, day(2024, 2, 29)))
        assertEquals(listOf("2096-02-29", "2104-02-29"), Repeat(RepeatUnit.Year).first(2, day(2096, 2, 29)), "2100 has none")
    }

    @Test
    fun theSecondTuesdayAndTheLastFriday() {
        assertEquals(listOf("2026-12-08", "2027-01-12", "2027-02-09"), Repeat(RepeatUnit.Month, nth = 2).first(3, day(2026, 12, 8)))
        assertEquals(listOf("2026-12-25", "2027-01-29", "2027-02-26"), Repeat(RepeatUnit.Month, nth = -1).first(3, day(2026, 12, 25)))
    }

    @Test
    fun aRepeatEndsOnADayOrAfterSomeTimes() {
        val start = day(2026, 12, 2)
        assertEquals(3, Repeat(RepeatUnit.Day, count = 3).occurrences(start).count())
        assertEquals(3, Repeat(RepeatUnit.Day, until = start + 2).occurrences(start).count(), "the last day counts")
        assertEquals(0, Repeat(RepeatUnit.Day, until = start - 1).occurrences(start).count())
    }

    @Test
    fun rulesAreWrittenAsICalendarHasThemAndReadBack() {
        val start = day(2026, 12, 8)
        val vienna = TimeZone.getTimeZone("Europe/Vienna")
        val endOfDay = { day: Long -> WallTime.millis((day + 1) * WallTime.DAY, vienna) - 1000L }
        val dayOf = { millis: Long -> WallTime.day(WallTime.of(millis, vienna)) }
        val rules = listOf(
            Repeat(RepeatUnit.Day) to "FREQ=DAILY",
            Repeat(RepeatUnit.Week) to "FREQ=WEEKLY;BYDAY=TU",
            Repeat(RepeatUnit.Week, every = 2, days = 0b0001010, count = 5) to "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU,TH;WKST=MO;COUNT=5",
            Repeat(RepeatUnit.Month, nth = 2) to "FREQ=MONTHLY;BYDAY=2TU",
            Repeat(RepeatUnit.Year, until = day(2030, 6, 1)) to "FREQ=YEARLY;UNTIL=20300601T215959Z",
        )
        for ((repeat, rule) in rules) {
            assertEquals(rule, repeat.rule(start, endOfDay))
            assertEquals(repeat, Repeat.read(rule, start, dayOf), rule)
        }
        assertEquals("FREQ=DAILY;UNTIL=20261224", Repeat(RepeatUnit.Day, until = day(2026, 12, 24)).rule(start, null))
        assertNull(Repeat.read("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", start, dayOf), "the last workday is not simplified")
        assertNull(Repeat.read("FREQ=WEEKLY;BYDAY=MO", start, dayOf), "a start that is not one of its days")
    }

    // -----------------------------------------------------------------------------------------
    // Changing a series
    // -----------------------------------------------------------------------------------------

    private val tuesday = day(2026, 12, 1)
    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute

    private fun training() = MemoryCalendars(
        events = listOf(
            EventDraft("t", "personal", "Training", at(tuesday, 17), at(tuesday, 18), repeat = Repeat(RepeatUnit.Week, days = 0b0001010)),
        ),
    )

    private suspend fun MemoryCalendars.times(): List<String> = events(tuesday, tuesday + 13).map { event ->
        CalendarText.medium(event.firstDay, 2026) + " " + CalendarWords.time(WallTime.ofDay(event.start), true) + " " + event.title
    }

    @Test
    fun oneTimeOfASeriesMovesAlone() = runBlocking {
        val calendars = training()
        val draft = calendars.draft("t", at(tuesday + 2, 17))!!
        val id = calendars.save(draft.copy(title = "Match", start = at(tuesday + 4, 10), end = at(tuesday + 4, 12)), EditScope.One)
        assertTrue(id != "t")
        assertEquals(
            listOf("Tue, 1 Dec 17:00 Training", "Sat, 5 Dec 10:00 Match", "Tue, 8 Dec 17:00 Training", "Thu, 10 Dec 17:00 Training"),
            calendars.times(),
        )
    }

    @Test
    fun theFollowingTimesBecomeASeriesOfTheirOwn() = runBlocking {
        val calendars = training()
        val draft = calendars.draft("t", at(tuesday + 7, 17))!!
        calendars.save(draft.copy(start = at(tuesday + 7, 18), end = at(tuesday + 7, 19)), EditScope.Following)
        assertEquals(
            listOf("Tue, 1 Dec 17:00 Training", "Thu, 3 Dec 17:00 Training", "Tue, 8 Dec 18:00 Training", "Thu, 10 Dec 18:00 Training"),
            calendars.times(),
        )
    }

    @Test
    fun aMovedSeriesTakesItsWeekdaysAlong() = runBlocking {
        val calendars = training()
        val draft = calendars.draft("t", at(tuesday + 7, 17))!!
        calendars.save(draft.copy(start = at(tuesday + 8, 17), end = at(tuesday + 8, 18)), EditScope.All)
        assertEquals(
            listOf("Wed, 2 Dec 17:00 Training", "Fri, 4 Dec 17:00 Training", "Wed, 9 Dec 17:00 Training", "Fri, 11 Dec 17:00 Training"),
            calendars.times(),
        )
    }

    @Test
    fun aSeriesThatRepeatsNoMoreStaysWhereItWasOpened() = runBlocking {
        val calendars = training()
        val draft = calendars.draft("t", at(tuesday + 7, 17))!!
        calendars.save(draft.copy(repeat = null), EditScope.All)
        assertEquals(listOf("Tue, 8 Dec 17:00 Training"), calendars.times())
    }

    @Test
    fun deletingOneTheFollowingOrAll() = runBlocking {
        val one = training()
        assertTrue(one.delete("t", at(tuesday + 2, 17), EditScope.One))
        assertEquals(3, one.times().size)
        val following = training()
        assertTrue(following.delete("t", at(tuesday + 7, 17), EditScope.Following))
        assertEquals(2, following.times().size)
        val all = training()
        assertTrue(all.delete("t", at(tuesday + 7, 17), EditScope.All))
        assertEquals(0, all.times().size)
    }

    // -----------------------------------------------------------------------------------------
    // Time
    // -----------------------------------------------------------------------------------------

    @Test
    fun theWallClockAcrossSummerTime() {
        val vienna = TimeZone.getTimeZone("Europe/Vienna")
        // Summer time began on 28 March 2027 at 2:00 and ends on 31 October at 3:00.
        for (day in listOf(day(2027, 3, 27), day(2027, 3, 28), day(2027, 3, 29), day(2027, 10, 30), day(2027, 10, 31), day(2027, 11, 1))) {
            for (hour in listOf(0, 9, 12, 23)) assertEquals(at(day, hour), WallTime.of(WallTime.millis(at(day, hour), vienna), vienna))
        }
        assertEquals(at(day(2027, 3, 28), 3, 30), WallTime.of(WallTime.millis(at(day(2027, 3, 28), 2, 30), vienna), vienna), "an hour that is skipped")
        val twice = WallTime.millis(at(day(2027, 10, 31), 2, 30), vienna)
        assertEquals(at(day(2027, 10, 31), 2, 30), WallTime.of(twice + 3_600_000L, vienna), "the first of the hour that comes twice")
        for (zone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kolkata", "UTC").map(TimeZone::getTimeZone)) {
            assertEquals(at(tuesday, 0, 5), WallTime.of(WallTime.millis(at(tuesday, 0, 5), zone), zone), zone.id)
        }
    }

    @Test
    fun weeksAreCountedAsIsoDoes() {
        assertEquals(49, CalendarText.week(day(2026, 12, 2)))
        assertEquals(53, CalendarText.week(day(2027, 1, 3)))
        assertEquals(1, CalendarText.week(day(2027, 1, 4)))
        assertEquals(1, CalendarText.week(day(2024, 12, 30)))
    }

    @Test
    fun leadsAreSaidAsAPersonWould() {
        fun words(minutes: Int?, allDay: Boolean = false) = CalendarWords.lead(minutes, allDay, true)
        assertEquals(listOf("Off", "At the time", "15 minutes before", "1 hour before", "2 days before", "1 week before"), listOf(null, 0, 15, 60, 2880, 10080).map { words(it) })
        assertEquals(
            listOf("On the day at 9:00", "The day before at 18:00", "The day before at 9:00", "A week before at 9:00", "On the day at 0:00"),
            listOf(-540, 360, 900, 9540, 0).map { words(it, allDay = true) },
        )
    }

    // -----------------------------------------------------------------------------------------
    // The hours, the clock
    // -----------------------------------------------------------------------------------------

    @Test
    fun eventsAtTheSameTimeStandSideBySide() {
        fun event(id: String, from: Int, to: Int) = CalendarEvent(id, "c", id, tuesday * WallTime.DAY + from, tuesday * WallTime.DAY + to)
        val slots = CalendarGrid.slots(listOf(event("a", 540, 660), event("b", 600, 720), event("c", 660, 700), event("d", 720, 720), event("n", -60, 60), event("l", 1430, 1500)), tuesday)
            .associateBy { it.event.id }
        fun place(id: String) = slots.getValue(id).let { listOf(it.top, it.bottom, it.column, it.columns) }
        assertEquals(listOf(540, 660, 0, 2), place("a"))
        assertEquals(listOf(600, 720, 1, 2), place("b"))
        assertEquals(listOf(660, 700, 0, 2), place("c"), "takes the place a left")
        assertEquals(listOf(720, 750, 0, 1), place("d"), "a reminder has a height, and stands alone")
        assertEquals(listOf(0, 60, 0, 1), place("n"), "from the evening before")
        assertEquals(listOf(1410, 1440, 0, 1), place("l"), "into the night")
    }

    @Test
    fun theNextTimesOfWhatRingsArePlanned() = runBlocking {
        val calendars = training()
        val rings = CalendarRings(SettingsStore.inMemory())
        assertEquals(emptyList(), rings.plan(calendars, at(tuesday, 0)))
        rings.set("t", 30)
        val plan = rings.plan(calendars, at(tuesday, 16, 45))
        assertEquals(
            listOf("Thu, 3 Dec 16:30", "Tue, 8 Dec 16:30", "Thu, 10 Dec 16:30"),
            plan.map { CalendarText.medium(it.date, 2026) + " ${it.hour}:${it.minute}" }, "today's has passed",
        )
        assertEquals("t" to at(tuesday + 2, 17), CalendarRings.event(plan.first().link))
        // An alarm the day before is found although its event is not of today.
        rings.set("t", 1440)
        assertEquals(tuesday + 1, rings.plan(calendars, at(tuesday + 1, 8)).first().date)
        rings.set("t", null)
        assertEquals(emptyList(), rings.plan(calendars, at(tuesday, 0)))
    }
}
