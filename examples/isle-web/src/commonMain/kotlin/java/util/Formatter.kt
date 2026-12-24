package java.util

import java.math.BigDecimal
import java.math.RoundingMode

/** What `String.format` writes on the JVM, for the signs the apps' patterns have: `%s`, `%d`, `%x`, `%.2f`, a width with zeros (`%02d`) and `%%`. */
object Formatter {
    private val SIGN = Regex("""%(?:(0?)(\d*)(?:\.(\d+))?([sdxf])|%)""")

    fun format(pattern: String, vararg values: Any?): String {
        var next = 0
        val out = SIGN.replace(pattern) { match ->
            if (match.value == "%%") return@replace "%"
            val value = values[next++]
            val (zero, width, places, letter) = match.destructured
            val text = when (letter) {
                "d" -> (value as Number).toLong().toString()
                "x" -> (value as Int).toUInt().toString(16)
                "f" -> decimal((value as Number).toDouble(), places.toIntOrNull() ?: 6)
                else -> value.toString()
            }
            val size = width.toIntOrNull() ?: 0
            // Zeros go between the minus and the digits.
            if (zero.isEmpty()) text.padStart(size)
            else if (text.startsWith("-")) "-" + text.drop(1).padStart(size - 1, '0')
            else text.padStart(size, '0')
        }
        check(next == values.size && '%' !in SIGN.replace(pattern, "")) { "Not a pattern this can write: $pattern" }
        return out
    }

    // Java rounds the number as it is written, a half away from zero, and keeps the minus of what becomes 0.
    private fun decimal(value: Double, places: Int): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val text = BigDecimal(value.toString()).abs().setScale(places, RoundingMode.HALF_UP).toPlainString()
        return if (value < 0) "-$text" else text
    }
}
