package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.DateNames

/** Days as the calendar writes them, in English as the rest of the apps. */
object CalendarText {
    private val names = DateNames.English

    fun weekday(date: CalendarDate): String = names.weekdays[date.dayOfWeek - 1]
    fun month(date: CalendarDate): String = names.months[date.month - 1]

    /** "4 Dec", with the year unless it is [thisYear]. */
    fun short(day: Long, thisYear: Int?): String = CalendarDate.ofEpochDay(day).let { date ->
        "${date.day} ${month(date).take(3)}" + if (date.year == thisYear) "" else " ${date.year}"
    }

    /** "Friday, 4 December", with the year unless it is [thisYear]. */
    fun long(day: Long, thisYear: Int?): String = CalendarDate.ofEpochDay(day).let { date ->
        "${weekday(date)}, ${date.day} ${month(date)}" + if (date.year == thisYear) "" else " ${date.year}"
    }

    /** "Fri, 4 Dec", with the year unless it is [thisYear]. */
    fun medium(day: Long, thisYear: Int?): String =
        weekday(CalendarDate.ofEpochDay(day)).take(3) + ", " + short(day, thisYear)

    /** The year [day] is in. */
    fun year(day: Long): Int = CalendarDate.ofEpochDay(day).year

    /** The number of the week [day] is in, as ISO 8601 counts them: week 1 has the year's first Thursday. */
    fun week(day: Long): Int {
        val thursday = day - (CalendarDate.ofEpochDay(day).dayOfWeek - 4)
        return ((thursday - CalendarDate(CalendarDate.ofEpochDay(thursday).year, 1, 1).epochDay) / 7 + 1).toInt()
    }

    /**
     * The number beside a row of seven days that begins on [first], whatever weekday that is: the
     * week its Thursday is in. A row from Sunday on has six of its days in the week after that Sunday's.
     */
    fun weekOfRow(first: Long): Int = week(first + (4 - CalendarDate.ofEpochDay(first).dayOfWeek).mod(7))
}
