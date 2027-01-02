package dev.kpui.examples.apps.links

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.IDN
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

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
