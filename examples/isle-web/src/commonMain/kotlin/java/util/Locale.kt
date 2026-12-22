package java.util

/** The language the browser's user reads, by Java's name for it. */
class Locale private constructor(val language: String) {
    companion object {
        fun getDefault(): Locale = Locale(browserLanguage().substringBefore('-').lowercase().ifEmpty { "en" })
    }
}

private fun browserLanguage(): String = js("navigator.language || ''")
