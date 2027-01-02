package dev.kpui.examples.platform

import dev.kpui.examples.platform.c.kpuiHasCurl
import kotlin.test.AfterTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import platform.posix.AF_INET
import platform.posix.MSG_NOSIGNAL
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.recv
import platform.posix.send
import platform.posix.shutdown
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar

/**
 * Requests through the system's libcurl, to a server of the test's own on this machine. Where there
 * is no libcurl, as under qemu in the ARM64 sysroot, only that this is said is checked.
 */
class CurlHttpTest {
    private var listening = -1
    private var serving: Job? = null

    @AfterTest
    fun stop() {
        if (listening >= 0) {
            shutdown(listening, SHUT_RDWR)
            // Only then is its number free: the next test's socket gets the same one, and a server still
            // on its way to `accept` would answer there in place of that test's own.
            runBlocking { serving?.join() }
            close(listening)
        }
    }

    /** Answers every request on the address returned with what [answer] makes of it; nothing at all for `null`. */
    private fun serve(answer: (String) -> ByteArray?): String {
        listening = socket(AF_INET, SOCK_STREAM, 0)
        val port = memScoped {
            val address = alloc<sockaddr_in>()
            address.sin_family = AF_INET.convert()
            address.sin_addr.s_addr = 0x0100007Fu // 127.0.0.1, in the network's order
            check(bind(listening, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0)
            check(listen(listening, 8) == 0)
            val length = alloc<socklen_tVar> { value = sizeOf<sockaddr_in>().convert() }
            getsockname(listening, address.ptr.reinterpret(), length.ptr)
            address.sin_port.toInt().let { (it and 0xFF shl 8) or (it shr 8 and 0xFF) }
        }
        val socket = listening
        serving = CoroutineScope(Dispatchers.IO).launch {
            while (true) {
                val client = accept(socket, null, null)
                if (client < 0) break
                val got = StringBuilder()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = buffer.usePinned { recv(client, it.addressOf(0), 4096.convert(), 0) }.toInt()
                    if (count <= 0) break
                    got.append(buffer.decodeToString(0, count))
                    val end = got.indexOf("\r\n\r\n")
                    if (end < 0) continue
                    val body = Regex("(?i)content-length: (\\d+)").find(got)?.groupValues?.get(1)?.toInt() ?: 0
                    if (got.substring(end + 4).encodeToByteArray().size >= body) break
                }
                val bytes = answer(got.toString())
                if (bytes != null) {
                    bytes.usePinned { send(client, it.addressOf(0), bytes.size.convert(), MSG_NOSIGNAL) }
                    close(client)
                }
            }
        }
        return "http://127.0.0.1:$port"
    }

    private fun answer(status: String, body: ByteArray, vararg headers: String) =
        ("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\nConnection: close\r\n" + headers.joinToString("") { "$it\r\n" } + "\r\n").encodeToByteArray() + body

    @Test
    fun aRequestSaysWhoAsksAndNothingElse() {
        if (kpuiHasCurl() == 0) return
        var asked = ""
        val picture = ByteArray(200_000) { (it * 7).toByte() }
        val server = serve { asked = it; answer("200 OK", picture, "ETag: \"a:b\"", "X-Twice:  spaced ") }
        val answer = runBlocking { curl("$server/tile?x=1", "kpui-test", mapOf("Accept" to "image/png", "X-Bad" to "a\r\nX-Other: b"), null, 5.seconds, plain = true) }
        assertEquals(200, answer.status)
        assertContentEquals(picture, answer.body)
        assertEquals("\"a:b\"", answer.headers["etag"])
        assertEquals("spaced", answer.headers["x-twice"])
        val lines = asked.lines().filter { it.isNotBlank() }
        assertEquals("GET /tile?x=1 HTTP/1.1", lines.first())
        assertEquals(setOf("host", "user-agent", "accept", "x-bad"), lines.drop(1).map { it.substringBefore(':').lowercase() }.toSet())
        assertTrue("User-Agent: kpui-test" in lines)
    }

    @Test
    fun aPackedAnswerIsUnpackedUnlessTheAskerTakesItItself() {
        if (kpuiHasCurl() == 0) return
        // Python's gzip.compress of "kpui " a thousand times. Bright Sky answers 400 without the offer.
        val packed = Base64.decode("H4sIAAAAAAAC/+3EIREAAAgEsCrU495g6E8K3CaW2a5IkiRJkiRJ+uwAbN8DcYgTAAA=")
        val server = serve {
            if (it.contains("Accept-Encoding: gzip", ignoreCase = true)) answer("200 OK", packed, "Content-Encoding: gzip", "ETag: 7") else answer("400 Bad Request", ByteArray(0))
        }
        val ask: suspend (Map<String, String>) -> HttpAnswer = { curl("$server/rain", "kpui-test", it, null, 5.seconds, plain = true) }
        val answer = runBlocking { unpackedAnswer(mapOf("X-One" to "1"), ask) }
        assertEquals("kpui ".repeat(1000), answer.textOrThrow())
        assertEquals(setOf("connection", "etag"), answer.headers.keys, "the packed bytes' length and kind are gone")
        assertContentEquals(packed, runBlocking { unpackedAnswer(mapOf("accept-encoding" to "gzip"), ask) }.body)
    }

    @Test
    fun anAnswerLargerThanItsAskerTakesEndsTheRequest() {
        if (kpuiHasCurl() == 0) return
        val server = serve { answer("200 OK", ByteArray(300_000) { 7 }) }
        assertEquals(300_000, runBlocking { curl(server, "kpui-test", emptyMap(), null, 5.seconds, plain = true, most = 300_000) }.body.size)
        val failure = assertFailsWith<IOException> { runBlocking { curl(server, "kpui-test", emptyMap(), null, 5.seconds, plain = true, most = 299_999) } }
        assertEquals("More than 299999 bytes", failure.message)
    }

    @Test
    fun aPackedAnswerCountsAsItIsUnpacked() {
        if (kpuiHasCurl() == 0) return
        // A few packed bytes can claim to be gigabytes: these 55 are "kpui " a thousand times.
        val packed = Base64.decode("H4sIAAAAAAAC/+3EIREAAAgEsCrU495g6E8K3CaW2a5IkiRJkiRJ+uwAbN8DcYgTAAA=")
        val server = serve { answer("200 OK", packed, "Content-Encoding: gzip") }
        val ask: suspend (Map<String, String>) -> HttpAnswer = { curl(server, "kpui-test", it, null, 5.seconds, plain = true, most = 5000) }
        assertFailsWith<IOException> { runBlocking { unpackedAnswer(emptyMap(), ask, 4999) } }
        assertEquals(5000, runBlocking { unpackedAnswer(emptyMap(), ask, 5000) }.body.size)
    }

    @Test
    fun aServerWithNothingNewSaysSoAndSendsNothing() {
        if (kpuiHasCurl() == 0) return
        var asked = ""
        val server = serve {
            asked = it
            if ("If-None-Match: \"1\"" in it) "HTTP/1.1 304 Not Modified\r\nETag: \"1\"\r\nConnection: close\r\n\r\n".encodeToByteArray()
            else answer("200 OK", "new".encodeToByteArray(), "ETag: \"1\"")
        }
        val first = runBlocking { curl(server, "kpui-test", emptyMap(), null, 5.seconds, plain = true) }
        assertEquals("new", first.textOrThrow())
        val second = runBlocking { curl(server, "kpui-test", mapOf("If-None-Match" to first.headers.getValue("etag")), null, 5.seconds, plain = true) }
        assertEquals(304, second.status)
        assertEquals(0, second.body.size)
        assertEquals("\"1\"", second.headers["etag"])
        assertTrue("If-None-Match: \"1\"" in asked)
    }

    @Test
    fun aRedirectIsFollowedAndItsHeadersAreGone() {
        if (kpuiHasCurl() == 0) return
        val server = serve { if ("GET /old" in it) answer("302 Found", ByteArray(0), "Location: /new", "X-Old: 1") else answer("404 Not Found", "no".encodeToByteArray()) }
        val answer = runBlocking { curl("$server/old", "kpui-test", emptyMap(), null, 5.seconds, plain = true) }
        assertEquals(404, answer.status)
        assertFalse("x-old" in answer.headers)
        assertEquals("HTTP 404", assertFailsWith<IOException> { answer.textOrThrow() }.message)
    }

    @Test
    fun aPostSendsItsTextAndFollowsNoRedirect() {
        if (kpuiHasCurl() == 0) return
        var asked = ""
        val server = serve { asked = it; answer("302 Found", ByteArray(0), "Location: /elsewhere") }
        val text = "{\"text\":\"Grüße, 100 %\"}"
        val answer = runBlocking { curl("$server/reports", "kpui-test", mapOf("Content-Type" to "application/json"), text, 5.seconds, plain = true) }
        assertEquals(302, answer.status)
        assertTrue(asked.startsWith("POST /reports "))
        assertTrue(asked.endsWith("\r\n\r\n$text"), asked)
    }

    @Test
    fun aServerThatSaysNothingIsNotWaitedForForEver() {
        if (kpuiHasCurl() == 0) return
        val server = serve { null }
        val began = TimeSource.Monotonic.markNow()
        val failure = assertFailsWith<IOException> { runBlocking { curl(server, "kpui-test", emptyMap(), null, 300.milliseconds, plain = true) } }
        assertTrue("timed out" in failure.message!!)
        assertTrue(began.elapsedNow() < 5.seconds)
    }

    @Test
    fun onlyHttpsLeavesTheMachine() {
        assertFailsWith<IOException> { runBlocking { httpGet("http://127.0.0.1:1/", "kpui-test") } }
        assertFailsWith<IOException> { runBlocking { postJson("http://127.0.0.1:1/", "{}", "kpui-test") } }
        assertFailsWith<IOException> { runBlocking { httpGet("file:///etc/passwd", "kpui-test") } }
        if (kpuiHasCurl() == 0) {
            assertTrue("libcurl" in assertFailsWith<IOException> { runBlocking { httpGet("https://localhost/", "kpui-test") } }.message!!)
            return
        }
        // libcurl refuses it too, which is what keeps a redirect from leading there.
        val server = serve { answer("200 OK", "plain".encodeToByteArray()) }
        val failure = assertFailsWith<IOException> { runBlocking { curl(server, "kpui-test", emptyMap(), null, 5.seconds) } }
        assertTrue("rotocol" in failure.message!!, failure.message)
        assertTrue("refused" in assertFailsWith<IOException> { runBlocking { curl("http://127.0.0.1:1/", "kpui-test", emptyMap(), null, 5.seconds, plain = true) } }.message!!)
    }

    @Test
    fun theLanguageIsReadFromTheLocale() {
        assertEquals("de", languageOf("de_AT.UTF-8"))
        assertEquals("en", languageOf("C.UTF-8"))
        assertEquals("en", languageOf("POSIX"))
        assertEquals("en", languageOf(null))
    }

    @Test
    fun theCountryIsReadFromTheLocale() {
        assertEquals("AT", countryOf("de_AT.UTF-8"))
        assertEquals("ES", countryOf("ca_ES@valencia"))
        assertEquals("", countryOf("de"))
        assertEquals("", countryOf("C.UTF-8"))
        assertEquals("", countryOf(null))
    }
}
