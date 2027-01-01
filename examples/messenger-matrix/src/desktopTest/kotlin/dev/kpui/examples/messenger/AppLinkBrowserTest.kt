package dev.kpui.examples.messenger

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AppLinkBrowserTest {
    private val opened = ArrayList<String>()
    private val browser = AppLinkBrowser("dev.kpui.chat") { opened += it }

    @Test
    fun onlyTheAddressThatWasGivenLeadsBack() = runBlocking {
        assertFalse(browser.cameBack("dev.kpui.chat:/signed-in/word?loginToken=evil"), "nobody signs in")
        val visit = async { browser.visit { it } }
        yield()
        val back = opened.single()
        assertTrue(back.startsWith("dev.kpui.chat:/signed-in/"))
        assertFalse(browser.cameBack("dev.kpui.chat:/signed-in?loginToken=evil"))
        assertFalse(browser.cameBack("${back}0?loginToken=evil"))
        assertTrue(browser.cameBack("$back?loginToken=w0rd"))
        assertFalse(browser.cameBack("$back?loginToken=evil"), "it is good once")
        assertEquals("$back?loginToken=w0rd", visit.await())
    }

    @Test
    fun whoeverBeginsAgainWaitsForTheNewAddress() = runBlocking {
        val first = async { browser.visit { it } }
        yield()
        first.cancelAndJoin()
        assertFalse(browser.cameBack("${opened.single()}?loginToken=late"))
        val second = async { browser.visit { it } }
        yield()
        assertNotEquals(opened[0], opened[1])
        assertFalse(browser.cameBack("${opened[0]}?loginToken=late"))
        assertTrue(browser.cameBack("${opened[1]}?loginToken=w0rd"))
        assertEquals("${opened[1]}?loginToken=w0rd", second.await())
    }

    @Test
    fun aPhoneWithoutABrowserSaysSo() = runBlocking {
        val none = AppLinkBrowser("dev.kpui.chat") { throw IOException("none") }
        assertFailsWith<IOException> { none.visit { it } }
        Unit
    }
}
