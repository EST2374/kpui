package dev.kpui.examples.platform

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun get(address: String, agent: String, headers: Map<String, String>, wait: Duration): HttpAnswer = withContext(Dispatchers.IO) {
    val connection = URL(address).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = wait.inWholeMilliseconds.toInt()
        connection.setRequestProperty("User-Agent", agent)
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        // Java follows a redirect only to the same protocol, so from https to https.
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        val body = stream?.use { it.readBytes() } ?: ByteArray(0)
        val answered = HashMap<String, String>()
        for ((name, values) in connection.headerFields) {
            if (name != null && values.isNotEmpty()) answered[name.lowercase(Locale.US)] = values.last()
        }
        HttpAnswer(status, body, answered)
    } finally {
        connection.disconnect()
    }
}

actual suspend fun postJson(address: String, json: String, agent: String): Int = withContext(Dispatchers.IO) {
    val connection = URL(address).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("User-Agent", agent)
        connection.outputStream.use { it.write(json.encodeToByteArray()) }
        connection.responseCode
    } finally {
        connection.disconnect()
    }
}
