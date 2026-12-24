package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.clock.WEEKDAY_SHORT
import dev.kpui.examples.apps.clock.two

/** What a [Repeat] counts in. */
enum class RepeatUnit(internal val wire: String, val one: String, val many: String) {
    Day("DAILY", "day", "days"),
    Week("WEEKLY", "week", "weeks"),
    Month("MONTHLY", "month", "months"),
    Year("YEARLY", "year", "years"),
}

/**
 * How an event comes again: every [every] days, weeks, months or years, for good, until a day
 * or a number of times. It is the part of iCalendar's recurrence rules (RFC 5545, `RRULE`) that
 * a person sets in an editor, and [read] says `null` for a rule that asks for more ("the last
 * workday of the quarter"), so that an editor leaves such a rule alone instead of simplifying it.
 *
 * @property days for weeks: the weekdays it falls on, a bit per day from Monday, as the clock's
 *   alarms count them; none means the weekday it started on.
 * @property nth for months: the first to fourth (1 to 4) or the last (-1) of the weekday it
 *   started on, instead of the day of the month (0).
 * @property until the last day it may fall on, as an epoch day, or `null`.
 * @property count how often it comes in all, or `null`; never together with [until].
 */
data class Repeat(
    val unit: RepeatUnit,
    val every: Int = 1,
    val days: Int = 0,
    val nth: Int = 0,
    val until: Long? = null,
    val count: Int? = null,
) {
    init {
        require(every >= 1) { "A repeat goes forward: every $every" }
        require(nth in -1..4) { "No weekday number $nth in every month" }
        require(until == null || count == null) { "A repeat ends on a day or after a number of times, not both" }
    }

    /**
     * The epoch days it falls on for an event that starts on the day [start], in order and
     * without an end unless it has one. The start is always the first of them, as RFC 5545 has
     * it, and a day a month does not have (the 31st, 29 February) is left out of that month.
     */
    fun occurrences(start: Long): Sequence<Long> = sequence {
        var left = count ?: Int.MAX_VALUE
        val last = until ?: Long.MAX_VALUE
        if (left <= 0 || start > last) return@sequence
        yield(start)
        left--
        for (day in after(start)) {
            if (left <= 0 || day > last) return@sequence
            yield(day)
            left--
        }
    }

    // The days after the start, without the end.
    private fun after(start: Long): Sequence<Long> = when (unit) {
        RepeatUnit.Day -> generateSequence(start + every) { it + every }
        RepeatUnit.Week -> sequence {
            val first = CalendarDate.ofEpochDay(start)
            val on = if (days == 0) 1 shl (first.dayOfWeek - 1) else days
            var monday = start - (first.dayOfWeek - 1)
            while (true) {
                for (weekday in 0..6) {
                    if (on and (1 shl weekday) != 0 && monday + weekday > start) yield(monday + weekday)
                }
                monday += 7L * every
            }
        }
        RepeatUnit.Month, RepeatUnit.Year -> sequence {
            val first = CalendarDate.ofEpochDay(start)
            val step = if (unit == RepeatUnit.Year) 12 * every else every
            var months = 0
            var missed = 0
            // A rule no later month can meet would search forever: 29 February is there again within eight years.
            while (missed < 100) {
                months += step
                val month = first.firstOfMonth.plusMonths(months)
                val day = dayIn(month, first)
                if (day == null) missed++ else {
                    missed = 0
                    yield(day)
                }
            }
        }
    }

    // The day it falls on in the month of [month] (its first day), or null when it has none.
    private fun dayIn(month: CalendarDate, start: CalendarDate): Long? {
        if (nth == 0 || unit == RepeatUnit.Year) {
            return if (start.day > month.lengthOfMonth) null else month.epochDay + start.day - 1
        }
        val firstOne = (start.dayOfWeek - month.dayOfWeek).mod(7) + 1
        val day = if (nth > 0) firstOne + 7 * (nth - 1) else firstOne + (month.lengthOfMonth - firstOne) / 7 * 7
        return month.epochDay + day - 1
    }

    /**
     * It as an iCalendar rule for an event that starts on [start]. The end of an event with a
     * time is a moment in UTC there, the last one of the day [until]: [endOfDay] gives it in
     * milliseconds since 1970, or `null` for an event that takes whole days.
     */
    fun rule(start: Long, endOfDay: ((Long) -> Long)?): String = buildString {
        append("FREQ=").append(unit.wire)
        if (every > 1) append(";INTERVAL=").append(every)
        val weekday = CalendarDate.ofEpochDay(start).dayOfWeek - 1
        if (unit == RepeatUnit.Week) {
            val on = if (days == 0) 1 shl weekday else days
            append(";BYDAY=").append((0..6).filter { on and (1 shl it) != 0 }.joinToString(",") { DAYS[it] })
            // Weeks start on Monday here, which matters from every second week on.
            if (every > 1) append(";WKST=MO")
        }
        if (unit == RepeatUnit.Month && nth != 0) append(";BYDAY=").append(nth).append(DAYS[weekday])
        if (count != null) append(";COUNT=").append(count)
        if (until != null) {
            append(";UNTIL=")
            if (endOfDay == null) append(stamp(until)) else {
                val at = endOfDay(until)
                val second = at.mod(86_400_000L) / 1000
                append(stamp(at.floorDiv(86_400_000L))).append('T')
                append(two((second / 3600).toInt())).append(two((second / 60 % 60).toInt())).append(two((second % 60).toInt())).append('Z')
            }
        }
    }

    /** It in words, as the event's page and the editor say it: "Every 2 weeks on Mon, Wed until 3 Feb 2027". */
    fun text(start: Long): String = buildString {
        val first = CalendarDate.ofEpochDay(start)
        append(if (every == 1) "Every ${unit.one}" else "Every $every ${unit.many}")
        when (unit) {
            RepeatUnit.Week -> {
                val on = if (days == 0) 1 shl (first.dayOfWeek - 1) else days
                append(" on ").append((0..6).filter { on and (1 shl it) != 0 }.joinToString(", ") { WEEKDAY_SHORT[it] })
            }
            RepeatUnit.Month -> append(if (nth == 0) " on day ${first.day}" else " on the " + nthText(nth, first))
            else -> {}
        }
        if (until != null) append(" until ").append(CalendarText.short(until, null))
        if (count != null) append(", ").append(if (count == 1) "once" else "$count times")
    }

    companion object {
        internal val DAYS = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

        /** "second Tuesday", "last Friday". */
        fun nthText(nth: Int, day: CalendarDate): String =
            (if (nth == -1) "last" else listOf("first", "second", "third", "fourth")[nth - 1]) + " " + CalendarText.weekday(day)

        /** Which of its weekday [day] is in its month: 1 to 4, or -1 for a fifth, which is the last. */
        fun nthOf(day: CalendarDate): Int = ((day.day - 1) / 7 + 1).let { if (it > 4) -1 else it }

        private fun stamp(day: Long): String = CalendarDate.ofEpochDay(day).toString().replace("-", "")

        /**
         * The repeat an iCalendar [rule] describes for an event that starts on [start], or `null`
         * when it says more than a [Repeat] can. [dayOf] is the local day of a moment in UTC.
         */
        fun read(rule: String, start: Long, dayOf: (Long) -> Long): Repeat? {
            val first = CalendarDate.ofEpochDay(start)
            var unit: RepeatUnit? = null
            var every = 1
            var days = 0
            var nth = 0
            var until: Long? = null
            var count: Int? = null
            for (part in rule.trim().removePrefix("RRULE:").split(';')) {
                if (part.isBlank()) continue
                val value = part.substringAfter('=', "").trim()
                when (part.substringBefore('=').trim().uppercase()) {
                    "FREQ" -> unit = RepeatUnit.entries.firstOrNull { it.wire == value.uppercase() } ?: return null
                    "INTERVAL" -> every = value.toIntOrNull()?.takeIf { it >= 1 } ?: return null
                    "COUNT" -> count = value.toIntOrNull()?.takeIf { it >= 1 } ?: return null
                    "UNTIL" -> until = readUntil(value, dayOf) ?: return null
                    "BYDAY" -> for (day in value.uppercase().split(',')) {
                        val weekday = DAYS.indexOf(day.trim().takeLast(2)).takeIf { it >= 0 } ?: return null
                        val number = day.trim().dropLast(2)
                        if (number.isEmpty()) days = days or (1 shl weekday) else {
                            // One number, on the weekday the event starts on: any other is not ours to show.
                            if (nth != 0 || weekday != first.dayOfWeek - 1) return null
                            nth = number.toIntOrNull()?.takeIf { it in 1..4 || it == -1 } ?: return null
                        }
                    }
                    // Said again what the start says already, as many servers write it.
                    "BYMONTHDAY" -> if (value.toIntOrNull() != first.day) return null
                    "BYMONTH" -> if (value.toIntOrNull() != first.month) return null
                    "WKST" -> if (value.uppercase() != "MO" && every > 1) return null
                    else -> return null
                }
            }
            val found = unit ?: return null
            if (until != null && count != null) return null
            if (days != 0 && found != RepeatUnit.Week || nth != 0 && (found != RepeatUnit.Month || days != 0)) return null
            if (nth != 0 && nth != nthOf(first) && !(nth == -1 && first.day + 7 > first.lengthOfMonth)) return null
            // A week's days that leave out the day it starts on: the start would be an odd one out.
            if (days != 0 && days and (1 shl (first.dayOfWeek - 1)) == 0) return null
            return Repeat(found, every, if (days == 1 shl (first.dayOfWeek - 1)) 0 else days, nth, until, count)
        }

        private fun readUntil(value: String, dayOf: (Long) -> Long): Long? {
            if (value.length < 8 || !value.substring(0, 8).all { it.isDigit() }) return null
            val day = runCatching {
                CalendarDate(value.substring(0, 4).toInt(), value.substring(4, 6).toInt(), value.substring(6, 8).toInt()).epochDay
            }.getOrNull() ?: return null
            if (value.length < 15 || !value.endsWith("Z")) return day
            val time = value.substring(9, 15).toIntOrNull() ?: return null
            return dayOf(day * 86_400_000L + ((time / 10_000) * 3600L + (time / 100 % 100) * 60L + time % 100) * 1000L)
        }
    }
}
