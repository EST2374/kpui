package dev.kpui.examples.platform

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What a web server answered: [headers] by their names in lower case. */
class HttpAnswer(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap()) {
    /** The [body] as text, for an answer that is one: any status but a 2xx is an [IOException] that names it. */
    fun textOrThrow(): String {
        if (status !in 200..299) throw IOException("HTTP $status")
        return body.decodeToString()
    }
}

/**
 * Fetches [address], which has to be `https://`, and follows redirects to other such addresses.
 * Nothing goes along but [agent], the program's name, and the [headers] given: no cookie and no
 * `Referer`. Throws an [IOException] when no answer comes: 10 seconds is the longest it waits for
 * a connection, and [wait] for the whole answer (on the JVM for its next part). Not for a web
 * page, whose browser asks for it in ways of its own.
 */
suspend fun httpGet(address: String, agent: String, headers: Map<String, String> = emptyMap(), wait: Duration = 20.seconds): HttpAnswer {
    if (!address.startsWith("https://")) throw IOException("Not an https address: $address")
    return get(address, agent, headers, wait)
}

internal expect suspend fun get(address: String, agent: String, headers: Map<String, String>, wait: Duration): HttpAnswer

/**
 * Sends [json] to [address] in a `POST` and gives the answer's status. Nothing else goes along but
 * [agent], the program's name: no cookie, and no redirect to somewhere else is followed. Throws an
 * [IOException] when no answer comes, and on a web page always: the feedback form, the only one who
 * asks, then offers its other ways.
 */
expect suspend fun postJson(address: String, json: String, agent: String): Int

/** [text] as a part of an address's query, as `java.net.URLEncoder` writes it in UTF-8. */
fun queryEncoded(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val char = (byte.toInt() and 0xFF).toChar()
        when (char) {
            in 'a'..'z', in 'A'..'Z', in '0'..'9', '.', '-', '*', '_' -> append(char)
            ' ' -> append('+')
            else -> append('%').append(char.code.toString(16).uppercase().padStart(2, '0'))
        }
    }
}
