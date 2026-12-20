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

/** What the drawer's search finds besides apps, in the order it shows them under the apps. */
sealed interface SearchResult {
    /** The query is arithmetic: [text] is its answer as the search shows it. */
    data class Calculation(val text: String) : SearchResult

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
