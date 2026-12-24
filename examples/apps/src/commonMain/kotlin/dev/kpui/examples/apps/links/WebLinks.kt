package dev.kpui.examples.apps.links

import dev.kpui.Image
import dev.kpui.examples.apps.messages.LinkPreview
import dev.kpui.examples.apps.messages.LinkReader
import dev.kpui.examples.apps.messages.TextTarget
import dev.kpui.examples.apps.messages.hostOf
import dev.kpui.examples.apps.messages.siteOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.IDN
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.Charset

/** What a web server answered: its [status], the content's [type], where it sends on to, and the [body]. */
class WebAnswer(val status: Int, val type: String, val location: String?, val body: ByteArray)

/** Fetches one address, without following where it sends on to; throws [IOException] when no answer comes. */
fun interface LinkHttp {
    suspend fun get(address: String): WebAnswer
}

/**
 * Reads previews from the web itself: the page and the picture it names, over HTTPS only,
 * with no cookies and nothing about the user. [decode] makes a picture of what came, or `null`.
 */
class WebLinks(
    private val http: LinkHttp = UrlLinkHttp(),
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
private fun textOf(answer: WebAnswer): String {
    val head = String(answer.body, 0, minOf(answer.body.size, 2048), Charsets.ISO_8859_1)
    val named = charsetPattern.find(answer.type) ?: charsetPattern.find(head)
    val charset = named?.let { runCatching { Charset.forName(it.groupValues[1]) }.getOrNull() } ?: Charsets.UTF_8
    return String(answer.body, charset)
}

/**
 * [LinkHttp] with the JDK's own client, which Android has as well. It reads of a page only up
 * to the end of its head and of a picture only one of a sensible size, and does not go to
 * addresses in the user's own network: a message must not make the phone talk to the router.
 */
class UrlLinkHttp : LinkHttp {
    override suspend fun get(address: String): WebAnswer = withContext(Dispatchers.IO) {
        val url = try {
            URI(written(address)).toURL()
        } catch (e: Exception) {
            // Whatever is wrong with it, no server has it.
            throw IOException("No address: ${e.message}")
        }
        if (url.host.isEmpty() || !isPublic(url.host)) throw IOException("Not on the public web")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; link preview)")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,image/*;q=0.9")
            val status = connection.responseCode
            val type = connection.contentType.orEmpty().lowercase()
            val body = when {
                status !in 200..299 -> ByteArray(0)
                type.startsWith("image/") -> connection.inputStream.use { upTo(it, PICTURE_BYTES, head = false) }
                type.isEmpty() || "html" in type -> connection.inputStream.use { upTo(it, PAGE_BYTES, head = true) }
                else -> ByteArray(0)
            }
            WebAnswer(status, type, connection.getHeaderField("Location"), body)
        } finally {
            connection.disconnect()
        }
    }

    // A page's bytes until its head ends or [most] of them came; a picture larger than [most]
    // is none at all, since half of one is no use.
    private fun upTo(from: java.io.InputStream, most: Int, head: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        // The end of what came before, in case the head's last tag lies across two reads.
        var tail = ""
        while (true) {
            val read = from.read(buffer)
            if (read < 0) return out.toByteArray()
            if (out.size() + read > most) return if (head) out.toByteArray() else ByteArray(0)
            out.write(buffer, 0, read)
            if (head) {
                val piece = tail + String(buffer, 0, read, Charsets.ISO_8859_1)
                if (piece.contains("</head", ignoreCase = true)) return out.toByteArray()
                tail = piece.takeLast(6)
            }
        }
    }

    private companion object {
        const val PAGE_BYTES = 1024 * 1024
        const val PICTURE_BYTES = 4 * 1024 * 1024
    }
}

// [address] as a request writes it: the host in ASCII, no user name, no fragment, and what a
// path may not hold (spaces, letters beyond ASCII) as percent signs.
internal fun written(address: String): String {
    val rest = address.substringAfter("://")
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    val host = IDN.toASCII(authority.substringAfterLast('@').substringBefore(':'))
    val port = authority.substringAfterLast('@').substringAfter(':', "").let { if (it.isEmpty()) "" else ":$it" }
    val path = StringBuilder()
    for (byte in rest.substring(authority.length).substringBefore('#').encodeToByteArray()) {
        val c = (byte.toInt() and 0xFF).toChar()
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "/?=&%-._~:;,+@!$'()*") path.append(c)
        else path.append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
    }
    return "https://$host$port$path"
}

// Whether [host] is out on the web and not the phone itself or something in the user's own
// network. Where the name is not known here (behind a proxy) the connection decides.
private fun isPublic(host: String): Boolean = try {
    InetAddress.getAllByName(host.removeSurrounding("[", "]")).all { isPublic(it) }
} catch (_: UnknownHostException) {
    true
}

internal fun isPublic(address: InetAddress): Boolean {
    if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 0xFF
    val second = bytes[1].toInt() and 0xFF
    return when (bytes.size) {
        // The provider's own network behind its address (100.64.0.0/10).
        4 -> first != 0 && !(first == 100 && second in 64..127)
        // A home network's own addresses (fc00::/7).
        else -> first and 0xFE != 0xFC
    }
}
