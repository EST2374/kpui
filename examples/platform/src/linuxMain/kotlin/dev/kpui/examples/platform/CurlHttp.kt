package dev.kpui.examples.platform

import dev.kpui.examples.platform.c.KpuiAnswer
import dev.kpui.examples.platform.c.kpuiHttp
import dev.kpui.examples.platform.c.kpuiHttpFailure
import dev.kpui.examples.platform.c.kpuiHttpFree
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.toKString
import kotlinx.coroutines.withContext

private const val HTTP = 1L
private const val HTTPS = 2L

internal actual suspend fun get(address: String, agent: String, headers: Map<String, String>, wait: Duration, most: Int): HttpAnswer =
    curl(address, agent, headers, null, wait, most = most)

actual suspend fun postJson(address: String, json: String, agent: String): Int {
    if (!address.startsWith("https://")) throw IOException("Not an https address: $address")
    return curl(address, agent, mapOf("Content-Type" to "application/json; charset=utf-8"), json, 10.seconds).status
}

/**
 * One request with the system's libcurl. With [plain], for the tests, over `http` as well. The request
 * ends where the answer's body gets longer than [most] bytes, so a server that never ends does not
 * fill the memory.
 */
internal suspend fun curl(
    address: String, agent: String, headers: Map<String, String>, sent: String?, wait: Duration, plain: Boolean = false,
    most: Int = MOST_ANSWER,
): HttpAnswer = withContext(waitingDispatcher) {
    // A line feed would end the header and begin another one.
    val lines = headers.entries.joinToString("") { (name, value) -> "$name: $value".replace("\r", "").replace("\n", " ") + "\n" }
    memScoped {
        val answer = alloc<KpuiAnswer>()
        kpuiHttp(
            address, agent, lines, sent, (sent?.encodeToByteArray()?.size ?: 0).convert(),
            if (plain) HTTP + HTTPS else HTTPS, 10_000, wait.inWholeMilliseconds, most.coerceAtLeast(0).convert(), answer.ptr,
        )
        try {
            if (answer.tooLarge != 0) throw IOException("More than $most bytes")
            if (answer.failure != 0) throw IOException(failure(answer.failure))
            HttpAnswer(
                answer.status.toInt(),
                answer.body?.readBytes(answer.size.toInt()) ?: ByteArray(0),
                headersOf(answer.headers?.readBytes(answer.headersSize.toInt())?.decodeToString().orEmpty()),
            )
        } finally {
            kpuiHttpFree(answer.ptr)
        }
    }
}

// The usual ones in the words Java and Linux have for them, which the apps' reasons are made from.
private fun failure(code: Int): String = when (code) {
    -1 -> "libcurl.so.4 is not installed"
    6 -> "Unable to resolve host"
    7 -> "ECONNREFUSED (Connection refused)"
    28 -> "The request timed out"
    else -> kpuiHttpFailure(code)?.toKString() ?: "libcurl failed with $code"
}

private fun headersOf(text: String): Map<String, String> {
    val headers = HashMap<String, String>()
    for (line in text.lineSequence()) {
        val colon = line.indexOf(':')
        if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    return headers
}
