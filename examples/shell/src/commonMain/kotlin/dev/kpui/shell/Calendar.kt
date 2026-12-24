package dev.kpui.shell

/** A moment as the wall clock shows it. [weekday] is 0 for Monday to 6 for Sunday, [month] 1 to 12. */
data class ClockTime(val year: Int, val month: Int, val day: Int, val weekday: Int, val hour: Int, val minute: Int) {
    val time: String get() = "${two(hour)}:${two(minute)}"
}

private fun two(value: Int) = value.toString().padStart(2, '0')

var WEEKDAYS: List<String> = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
var MONTHS: List<String> = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

fun daysIn(year: Int, month: Int): Int = when (month) {
    2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/**
 * One time something in the user's calendars takes place. [start] and [end] are the wall clock's
 * minutes since 1970, [end] the first one after it; what is [allDay] goes from midnight to midnight.
 * [color] is `0xRRGGBB`. A [task] is due at its start. [link] is what the calendar app knows it by,
 * null where it can only open itself.
 */
data class CalendarEntry(
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val place: String = "",
    val color: Int = 0x3367D6,
    val task: Boolean = false,
    val done: Boolean = false,
    val link: String? = null,
) {
    val firstDay: Long get() = start.floorDiv(1440L)
    /** The last day it touches; what ends at midnight does not touch the day that begins. */
    val lastDay: Long get() = if (end > start) (end - 1).floorDiv(1440L) else firstDay

    /** What a list for [day] says about when it is: its hours, and of what began before or goes on after only the end that is on it. */
    fun hours(day: Long): String {
        fun clock(minute: Long) = minute.mod(1440L).toInt().let { "${two(it / 60)}:${two(it % 60)}" }
        return when {
            allDay || firstDay < day && lastDay > day -> "All day"
            end <= start -> clock(start)
            firstDay < day -> "until ${clock(end)}"
            lastDay > day -> "from ${clock(start)}"
            else -> "${clock(start)} – ${clock(end)}"
        }
    }
}

/** Days since 1970-01-01 (Howard Hinnant's `days_from_civil`). */
internal fun epochDay(year: Int, month: Int, day: Int): Int {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(400)
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    return era * 146097 + yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear - 719468
}

/** 0 for Monday to 6 for Sunday. 1970 began on a Thursday. */
fun weekdayOf(year: Int, month: Int, day: Int): Int = (epochDay(year, month, day) + 3).mod(7)

/** The ISO 8601 week a day is in: week 1 is the one with the year's first Thursday. */
fun isoWeek(year: Int, month: Int, day: Int): Int {
    val thursday = epochDay(year, month, day) - weekdayOf(year, month, day) + 3
    val ofYear = when {
        thursday < epochDay(year, 1, 1) -> year - 1
        thursday >= epochDay(year + 1, 1, 1) -> year + 1
        else -> year
    }
    return (thursday - epochDay(ofYear, 1, 1)) / 7 + 1
}
