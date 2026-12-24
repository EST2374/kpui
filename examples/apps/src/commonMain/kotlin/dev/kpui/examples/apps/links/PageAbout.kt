package dev.kpui.examples.apps.links

/** What a page's head says about it: its [title], a line of [text], and the address of a [picture]. */
data class PageAbout(val title: String, val text: String, val picture: String?)

/**
 * Reads what [html] says about itself in its head: the Open Graph names most pages carry for
 * this (`og:title`, ...), then Twitter's, then the page's own title and description. `null`
 * for a page without a title. No more of HTML is understood than that takes, and nothing of
 * the page is run.
 */
fun pageAbout(html: String): PageAbout? {
    val said = HashMap<String, String>()
    var at = html.indexOf("<meta", ignoreCase = true)
    while (at >= 0) {
        val tag = Tag(html, at + 5)
        val name = (tag["property"] ?: tag["name"])?.lowercase()
        val content = tag["content"]
        // The first one counts where a page says it twice.
        if (name != null && !content.isNullOrBlank() && name !in said) said[name] = content
        at = html.indexOf("<meta", tag.end, ignoreCase = true)
    }
    val title = line(said["og:title"] ?: said["twitter:title"] ?: titleOf(html).orEmpty(), MOST_TITLE)
    if (title.isEmpty()) return null
    val text = line(said["og:description"] ?: said["twitter:description"] ?: said["description"].orEmpty(), MOST_TEXT)
    val picture = said["og:image:secure_url"] ?: said["og:image"] ?: said["og:image:url"] ?: said["twitter:image"] ?: said["twitter:image:src"]
    return PageAbout(title, if (text == title) "" else text, picture?.let { unescape(it).trim() }?.ifEmpty { null })
}

private const val MOST_TITLE = 160
private const val MOST_TEXT = 300

private fun titleOf(html: String): String? {
    val open = html.indexOf("<title", ignoreCase = true)
    if (open < 0) return null
    val from = html.indexOf('>', open) + 1
    if (from == 0) return null
    val to = html.indexOf("</title", from, ignoreCase = true)
    return if (to < 0) null else html.substring(from, to)
}

// The attributes of the tag whose name ends at [from], and where the tag ends.
private class Tag(html: String, from: Int) {
    private val attributes = HashMap<String, String>()
    val end: Int

    operator fun get(name: String): String? = attributes[name]

    init {
        var i = from
        while (i < html.length && html[i] != '>') {
            if (html[i].isWhitespace() || html[i] == '/') {
                i++
                continue
            }
            val nameFrom = i
            while (i < html.length && html[i] != '=' && html[i] != '>' && !html[i].isWhitespace()) i++
            val name = html.substring(nameFrom, i).lowercase()
            while (i < html.length && html[i].isWhitespace()) i++
            if (i >= html.length || html[i] != '=') continue
            i++
            while (i < html.length && html[i].isWhitespace()) i++
            if (i >= html.length) break
            val quote = html[i]
            val valueFrom: Int
            if (quote == '"' || quote == '\'') {
                valueFrom = ++i
                while (i < html.length && html[i] != quote) i++
            } else {
                valueFrom = i
                while (i < html.length && html[i] != '>' && !html[i].isWhitespace()) i++
            }
            if (name !in attributes) attributes[name] = html.substring(valueFrom, i)
            if (i < html.length && html[i] == quote) i++
        }
        end = i
    }
}

// [raw] as one line for the screen: characters written as names, no line breaks, nothing that
// turns the direction of what stands around it, and not a whole article.
private fun line(raw: String, most: Int): String {
    val out = StringBuilder()
    var space = false
    for (c in unescape(raw)) {
        if (c.isWhitespace() || c == '\u00A0') {
            space = out.isNotEmpty()
            continue
        }
        if (c < ' ' || c == '\u200E' || c == '\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069') continue
        if (space) out.append(' ')
        space = false
        out.append(c)
    }
    if (out.length <= most) return out.toString()
    // Not between the two halves of an emoji.
    val cut = if (out[most - 1].isHighSurrogate()) most - 1 else most
    return out.substring(0, cut).trimEnd() + "…"
}

private val names = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—",
    "hellip" to "…", "laquo" to "«", "raquo" to "»", "bdquo" to "„", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
    "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "eacute" to "é",
    "egrave" to "è", "agrave" to "à", "ccedil" to "ç", "euro" to "€", "copy" to "©", "reg" to "®", "middot" to "·", "bull" to "•", "shy" to "",
)

private fun unescape(text: String): String {
    if ('&' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        // The name's end, looked for as far as a name goes and not in all that follows: a page
        // can be a hundred thousand ampersands and no semicolon.
        var end = -1
        if (text[i] == '&') for (k in i + 1..minOf(i + 10, text.length - 1)) if (text[k] == ';') { end = k; break }
        val said = if (end in i + 2..i + 10) characterNamed(text.substring(i + 1, end)) else null
        if (said == null) {
            out.append(text[i++])
        } else {
            out.append(said)
            i = end + 1
        }
    }
    return out.toString()
}

private fun characterNamed(name: String): String? {
    if (name[0] != '#') return names[name]
    val hex = name.length > 1 && (name[1] == 'x' || name[1] == 'X')
    val code = (if (hex) name.substring(2).toIntOrNull(16) else name.substring(1).toIntOrNull()) ?: return null
    return when (code) {
        in 0xD800..0xDFFF, 0 -> null
        in 1..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> charArrayOf(
            (0xD800 + ((code - 0x10000) shr 10)).toChar(), (0xDC00 + ((code - 0x10000) and 0x3FF)).toChar(),
        ).concatToString()
        else -> null
    }
}
