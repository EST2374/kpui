package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.MESSAGES_PAGE
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SEARCH_DELAY_MILLIS
import dev.kpui.examples.apps.messages.excerpt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S6 of APPS-ROADMAP.md: searching every conversation, and landing on what was found. */
class MessagesSearchTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages = SampleMessages()): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun theStoreFindsTextInEveryConversationWhateverItsCase() = runBlocking {
        val store = SampleMessages()
        val hits = store.search("MARKET", 10)
        assertEquals(listOf("Yes! 10 at the market?"), hits.map { it.text })
        assertTrue(hits.single().outgoing)
        assertEquals(1L, hits.single().conversation)
        // The latest first, across conversations.
        val many = store.search("the", 10)
        assertTrue(many.size >= 3)
        assertEquals(many.sortedByDescending { it.at }, many)
        assertEquals(1, store.search("the", 1).size)
        assertTrue(store.search("   ", 10).isEmpty())
    }

    @Test
    fun typingSearchesAMomentLater() {
        val (window, model) = open()
        model.search("saturday")
        window.advance(0)
        assertTrue(model.hits.isEmpty())
        assertFalse(model.searched)
        // Rows stand in for the hits until then, where the first of them will be.
        window.renderFrame()
        val waiting = kotlin.test.assertNotNull(window.window.semantics().find("Searching"), "the placeholder").bounds
        window.advance(SEARCH_DELAY_MILLIS)
        assertTrue(model.searched)
        assertEquals(listOf("Are we still on for Saturday?"), model.hits.map { it.text })
        window.renderFrame()
        assertTrue(window.shows("Are we still on for Saturday?"))
        kotlin.test.assertNull(window.window.semantics().find("Searching"))
        val hit = window.find { (it.key as? String)?.startsWith("hit-") == true }.first().bounds
        assertEquals(waiting.y, hit.y, 0.5f, "the hit comes where its placeholder was")
        assertFalse(window.shows("Call me when you're back?"))

        model.search("no such words")
        window.advance(SEARCH_DELAY_MILLIS)
        window.renderFrame()
        assertTrue(window.shows("No message holds “no such words”."))

        // An empty field shows the conversations again.
        model.search("")
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("Call me when you're back?"))
    }

    @Test
    fun aHitOpensItsConversationAtTheMessage() {
        val (window, model) = open()
        model.search("bring the bags")
        window.advance(SEARCH_DELAY_MILLIS)
        window.renderFrame()
        val hit = model.hits.single()
        window.click("hit-${hit.messageId}")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(MessagesScreen.Thread(1), model.nav.top)
        assertEquals(hit.messageId, model.marked)
        assertTrue(window.shows("Perfect. I'll bring the bags."))
        // Leaving the conversation forgets the mark; the search stays for the next look.
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertNull(model.marked)
        assertEquals("bring the bags", model.query)
    }

    @Test
    fun aLongConversationMovesUpToAnOlderHit() {
        val store = SampleMessages()
        // Forty newer messages push the found one far out of view at the bottom.
        repeat(40) {
            store.receive(1, Message("later-$it", listOf(MessagePart.Text("Later message $it")), dates.now() - 40_000L + it * 1000L, outgoing = it % 2 == 0))
        }
        val (window, model) = open(store)
        model.search("bring the bags")
        window.advance(SEARCH_DELAY_MILLIS)
        window.renderFrame()
        window.click("hit-${model.hits.single().messageId}")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertTrue(window.shows("Perfect. I'll bring the bags."))
        assertFalse(window.shows("Later message 39"))
        // The list moved once: later frames do not pull it back to the message.
        window.renderFrame()
        assertTrue(window.shows("Perfect. I'll bring the bags."))
    }

    @Test
    fun aHitFarBackIsShownWithAllThatCameAfterIt() {
        val store = SampleMessages()
        repeat(3 * MESSAGES_PAGE) {
            store.receive(1, Message("later-$it", listOf(MessagePart.Text("Later message $it")), dates.now() - 40_000L + it * 10L, outgoing = it % 2 == 0))
        }
        val (window, model) = open(store)
        // Open already, with only its latest messages: the hit is not among them.
        model.openConversation(1)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(MESSAGES_PAGE, model.messages.size)
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        model.search("bring the bags")
        window.advance(SEARCH_DELAY_MILLIS)
        window.renderFrame()
        window.click("hit-${model.hits.single().messageId}")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(MessagesScreen.Thread(1), model.nav.top)
        assertTrue(window.shows("Perfect. I'll bring the bags."))
        assertEquals(5 + 3 * MESSAGES_PAGE, model.messages.size)
    }

    @Test
    fun anExcerptStartsNearTheMatch() {
        assertEquals("Short text", excerpt("Short text", "text"))
        // A match that a line shows anyway keeps the text whole.
        assertEquals("No problem, I'll wait at the café", excerpt("No problem, I'll wait at the café", "the"))
        val long = "The quick brown fox jumps over the lazy dog and then runs into the forest to sleep"
        val cut = excerpt(long, "forest")
        assertTrue(cut.startsWith("…"), cut)
        assertTrue("forest" in cut)
        assertTrue(cut.length < long.length)
        assertEquals("line one line two", excerpt("line one\nline two", "two"))
    }
}
