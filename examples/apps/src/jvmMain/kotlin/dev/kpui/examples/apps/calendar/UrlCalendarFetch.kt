package dev.kpui.examples.apps.calendar

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [CalendarFetch] with the JDK's own client, which Android has as well: the JVM's desktop and
 * Android fetch with it. Unlike the [WebCalendarFetch] of the systems without a JVM it also asks a
 * server that is not protected, where the system lets it, for the old links that have no other.
 */
class UrlCalendarFetch : CalendarFetch {
    override suspend fun get(address: String, mark: String?): FetchedCalendar = withContext(Dispatchers.IO) {
        var url = try {
            URI(address).toURL()
        } catch (e: URISyntaxException) {
            throw IOException("not a web address", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("not a web address", e)
        }
        repeat(MOST_HOPS) {
            val connection = url.openConnection() as? HttpURLConnection ?: throw IOException("not a web address")
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "kpui-calendar/1")
                connection.setRequestProperty("Accept", "text/calendar, */*;q=0.5")
                if (mark != null) connection.setRequestProperty("If-None-Match", mark)
                val status = connection.responseCode
                if (status in 300..399 && status != HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val location = connection.getHeaderField("Location") ?: throw IOException("sent on to nowhere")
                    val to = try {
                        url.toURI().resolve(location).toURL()
                    } catch (e: IllegalArgumentException) {
                        throw IOException("sent on to nowhere", e)
                    }
                    // Never from a protected address to one that anybody on the way can read.
                    if (url.protocol == "https" && to.protocol != "https") throw IOException("sent on to an unprotected address")
                    url = to
                    return@repeat
                }
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) return@withContext FetchedCalendar(null, mark)
                if (status !in 200..299) throw IOException("the server answered $status")
                return@withContext FetchedCalendar(connection.inputStream.use { it.readCalendar() }, connection.getHeaderField("ETag"))
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("sent on too often")
    }

    private companion object {
        const val MOST_HOPS = 5
    }
}

/** Reads a calendar file, but no more than one may have ([CalendarFile.MOST_BYTES]). */
fun InputStream.readCalendar(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return out.toByteArray()
        out.write(buffer, 0, count)
        if (out.size() > CalendarFile.MOST_BYTES) throw IOException("too large for a calendar")
    }
}
