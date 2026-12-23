package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate

/**
 * A whole recurrence rule of iCalendar (`RRULE`, RFC 5545, 3.3.10), for telling when a series
 * takes place: a [Repeat] is the part of it that the editor can write, but events come from
 * other programs too ("the last workday of the month"). It counts in local time, in seconds
 * since 1970, as the rule does; which moment that is, is for the event's zone to say.
 */
internal class RecurrenceRule private constructor(
    private val unit: Frequency,
    private val interval: Long,
    /** How many times there are, the first included; `null` for no such limit. */
    val count: Int?,
    /** The last time, as the rule writes it; `null` for no such limit. */
    val until: String?,
    private val parts: Map<String, List<Int>>,
    private val weekdays: List<Weekday>,
    private val weekStart: Int,
) {
    private enum class Frequency { SECONDLY, MINUTELY, HOURLY, DAILY, WEEKLY, MONTHLY, YEARLY }

    // `MO`, or `-1FR`: the last Friday of the month or the year.
    private class Weekday(val position: Int?, val day: Int)

    /** What a period of the rule is: its first day, how many days it has, and the second it begins at. */
    private class Period(val first: Long, val days: Int, val second: Int)

    /**
     * The times of a series that begins at [start], in order. Those before [near] may be left
     * out, except for a rule with a [count], which has to count them. A `null` at the end says
     * that the search was given up: a rule may ask for the 30th of February for ever.
     */
    fun from(start: Long, near: Long, allDay: Boolean): Sequence<Long?> = sequence {
        val days = Days(CalendarDate.ofEpochDay(start.floorDiv(DAY)))
        val skipped = if (count == null && near > start) maxOf(0L, between(start, near) / interval - 1) else 0L
        // The start is always the first one, also where the rule would not have it.
        if (skipped == 0L) yield(start)
        var steps = 0
        var left = (count ?: Int.MAX_VALUE) - 1
        for (n in 0L until MAX_PERIODS) {
            if (left <= 0) return@sequence
            if (steps > MAX_STEPS) break
            val period = period(start, (skipped + n) * interval) ?: return@sequence
            steps++
            for (time in chosen(times(period, start, days, allDay)) ?: break) {
                if (++steps > MAX_STEPS) break
                if (time <= start) continue
                if (left-- <= 0) return@sequence
                yield(time)
            }
        }
        yield(null)
    }

    // How many whole units lie between two times, or fewer.
    private fun between(from: Long, to: Long): Long = when (unit) {
        Frequency.YEARLY -> (to - from) / (366 * DAY)
        Frequency.MONTHLY -> (to - from) / (31 * DAY)
        else -> (to - from) / length
    }

    private val length: Long
        get() = when (unit) {
            Frequency.SECONDLY -> 1L
            Frequency.MINUTELY -> 60L
            Frequency.HOURLY -> 3600L
            Frequency.DAILY -> DAY
            else -> 7 * DAY
        }

    // The year, month, week... that is [steps] after the one [start] is in; null past the last year there is.
    private fun period(start: Long, steps: Long): Period? {
        val date = CalendarDate.ofEpochDay(start.floorDiv(DAY))
        return when (unit) {
            Frequency.YEARLY -> {
                val year = date.year + steps
                if (year > MAX_YEAR) null else CalendarDate(year.toInt(), 1, 1).epochDay.let { Period(it, daysOf(year.toInt()), 0) }
            }
            Frequency.MONTHLY -> {
                val months = date.year * 12L + date.month - 1 + steps
                if (months / 12 > MAX_YEAR) null else CalendarDate((months / 12).toInt(), (months % 12).toInt() + 1, 1).let { Period(it.epochDay, it.lengthOfMonth, 0) }
            }
            Frequency.WEEKLY -> Period(date.epochDay - (date.dayOfWeek - weekStart).mod(7) + 7 * steps, 7, 0).takeIf { it.first < LAST_DAY }
            else -> {
                val at = start - start.mod(length) + steps * length
                Period(at.floorDiv(DAY), 1, at.mod(DAY).toInt()).takeIf { it.first < LAST_DAY }
            }
        }
    }

    private fun times(period: Period, start: Long, days: Days, allDay: Boolean): Sequence<Long> {
        val dates = (0 until period.days).map { period.first + it }.filter { days.match(CalendarDate.ofEpochDay(it)) }
        if (dates.isEmpty()) return emptySequence()
        if (allDay) return dates.asSequence().map { it * DAY }
        val begin = start.mod(DAY).toInt()
        val hours = clock("BYHOUR", Frequency.HOURLY, period.second / 3600, begin / 3600)
        val minutes = clock("BYMINUTE", Frequency.MINUTELY, period.second / 60 % 60, begin / 60 % 60)
        // A leap second (60) is no time a clock here shows.
        val seconds = clock("BYSECOND", Frequency.SECONDLY, period.second % 60, begin % 60).filter { it < 60 }
        return dates.asSequence().flatMap { day ->
            hours.asSequence().flatMap { hour -> minutes.asSequence().flatMap { minute -> seconds.asSequence().map { day * DAY + hour * 3600L + minute * 60L + it } } }
        }
    }

    // The hours (minutes, seconds) of a period: the one it is, if the rule steps by them, or those the rule names.
    private fun clock(part: String, step: Frequency, period: Int, start: Int): List<Int> {
        val named = parts[part]
        if (unit <= step) return if (named == null || period in named) listOf(period) else emptyList()
        return named?.distinct()?.sorted() ?: listOf(start)
    }

    // Of the times of one period, those that `BYSETPOS` picks; null if there are too many to pick from.
    private fun chosen(period: Sequence<Long>): Sequence<Long>? {
        val positions = parts["BYSETPOS"] ?: return period
        val all = period.take(MAX_SET + 1).toList()
        if (all.size > MAX_SET) return null
        return positions.mapNotNull { all.getOrNull(if (it > 0) it - 1 else all.size + it) }.distinct().sorted().asSequence()
    }

    // Which days the rule is about, with what it leaves to the day the series starts on.
    private inner class Days(start: CalendarDate) {
        private val open = weekdays.isEmpty() && listOf("BYWEEKNO", "BYYEARDAY", "BYMONTHDAY").none { it in parts }
        private val months = parts["BYMONTH"] ?: listOf(start.month).takeIf { open && unit == Frequency.YEARLY }
        private val monthDays = parts["BYMONTHDAY"] ?: listOf(start.day).takeIf { open && (unit == Frequency.YEARLY || unit == Frequency.MONTHLY) }
        private val yearDays = parts["BYYEARDAY"]
        private val weekNumbers = parts["BYWEEKNO"]
        private val days = weekdays.ifEmpty { if (open && unit == Frequency.WEEKLY) listOf(Weekday(null, start.dayOfWeek)) else emptyList() }

        fun match(date: CalendarDate): Boolean {
            if (months != null && date.month !in months) return false
            if (monthDays != null && !either(date.day, date.lengthOfMonth, monthDays)) return false
            if (days.isNotEmpty() && days.none { matches(it, date) }) return false
            if (yearDays == null && weekNumbers == null) return true
            if (yearDays != null && !either(dayOfYear(date), daysOf(date.year), yearDays)) return false
            if (weekNumbers == null) return true
            // The week belongs to the year that has its fourth day.
            val fourth = CalendarDate.ofEpochDay(date.epochDay - (date.dayOfWeek - weekStart).mod(7) + 3)
            val last = CalendarDate(fourth.year, 12, 28).let { CalendarDate.ofEpochDay(it.epochDay - (it.dayOfWeek - weekStart).mod(7) + 3) }
            return either((dayOfYear(fourth) - 1) / 7 + 1, (dayOfYear(last) - 1) / 7 + 1, weekNumbers)
        }

        private fun matches(weekday: Weekday, date: CalendarDate): Boolean {
            if (weekday.day != date.dayOfWeek) return false
            if (weekday.position == null) return true
            return when {
                unit == Frequency.MONTHLY || (unit == Frequency.YEARLY && "BYMONTH" in parts) -> nth(date.day, date.lengthOfMonth, weekday.position)
                unit == Frequency.YEARLY -> nth(dayOfYear(date), daysOf(date.year), weekday.position)
                else -> true
            }
        }

        // Whether [day] of [length] days is the [position]th of its weekday, from the end if negative.
        private fun nth(day: Int, length: Int, position: Int) =
            if (position > 0) (day - 1) / 7 + 1 == position else (length - day) / 7 + 1 == -position

        // Whether [wanted] names [number], counted from the start or, negative, from the end of [length].
        private fun either(number: Int, length: Int, wanted: List<Int>) = number in wanted || number - length - 1 in wanted
    }

    companion object {
        private const val DAY = 86_400L

        // After so many years, months... without an end the search is given up, and after so many
        // steps: a rule may ask for every second of every year.
        private const val MAX_PERIODS = 50_000L
        private const val MAX_STEPS = 50_000

        // The most times of one period that `BYSETPOS` picks from.
        private const val MAX_SET = 10_000
        private const val MAX_YEAR = 9999
        private val LAST_DAY = CalendarDate(MAX_YEAR, 12, 24).epochDay

        private val WEEKDAY = Regex("([+-]?[0-9]{1,2})?([A-Z]{2})")
        private val RANGES = mapOf(
            "BYSECOND" to 0..60, "BYMINUTE" to 0..59, "BYHOUR" to 0..23, "BYMONTH" to 1..12,
            "BYMONTHDAY" to -31..31, "BYYEARDAY" to -366..366, "BYWEEKNO" to -53..53, "BYSETPOS" to -366..366,
        )

        private fun dayOfYear(date: CalendarDate): Int = (date.epochDay - CalendarDate(date.year, 1, 1).epochDay).toInt() + 1
        private fun daysOf(year: Int): Int = (CalendarDate(year + 1, 1, 1).epochDay - CalendarDate(year, 1, 1).epochDay).toInt()

        /** Reads the value of an `RRULE`, or answers `null` when it is none. */
        fun parse(text: String): RecurrenceRule? {
            val fields = text.trim().uppercase().split(';').filter { it.isNotEmpty() }.associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }
            val parts = HashMap<String, List<Int>>()
            for ((name, range) in RANGES) {
                val numbers = (fields[name] ?: continue).split(',').map { it.toIntOrNull()?.takeIf { number -> number in range } ?: return null }
                // Zero is a second, a minute and an hour, but no day, week or position.
                if (range.first < 0 && 0 in numbers) return null
                parts[name] = numbers
            }
            val weekdays = fields["BYDAY"]?.split(',')?.map {
                val match = WEEKDAY.matchEntire(it.trim()) ?: return null
                val position = match.groupValues[1].takeIf { number -> number.isNotEmpty() }?.toInt()
                if (position == 0) return null
                Weekday(position, Repeat.DAYS.indexOf(match.groupValues[2]).takeIf { day -> day >= 0 }?.plus(1) ?: return null)
            }
            fun number(name: String): Int? = fields[name]?.toIntOrNull()?.takeIf { it > 0 }
            if ("INTERVAL" in fields && number("INTERVAL") == null || "COUNT" in fields && number("COUNT") == null) return null
            return RecurrenceRule(
                unit = Frequency.entries.firstOrNull { it.name == fields["FREQ"] } ?: return null,
                interval = (number("INTERVAL") ?: 1).toLong(),
                count = number("COUNT"),
                until = fields["UNTIL"],
                parts = parts,
                weekdays = weekdays.orEmpty(),
                weekStart = fields["WKST"]?.let { Repeat.DAYS.indexOf(it).takeIf { day -> day >= 0 }?.plus(1) ?: return null } ?: 1,
            )
        }
    }
}
