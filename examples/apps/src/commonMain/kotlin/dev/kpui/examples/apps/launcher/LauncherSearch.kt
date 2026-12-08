package dev.kpui.examples.apps.launcher

import dev.kpui.examples.apps.contacts.Contact

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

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
 * Simple arithmetic as a search field gets it: `+ - * / % ^`, brackets, `×` and `÷`, and a
 * decimal point or comma. A query is only a calculation if it holds an operator between
 * numbers: a lone number is something else (a PIN, a year).
 */
object Calculator {
    /** The value of [text], or `null` when it is no calculation or has no finite value. */
    fun evaluate(text: String): Double? {
        val source = text.replace('×', '*').replace('÷', '/').replace(',', '.').filterNot { it.isWhitespace() }
        if (source.isEmpty() || source.none { it in "+-*/%^" } || source.none { it.isDigit() }) return null
        // A minus only at the front is a negative number, not a calculation.
        if (source.drop(1).none { it in "+-*/%^" }) return null
        val parser = Parser(source)
        val value = parser.expression() ?: return null
        return value.takeIf { parser.done() && it.isFinite() }
    }

    /** [value] as the search shows it: whole numbers without a point, others to ten places at most. */
    fun format(value: Double): String {
        if (abs(value) < 1e15 && value == value.roundToLong().toDouble()) return value.roundToLong().toString()
        val rounded = (value * 1e10).roundToLong() / 1e10
        return rounded.toString().trimEnd('0').trimEnd('.')
    }

    // Recursive descent: expression = term (+|- term)*, term = power (*|/|% power)*,
    // power = unary (^ power)?, unary = -unary | number | (expression).
    private class Parser(private val s: String) {
        private var i = 0

        fun done() = i == s.length

        fun expression(): Double? {
            var value = term() ?: return null
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val right = term() ?: return null
                value = if (op == '+') value + right else value - right
            }
            return value
        }

        private fun term(): Double? {
            var value = power() ?: return null
            while (i < s.length && (s[i] == '*' || s[i] == '/' || s[i] == '%')) {
                val op = s[i++]
                // "50%" at the end, or before + or -, is a percentage, as calculators read it.
                if (op == '%' && (i == s.length || s[i] == '+' || s[i] == '-' || s[i] == ')')) {
                    value /= 100.0
                    continue
                }
                val right = power() ?: return null
                value = when (op) {
                    '*' -> value * right
                    '/' -> value / right
                    else -> value % right
                }
            }
            return value
        }

        private fun power(): Double? {
            val base = unary() ?: return null
            if (i < s.length && s[i] == '^') {
                i++
                return base.pow(power() ?: return null)
            }
            return base
        }

        private fun unary(): Double? {
            if (i >= s.length) return null
            if (s[i] == '-') {
                i++
                return unary()?.let { -it }
            }
            if (s[i] == '(') {
                i++
                val value = expression() ?: return null
                if (i >= s.length || s[i] != ')') return null
                i++
                return value
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDoubleOrNull()
        }
    }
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
            compareBy<LauncherApp> { app -> if (app.label.split(' ').any { it.startsWith(q, ignoreCase = true) }) 0 else 1 }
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
