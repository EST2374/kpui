package dev.kpui.examples.messenger

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoopbackBrowserTest {
    private fun get(address: String): Pair<Int, String> = (URI(address).toURL().openConnection() as HttpURLConnection).run {
        responseCode to (if (responseCode < 400) inputStream.readBytes().decodeToString() else "")
    }

    @Test
    fun onlyTheAddressThatWasGivenLeadsBack() = runBlocking(Dispatchers.Default) {
        val opened = CompletableDeferred<String>()
        val visit = async { LoopbackBrowser { opened.complete(it) }.visit { back -> "https://chat.example/?to=$back" } }
        val back = opened.await().substringAfter("?to=")
        val port = back.substringBeforeLast('/')
        assertTrue(port.startsWith("http://127.0.0.1:"))
        // Another page the user has open, and the browser that looks for an icon.
        assertEquals(404, get("$port/?loginToken=evil").first)
        assertEquals(404, get("$back/more?loginToken=evil").first)
        assertEquals(404, get("$port/favicon.ico").first)
        assertFalse(visit.isCompleted)
        val (status, page) = get("$back?loginToken=w0rd")
        assertEquals(200, status)
        assertTrue("go back to your chats" in page)
        assertFalse("w0rd" in page)
        assertEquals("$back?loginToken=w0rd", visit.await())
        assertFailsWith<IOException> { get(back) }
        Unit
    }

    @Test
    fun givingUpClosesThePort() = runBlocking(Dispatchers.Default) {
        val opened = CompletableDeferred<String>()
        val visit = async { LoopbackBrowser { opened.complete(it) }.visit { it } }
        val back = opened.await()
        visit.cancelAndJoin()
        assertFailsWith<IOException> { get(back) }
        Unit
    }

    @Test
    fun aDesktopWithoutABrowserSaysSo() = runBlocking {
        assertFailsWith<IOException> { LoopbackBrowser { throw UnsupportedOperationException() }.visit { it } }
        Unit
    }
}
