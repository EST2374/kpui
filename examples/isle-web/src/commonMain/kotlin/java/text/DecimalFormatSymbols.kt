package java.text

/** The signs numbers are written with where the browser's user lives, by Java's name for them. */
class DecimalFormatSymbols private constructor(val decimalSeparator: Char, val groupingSeparator: Char) {
    companion object {
        fun getInstance(): DecimalFormatSymbols =
            DecimalFormatSymbols(part("decimal").firstOrNull() ?: '.', part("group").firstOrNull() ?: ',')
    }
}

// What the browser puts into 12,345.6 for the part of the given type.
private fun part(type: String): String =
    js("(new Intl.NumberFormat().formatToParts(12345.6).find(p => p.type === type) || { value: '' }).value")
