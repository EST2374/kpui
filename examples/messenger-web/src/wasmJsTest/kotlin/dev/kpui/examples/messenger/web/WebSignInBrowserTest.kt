package dev.kpui.examples.messenger.web

import dev.kpui.examples.apps.chat.ChatServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebSignInBrowserTest {
    private val own = "https://kpui.example/chat/"
    private val server = ChatServer("chat.example", "https://matrix.chat.example", password = false, browser = true)

    /** What a tab keeps, which outlives the page that goes away. */
    private class Tab : WebSignInBrowser.Kept {
        val kept = HashMap<String, String>()
        override fun read(key: String): String? = kept[key]
        override fun write(key: String, value: String?) {
            if (value == null) kept.remove(key) else kept[key] = value
        }
    }

    private fun signInPage(returnTo: String) = "https://matrix.chat.example/sso?redirectUrl=$returnTo"

    /** Leaves for the server's page, as the first page does, and answers where to. */
    private suspend fun leave(tab: Tab): String {
        var left: String? = null
        val browser = WebSignInBrowser(own, own, tab, leave = { left = it })
        browser.leavingFor(server)
        kotlinx.coroutines.coroutineScope {
            val visit = async(start = CoroutineStart.UNDISPATCHED) { browser.visit(::signInPage) }
            // The page would be gone now. Here it is the test that ends the wait, after reading what was kept.
            val kept = HashMap(tab.kept)
            visit.cancelAndJoin()
            tab.kept.putAll(kept)
        }
        return assertNotNull(left)
    }

    @Test
    fun theServersPageTakesThisPagesPlaceAndLeadsBack() = runTest {
        val tab = Tab()
        val left = leave(tab)
        assertTrue(left.startsWith("https://matrix.chat.example/sso?redirectUrl=$own?signed-in="), left)
        val back = left.substringAfter("redirectUrl=") + "&loginToken=once"

        val browser = WebSignInBrowser(back, own, tab, leave = { error("The page that came back leaves for nowhere") })
        assertTrue(browser.isWayBack(back))
        assertEquals(server, browser.begun)
        // Nothing of it is left for a page that is loaded again.
        assertEquals(emptyMap(), tab.kept)
        var asked: String? = null
        assertEquals("$own?loginToken=once", browser.visit { asked = it; signInPage(it) })
        // The address the server was to lead back to, as the one who reads its word compares it.
        assertEquals(own, asked)
        assertNull(browser.begun)
    }

    /** Any page can link here with the word of a sign-in of somebody else's. */
    @Test
    fun aWordNobodyWaitedForCountsForNothing() = runTest {
        val foreign = "$own?signed-in=0123456789abcdef&loginToken=theirs"
        val nobodyWaited = WebSignInBrowser(foreign, own, Tab(), leave = {})
        assertTrue(nobodyWaited.isWayBack(foreign), "its word is still taken out of the address")
        assertNull(nobodyWaited.begun)

        val tab = Tab()
        leave(tab)
        val otherWord = WebSignInBrowser(foreign, own, tab, leave = {})
        assertNull(otherWord.begun)
        assertEquals(emptyMap(), tab.kept, "one try, then the user begins again")

        leave(tab)
        val word = tab.kept.values.single().substringAfter("\"word\":\"").substringBefore('"')
        val otherPage = WebSignInBrowser("https://kpui.example/other/?signed-in=$word&loginToken=theirs", own, tab, leave = {})
        assertNull(otherPage.begun)
        assertFalse(WebSignInBrowser(own, own, Tab(), leave = {}).isWayBack("$own?webgl"))
    }

    @Test
    fun givingUpForgetsWhatWasBegun() = runTest {
        val tab = Tab()
        val browser = WebSignInBrowser(own, own, tab, leave = {})
        browser.leavingFor(server)
        val visit = async(start = CoroutineStart.UNDISPATCHED) { browser.visit(::signInPage) }
        assertEquals(1, tab.kept.size)
        visit.cancelAndJoin()
        assertEquals(emptyMap(), tab.kept)
    }

    @Test
    fun aPageBesideThisOneThatDoesNotOpenIsSaid() = runTest {
        val opened = ArrayList<String>()
        WebSignInBrowser(own, own, Tab(), leave = {}, open = { opened += it; true }).show("https://matrix.chat.example/proof")
        assertEquals(listOf("https://matrix.chat.example/proof"), opened)
        assertFailsWith<IOException> { WebSignInBrowser(own, own, Tab(), leave = {}, open = { false }).show("https://matrix.chat.example/proof") }
        // Without a server the page has nobody to come back for.
        assertFailsWith<IOException> { WebSignInBrowser(own, own, Tab(), leave = {}).visit(::signInPage) }
    }
}
