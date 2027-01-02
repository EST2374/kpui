package dev.kpui.examples.platform

/**
 * The rules of one time zone as a system keeps them in a file of `/usr/share/zoneinfo` (TZif,
 * RFC 9636): the changes of its clocks there were, and for the years after them the rule on the
 * file's last line. Linux has its zones from here; it is common code so that the JVM's tests can
 * hold it to Java's zones.
 */
internal class ZoneRules private constructor(
    /** The seconds since 1970 at which the clocks changed. */
    private val changes: LongArray,
    /** The offset before the first change, then the one after each, in seconds. */
    private val offsets: IntArray,
    private val rule: YearlyRule?,
) {
    /** How far the zone's clocks are ahead of UTC at [millis], in milliseconds. */
    fun offset(millis: Long): Int {
        val second = millis.floorDiv(1000L)
        if (rule != null && (changes.isEmpty() || second >= changes.last())) return rule.offset(second) * 1000
        var low = 0
        var high = changes.size
        while (low < high) {
            val middle = (low + high) / 2
            if (changes[middle] <= second) low = middle + 1 else high = middle
        }
        return offsets[low] * 1000
    }

    companion object {
        /** UTC: no changes and no offset. */
        val UTC = ZoneRules(LongArray(0), IntArray(1), null)

        /** The rules a line of POSIX's `TZ` gives, `CET-1CEST,M3.5.0,M10.5.0/3`, or `null` if [text] is none. */
        fun ofRule(text: String): ZoneRules? = YearlyRule.parse(text)?.let { ZoneRules(LongArray(0), IntArray(1), it) }

        /** The rules in a zone's [file], or `null` when it is not one, is of the first version with its 32 bits, or is damaged. */
        fun read(file: ByteArray): ZoneRules? {
            fun number(at: Int, size: Int): Long {
                var value = file[at].toLong()
                for (i in 1 until size) value = value shl 8 or (file[at + i].toLong() and 0xff)
                return value
            }
            fun counts(at: Int) = IntArray(6) { number(at + 20 + 4 * it, 4).toInt() }
            if (file.size < HEADER || file.decodeToString(0, 4) != "TZif" || file[4] < '2'.code) return null
            return try {
                // The old part with its short times comes first; everything is in the second one again.
                val head = HEADER + size(counts(0), 4)
                val (utc, standard, leaps, times, types) = counts(head)
                val names = counts(head)[5]
                // Counts that a damaged file makes up must not be taken as sizes of arrays.
                if (times < 0 || types < 1 || times > file.size || size(counts(head), 8) > file.size) return null
                val at = head + HEADER
                val changes = LongArray(times) { number(at + 8 * it, 8) }
                val kinds = at + 8 * times
                val described = kinds + times
                fun offset(type: Int): Int {
                    if (type >= types) throw IllegalArgumentException("type $type of $types")
                    return number(described + 6 * type, 4).toInt()
                }
                val offsets = IntArray(times + 1) { if (it == 0) offset(0) else offset(file[kinds + it - 1].toInt() and 0xff) }
                val last = described + 6 * types + names + 12 * leaps + standard + utc
                ZoneRules(changes, offsets, YearlyRule.parse(file.decodeToString(last, file.size).trim()))
            } catch (e: IndexOutOfBoundsException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        private const val HEADER = 44

        private fun size(counts: IntArray, time: Int): Int {
            val (utc, standard, leaps, times, types) = counts
            return times * (time + 1) + types * 6 + counts[5] + leaps * (time + 4) + standard + utc
        }
    }
}

/** The offsets of every year alike, in seconds, as POSIX writes them: `CET-1CEST,M3.5.0,M10.5.0/3`. */
internal class YearlyRule private constructor(private val standard: Int, private val summer: Int, private val begin: Day?, private val end: Day?) {
    /** The [text] names a day of the year, [second] when on it the clocks change. */
    private class Day(private val text: String, private val second: Int) {
        /** The second it happens in [year] by the clock before the change. */
        fun of(year: Int): Long {
            val first = epochDay(year, 1, 1)
            val day = when (text[0]) {
                'M' -> {
                    val (month, week, weekday) = text.drop(1).split('.').map { it.toInt() }
                    val start = epochDay(year, month, 1)
                    val length = (if (month == 12) epochDay(year + 1, 1, 1) else epochDay(year, month + 1, 1)) - start
                    // 0 is Sunday, and 1 January 1970 was a Thursday; the fifth week is the last.
                    val day = (weekday - (start + 4)).mod(7L) + 7 * (week - 1)
                    start + if (day >= length) day - 7 else day
                }
                // Counted from 1 and without 29 February, or from 0 and with it.
                'J' -> text.drop(1).toInt().let { first + it - 1 + if (it >= 60 && epochDay(year, 3, 1) - epochDay(year, 2, 1) == 29L) 1 else 0 }
                else -> first + text.toInt()
            }
            return day * 86_400L + second
        }
    }

    fun offset(second: Long): Int {
        if (begin == null || end == null) return standard
        val year = yearOf((second + standard).floorDiv(86_400L))
        val from = begin.of(year) - standard
        val until = end.of(year) - summer
        val isSummer = if (from < until) second in from until until else second < until || second >= from
        return if (isSummer) summer else standard
    }

    companion object {
        private const val NAME = "(?:<[^>]+>|[A-Za-z]+)"
        private const val TIME = "[+-]?[0-9]+(?::[0-9]+){0,2}"
        private val RULE = Regex("$NAME($TIME)(?:$NAME($TIME)?,([^/,]+)(?:/($TIME))?,([^/,]+)(?:/($TIME))?)?")
        private val DAY = Regex("M[0-9]+\\.[0-9]+\\.[0-9]+|J?[0-9]+")

        fun parse(text: String): YearlyRule? {
            val parts = RULE.matchEntire(text)?.groupValues ?: return null
            fun seconds(time: String): Int {
                val size = time.trimStart('+', '-').split(':').map { it.toInt() }.let { it[0] * 3600 + (it.getOrNull(1) ?: 0) * 60 + (it.getOrNull(2) ?: 0) }
                return if (time.startsWith('-')) -size else size
            }
            return try {
                // POSIX counts them the other way round: what has to be added to get to UTC.
                val standard = -seconds(parts[1])
                if (parts[3].isEmpty()) return YearlyRule(standard, standard, null, null)
                if (!DAY.matches(parts[3]) || !DAY.matches(parts[5])) return null
                fun day(text: String, time: String) = Day(text, if (time.isEmpty()) 7200 else seconds(time))
                YearlyRule(standard, if (parts[2].isEmpty()) standard + 3600 else -seconds(parts[2]), day(parts[3], parts[4]), day(parts[5], parts[6]))
            } catch (e: NumberFormatException) {
                null
            }
        }

        /** The days from 1 January 1970 to a date (Howard Hinnant's days_from_civil). */
        internal fun epochDay(year: Int, month: Int, day: Int): Long {
            val y = (if (month <= 2) year - 1 else year).toLong()
            val era = y.floorDiv(400L)
            val yearOfEra = y - era * 400
            val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
            val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
            return era * 146_097 + dayOfEra - 719_468
        }

        /** The year the day counted from 1970 lies in. */
        internal fun yearOf(epochDay: Long): Int {
            val z = epochDay + 719_468
            val era = z.floorDiv(146_097L)
            val dayOfEra = z - era * 146_097
            val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
            val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
            // The count begins with March: January and February belong to the year after.
            return (yearOfEra + era * 400 + if (dayOfYear >= 306) 1 else 0).toInt()
        }
    }
}
