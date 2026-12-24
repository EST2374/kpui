package dev.kpui.editor.model

/** A web address in a text: the characters [start] up to [end] are the [url]. */
data class WebAddress(val start: Int, val end: Int, val url: String)

/** Finds the web addresses in a line of text, such as the one a server prints when it has started. */
object WebAddresses {
    // What ends an address: spaces, control characters, and the marks that texts put around one.
    private val pattern = Regex("""\bhttps?://[^\s\u0000-\u001f"'`<>{}|\\^│]+""", RegexOption.IGNORE_CASE)

    /** The addresses in [line], in its order. */
    fun find(line: String): List<WebAddress> = pattern.findAll(line).mapNotNull { match ->
        val url = bare(match.value)
        // "http://" alone, as in a sentence about it, leads nowhere.
        if (url.substringAfter("://").none { it.isLetterOrDigit() }) null
        else WebAddress(match.range.first, match.range.first + url.length, url)
    }.toList()

    // Without what belongs to the sentence around it: a full stop, or the bracket that was
    // opened before the address. One that was opened inside belongs to it.
    private fun bare(found: String): String {
        var end = found.length
        var round = found.count { it == ')' } - found.count { it == '(' }
        var square = found.count { it == ']' } - found.count { it == '[' }
        while (end > 0) {
            when (found[end - 1]) {
                ')' -> if (round-- <= 0) break
                ']' -> if (square-- <= 0) break
                '.', ',', ';', ':', '!', '?', '*', '…' -> Unit
                else -> break
            }
            end--
        }
        return found.substring(0, end)
    }
}
