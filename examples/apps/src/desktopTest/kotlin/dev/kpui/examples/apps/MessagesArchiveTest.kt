package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.IncomingSms
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S1 of APPS-ROADMAP.md: archiving a conversation, the archived folder, and a new message bringing it back. */
class MessagesArchiveTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates())
        window = HeadlessWindow(390, 800, scale = 2f, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        window.renderFrame()
        return window to model
    }

    /** For looking at, in `examples/apps/build/messages/`. */
    private fun HeadlessWindow.picture(name: String) {
        File("build/messages").mkdirs()
        File("build/messages/$name.png").writeBytes(renderPng())
    }

    private fun HeadlessWindow.slide() {
        advance(Nav.SLIDE_MILLIS.toLong())
        renderFrame()
    }

    @Test
    fun anArchivedConversationLeavesTheListAndKeepsItsMessages() = runBlocking {
        val store = SampleMessages()
        val before = store.messages(2)
        val (window, model) = open(store)
        assertTrue(window.shows("Jonas Anders"))

        model.openConversation(2)
        window.slide()
        window.click("conversation-menu")
        window.advance(0)
        window.clickText("Archive")
        window.slide()

        assertEquals(MessagesScreen.Conversations, model.nav.top, "back to the list, as Google's Messages goes")
        assertFalse(window.shows("Jonas Anders"))
        assertTrue(window.shows("Anna Berg"))
        // Only the app's own mark: the conversation's messages are as they were.
        assertEquals(setOf(2L), store.archivedThreads.keys)
        assertEquals(before, store.messages(2))
        assertTrue(store.conversations().any { it.id == 2L })
    }

    @Test
    fun aRowPushedAsideIsArchivedAndCanBeTakenBack() {
        val store = SampleMessages()
        val (window, model) = open(store)
        fun push(id: String) {
            val row = window.boundsOf(id)
            val y = row.y + row.height / 2f
            window.window.mouseDown(300f, y)
            for (x in 280 downTo 80 step 40) { window.window.mouseMove(x.toFloat(), y); window.renderFrame() }
            window.picture("$id-pushed-${model.nav.top}")
            window.window.mouseUp(80f, y)
            // Until the row is out and its place has closed, not until the offer is over.
            repeat(50) { window.advance(16); window.renderFrame() }
        }
        assertEquals(null, window.window.semantics().find("Archive"), "what is behind the rows is not read out")
        val place = window.boundsOf("conversation-2")
        push("conversation-2")
        assertEquals(setOf(2L), store.archivedThreads.keys)
        assertEquals(MessagesScreen.Conversations, model.nav.top, "a swipe is no tap")
        assertTrue(window.shows("Jonas Anders archived"))
        window.picture("archived")
        assertTrue(window.find { it.key.toString().startsWith("conversation-") && it.bounds.y == place.y }.isNotEmpty(), "the next one has moved up")
        window.clickText("Undo")
        window.settle()
        assertEquals(emptySet(), store.archivedThreads.keys)
        assertEquals(place, window.boundsOf("conversation-2"))

        push("conversation-2")
        window.advance(6_000)
        window.renderFrame()
        assertFalse(window.shows("Undo"), "the offer goes by itself")
        model.showArchived()
        window.settle()
        push("conversation-2")
        assertEquals(emptySet(), store.archivedThreads.keys)
        assertEquals(emptyList(), model.archivedConversations)
    }

    @Test
    fun theArchivedFolderOpensAConversationAndGivesItBack() {
        val store = SampleMessages().apply { archivedThreads[4] = SampleDates.DEC_6_2026_NOON }
        val (window, model) = open(store)
        assertFalse(window.shows("DHL"), "archived is not in the list")

        window.click("list-menu")
        window.advance(0)
        window.clickText("Archived (1)")
        window.slide()
        assertEquals(MessagesScreen.Archived, model.nav.top)
        assertTrue(window.shows("DHL"))

        window.clickText("DHL")
        window.slide()
        window.click("conversation-menu")
        window.advance(0)
        window.clickText("Unarchive")
        window.advance(0)
        assertTrue(store.archivedThreads.isEmpty())
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("Nothing archived"))
        assertTrue(window.window.back())
        window.slide()
        assertTrue(window.shows("DHL"), "back in the list")
    }

    @Test
    fun aNewMessageBringsAnArchivedConversationBack() = runBlocking {
        val store = SampleMessages()
        val (window, model) = open(store)
        model.archive(model.conversationOf(2)!!)
        window.advance(0)
        window.renderFrame()
        assertFalse(window.shows("Jonas Anders"))

        store.storeIncoming(IncomingSms("0170 9876543", "Are you home?", SampleDates.DEC_6_2026_NOON), SampleDates.DEC_6_2026_NOON)
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("Jonas Anders"), "a new message brings it back, as in Google's Messages")
        assertTrue(model.archivedConversations.isEmpty())
        assertTrue(store.archivedThreads.isEmpty(), "the mark is gone, so archiving again starts afresh")
    }

    @Test
    fun anArchivedConversationStaysArchivedAcrossAStart() {
        val store = SampleMessages()
        val (window, model) = open(store)
        model.archive(model.conversationOf(1)!!)
        window.advance(0)
        window.dispose()
        // The app again, on the same store: the mark is the store's, not the screen's.
        val (again, _) = open(store)
        assertFalse(again.shows("Anna Berg"))
        assertTrue(again.shows("Jonas Anders"))
    }
}
