package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.messages.WEEKDAY_NAMES
import dev.kpui.examples.apps.messages.datesIn
import dev.kpui.examples.apps.messages.hoursIn
import dev.kpui.examples.apps.messages.placeIn
import dev.kpui.examples.apps.messages.weekdayNamed

/**
 * What a sentence says of an event: "Dentist Friday 15:30 for 45 min" is a [title], a [day] and the
 * minutes [from] and [to], counted from that day's midnight. What it does not say is `null`; with
 * a [day] and no [from] it takes the whole day, up to [lastDay].
 *
 * It reads German and English, as the messages do, whose dates these are (`datesIn`).
 */
data class QuickEntry(
    val title: String,
    val day: Long? = null,
    val from: Int? = null,
    val to: Int? = null,
    val length: Int? = null,
    val lastDay: Long? = null,
    val repeat: Repeat? = null,
    val place: String? = null,
) {
    /** How long it takes, or `null` when it does not say. */
    val minutes: Int? get() = if (from != null && to != null) to - from else length

    /** When it is, in words: "Fri, 4 Dec, 15:30 – 16:15", with only a start for a [moment]. */
    fun whenText(is24Hour: Boolean, today: Long, moment: Boolean = false): String {
        val year = CalendarText.year(today)
        val parts = ArrayList<String>()
        if (day != null) parts += CalendarText.medium(day, year) + if (lastDay != null && !moment) " – " + CalendarText.medium(lastDay, year) else ""
        val length = minutes.takeIf { !moment }
        if (from != null) parts += CalendarWords.time(from, is24Hour) + if (length != null) " – " + CalendarWords.time((from + length) % WallTime.DAY.toInt(), is24Hour) else ""
        else if (length != null) parts += "$length min"
        if (repeat != null) parts += repeat.text(day ?: today).replaceFirstChar(Char::lowercase)
        if (place != null) parts += place
        return parts.joinToString(", ").replaceFirstChar(Char::uppercase)
    }

    companion object {
        /**
         * Reads [text] on the day [today], or `null` when it says nothing about when. An address is
         * taken out of the title only with [places], for an event that has none yet.
         */
        fun read(text: String, today: Long, places: Boolean = true): QuickEntry? {
            if (text.length > LONGEST) return null
            // What was understood becomes blanks of the same length, so that places in the text stay.
            var rest = text
            val taken = BooleanArray(text.length)
            fun take(start: Int, end: Int) {
                for (i in start until end) taken[i] = true
                rest = rest.replaceRange(start, end, "\u0001".repeat(end - start))
            }

            var repeat: Repeat? = null
            var weekdays = emptyList<Int>()
            EVERY_WEEKDAY.find(rest)?.let { match ->
                val days = WEEKDAY.findAll(match.value).map { weekdayNamed(it.groupValues[1]) }.toList()
                weekdays = days
                repeat = Repeat(RepeatUnit.Week, days = if (days.size == 1) 0 else days.fold(0) { bits, it -> bits or (1 shl it) })
                take(match.range.first, match.range.last + 1)
            } ?: EVERY.find(rest)?.let { match ->
                val word = match.value.lowercase()
                val unit = UNITS.first { (stem, _) -> stem in word }.second
                repeat = Repeat(unit, every = if (SECOND in match.value.lowercase()) 2 else 1)
                take(match.range.first, match.range.last + 1)
            }
            // Before the times: "2h" is no two o'clock.
            var length: Int? = null
            LENGTH.find(rest)?.let { match ->
                val number = match.groupValues[1].replace(',', '.').toDouble()
                val hours = match.groupValues[2].isNotEmpty()
                val minutes = (if (hours) number * 60 else number).toInt()
                // "15h" is a time, and nothing takes no time.
                if (minutes !in 1..12 * 60 || match.groupValues[2].lowercase() == "h" && number > 6) return@let
                length = minutes
                take(match.range.first, match.range.last + 1)
            }

            var day: Long? = null
            var lastDay: Long? = null
            var from: Int? = null
            var to: Int? = null
            var dates = datesIn(rest, today, meant = true).sortedBy { it.start }
            // "Every Monday until 30 June": the day it ends, not the one it is on.
            if (repeat != null) dates.firstNotNullOfOrNull { date -> UNTIL.find(rest.substring(0, date.start))?.let { date to it.range.first } }?.let { (date, start) ->
                repeat = repeat?.copy(until = date.day)
                from = date.hours?.from
                to = date.hours?.to
                take(start, date.end)
                dates = dates - date
            }
            val first = dates.firstOrNull()
            if (first != null) {
                day = first.day
                first.hours?.let {
                    from = it.from
                    to = it.to
                }
                take(first.start, first.end)
                // "24.12. - 6.1.": from one day to another.
                val second = dates.getOrNull(1)
                if (second != null && first.hours == null && second.hours == null && second.day > first.day && BETWEEN.matches(text.substring(first.end, second.start))) {
                    lastDay = second.day
                    take(first.end, second.end)
                }
            } else {
                LATER.find(rest)?.let { match ->
                    val (number, unit, next) = match.destructured
                    val count = number.toIntOrNull() ?: NUMBERS[number.lowercase()] ?: 1
                    val week = next.isNotEmpty() || unit.lowercase().startsWith("w")
                    // "Next week" is its Monday.
                    day = if (next.isNotEmpty()) today + ahead(today, 0) else today + count * (if (week) 7 else 1)
                    take(match.range.first, match.range.last + 1)
                }
            }
            if (from == null && lastDay == null) hoursIn(rest)?.let {
                from = it.from
                to = it.to
                take(it.start, it.end)
            }
            // "Every Monday" begins on the next one, unless a date says when.
            if (weekdays.isNotEmpty()) day = (day ?: today).let { from -> from + weekdays.minOf { ahead(from, it) } }
            if (day == null && from == null && repeat == null) return null
            val place = placeIn(rest).takeIf { places }?.also { take(it.start, it.end) }?.let { text.substring(it.start, it.end) }
            // Until after midnight: "22-2 Uhr".
            val start = from
            val end = to?.let { if (start != null && it <= start) it + WallTime.DAY.toInt() else it }
            return QuickEntry(titleOf(text, taken), day, start, end, if (start != null && end == null) length else null, lastDay, repeat, place)
        }

        // The days from [day] to the next [weekday], 0 for Monday; none on that weekday itself.
        private fun ahead(day: Long, weekday: Int): Int = (weekday + 1 - CalendarDate.ofEpochDay(day).dayOfWeek).mod(7)

        // What is left, without the words that led to what was taken out.
        private fun titleOf(text: String, taken: BooleanArray): String {
            val parts = ArrayList<String>()
            var at = 0
            while (at < text.length) {
                val cut = taken[at]
                val from = at
                while (at < text.length && taken[at] == cut) at++
                if (cut) continue
                var part = text.substring(from, at)
                if (at < text.length) part = part.replace(LEADING, "")
                if (from > 0) part = part.replace(TRAILING, "")
                part = part.trim { it.isWhitespace() || it in ",;–-:·(" }
                if (part.isNotEmpty()) parts += part
            }
            return parts.joinToString(" ").trim().replace(SPACES, " ")
        }

        // A title is a line. Longer than this it was pasted, and is not worth the patterns' time.
        private const val LONGEST = 200

        private const val EDGE = "(?<![\\p{L}\\p{N}])"
        private const val END = "(?![\\p{L}\\p{N}])"
        private const val WEEKDAY_PLACE = "%DAYS%"
        private const val DAYS = "(?:$WEEKDAY_PLACE)s?"
        private fun days(pattern: String) = Regex(pattern.replace(WEEKDAY_PLACE, WEEKDAY_NAMES), RegexOption.IGNORE_CASE)

        private val WEEKDAY = days("$EDGE($WEEKDAY_PLACE)s?$END")
        private val EVERY_WEEKDAY = days("$EDGE(?:jede[nrs]?|every|each) (?:$DAYS)(?:(?:,| und| and| &)? $DAYS)*$END")
        private const val SECOND_WORDS = "zweite[nrs]?|other|second|2\\.|2"
        private val EVERY = Regex(
            "$EDGE(?:(?:jede[nrs]?|every|each) (?:tag|day|woche|week|monat|month|jahr|year)|täglich|daily|wöchentlich|weekly|monatlich|monthly|jährlich|yearly|" +
                "(?:alle (?:2|zwei) wochen|every (?:2|two) weeks|(?:jede[nrs]?|every) (?:$SECOND_WORDS) (?:tag|day|woche|week|monat|month|jahr|year)))$END",
            RegexOption.IGNORE_CASE,
        )
        private val SECOND = Regex("alle|two weeks|2 weeks|(?:$SECOND_WORDS) ")
        private operator fun String.contains(pattern: Regex): Boolean = pattern.containsMatchIn(this)

        // "täglich" has no "tag" in it.
        private val UNITS = listOf(
            "tag" to RepeatUnit.Day, "täg" to RepeatUnit.Day, "day" to RepeatUnit.Day, "dai" to RepeatUnit.Day,
            "woche" to RepeatUnit.Week, "wöch" to RepeatUnit.Week, "week" to RepeatUnit.Week,
            "monat" to RepeatUnit.Month, "month" to RepeatUnit.Month, "ja" to RepeatUnit.Year, "jä" to RepeatUnit.Year, "year" to RepeatUnit.Year,
        )
        private val LENGTH = Regex(
            "$EDGE(?:(?:für|for) )?(\\d{1,3}(?:[.,]\\d)?) ?(?:(h|std\\.?|stunden?|hours?|hrs?)|(?:min\\.?|minuten?|minutes?|mins))$END", RegexOption.IGNORE_CASE,
        )
        private val BETWEEN = Regex(" ?(?:[–-]|bis|to|until|till)(?: (?:zum|den))? ?", RegexOption.IGNORE_CASE)
        private val UNTIL = Regex("$EDGE(?:bis(?: zum)?|until|till) $", RegexOption.IGNORE_CASE)
        private val NUMBERS = mapOf(
            "einem" to 1, "einer" to 1, "a" to 1, "one" to 1, "zwei" to 2, "two" to 2, "drei" to 3, "three" to 3, "vier" to 4, "four" to 4,
            "fünf" to 5, "five" to 5, "sechs" to 6, "six" to 6, "sieben" to 7, "seven" to 7, "zehn" to 10, "ten" to 10, "vierzehn" to 14,
        )
        private val LATER = Regex(
            "$EDGE(?:in (\\d{1,3}|${NUMBERS.keys.joinToString("|")}) (tag(?:en?)?|days?|wochen?|weeks?)|(nächste|kommende|next) (?:woche|week))$END", RegexOption.IGNORE_CASE,
        )
        private val LEADING = Regex("$EDGE(?:am|um|ab|den|dem|vom|zum|bis|on|at|from|by|until|till|the|in|für|for)\\s*$", RegexOption.IGNORE_CASE)
        private val TRAILING = Regex("^\\s*(?:um|am|at|on|in|im|uhr)?\\s*$", RegexOption.IGNORE_CASE)
        private val SPACES = Regex("\\s+")
    }
}
