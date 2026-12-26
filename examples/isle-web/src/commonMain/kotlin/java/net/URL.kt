package java.net

import java.io.IOException

/**
 * An address, by Java's name. A page cannot wait for an answer by blocking, so [openConnection]
 * fails as a network that cannot be reached does; the feedback form then offers its other ways.
 */
class URL(private val address: String) {
    /** Always fails in the browser. */
    fun openConnection(): URLConnection = throw IOException("No blocking requests in a page: $address")
}

/** An address by its parts, by Java's name; the apps make a [URL] of it. */
class URI(private val address: String) {
    fun toURL() = URL(address)
}

/** What [URL.openConnection] returns on the JVM. */
abstract class URLConnection

/** The members of Java's HTTP connection that the example apps use, never made in the browser. */
abstract class HttpURLConnection : URLConnection() {
    /** Milliseconds to wait for the connection. */
    abstract var connectTimeout: Int

    /** Milliseconds to wait for the answer. */
    abstract var readTimeout: Int

    /** `GET`, `POST`, ... */
    abstract var requestMethod: String

    /** Whether the request has a body. */
    abstract var doOutput: Boolean

    /** Whether a redirect is followed. */
    abstract var instanceFollowRedirects: Boolean

    /** Where the request's body is written. */
    abstract val outputStream: java.io.OutputStream

    /** What the server sent, and what it sent with an error. */
    abstract val inputStream: java.io.InputStream
    abstract val errorStream: java.io.InputStream?

    /** The answer's headers; the first line of it has no name. */
    abstract val headerFields: Map<String?, List<String>>

    /** The status of the answer. */
    abstract val responseCode: Int

    /** Sets a header of the request. */
    abstract fun setRequestProperty(key: String, value: String)

    /** Lets go of the connection. */
    abstract fun disconnect()
}
