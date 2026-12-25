package java.util

import dev.kpui.CalendarDate
import dev.kpui.shell.environment
import dev.kpui.shell.exists
import dev.kpui.shell.linkTarget
import dev.kpui.shell.listFiles
import dev.kpui.shell.readBytes

/**
 * A time zone by its name, such as `Europe/Vienna`, by Java's name, for the calendar's code. The
 * rules are the system's own, in `/usr/share/zoneinfo` (RFC 9636): the changes there were, and for
 * later years the rule on the file's last line.
 */
class TimeZone private constructor(
    val id: String,
    private val changes: LongArray,
    /** The offset before the first change, then the one after each. */
    private val offsets: IntArray,
    private val rule: YearlyRule?,
) {
    /** How far the zone's clocks are ahead of UTC at [millis], in milliseconds. */
    fun getOffset(millis: Long): Int {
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

    override fun equals(other: Any?): Boolean = other is TimeZone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        private const val FOLDER = "/usr/share/zoneinfo"
        private val UTC = TimeZone("UTC", LongArray(0), IntArray(1), null)

        private val ids: Array<String> by lazy {
            val found = ArrayList<String>()
            fun look(folder: String, before: String) {
                for (name in listFiles(folder)) {
                    // Zones begin with a capital letter; `posix`, `right` and the tables beside them do not.
                    if (!name[0].isUpperCase()) continue
                    if ('.' in name) continue
                    val inside = listFiles("$folder/$name")
                    if (inside.isEmpty()) found += before + name else look("$folder/$name", "$before$name/")
                }
            }
            look(FOLDER, "")
            (found + "UTC").distinct().toTypedArray()
        }

        /** The zone called [id]; UTC when there is none of that name, as Java does. */
        fun getTimeZone(id: String): TimeZone =
            if (id == "UTC" || id.startsWith("/") || ".." in id) UTC else readBytes("$FOLDER/$id")?.let { read(id, it) } ?: UTC

        /** The zone the computer is in. */
        fun getDefault(): TimeZone {
            environment("TZ")?.removePrefix(":")?.let { if (exists("$FOLDER/$it")) return getTimeZone(it) }
            val id = linkTarget("/etc/localtime")?.substringAfter("zoneinfo/", "")?.takeIf { it.isNotEmpty() } ?: "UTC"
            // The file itself, which a zone that lies elsewhere has too.
            return readBytes("/etc/localtime")?.let { read(id, it) } ?: UTC
        }

        /** The names of all zones. */
        fun getAvailableIDs(): Array<String> = ids.copyOf()

        private fun read(id: String, file: ByteArray): TimeZone? {
            fun number(at: Int, size: Int): Long {
                var value = file[at].toLong()
                for (i in 1 until size) value = value shl 8 or (file[at + i].toLong() and 0xff)
                return value
            }
            fun counts(at: Int) = IntArray(6) { number(at + 20 + 4 * it, 4).toInt() }
            if (file.size < 44 || file.decodeToString(0, 4) != "TZif" || file[4] < '2'.code) return null
            return try {
                // The old part with its short times comes first; everything is in the second one again.
                val old = counts(0)
                val head = HEADER + size(old, 4)
                val (utc, standard, leaps, times, types) = counts(head)
                val names = counts(head)[5]
                val at = head + HEADER
                val changes = LongArray(times) { number(at + 8 * it, 8) }
                val kinds = at + 8 * times
                val described = kinds + times
                fun offset(type: Int) = number(described + 6 * type, 4).toInt()
                val offsets = IntArray(times + 1) { if (it == 0) offset(0) else offset(file[kinds + it - 1].toInt() and 0xff) }
                val last = described + 6 * types + names + 12 * leaps + standard + utc
                TimeZone(id, changes, offsets, YearlyRule.parse(file.decodeToString(last, file.size).trim()))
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
            val first = CalendarDate(year, 1, 1).epochDay
            val day = when (text[0]) {
                'M' -> {
                    val (month, week, weekday) = text.drop(1).split('.').map { it.toInt() }
                    val start = CalendarDate(year, month, 1)
                    // 0 is Sunday here, and 7 for a CalendarDate; the fifth week is the last.
                    val day = (weekday - start.dayOfWeek).mod(7) + 7 * (week - 1)
                    start.epochDay + if (day >= start.lengthOfMonth) day - 7 else day
                }
                // Counted from 1 and without 29 February, or from 0 and with it.
                'J' -> text.drop(1).toInt().let { first + it - 1 + if (it >= 60 && CalendarDate(year, 2, 1).lengthOfMonth == 29) 1 else 0 }
                else -> first + text.toInt()
            }
            return day * 86_400L + second
        }
    }

    fun offset(second: Long): Int {
        if (begin == null || end == null) return standard
        val year = CalendarDate.ofEpochDay((second + standard).floorDiv(86_400L)).year
        val from = begin.of(year) - standard
        val until = end.of(year) - summer
        val isSummer = if (from < until) second in from until until else second < until || second >= from
        return if (isSummer) summer else standard
    }

    companion object {
        private const val NAME = "(?:<[^>]+>|[A-Za-z]+)"
        private const val TIME = "[+-]?[0-9]+(?::[0-9]+){0,2}"
        private val RULE = Regex("$NAME($TIME)(?:$NAME($TIME)?,([^/,]+)(?:/($TIME))?,([^/,]+)(?:/($TIME))?)?")

        fun parse(text: String): YearlyRule? {
            val parts = RULE.matchEntire(text)?.groupValues ?: return null
            fun seconds(time: String): Int {
                val size = time.trimStart('+', '-').split(':').map { it.toInt() }.let { it[0] * 3600 + (it.getOrNull(1) ?: 0) * 60 + (it.getOrNull(2) ?: 0) }
                return if (time.startsWith('-')) -size else size
            }
            // POSIX counts them the other way round: what has to be added to get to UTC.
            val standard = -seconds(parts[1])
            if (parts[3].isEmpty()) return YearlyRule(standard, standard, null, null)
            fun day(text: String, time: String) = Day(text, if (time.isEmpty()) 7200 else seconds(time))
            return YearlyRule(standard, if (parts[2].isEmpty()) standard + 3600 else -seconds(parts[2]), day(parts[3], parts[4]), day(parts[5], parts[6]))
        }
    }
}
