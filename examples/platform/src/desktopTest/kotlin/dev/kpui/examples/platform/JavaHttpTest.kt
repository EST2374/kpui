package dev.kpui.examples.platform

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking

/** Requests with the JDK's client, to a server of the test's own on this machine. */
class JavaHttpTest {
    @Test
    fun anAnswerLargerThanItsAskerTakesIsNotReadToItsEnd() {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val bytes = ByteArray(300_000) { 7 }
            exchange.responseHeaders.add("ETag", "\"1\"")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            // The asker hangs up in the middle of one that is too long for it.
            runCatching { exchange.responseBody.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val address = "http://localhost:${server.address.port}/"
            val whole = runBlocking { get(address, "kpui-test", emptyMap(), 5.seconds, 300_000) }
            assertEquals(300_000, whole.body.size)
            assertEquals("\"1\"", whole.headers["etag"])
            val failure = assertFailsWith<IOException> { runBlocking { get(address, "kpui-test", emptyMap(), 5.seconds, 299_999) } }
            assertEquals("More than 299999 bytes", failure.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun onlyHttpsLeavesTheMachine() {
        assertFailsWith<IOException> { runBlocking { httpGet("http://127.0.0.1:1/", "kpui-test") } }
        assertFailsWith<IOException> { runBlocking { httpGet("file:///etc/passwd", "kpui-test") } }
    }
}
