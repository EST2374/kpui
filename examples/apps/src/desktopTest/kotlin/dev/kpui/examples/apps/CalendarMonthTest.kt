package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarGrid
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The month on the whole page of a phone, and its events as bars. */
class CalendarMonthTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Wednesday, 2 December 2026, 9:41 UTC.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val time = SetClockTime((today * WallTime.DAY + 9 * 60 + 41) * 60_000L, TimeZone.getTimeZone("UTC"))
    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
        override suspend fun openSettings() {}
    }
    private val settings = SettingsStore.inMemory()
    private val model = CalendarModel(MemoryCalendars.sample(today), asker, time, settings, RecordedCalendarPlatform())

    @BeforeTest
    fun watchReads() { Kpui.staleReadCheck = { staleReads.add(it) } }

    @AfterTest
    fun close() {
        host?.dispose()
        model.release()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun window(width: Int = 390, height: Int = 800): HeadlessWindow = HeadlessWindow(width, height, clock = VirtualClock()) { CalendarView(model) }.also {
        host = it
        it.advance(0)
        model.resume()
        it.advance(0)
    }

    // A frame first, from which what comes in and goes out sets off.
    private fun HeadlessWindow.pass() { renderFrame(); advance(200); renderFrame(); advance(200); renderFrame() }
    private fun titles(window: HeadlessWindow, title: String) = window.find { it.text == title }.size
    private fun height(window: HeadlessWindow) = window.boundsOf("month").height

    private fun event(id: String, from: Int, to: Int = from, at: Int? = null) = CalendarEvent(
        id, "c", id, from * WallTime.DAY + (at ?: 0) * 60, if (at == null) (to + 1) * WallTime.DAY else to * WallTime.DAY + (at + 1) * 60, allDay = at == null,
    )

    // "a 0-2 @0": the event a from the first to the third day in the first line, "<" and ">" where it goes on.
    private fun week(lines: Int, vararg events: CalendarEvent): List<String> {
        val byDay = { day: Long -> events.filter { day in it.firstDay..it.lastDay }.sortedWith(compareBy({ !it.allDay }, { it.start })) }
        val week = CalendarGrid.week(7, lines, byDay)
        return week.bars.map { (if (it.begins) "" else "<") + it.event.id + " ${it.from}-${it.to}" + (if (it.ends) "" else ">") + " @${it.lane}" }.sorted() +
            week.more.withIndex().filter { it.value > 0 }.map { "+${it.value} on ${it.index}" }
    }

    @Test
    fun whatLastsForDaysIsOneBar() {
        assertEquals(listOf("a 0-2 @0", "b 1-1 @1", "c 3-3 @0"), week(4, event("a", 7, 9), event("b", 8, at = 9), event("c", 10, at = 9)))
        // From the week before and into the next.
        assertEquals(listOf("<a 0-1 @1", "<c 0-6> @0", "b 5-6> @1"), week(4, event("a", 5, 8), event("b", 12, 20), event("c", 0, 30)).sorted())
        // Whole days before what has a time, and the earlier hour first.
        assertEquals(listOf("day 0-0 @0", "late 0-0 @2", "soon 0-0 @1"), week(4, event("late", 7, at = 18), event("soon", 7, at = 8), event("day", 7)))
    }

    @Test
    fun whatDoesNotFitIsCounted() {
        val busy = Array(5) { event("e$it", 9, at = 8 + it) }
        assertEquals(listOf("e0 2-2 @0", "e1 2-2 @1", "+3 on 2"), week(3, *busy))
        assertEquals(5, week(5, *busy).size)
        // A bar does not cover the number of one of its days: there it is counted too, on all of them.
        assertEquals(listOf("long 1-3 @0", "+3 on 2"), week(2, event("long", 8, 10), event("x", 9, at = 8), event("y", 9, at = 9), event("z", 9, at = 10)))
        assertEquals(listOf("a 0-6 @0", "+2 on 0", "+1 on 1", "+1 on 2"), week(2, event("a", 7, 13), event("b", 7, 9), event("c", 7, at = 9)))
    }

    @Test
    fun aDragMakesTheMonthLargeAndBack() {
        val window = window()
        val small = height(window)
        assertEquals(1, titles(window, "Databases"), "in the day's list only")
        // Down from the month's own days, which also turn to the side.
        window.drag("day-${today + 7}", 0f, 260f, millis = 600, holdMillis = 200)
        assertTrue(model.monthLarge)
        // It glides there, and is not there at once.
        window.renderFrame()
        val left = height(window)
        window.pass()
        val large = height(window)
        assertTrue(left in small + 200f..large - 1f, "$small, $left, $large")
        val tabs = window.boundsOf("tab-month")
        val handle = window.boundsOf("month-handle")
        assertTrue(handle.bottom <= tabs.y + 0.5f && handle.bottom > tabs.y - 12f, "$handle above $tabs")
        assertTrue(titles(window, "Databases") > 1)
        assertTrue(window.find { it.key == "chosen-day" }.isEmpty())
        assertEquals(today, model.day, "a drag chooses no day")
        // Kept for the next start.
        assertTrue(CalendarModel(MemoryCalendars.sample(today), asker, time, settings, RecordedCalendarPlatform()).monthLarge)
        window.drag("day-${today + 14}", 0f, -300f, millis = 600, holdMillis = 200)
        window.pass()
        assertFalse(model.monthLarge)
        assertEquals(small, height(window), 0.5f)
        // A little is not enough, and to the side it is still the next month.
        window.drag("day-${today + 7}", 0f, 40f, millis = 600, holdMillis = 200)
        window.pass()
        assertFalse(model.monthLarge)
        window.swipe("day-${today + 7}", -260f, 0f)
        window.advance(1000)
        window.pass()
        assertEquals(CalendarDate(2027, 1, 1).epochDay, model.day)
    }

    @Test
    fun theLargeMonthTurnsToTheNext() {
        val window = window()
        window.click("month-handle")
        window.pass()
        for (month in 1..2) {
            window.drag("day-${model.day + 7}", -260f, 4f, millis = if (month == 1) 1500 else 300, holdMillis = if (month == 1) 300 else 0)
            window.advance(1000)
            window.pass()
            assertEquals(CalendarDate(2027, month, 1).epochDay, model.day)
            assertTrue(model.monthLarge)
        }
    }

    @Test
    fun aSwipeThroughTheWeeksMakesNoEvent() {
        val window = window()
        window.click("tab-week")
        window.pass()
        // The free hour it began on comes along, and is under the finger when it lifts.
        for (week in 1..2) {
            window.drag("hours-${model.day}", if (week == 1) -230f else 230f, 4f, millis = 600, holdMillis = 300)
            window.advance(1000)
            window.pass()
            assertEquals(if (week == 1) today + 7 else today, model.day)
            assertFalse(model.nav.canPop, "no editor opened")
        }
    }

    @Test
    fun aTapOnADayShowsWhatIsOnIt() {
        val window = window()
        window.click("month-handle")
        window.pass()
        assertTrue(model.monthLarge)
        window.click("day-${today + 1}")
        window.pass()
        assertFalse(model.monthLarge)
        assertEquals(today + 1, model.day)
        assertTrue(window.shows("Tomorrow · Thursday, 3 December"))
    }

    @Test
    fun theDaysListPullsTheMonthOnlyFromItsTop() {
        val window = window()
        window.drag("chosen-day", 0f, -120f, millis = 600, holdMillis = 200)
        window.pass()
        assertFalse(model.monthLarge)
        window.drag("chosen-day", 0f, 60f, millis = 600, holdMillis = 200)
        window.pass()
        assertFalse(model.monthLarge, "the list scrolls back first")
        window.drag("chosen-day", 0f, 100f, millis = 600, holdMillis = 200)
        window.pass()
        window.drag("chosen-day", 0f, 250f, millis = 600, holdMillis = 200)
        window.pass()
        assertTrue(model.monthLarge)
    }

    @Test
    fun aMonthWithNoRoomForTitlesKeepsItsDots() {
        val window = window(800, 330)
        assertEquals(1, titles(window, "Databases"), "beside the month only")
    }

    @Test
    fun besideTheDayTheTitlesTakeNoClicks() {
        val window = window(1100)
        assertTrue(window.shows("Databases"))
        // On the first line of titles below the date.
        val cell = window.boundsOf("day-${today + 1}")
        window.click(cell.x + 20f, cell.y + 45f)
        assertEquals(today + 1, model.day)
    }
}
