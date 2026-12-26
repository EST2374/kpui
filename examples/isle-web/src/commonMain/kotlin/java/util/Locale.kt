package java.util

/** The language the browser's user reads, and the country it is set to when it says so, by Java's names for them. */
class Locale private constructor(val language: String, val country: String) {
    companion object {
        val US = Locale("en", "US")

        fun getDefault(): Locale = browserLanguage().split('-').let { parts ->
            // "de-AT", "zh-Hant-TW"
            Locale(parts[0].lowercase().ifEmpty { "en" }, parts.drop(1).firstOrNull { it.length == 2 }.orEmpty().uppercase())
        }
    }
}

private fun browserLanguage(): String = js("navigator.language || ''")
