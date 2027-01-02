package dev.kpui.examples.apps

import dev.kpui.examples.platform.WallClock
import dev.kpui.examples.platform.systemClock

/**
 * The phone's clock and calendar, which common code has no library for (FEEDBACK.md,
 * "Everyday apps" 9): days in the phone's time zone and their names. Android asks
 * `java.util` and the system's time format. Shared by the phone app and the messages.
 */
interface Dates {
    /** Milliseconds since 1970 (UTC). */
    fun now(): Long

    /** The local day [millis] falls on, counted from 1 January 1970. */
    fun day(millis: Long): Long

    /** [day] written out: "Friday, 4 December", with the year when it is not this year's. */
    fun dayName(day: Long): String

    /** [day]'s weekday, short: "Fri". */
    fun weekday(day: Long): String

    /** [day] short: "4 Dec", with the year when it is not this year's: "4 Dec 2024". */
    fun shortDate(day: Long): String

    /** The local time of [millis]: "19:02", or "7:02 PM" where the phone says so. */
    fun time(millis: Long): String

    /** The month [day] is in, with its year: "December 2026", as a gallery's fast scroller shows it. */
    fun month(day: Long): String = shortDate(day).substringAfter(' ')

    /** When something was, short, for a list: the time today, the date before that. */
    fun timeOrDate(millis: Long): String {
        val day = day(millis)
        return if (day == day(now())) time(millis) else shortDate(day)
    }
}

/**
 * How the user reads the time of day. The program that shows the apps says it when it starts: on
 * Android the phone's switch "Use 24-hour format", elsewhere the system's language. Where nobody
 * says it, as in tests and pictures, a day has 24 hours.
 */
object TimeStyle {
    /** Whether times are written with twelve hours; asked each time, since the user can change it. */
    var twelveHours: () -> Boolean = { false }
}

/** [minuteOfDay] as every app writes a time: "9:05", or "9:05 AM" with [twelveHours]. */
fun clockText(minuteOfDay: Int, twelveHours: Boolean = TimeStyle.twelveHours()): String {
    val hour = minuteOfDay / 60
    val minute = (minuteOfDay % 60).toString().padStart(2, '0')
    return if (twelveHours) "${(hour + 11) % 12 + 1}:$minute ${if (hour < 12) "AM" else "PM"}" else "$hour:$minute"
}

/** A whole [hour] under a chart or a row of hours: "14:00", or "2 PM" with [twelveHours]. */
fun hourText(hour: Int, twelveHours: Boolean = TimeStyle.twelveHours()): String =
    if (twelveHours) "${(hour + 11) % 12 + 1} ${if (hour < 12) "AM" else "PM"}" else "$hour:00"

/** A length of [minutes] in words: "45 min", "2 h", "2 h 5 min". */
fun lengthText(minutes: Long): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

/**
 * [Dates] by [clock], in the apps' own language: for systems without Java's time formats. Android
 * and the JVM's desktop write them in the user's.
 */
open class ClockDates(private val clock: WallClock = systemClock) : Dates {
    override fun now(): Long = clock.now()

    override fun day(millis: Long): Long = (millis + clock.offset(millis)).floorDiv(DAY)

    override fun dayName(day: Long): String {
        val (y, m, d) = civil(day)
        val year = if (y == civil(day(now())).first) "" else " $y"
        return "${weekdays[weekdayOf(day)]}, $d ${months[m - 1]}$year"
    }

    override fun weekday(day: Long): String = weekdays[weekdayOf(day)].take(3)

    override fun shortDate(day: Long): String {
        val (y, m, d) = civil(day)
        val thisYear = civil(day(now())).first
        return "$d ${months[m - 1].take(3)}" + if (y == thisYear) "" else " $y"
    }

    // 1 January 1970 was a Thursday.
    private fun weekdayOf(day: Long): Int = ((day % 7 + 7 + 3) % 7).toInt()

    /** Howard Hinnant's civil_from_days: the year, month and day of a day number. */
    private fun civil(day: Long): Triple<Long, Int, Int> {
        val z = day + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        return Triple(yoe + era * 400 + if (m <= 2) 1 else 0, m, d)
    }

    override fun month(day: Long): String {
        val (y, m, _) = civil(day)
        return "${months[m - 1]} $y"
    }

    override fun time(millis: Long): String {
        return clockText(((millis + clock.offset(millis)).mod(DAY) / 60_000).toInt(), clock.twelveHours)
    }

    private companion object {
        const val DAY = 86_400_000L

        val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val months = listOf(
            "January", "February", "March", "April", "May", "June", "July", "August", "September",
            "October", "November", "December",
        )
    }
}

/** [Dates] in UTC with a 24-hour clock, standing still at [now]: the desktop and the tests. */
class SampleDates(now: Long = DEC_6_2026_NOON) : ClockDates(StillClock(now)) {
    private class StillClock(private val now: Long) : WallClock {
        override fun now(): Long = now
        override fun offset(millis: Long): Long = 0
        override val twelveHours: Boolean get() = false
    }

    companion object {
        const val DAY = 86_400_000L

        /** Sunday, 6 December 2026, 12:00 UTC. */
        const val DEC_6_2026_NOON = 1_796_558_400_000L
    }
}
