package dev.kpui.examples.apps.contacts

import dev.kpui.CalendarDate
import dev.kpui.DateNames

/**
 * Birthdays as the contacts keep them, on Android and in a vCard read by this app: `yyyy-MM-dd`,
 * or `--MM-dd` where nobody told the year; an empty string for none.
 */
object Birthdays {
    private val form = Regex("""(\d{4}|-)-(\d{2})-(\d{2})""")

    /** The day, month and year of [birthday] as numbers to type, the year empty where it is not known; `null` for none. */
    fun parts(birthday: String): Triple<String, String, String>? {
        val (year, month, day) = form.matchEntire(birthday)?.destructured ?: return null
        return Triple(day.trimStart('0'), month.trimStart('0'), if (year == "-") "" else year)
    }

    /** The birthday typed as [day], [month] and [year], which may be left out; `null` when there is no such day. */
    fun of(day: String, month: String, year: String): String? {
        val d = day.trim().toIntOrNull() ?: return null
        val m = month.trim().toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val typed = year.trim()
        // Two digits could be either century.
        val y = if (typed.isEmpty()) null else typed.toIntOrNull()?.takeIf { it in 1800..2199 } ?: return null
        // Without a year 29 February may be meant.
        if (d !in 1..CalendarDate.lengthOfMonth(y ?: 2000, m)) return null
        return (y?.toString() ?: "-") + "-" + m.toString().padStart(2, '0') + "-" + d.toString().padStart(2, '0')
    }

    /** [birthday] for reading: "1 May 1990", or "1 May"; as it is where it says no day. */
    fun words(birthday: String): String {
        val (day, month, year) = parts(birthday) ?: return birthday
        val name = month.toIntOrNull()?.let { DateNames.English.months.getOrNull(it - 1) } ?: return birthday
        return "$day $name $year".trim()
    }
}
