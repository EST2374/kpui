package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The calendar a date picker counts with, and the picker: a month's days in a grid. */
class DatePickerTest {
    // --- CalendarDate --------------------------------------------------------------------------

    @Test
    fun daysCountFromTheFirstOfJanuary1970BothWays() {
        assertEquals(0L, CalendarDate(1970, 1, 1).epochDay)
        assertEquals(CalendarDate(1969, 12, 31), CalendarDate.ofEpochDay(-1))
        assertEquals(20_442L, CalendarDate(2025, 12, 20).epochDay)
        assertEquals(CalendarDate(2000, 2, 29), CalendarDate.ofEpochDay(11_016))
        // Every day of four centuries, through the leap days of 1900 (none) and 2000 (one), and back.
        var date = CalendarDate(1800, 1, 1)
        val end = CalendarDate(2200, 1, 1)
        var day = date.epochDay
        while (date < end) {
            assertEquals(date, CalendarDate.ofEpochDay(day))
            assertEquals(day, date.epochDay)
            date = CalendarDate.ofEpochDay(++day)
        }
    }

    @Test
    fun weekdaysLeapYearsAndMonths() {
        assertEquals(4, CalendarDate(1970, 1, 1).dayOfWeek, "a Thursday")
        assertEquals(7, CalendarDate(2026, 12, 20).dayOfWeek, "a Sunday")
        assertEquals(1, CalendarDate(2027, 1, 4).dayOfWeek, "a Monday")
        assertTrue(CalendarDate.isLeapYear(2000))
        assertFalse(CalendarDate.isLeapYear(1900))
        assertTrue(CalendarDate.isLeapYear(2028))
        assertEquals(29, CalendarDate(2028, 2, 1).lengthOfMonth)
        assertEquals(28, CalendarDate(2027, 2, 1).lengthOfMonth)
        assertEquals(30, CalendarDate(2026, 11, 5).lengthOfMonth)
        assertFailsWith<IllegalArgumentException> { CalendarDate(2027, 2, 29) }
        assertFailsWith<IllegalArgumentException> { CalendarDate(2026, 13, 1) }
    }

    @Test
    fun monthsAddUpAndKeepTheirDayWhereTheyCan() {
        val date = CalendarDate(2026, 1, 31)
        assertEquals(CalendarDate(2026, 2, 28), date.plusMonths(1))
        assertEquals(CalendarDate(2026, 3, 31), date.plusMonths(2))
        assertEquals(CalendarDate(2025, 12, 31), date.plusMonths(-1))
        assertEquals(CalendarDate(2024, 2, 29), CalendarDate(2024, 3, 31).plusMonths(-1))
        assertEquals(CalendarDate(2027, 1, 7), CalendarDate(2026, 12, 31).plusDays(7))
        assertTrue(CalendarDate(2026, 12, 31) < CalendarDate(2027, 1, 1))
        assertEquals("2026-12-20", CalendarDate(2026, 12, 20).toString())
        assertEquals("Sunday, 20 December 2026", DateNames.English.spoken(CalendarDate(2026, 12, 20)))
    }

    // --- The picker ----------------------------------------------------------------------------

    private class Booking(
        val min: CalendarDate? = null,
        val max: CalendarDate? = null,
        val firstDayOfWeek: Int = 1,
        val enabled: Boolean = true,
        val below: (Div.(CalendarDate) -> Unit)? = null,
        val look: Div.() -> Unit = {},
        val parts: Boolean = false,
    ) : View() {
        var part by state(DatePart.Days)
        var day by state(CalendarDate(2026, 12, 20))
        var shown by state(CalendarDate(2026, 12, 20))
        var changes by state(0)

        override fun render(): Element = surface {
            col(); p(16.px)
            datePicker(
                day, shown, onMonthChange = { shown = it }, today = CalendarDate(2026, 12, 18),
                min = min, max = max, firstDayOfWeek = firstDayOfWeek, enabled = enabled, below = below,
                part = part, onPartChange = if (parts) { { part = it } } else null, style = look,
            ) { day = it; changes++ }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Booking): HeadlessWindow {
        val window = HeadlessWindow(400, 520, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        return window
    }

    @Test
    fun aMonthStandsInTheColumnsOfItsWeekdays() {
        val window = open(Booking())
        assertTrue(window.shows("December 2026"))
        val first = window.boundsOf("day-1")
        val eighth = window.boundsOf("day-8")
        val twentieth = window.boundsOf("day-20")
        // 1 December 2026 is a Tuesday: the second column, the 8th below it, the 20th a Sunday.
        assertEquals(first.x, eighth.x)
        assertEquals(first.y + 40f, eighth.y)
        assertEquals(first.x + 5 * 40f, twentieth.x)
        host?.dispose()
        val sunday = open(Booking(firstDayOfWeek = 7))
        // Weeks from Sunday: the 1st moves one column to the right and the 20th starts a row.
        assertEquals(first.x + 40f, sunday.boundsOf("day-1").x)
        assertEquals(first.x - 40f, sunday.boundsOf("day-20").x)
    }

    /** Clicks and lets the part that comes in fade in. */
    private fun HeadlessWindow.tap(key: String) {
        click(key)
        renderFrame()
        advance(200)
    }

    @Test
    fun aDayYearsAwayIsAFewTapsOff() {
        val view = Booking(parts = true)
        val window = open(view)
        window.advance(200)
        window.screenshot(java.io.File("build/date-picker-days.png"))
        window.tap("title")
        assertEquals(DatePart.Months, view.part)
        assertTrue(window.shows("2026"))
        window.screenshot(java.io.File("build/date-picker-months.png"))
        window.tap("title")
        assertTrue(window.shows("2016 – 2027"))
        window.screenshot(java.io.File("build/date-picker-years.png"))
        window.tap("earlier-years")
        window.tap("year-2008")
        assertEquals(DatePart.Months, view.part)
        window.tap("next-year")
        window.tap("month-3")
        assertEquals(DatePart.Days, view.part)
        assertTrue(window.shows("March 2009"))
        assertEquals(0, view.changes, "a month that is shown is not a day that is chosen")
        window.tap("day-14")
        assertEquals(CalendarDate(2009, 3, 14), view.day)
    }

    @Test
    fun monthsAndYearsOutOfReachCannotBeChosen() {
        val view = Booking(parts = true, min = CalendarDate(2026, 11, 30), max = CalendarDate(2027, 2, 1))
        val window = open(view)
        window.tap("title")
        window.tap("month-10")
        assertEquals(DatePart.Months, view.part, "none of October's days can be chosen")
        window.tap("previous-year")
        assertEquals(2026, view.shown.year)
        window.tap("next-year")
        assertEquals(2027, view.shown.year)
        window.tap("next-year")
        assertEquals(2027, view.shown.year)
        window.tap("month-2")
        assertEquals(CalendarDate(2027, 2, 1), view.shown)
        window.tap("title")
        window.tap("title")
        window.tap("year-2025")
        assertEquals(DatePart.Years, view.part)
        window.tap("later-years")
        assertEquals(2027, view.shown.year)
        window.tap("year-2026")
        assertEquals(DatePart.Months, view.part)
        assertEquals(2026, view.shown.year)
    }

    @Test
    fun theArrowsMoveAmongTheMonthsAndEnterChooses() {
        val view = Booking(parts = true)
        val window = open(view)
        window.tap("title")
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Right)
        window.renderFrame()
        assertEquals(CalendarDate(2027, 1, 1), view.shown)
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals(CalendarDate(2027, 4, 1), view.shown)
        assertEquals(DatePart.Months, view.part)
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.advance(200)
        assertTrue(window.shows("April 2027"))
    }

    @Test
    fun withoutPartsTheHeadIsNoButton() {
        val window = open(Booking())
        assertTrue(window.find { it.key == "title" }.isEmpty())
    }

    @Test
    fun whatAnAppKnowsOfADayStandsUnderIt() {
        val asked = HashSet<CalendarDate>()
        val view = Booking(
            max = CalendarDate(2026, 12, 28),
            below = { date ->
                asked += date
                h(12.px); center()
                if (date.day == 24 || date.day == 30) div { id("mark-${date.day}"); onHover { }; size(5.px); roundedFull(); bg(theme.palette.accent) }
            },
            look = { wFull() },
        )
        val window = open(view)
        assertEquals((1..31).map { CalendarDate(2026, 12, it) }.toSet(), asked)
        val day = window.boundsOf("day-24")
        val mark = window.boundsOf("mark-24")
        assertEquals(day.center.x, mark.center.x, 0.6f)
        assertEquals(day.bottom + 6f, mark.center.y, 0.6f)
        // Every week is as much higher, and the columns share the width of the box.
        assertEquals(window.boundsOf("day-1").y + 52f, window.boundsOf("day-8").y)
        assertEquals(368f / 7f, window.boundsOf("day-23").x - window.boundsOf("day-22").x, 1.01f)
        window.screenshot(java.io.File("build/date-picker-below.png"))
        // Under the number is the day as well, unless it cannot be chosen.
        window.click(mark.center.x - 12f, mark.center.y)
        window.renderFrame()
        assertEquals(CalendarDate(2026, 12, 24), view.day)
        val far = window.boundsOf("mark-30")
        window.click(far.center.x - 12f, far.center.y)
        window.renderFrame()
        assertEquals(CalendarDate(2026, 12, 24), view.day)
    }

    @Test
    fun aTapChoosesADayAndTheButtonsTurnTheMonth() {
        val view = Booking()
        val window = open(view)
        window.clickText("24")
        window.renderFrame()
        assertEquals(CalendarDate(2026, 12, 24), view.day)
        window.click("next-month")
        window.renderFrame()
        assertTrue(window.shows("January 2027"))
        assertEquals(CalendarDate(2026, 12, 24), view.day, "turning the month chooses nothing")
        window.clickText("6")
        window.renderFrame()
        assertEquals(CalendarDate(2027, 1, 6), view.day)
        window.click("previous-month")
        window.renderFrame()
        window.click("previous-month")
        window.renderFrame()
        assertTrue(window.shows("November 2026"))
        assertEquals(2, view.changes)
    }

    @Test
    fun theKeyboardMovesTheDayAndTheMonthFollows() {
        val view = Booking()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        fun key(name: String) {
            window.window.keyDown(name)
            window.renderFrame()
        }
        key(Keys.Right)
        assertEquals(CalendarDate(2026, 12, 21), view.day)
        key(Keys.Down)
        key(Keys.Down)
        assertEquals(CalendarDate(2027, 1, 4), view.day)
        assertTrue(window.shows("January 2027"), "the month follows the day")
        key(Keys.PageUp)
        assertEquals(CalendarDate(2026, 12, 4), view.day)
        key(Keys.End)
        assertEquals(CalendarDate(2026, 12, 31), view.day)
        key(Keys.Home)
        assertEquals(CalendarDate(2026, 12, 1), view.day)
        assertTrue(window.shows("December 2026"))
    }

    @Test
    fun daysOutsideTheLimitsCannotBeChosen() {
        val view = Booking(min = CalendarDate(2026, 12, 10), max = CalendarDate(2026, 12, 28))
        val window = open(view)
        window.clickText("5")
        window.renderFrame()
        window.clickText("30")
        window.renderFrame()
        assertEquals(CalendarDate(2026, 12, 20), view.day)
        assertEquals(0, view.changes)
        // Neither the month before nor the one after has a day that can be chosen.
        window.click("next-month")
        window.renderFrame()
        assertTrue(window.shows("December 2026"))
        // The keyboard stops at the limit.
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.PageDown)
        window.renderFrame()
        assertEquals(CalendarDate(2026, 12, 28), view.day)
    }

    @Test
    fun aScreenReaderFindsEveryDayByItsDate() {
        val window = open(Booking())
        val days = window.window.semantics().nodes.filter { it.role == Role.Button && it.label.endsWith("2026") }
        assertEquals(31, days.size)
        val chosen = days.single { it.selected == true }
        assertEquals("Sunday, 20 December 2026", chosen.label)
    }

    @Test
    fun aDisabledPickerTakesNoInput() {
        val view = Booking(enabled = false)
        val window = open(view)
        window.clickText("24")
        window.renderFrame()
        assertEquals(0, view.changes)
    }
}
