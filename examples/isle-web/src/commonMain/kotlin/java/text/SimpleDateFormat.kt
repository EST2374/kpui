package java.text

import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Reads the one way to write a date the apps read by Java's class: the web servers', in [HTTP]. */
class SimpleDateFormat(pattern: String, @Suppress("UNUSED_PARAMETER") locale: Locale) {
    init {
        require(pattern == HTTP) { "Only $HTTP, not $pattern" }
    }

    /** Not looked at: such a date names its zone, which is always GMT. */
    var timeZone: TimeZone = TimeZone.getTimeZone("UTC")

    /** The moment [text] names; throws when it names none. */
    fun parse(text: String): Date? {
        val millis = if (SHAPE.matches(text)) dateParse(text) else Double.NaN
        require(!millis.isNaN()) { "Unparseable date: \"$text\"" }
        return Date(millis.toLong())
    }

    private companion object {
        const val HTTP = "EEE, dd MMM yyyy HH:mm:ss zzz"
        val SHAPE = Regex("""[A-Z][a-z]{2}, \d{1,2} [A-Z][a-z]{2} \d{4} \d\d:\d\d:\d\d GMT""")
    }
}

private fun dateParse(text: String): Double = js("Date.parse(text)")
