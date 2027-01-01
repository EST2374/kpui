package dev.kpui.examples.apps.maps

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.kpui.examples.platform.JavaFolder

/**
 * [MapHttp] with the JDK's own client, which Android has as well. Every request names the app
 * in its `User-Agent` ([userAgent]; servers block a library's default). It sends no `Referer`,
 * which is for websites, and leaves the connection's `useCaches` alone: turning that off
 * makes the client add `Cache-Control: no-cache`, which tile servers ask apps not to send.
 */
class UrlHttp(private val userAgent: String = MapDefaults.USER_AGENT) : MapHttp {
    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer = withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", userAgent)
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            val status = connection.responseCode
            // Read to the end and closed, whatever the answer: the connection then serves the
            // next tile, instead of a new one being opened for each.
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val read = stream?.use { it.readBytes() } ?: ByteArray(0)
            val answered = HashMap<String, String>()
            for ((name, values) in connection.headerFields) {
                if (name != null && values.isNotEmpty()) answered[name.lowercase(Locale.US)] = values.last()
            }
            HttpAnswer(status, if (status in 200..299) read else ByteArray(0), answered)
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
    }
}

/** The tiles kept in [directory], one of Java's. */
fun TileStore(directory: File, maxBytes: Long = TileStore.MOST_BYTES): TileStore = TileStore(JavaFolder(directory), maxBytes)
