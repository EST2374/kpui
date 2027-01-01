package dev.kpui.examples.apps.launcher

import dev.kpui.examples.apps.contacts.Contact

import dev.kpui.examples.apps.calculator.Arithmetic
import java.math.BigDecimal

/**
 * A page of the system's settings that the drawer's search can open, such as "Wi-Fi". [id] is
 * the platform's name for it (an `android.settings.*` action on Android); [keywords] are other
 * words that find it.
 */
data class SettingsPage(val id: String, val label: String, val keywords: List<String> = emptyList())

/**
 * Something about the device that changes and that someone who develops on it looks up, such as
 * its IP address: [value] as it is now. [keywords] are other words that find it.
 */
data class DeviceValue(val label: String, val value: String, val keywords: List<String> = emptyList()) {
    /** Whether [query] begins one of the words that name this. */
    fun matches(query: String): Boolean {
        val q = plain(query)
        return q.length >= 2 && (keywords + label + label.split(' ')).any { plain(it).startsWith(q) }
    }
}

/** What the drawer's search finds besides apps, in the order it shows them under the apps. */
sealed interface SearchResult {
    /** The query is arithmetic: [text] is its answer as the search shows it. */
    data class Calculation(val text: String) : SearchResult

    /** Something about the device that the query names; a tap copies its value. */
    data class Device(val value: DeviceValue) : SearchResult

    /** A contact whose name or number matches; a tap shows it in the contacts app. */
    data class Person(val contact: Contact) : SearchResult

    /**
     * The launcher may not read the contacts: a row that explains it and asks on a tap, never
     * by itself.
     */
    data object AllowContacts : SearchResult

    /** A settings page whose label or keywords match. */
    data class Settings(val page: SettingsPage) : SearchResult

    /** Searching the web for [query], always the last entry. */
    data class Web(val query: String) : SearchResult
}

/**
 * Who gets a search of the web from the launcher. A search says a lot about a person, so it goes
 * where they chose and not where the phone's maker did; the default is a European one that needs
 * no account (roadmap X4). The launcher itself sends nothing: it hands the browser [address].
 */
enum class SearchEngine(val label: String, private val page: String?) {
    /** From the Netherlands: Google's and others' results, without telling them who asked. */
    Startpage("Startpage", "https://www.startpage.com/do/search?q="),

    /** From Germany, plants trees; results of its own European index, Bing's and Google's. */
    Ecosia("Ecosia", "https://www.ecosia.org/search?q="),

    /** From France; results of its own European index and Bing's. */
    Qwant("Qwant", "https://www.qwant.com/?q="),

    /** From the USA, without a profile of the person. */
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q="),

    Google("Google", "https://www.google.com/search?q="),

    /**
     * Whichever app the phone gives web searches to: Google's on most phones, a browser with the
     * engine set there on others.
     */
    Phone("Phone's choice", null);

    /** The page that shows what [query] finds, or `null` for [Phone], which is not a page. */
    fun address(query: String): String? = page?.let { it + encode(query) }

    // By hand, since this is also compiled for the browser, which has no java.net.URLEncoder.
    private fun encode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val char = (byte.toInt() and 0xFF).toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.~") {
                append(char)
            } else {
                append('%').append(HEX[char.code shr 4]).append(HEX[char.code and 15])
            }
        }
    }

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}

/**
 * Arithmetic as a search field gets it, through the calculator app's [Arithmetic]: `+ - * / ^ %`,
 * brackets, `×` and `÷`, and a decimal point or comma. A query is only a calculation if it holds
 * an operator between numbers: a lone number is something else (a PIN, a year).
 */
object Calculator {
    /** The value of [text], or `null` when it is no calculation or has no value. */
    fun evaluate(text: String): BigDecimal? {
        val source = Arithmetic.normalize(text).replace(',', '.')
        if (source.isEmpty() || source.none { it in "+-*/%^" } || source.none { it.isDigit() }) return null
        // A minus only at the front is a negative number, not a calculation.
        if (source.drop(1).none { it in "+-*/%^" }) return null
        // A search is no place for brackets left open.
        if (source.count { it == '(' } != source.count { it == ')' }) return null
        return Arithmetic.evaluate(source)
    }

    /** [value] as the search shows it, without grouping, so it can be typed again. */
    fun format(value: BigDecimal): String = Arithmetic.format(value, group = "")
}

/**
 * The drawer's apps that match [query], best first: those whose label or one of its words
 * starts with it, then the rest; within each, the apps opened most often ([launches]) first,
 * then in [apps]' order.
 */
fun rankApps(apps: List<LauncherApp>, query: String, launches: Map<String, Int>): List<LauncherApp> {
    val q = query.trim()
    if (q.isEmpty()) return apps
    return apps.filter { it.label.contains(q, ignoreCase = true) }
        .sortedWith(
            compareBy<LauncherApp> { app ->
                // The label as a whole too: "google m" starts "Google Maps" and none of its words.
                val starts = app.label.startsWith(q, ignoreCase = true) ||
                    app.label.split(' ').any { it.startsWith(q, ignoreCase = true) }
                if (starts) 0 else 1
            }
                .thenByDescending { launches[it.id] ?: 0 },
        )
}

/**
 * The settings pages of [pages] whose label or keywords contain [query], those that start with it
 * first. Hyphens and spaces do not count, so "wifi" finds "Wi-Fi".
 */
fun matchSettings(pages: List<SettingsPage>, query: String): List<SettingsPage> {
    val q = plain(query)
    if (q.length < 2) return emptyList()
    val words = { page: SettingsPage -> (listOf(page.label) + page.keywords).map(::plain) }
    return pages.filter { page -> words(page).any { q in it } }
        .sortedBy { page -> if (words(page).any { it.startsWith(q) }) 0 else 1 }
}

private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
