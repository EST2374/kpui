package dev.kpui.examples.apps.messages

import dev.kpui.*
import kotlinx.coroutines.CancellationException

/** A link in a text: the characters from [start] up to [end], and the [address] they open. */
data class TextLink(val start: Int, val end: Int, val address: String)

// What starts a link: a scheme, "www.", or a name with a dot and a path ("dhl.de/track/123").
// A bare "example.com" stays text: too much that is no link looks like one ("morgen.Bis dann").
// The characters that turn the direction of writing end a link, since they can make one read
// as another. The dots are counted, since a message of thousands of them would overflow the stack.
private val linkPattern = Regex(
    "(?:(?<![\\p{L}\\p{N}])https?://|(?<![\\p{L}\\p{N}@./-])www\\.|(?<![\\p{L}\\p{N}@./_-])(?:[\\p{L}\\p{N}-]+\\.){1,10}\\p{L}{2,24}/)" +
        "[^\\s<>\"„“”«»\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]+",
    RegexOption.IGNORE_CASE,
)

/** The links in [text], in their order: web addresses only, without the sentence's punctuation after them. */
fun linksIn(text: String): List<TextLink> {
    if ('.' !in text) return emptyList()
    val found = ArrayList<TextLink>()
    for (match in linkPattern.findAll(text)) {
        val shown = match.value.withoutSentence()
        val address = if (shown.startsWith("http", ignoreCase = true) && "://" in shown) shown else "https://$shown"
        val host = hostOf(address)
        if ('.' !in host || host.startsWith(".") || host.endsWith(".") || ".." in host) continue
        found += TextLink(match.range.first, match.range.first + shown.length, address)
    }
    return found
}

// Without what belongs to the sentence around a link: the full stop after it, the bracket it
// stands in. A bracket that the link itself opened stays ("…/Graz_(Begriffsklärung)").
private fun String.withoutSentence(): String {
    var end = length
    while (end > 0) {
        val last = this[end - 1]
        val drop = when (last) {
            '.', ',', ';', ':', '!', '?', '\'', '’', '‘', '*', '_', '~', '…' -> true
            ')' -> closes(end, '(', ')')
            ']' -> closes(end, '[', ']')
            else -> false
        }
        if (!drop) break
        end--
    }
    return substring(0, end)
}

private fun String.closes(end: Int, open: Char, close: Char): Boolean {
    var depth = 0
    for (i in 0 until end) if (this[i] == open) depth++ else if (this[i] == close) depth--
    return depth < 0
}

/**
 * The host [address] leads to, in lower case. What stands before an `@` is a name for the
 * server and no host: `https://bank.at@example.com` leads to example.com.
 */
fun hostOf(address: String): String =
    address.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
        .substringAfterLast('@').substringBefore(':').lowercase()

/** [hostOf] as people say it, without the "www.". */
fun siteOf(address: String): String = hostOf(address).removePrefix("www.")

/** What a page says about itself: the [address] it was found at in the end, its [title], a line of [text] and a [picture]. */
class LinkPreview(val address: String, val title: String, val text: String = "", val picture: Image? = null) {
    /** Where a tap leads: the site at the end of a short link, not the one in the message. */
    val site: String get() = siteOf(address)
}

/** What the platform does with what is found in a message: opens it, and reads what a page says about itself. */
interface LinkReader {
    /** Opens [target] in the app for it: the browser, the dial pad, the mail, the map, the calendar. */
    fun open(target: TextTarget)

    /** The preview of [address], or `null` when the page has none; throws when no answer comes. */
    suspend fun read(address: String): LinkPreview?
}

/** How far the preview of a link is. */
sealed interface LinkState {
    data object Loading : LinkState

    /** No answer came; a tap tries again. */
    data object Failed : LinkState

    /** The page answered, but says nothing about itself. */
    data object None : LinkState

    class Loaded(val preview: LinkPreview) : LinkState
}

/**
 * The previews of the links in messages. One is loaded only when the user asks for it with
 * [load], never because a message came or is shown: a link is often made for the one who gets
 * it, so that fetching it tells the sender that the number is in use and when the message was
 * read, and a link that signs in or confirms something can be used up by it. For the same
 * reason nothing is kept beyond the app's run but what the user sees.
 */
class LinkPreviews(private val reader: LinkReader?) : Entity() {
    private var states: Map<String, LinkState> by state(emptyMap())

    /** Whether links do anything here: a platform without a [LinkReader] shows them as text. */
    val available: Boolean get() = reader != null

    /** How far the preview of [address] is; `null` before anyone asked for it. */
    fun of(address: String): LinkState? = states[address]

    fun open(target: TextTarget) {
        reader?.open(target)
    }

    fun load(address: String) {
        val reader = reader ?: return
        val now = states[address]
        if (now != null && now != LinkState.Failed) return
        put(address, LinkState.Loading)
        launch {
            put(
                address,
                try {
                    reader.read(address)?.let { LinkState.Loaded(it) } ?: LinkState.None
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    LinkState.Failed
                },
            )
        }
    }

    // The latest stand last; the oldest go, with their pictures, and can be asked for again.
    private fun put(address: String, state: LinkState) {
        val next = LinkedHashMap(states)
        next.remove(address)
        next[address] = state
        while (next.size > KEPT) next.remove(next.keys.first())
        states = next
    }

    private companion object {
        const val KEPT = 30
    }
}
