package dev.kpui.examples.apps

import dev.kpui.examples.platform.WallClock
import kotlin.test.Test
import kotlin.test.assertEquals

class ClockDatesTest {
    private class Zone(private val hours: Int, override val twelveHours: Boolean = false) : WallClock {
        override fun now(): Long = SampleDates.DEC_6_2026_NOON
        override fun offset(millis: Long): Long = hours * 3_600_000L
    }

    private val noon = SampleDates.DEC_6_2026_NOON
    private val hour = 3_600_000L

    @Test
    fun theDayIsTheOneHere() {
        val here = ClockDates(Zone(1))
        val today = here.day(noon)
        assertEquals("13:00", here.time(noon))
        assertEquals(today, here.day(noon + 11 * hour - 1))
        assertEquals(today + 1, here.day(noon + 11 * hour))
        assertEquals("0:00", here.time(noon + 11 * hour))
        val west = ClockDates(Zone(-13))
        assertEquals(today - 1, west.day(noon))
        assertEquals("23:00", west.time(noon))
        assertEquals("Sat", west.weekday(west.day(noon)))
        // Before 1970, where a remainder is negative.
        assertEquals("22:59", ClockDates(Zone(-1)).time(-60_000))
        assertEquals(-1, ClockDates(Zone(-1)).day(-60_000))
    }

    @Test
    fun datesAreWrittenOut() {
        val here = ClockDates(Zone(1))
        val today = here.day(noon)
        assertEquals("Sunday, 6 December", here.dayName(today))
        assertEquals("Wednesday, 31 December 2025", here.dayName(today - 340))
        assertEquals("31 Dec 2025", here.shortDate(today - 340))
        assertEquals("December 2026", here.month(today))
    }

    @Test
    fun twelveHours() {
        val here = ClockDates(Zone(0, twelveHours = true))
        assertEquals("12:00 PM", here.time(noon))
        assertEquals("7:02 PM", here.time(noon + 7 * hour + 120_000))
        assertEquals("12:30 AM", here.time(noon - 11 * hour - hour / 2))
    }

    @Test
    fun aTimeIsWrittenOneWayInEveryApp() {
        assertEquals("9:00", clockText(9 * 60, twelveHours = false))
        assertEquals("0:05", clockText(5, twelveHours = false))
        assertEquals("9:00 AM", clockText(9 * 60, twelveHours = true))
        assertEquals("12:05 AM", clockText(5, twelveHours = true))
        assertEquals("2 PM", hourText(14, twelveHours = true))
        assertEquals("14:00", hourText(14, twelveHours = false))
        // What the program that shows the apps says holds for all that do not name it.
        TimeStyle.twelveHours = { true }
        try {
            assertEquals("7:42 PM", clockText(19 * 60 + 42))
        } finally {
            TimeStyle.twelveHours = { false }
        }
        assertEquals("19:42", clockText(19 * 60 + 42))
    }

    @Test
    fun aLengthLeavesOutWhatIsNothing() {
        assertEquals("45 min", lengthText(45))
        assertEquals("2 h", lengthText(120))
        assertEquals("2 h 5 min", lengthText(125))
        assertEquals("3:07", formatDuration(187))
        assertEquals("1:05:00", formatDuration(65 * 60))
    }

    @Test
    fun aListSaysTheTimeTodayAndTheDateBefore() {
        val here = ClockDates(Zone(0))
        assertEquals("9:30", here.timeOrDate(noon - 150 * 60_000L))
        assertEquals("5 Dec", here.timeOrDate(noon - 24 * hour))
    }
}
