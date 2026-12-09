package dev.kpui.examples.apps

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
}

/** [Dates] in UTC with a 24-hour clock, standing still at [now]: the desktop and the tests. */
class SampleDates(private val now: Long = DEC_6_2026_NOON) : Dates {
    override fun now(): Long = now

    override fun day(millis: Long): Long = floorDiv(millis, DAY)

    override fun dayName(day: Long): String {
        val (y, m, d) = civil(day)
        val year = if (y == civil(day(now)).first) "" else " $y"
        return "${weekdays[weekdayOf(day)]}, $d ${months[m - 1]}$year"
    }

    override fun weekday(day: Long): String = weekdays[weekdayOf(day)].take(3)

    override fun shortDate(day: Long): String {
        val (y, m, d) = civil(day)
        val thisYear = civil(day(now)).first
        return "$d ${months[m - 1].take(3)}" + if (y == thisYear) "" else " $y"
    }

    // 1 January 1970 was a Thursday.
    private fun weekdayOf(day: Long): Int = ((day % 7 + 7 + 3) % 7).toInt()

    /** Howard Hinnant's civil_from_days: the year, month and day of a day number. */
    private fun civil(day: Long): Triple<Long, Int, Int> {
        val z = day + 719_468
        val era = floorDiv(z, 146_097)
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
        val minutes = floorDiv(millis, 60_000) % (24 * 60)
        val h = minutes / 60
        val m = minutes % 60
        return "$h:${if (m < 10) "0" else ""}$m"
    }

    companion object {
        const val DAY = 86_400_000L

        /** Sunday, 6 December 2026, 12:00 UTC. */
        const val DEC_6_2026_NOON = 1_796_558_400_000L

        private val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        private val months = listOf(
            "January", "February", "March", "April", "May", "June", "July", "August", "September",
            "October", "November", "December",
        )

        private fun floorDiv(a: Long, b: Long): Long = (a / b) - if ((a % b != 0L) && ((a < 0) != (b < 0))) 1 else 0
    }
}
