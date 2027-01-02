package dev.kpui.examples.apps.links

import dev.kpui.Image
import dev.kpui.examples.apps.messages.LinkPreview
import dev.kpui.examples.apps.messages.LinkReader
import dev.kpui.examples.apps.messages.TextTarget
import dev.kpui.examples.apps.messages.hostOf
import dev.kpui.examples.apps.messages.siteOf
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.latin1
import dev.kpui.examples.platform.textIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a web server answered: its [status], the content's [type], where it sends on to, and the [body]. */
class WebAnswer(val status: Int, val type: String, val location: String?, val body: ByteArray)

/** Fetches one address, without following where it sends on to; throws [IOException] when no answer comes. */
fun interface LinkHttp {
    suspend fun get(address: String): WebAnswer
}

/**
 * Reads previews from the web itself: the page and the picture it names, over HTTPS only,
 * with no cookies and nothing about the user. [http] fetches an address, `UrlLinkHttp` on the JVM
 * and on Android; [decode] makes a picture of what came, or `null`.
 */
class WebLinks(
    private val http: LinkHttp,
    private val decode: (ByteArray) -> Image?,
    private val opener: (TextTarget) -> Unit,
) : LinkReader {
    override fun open(target: TextTarget) = opener(target)

    override suspend fun read(address: String): LinkPreview? {
        var at = secure(address) ?: return null
        for (hop in 0..MOST_HOPS) {
            val answer = http.get(at)
            val location = answer.location
            when {
                answer.status in 300..399 && location != null -> at = secure(resolve(at, location)) ?: return null
                // Too busy, or broken for now: worth another try.
                answer.status == 429 || answer.status >= 500 -> throw IOException("HTTP ${answer.status}")
                answer.status !in 200..299 -> return null
                answer.type.startsWith("image/") -> return picture(answer)?.let { LinkPreview(at, siteOf(at), picture = it) }
                else -> return page(at, answer)
            }
        }
        // Sent in a circle, as sites do that want a cookie first.
        return null
    }

    private suspend fun page(at: String, answer: WebAnswer): LinkPreview? {
        if (answer.type.isNotEmpty() && "html" !in answer.type) return null
        val about = withContext(Dispatchers.Default) { pageAbout(textOf(answer)) } ?: return null
        // Without its picture a preview is still one.
        val picture = try {
            about.picture?.let { secure(resolve(at, it)) }?.let { fetchPicture(it) }
        } catch (_: IOException) {
            null
        }
        return LinkPreview(at, about.title, about.text, picture)
    }

    private suspend fun fetchPicture(address: String): Image? {
        var at = address
        for (hop in 0..MOST_HOPS) {
            val answer = http.get(at)
            val location = answer.location
            if (answer.status !in 300..399 || location == null) return if (answer.status in 200..299) picture(answer) else null
            at = secure(resolve(at, location)) ?: return null
        }
        return null
    }

    private suspend fun picture(answer: WebAnswer): Image? = withContext(Dispatchers.Default) {
        if (answer.body.isEmpty() || !answer.type.startsWith("image/")) null else runCatching { decode(answer.body) }.getOrNull()
    }

    private companion object {
        const val MOST_HOPS = 6
    }
}

/** [address] over HTTPS, or `null` for one that is none of the web's: a page never sends the app to a file or another app. */
internal fun secure(address: String): String? = when {
    address.startsWith("https://", ignoreCase = true) -> "https://" + address.substring(8)
    address.startsWith("http://", ignoreCase = true) -> "https://" + address.substring(7)
    else -> null
}?.takeIf { hostOf(it).isNotEmpty() }

/** Where [location], as a page or a server at [base] writes it, leads: a whole address, or one that leaves out what is the same. */
internal fun resolve(base: String, location: String): String {
    val said = location.trim()
    val pathFrom = base.indexOfAny(charArrayOf('/', '?', '#'), base.indexOf("://") + 3).let { if (it < 0) base.length else it }
    val root = base.substring(0, pathFrom)
    val path = base.substring(pathFrom).takeWhile { it != '?' && it != '#' }.ifEmpty { "/" }
    return when {
        Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(said) -> said
        said.startsWith("//") -> "https:$said"
        said.startsWith("/") -> root + said
        said.startsWith("?") -> root + path + said
        else -> root + path.substringBeforeLast('/') + "/" + said
    }
}

private val charsetPattern = Regex("charset\\s*=\\s*[\"']?\\s*([A-Za-z0-9_.:-]+)", RegexOption.IGNORE_CASE)

// The page's text in the encoding the server names, else the one its head names, else UTF-8.
internal fun textOf(answer: WebAnswer): String {
    val head = latin1(answer.body, 0, minOf(answer.body.size, 2048))
    val named = charsetPattern.find(answer.type) ?: charsetPattern.find(head)
    return named?.let { textIn(answer.body, it.groupValues[1]) } ?: answer.body.decodeToString()
}
