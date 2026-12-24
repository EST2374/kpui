package java.time.format

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZonedDateTime

/**
 * A pattern of digits and the signs between them: `yyyy`, `MM`, `dd`, `HH`, `mm` and `ss`, each
 * as many digits as it has letters. No names of months or days.
 */
class DateTimeFormatter private constructor(private val pattern: String) {
    /** [time] as the pattern writes it. */
    fun format(time: ZonedDateTime): String {
        val out = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            val letter = pattern[i]
            val end = i + pattern.substring(i).takeWhile { it == letter }.length
            val field = when (letter) {
                'y' -> time.local.year
                'M' -> time.local.monthValue
                'd' -> time.local.dayOfMonth
                'H' -> time.local.hour
                'm' -> time.local.minute
                's' -> time.local.second
                else -> null
            }
            out.append(field?.toString()?.padStart(end - i, '0') ?: pattern.substring(i, end))
            i = end
        }
        return out.toString()
    }

    internal fun read(text: String): LocalDateTime {
        if (text.length != pattern.length) throw DateTimeParseException("\"$text\" is not written as $pattern")
        val fields = HashMap<Char, Int>()
        for ((i, letter) in pattern.withIndex()) {
            val c = text[i]
            if (letter in "yMdHms") {
                if (c !in '0'..'9') throw DateTimeParseException("\"$text\" is not written as $pattern")
                fields[letter] = (fields[letter] ?: 0) * 10 + (c - '0')
            } else if (c != letter) {
                throw DateTimeParseException("\"$text\" is not written as $pattern")
            }
        }
        val month = fields['M'] ?: 1
        val day = fields['d'] ?: 1
        val hour = fields['H'] ?: 0
        val minute = fields['m'] ?: 0
        val second = fields['s'] ?: 0
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 59) {
            throw DateTimeParseException("\"$text\" is no date and time")
        }
        return LocalDateTime(fields['y'] ?: 1970, month, day, hour, minute, second)
    }

    companion object {
        fun ofPattern(pattern: String) = DateTimeFormatter(pattern)
    }
}

/** What reading a date or time from text throws when the text is none. */
class DateTimeParseException(message: String) : DateTimeException(message)
