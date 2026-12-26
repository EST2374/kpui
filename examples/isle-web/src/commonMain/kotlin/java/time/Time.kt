// The little of java.time the apps use: moments, and the date and time a clock on a wall shows
// then in a named time zone, written and read as text. The browser knows the zones' rules
// ([TimeZone]), and its Date the calendar's.
package java.time

import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.TimeZone

/** A time zone by its name, such as `Europe/Vienna`. */
class ZoneId private constructor(internal val rules: TimeZone) {
    val id: String get() = rules.id

    companion object {
        /** The zone called [id]; throws when the browser knows none of that name. */
        fun of(id: String): ZoneId {
            val rules = TimeZone.getTimeZone(id)
            // An unknown name is UTC to TimeZone.
            if (rules.id != id && id != "GMT") throw DateTimeException("Unknown time zone: $id")
            return ZoneId(rules)
        }

        /** The zone the computer is in. */
        fun systemDefault(): ZoneId = ZoneId(TimeZone.getDefault())
    }
}

/** A moment, counted from 1970 in UTC. */
class Instant private constructor(private val millis: Long) {
    fun toEpochMilli(): Long = millis

    fun atZone(zone: ZoneId): ZonedDateTime {
        val wall = millis + zone.rules.getOffset(millis)
        val time = wall.mod(DAY).toInt() / 1000
        return ZonedDateTime(LocalDate.ofEpochDay(wall.floorDiv(DAY)).atTime(LocalTime(time / 3600, time / 60 % 60, time % 60)), zone)
    }

    /** `2026-12-24T16:00:00Z`, with thousandths of a second when there are any. */
    override fun toString(): String = isoText(millis.toDouble()).replace(".000Z", "Z")

    companion object {
        private const val DAY = 86_400_000L
        private val ISO = Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d{1,9})?(Z|[+-]\d\d:\d\d)""")

        fun ofEpochMilli(millis: Long) = Instant(millis)

        /** Reads what [toString] writes, also with an offset such as `+01:00` in place of the `Z`. */
        fun parse(text: CharSequence): Instant {
            // The browser takes the 30th of February for the 2nd of March.
            val millis = if (ISO.matches(text) && isDate(text.substring(0, 10))) isoMillis(text.toString()) else Double.NaN
            if (millis.isNaN()) throw DateTimeParseException("Text '$text' could not be parsed")
            return Instant(millis.toLong())
        }
    }
}

/** A date. */
class LocalDate internal constructor(val year: Int, val monthValue: Int, val dayOfMonth: Int) {
    /** How many days it is after the first of January 1970. */
    fun toEpochDay(): Long = (utc(year, monthValue - 1, dayOfMonth) / 86_400_000).toLong()

    fun plusDays(days: Long): LocalDate = ofEpochDay(toEpochDay() + days)
    fun atTime(time: LocalTime) = LocalDateTime(year, monthValue, dayOfMonth, time.hour, time.minute, time.second)

    companion object {
        fun ofEpochDay(day: Long): LocalDate {
            val (year, month, dayOfMonth) = isoText(day * 86_400_000.0).substringBefore('T').split('-')
            return LocalDate(year.toInt(), month.toInt(), dayOfMonth.toInt())
        }
    }
}

/** A time of day. */
class LocalTime internal constructor(val hour: Int, val minute: Int, val second: Int) {
    companion object {
        fun of(hour: Int, minute: Int): LocalTime {
            if (hour !in 0..23 || minute !in 0..59) throw DateTimeException("No time of day: $hour:$minute")
            return LocalTime(hour, minute, 0)
        }
    }
}

/** A date and time in a zone. */
class ZonedDateTime internal constructor(internal val local: LocalDateTime, private val zone: ZoneId) {
    val hour: Int get() = local.hour
    val minute: Int get() = local.minute

    fun toLocalDate() = LocalDate(local.year, local.monthValue, local.dayOfMonth)
    fun toLocalTime() = LocalTime(local.hour, local.minute, local.second)

    /**
     * The moment it is. An hour that a change of clocks skips or repeats has two answers or
     * none; this takes the one the zone's offset just before gives.
     */
    fun toInstant(): Instant {
        val asUtc = local.asUtc()
        var millis = asUtc - zone.rules.getOffset(asUtc)
        millis = asUtc - zone.rules.getOffset(millis)
        return Instant.ofEpochMilli(millis)
    }
}

/** A date and time without a zone. */
class LocalDateTime internal constructor(
    val year: Int, val monthValue: Int, val dayOfMonth: Int, val hour: Int, val minute: Int, val second: Int,
) {
    fun atZone(zone: ZoneId) = ZonedDateTime(this, zone)

    internal fun asUtc(): Long = utc(year, monthValue - 1, dayOfMonth).toLong() + ((hour * 60L + minute) * 60 + second) * 1000

    companion object {
        /** Reads [text] as [formatter]'s pattern writes it; throws when it does not fit. */
        fun parse(text: CharSequence, formatter: DateTimeFormatter): LocalDateTime = formatter.read(text.toString())
    }
}

/** What a date or time that is none throws. */
open class DateTimeException(message: String) : RuntimeException(message)

private fun utc(year: Int, month: Int, day: Int): Double = js("Date.UTC(year, month, day)")

private fun isDate(text: String): Boolean =
    js("(() => { const day = new Date(text + 'T00:00:00Z'); return !isNaN(day) && day.toISOString().startsWith(text); })()")

private fun isoText(millis: Double): String = js("new Date(millis).toISOString()")

private fun isoMillis(text: String): Double = js("Date.parse(text)")
