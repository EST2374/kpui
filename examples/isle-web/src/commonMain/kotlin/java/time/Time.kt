// The little of java.time the apps use: a date and time as a clock on a wall shows it, read from
// text, and the moment that is in a named time zone. The browser knows the zones' rules.
package java.time

import java.time.format.DateTimeFormatter

/** A time zone by its name, such as `Europe/Vienna`. */
class ZoneId private constructor(val id: String) {
    companion object {
        fun of(id: String) = ZoneId(id)
    }
}

/** A moment, counted from 1970 in UTC. */
class Instant internal constructor(private val millis: Long) {
    fun toEpochMilli(): Long = millis
}

/** A date and time in a zone. */
class ZonedDateTime internal constructor(private val local: LocalDateTime, private val zone: ZoneId) {
    /**
     * The moment it is. An hour that a change of clocks skips or repeats has two answers or
     * none; this takes the one the zone's offset just before gives.
     */
    fun toInstant(): Instant {
        val asUtc = local.asUtc()
        var millis = asUtc - offset(zone.id, asUtc.toDouble()).toLong()
        millis = asUtc - offset(zone.id, millis.toDouble()).toLong()
        return Instant(millis)
    }
}

/** A date and time without a zone. */
class LocalDateTime internal constructor(
    val year: Int, val monthValue: Int, val dayOfMonth: Int, val hour: Int, val minute: Int, val second: Int,
) {
    fun atZone(zone: ZoneId) = ZonedDateTime(this, zone)

    internal fun asUtc(): Long = utc(year, monthValue - 1, dayOfMonth, hour, minute, second).toLong()

    companion object {
        /** Reads [text] as [formatter]'s pattern writes it; throws when it does not fit. */
        fun parse(text: CharSequence, formatter: DateTimeFormatter): LocalDateTime = formatter.read(text.toString())
    }
}

/** What reading a date or time from text throws when the text does not fit. */
class DateTimeException(message: String) : RuntimeException(message)

private fun utc(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Double =
    js("Date.UTC(year, month, day, hour, minute, second)")

// How far the zone's clocks are ahead of UTC at a moment, in milliseconds: the zone's wall
// clock at that moment, read as if it were UTC, less the moment.
private fun offset(zone: String, millis: Double): Double = js(
    """(() => {
        const parts = new Intl.DateTimeFormat('en-US', {
            timeZone: zone, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
            hour: 'numeric', minute: 'numeric', second: 'numeric',
        }).formatToParts(new Date(millis));
        const at = (type) => Number(parts.find(p => p.type === type).value);
        const wall = Date.UTC(at('year'), at('month') - 1, at('day'), at('hour'), at('minute'), at('second'));
        return wall - Math.floor(millis / 1000) * 1000;
    })()""",
)
