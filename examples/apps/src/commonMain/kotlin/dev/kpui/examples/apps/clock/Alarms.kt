package dev.kpui.examples.apps.clock

import java.util.Calendar
import java.util.TimeZone

/**
 * One alarm of the clock app (APPS-ROADMAP.md, W1): when it rings, on which days, what it says
 * and how.
 *
 * @property id stays the alarm's for good; the platform's scheduled ring names it.
 * @property hour the hour of the day, 0 to 23, on the phone's clock wherever the phone is.
 * @property minute 0 to 59.
 * @property days the weekdays it repeats on, a bit per day from Monday ([MONDAY]) to Sunday;
 *   none rings once, at the next time the clock shows [hour]:[minute], and turns itself off.
 * @property label what the ringing screen says; empty says "Alarm".
 * @property sound the sound it rings with, as the platform names it (an Android ringtone's
 *   URI); `null` for the phone's alarm sound, [SILENT] for none.
 * @property vibrate whether the phone vibrates while it rings.
 * @property on whether it rings at all.
 * @property snoozedUntil when a snoozed ring comes again, in milliseconds since 1970; 0 if it
 *   is not snoozed.
 * @property rungAt up to when its rings are dealt with: the moment of the last one it rang, so that
 *   a late wake does not ring it twice, or when it was set or turned on, so that a time before that
 *   does not count as one it missed.
 * @property date the one day it rings on, as an epoch day, or `null` for the next time the clock
 *   shows its time. The calendar's alarms have one; [days] do not count for them.
 * @property link names what in the calendar it rings for ([LinkedAlarm.link]); empty for the
 *   clock's own.
 */
data class Alarm(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val days: Int = 0,
    val label: String = "",
    val sound: String? = null,
    val vibrate: Boolean = true,
    val on: Boolean = true,
    val snoozedUntil: Long = 0L,
    val rungAt: Long = 0L,
    val date: Long? = null,
    val link: String = "",
) {
    init {
        require(hour in 0..23 && minute in 0..59) { "No time of day: $hour:$minute" }
        require(days in 0..EVERY_DAY) { "Days are seven bits: $days" }
    }

    /** Whether it rings on the weekday [day], 0 for Monday to 6 for Sunday. */
    fun ringsOn(day: Int): Boolean = days and (1 shl day) != 0

    /** Whether it repeats; one that does not turns off once it rang. */
    val repeats: Boolean get() = days != 0 && date == null

    /**
     * When it rings next after [now] (milliseconds since 1970) in [zone], or `null` when it is
     * off. A snoozed ring comes first. The time is the clock's, not a count of hours: an
     * alarm at 7:00 rings at 7:00 on the day after a change to summer time, 23 hours after the
     * one before. A time that the change skips (2:30 on the night clocks go from 2:00 to 3:00)
     * rings when the clock jumps, at 3:00.
     */
    fun next(now: Long, zone: TimeZone): Long? {
        if (!on) return null
        var regular: Long? = null
        if (date != null) {
            regular = moment(date, hour, minute, zone).takeIf { it > now }
        } else for (ahead in 0..7) {
            val day = Calendar.getInstance(zone)
            day.timeInMillis = now
            day.add(Calendar.DAY_OF_MONTH, ahead)
            if (repeats && !ringsOn(weekdayOf(day))) continue
            val at = atTime(day, hour, minute)
            if (at > now) {
                regular = at
                break
            }
        }
        val snoozed = snoozedUntil.takeIf { it > now }
        return when {
            snoozed == null -> regular
            regular == null -> snoozed
            else -> minOf(snoozed, regular)
        }
    }

    /** The alarm as one line of the settings file: fields between tabs, the last two only for one with a [date]. */
    fun line(): String = (
        listOf(
            id, hour, minute, days, if (vibrate) 1 else 0, if (on) 1 else 0, snoozedUntil, rungAt,
            sound.orEmpty(), label.replace('\t', ' ').replace('\n', ' '),
        ) + if (date != null) listOf(date, link.replace('\t', ' ')) else emptyList()
        ).joinToString("\t")

    companion object {
        /** [days] for Monday; Tuesday is the next bit, and so on to Sunday. */
        const val MONDAY = 1

        /** [days] for Monday to Friday. */
        const val WEEKDAYS = 0b0011111

        /** [days] for Saturday and Sunday. */
        const val WEEKEND = 0b1100000

        /** [days] for every day. */
        const val EVERY_DAY = 0b1111111

        /** [sound] for an alarm that only vibrates, or does nothing but show. */
        const val SILENT = "silent"

        /** The alarm in [line], as [Alarm.line] wrote it, or `null` for a line it did not write. */
        fun read(line: String): Alarm? {
            val parts = line.split('\t')
            if (parts.size < 10) return null
            return runCatching {
                Alarm(
                    id = parts[0].toInt(), hour = parts[1].toInt(), minute = parts[2].toInt(),
                    days = parts[3].toInt(), vibrate = parts[4] == "1", on = parts[5] == "1",
                    snoozedUntil = parts[6].toLong(), rungAt = parts[7].toLong(), sound = parts[8].ifEmpty { null },
                    label = parts[9], date = parts.getOrNull(10)?.toLong(), link = parts.getOrNull(11).orEmpty(),
                )
            }.getOrNull()
        }

        /** The moment the clock in [zone] shows [hour]:[minute] on the epoch day [date], as [atTime] has it. */
        internal fun moment(date: Long, hour: Int, minute: Int, zone: TimeZone): Long {
            val day = Calendar.getInstance(zone)
            // Noon by the zone's own time is on that date, whatever summer time adds.
            day.timeInMillis = date * 86_400_000L + 43_200_000L - zone.rawOffset
            return atTime(day, hour, minute)
        }

        /** The weekday of [calendar], 0 for Monday to 6 for Sunday. */
        fun weekdayOf(calendar: Calendar): Int = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7

        /**
         * [hour]:[minute] on [day]'s date, by the clock of its zone. A time the change to
         * summer time skips comes out as the moment the clock jumps.
         */
        internal fun atTime(day: Calendar, hour: Int, minute: Int): Long {
            val at = day.clone() as Calendar
            at.isLenient = true
            at.set(Calendar.HOUR_OF_DAY, hour)
            at.set(Calendar.MINUTE, minute)
            at.set(Calendar.SECOND, 0)
            at.set(Calendar.MILLISECOND, 0)
            val millis = at.timeInMillis
            // A lenient calendar moves a skipped 2:30 an hour on, to 3:30; the clock showed 3:00.
            if (at.get(Calendar.HOUR_OF_DAY) != hour || at.get(Calendar.MINUTE) != minute) {
                val jump = at.clone() as Calendar
                jump.set(Calendar.MINUTE, 0)
                return jump.timeInMillis
            }
            return millis
        }
    }
}

/**
 * An alarm the calendar asks the clock for (APPS-ROADMAP.md, W12): [label] rings at
 * [hour]:[minute] on the epoch day [date]. [link] is the calendar's name for it, the event
 * and which of its times; the clock hands it back when the user wants to see the event.
 */
data class LinkedAlarm(val link: String, val date: Long, val hour: Int, val minute: Int, val label: String)

/** The days of [Alarm.days] in words: "Every day", "Weekdays", "Mon, Wed, Fri", or `null` for once. */
fun daysText(days: Int): String? = when (days) {
    0 -> null
    Alarm.EVERY_DAY -> "Every day"
    Alarm.WEEKDAYS -> "Weekdays"
    Alarm.WEEKEND -> "Weekends"
    else -> (0..6).filter { days and (1 shl it) != 0 }.joinToString(", ") { WEEKDAY_SHORT[it] }
}

/** Monday to Sunday, short. */
val WEEKDAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** Monday to Sunday, one letter each, as the alarm editor's day buttons show them. */
val WEEKDAY_LETTER = listOf("M", "T", "W", "T", "F", "S", "S")

/**
 * How long until [at] from [now], as a sentence under the alarms: "Alarm in 7 h 12 min",
 * "Alarm in 3 min", "Alarm in less than a minute"; more than a day says the days.
 */
fun untilText(now: Long, at: Long): String {
    val minutes = minutesUntil(now, at)
    if (minutes < 1) return "Alarm in less than a minute"
    val days = minutes / (24 * 60)
    val hours = minutes / 60 % 24
    val rest = minutes % 60
    val parts = buildList {
        if (days > 0) add("$days d")
        if (hours > 0) add("$hours h")
        if (rest > 0 && days == 0L) add("$rest min")
    }
    return "Alarm in " + parts.joinToString(" ")
}

/** The minutes [untilText] counts from [now] to [at], a begun one as a whole; none once it has passed. */
internal fun minutesUntil(now: Long, at: Long): Long = ((at - now + 59_999) / 60_000).coerceAtLeast(0)
