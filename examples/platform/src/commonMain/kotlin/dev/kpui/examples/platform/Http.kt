package dev.kpui.examples.platform

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withContext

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
 *
 * The answer may come packed with gzip and is unpacked here, as a browser and Android do it: text
 * is a small part of its size then, and the German radar's service answers nobody who does not
 * offer it. Who puts an `Accept-Encoding` into [headers] gets the bytes as the server sent them.
 *
 * An answer of more than [most] bytes, as it came or unpacked, is an [IOException] too, and no more
 * of it is read: who knows how large the thing asked for can be says so, and a server that never
 * ends fills nobody's memory.
 */
suspend fun httpGet(
    address: String, agent: String, headers: Map<String, String> = emptyMap(), wait: Duration = 20.seconds, most: Int = MOST_ANSWER,
): HttpAnswer {
    if (!address.startsWith("https://")) throw IOException("Not an https address: $address")
    return unpackedAnswer(headers, { get(address, agent, it, wait, most) }, most)
}

/** The most bytes of an answer whose asker names no other bound: nothing an app asks for comes near it. */
const val MOST_ANSWER: Int = 64 * 1024 * 1024

/** What [ask] answers when gzip is offered besides [headers], unpacked to at most [most] bytes; as it came if they say themselves what they take. */
internal suspend fun unpackedAnswer(
    headers: Map<String, String>, ask: suspend (Map<String, String>) -> HttpAnswer, most: Int = MOST_ANSWER,
): HttpAnswer {
    if (headers.keys.any { it.equals("Accept-Encoding", ignoreCase = true) }) return ask(headers)
    val answer = ask(headers + ("Accept-Encoding" to "gzip"))
    if (answer.headers["content-encoding"]?.equals("gzip", ignoreCase = true) != true || answer.body.isEmpty()) return answer
    // The headers speak of the packed bytes.
    val body = withContext(waitingDispatcher) { unpacked(answer.body, most) }
    return HttpAnswer(answer.status, body, answer.headers - "content-encoding" - "content-length")
}

/** One request for [httpGet]; a body of more than [most] bytes is an [IOException]. */
internal expect suspend fun get(address: String, agent: String, headers: Map<String, String>, wait: Duration, most: Int): HttpAnswer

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
