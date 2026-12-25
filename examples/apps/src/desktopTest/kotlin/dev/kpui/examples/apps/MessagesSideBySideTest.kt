package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SEARCH_DELAY_MILLIS
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Messages on a tablet: the list and a conversation side by side. */
class MessagesSideBySideTest {
    private var host: HeadlessWindow? = null
    private var allowed = true

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(width: Int, height: Int, store: SampleMessages = SampleMessages()): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates(), blocker = MemoryBlockedNumbers())
        window = HeadlessWindow(width, height, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r ->
            when (r) {
                is RoleRequest -> true
                is PermissionRequest -> PermissionAnswer(r.permissions.associateWith { if (allowed) PermissionState.Granted else PermissionState.Denied })
                else -> r.fallback
            }
        }
        host = window
        model.resume()
        window.settle()
        return window to model
    }

    private fun HeadlessWindow.settle() {
        advance(0)
        advance(400)
        renderFrame()
    }

    private fun HeadlessWindow.press(key: String) {
        click(key)
        settle()
    }

    private fun HeadlessWindow.has(key: String) = find { it.key == key && it.isVisible }.isNotEmpty()

    @Test
    fun aConversationOpensBesideTheListLyingAndUpright() {
        for ((width, height) in listOf(1280 to 800, 800 to 1280)) {
            val (window, model) = open(width, height)
            assertTrue(window.shows("Choose a conversation."))
            window.press("conversation-1")
            assertTrue(window.shows("Perfect. I'll bring the bags."))
            assertTrue(window.shows("DHL"), "the list is still there")
            assertFalse(window.has("back"), "nothing to go back to")
            assertTrue(window.boundsOf("conversation-2").right <= window.boundsOf("composer").left)

            // Another one takes its place, it does not come on top.
            window.press("conversation-2")
            assertFalse(window.shows("Perfect. I'll bring the bags."))
            assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(2)), model.nav.stack)
            window.window.keyDown(Keys.Escape)
            window.settle()
            assertTrue(window.shows("Choose a conversation."))
            window.dispose()
        }
    }

    @Test
    fun aPhoneShowsOneAtATime() {
        // Upright, and a wide one held sideways.
        for ((width, height) in listOf(390 to 800, 900 to 400)) {
            val (window, _) = open(width, height)
            assertFalse(window.shows("Choose a conversation."))
            window.press("conversation-1")
            assertTrue(window.has("back"))
            assertFalse(window.has("conversation-2"))
            window.dispose()
        }
    }

    @Test
    fun withoutTheMessagesThereIsNoSecondHalf() {
        allowed = false
        val (window, _) = open(1280, 800)
        assertTrue(window.shows("Your messages"))
        assertFalse(window.shows("Choose a conversation."))
    }

    @Test
    fun aDraftWaitsInItsConversation() {
        val (window, model) = open(1280, 800)
        window.press("conversation-1")
        window.press("composer")
        window.window.textInput("On my way")
        window.press("conversation-2")
        assertEquals("", model.draft)
        window.press("conversation-1")
        assertEquals("On my way", model.draft)
    }

    @Test
    fun theArchivedOnesTakeTheListsPlace() {
        val store = SampleMessages().apply { archivedThreads[4] = SampleDates.DEC_6_2026_NOON }
        val (window, model) = open(1280, 800, store)
        window.press("conversation-1")
        window.press("list-menu")
        window.clickText("Archived (1)")
        window.settle()
        assertTrue(window.has("archived"))
        assertTrue(window.shows("Choose a conversation."), "the open one is not of this list")
        window.press("conversation-4")
        assertTrue(window.has("archived") && window.has("composer"))
        // The arrow is the list's: it closes the folder with what was opened from it.
        window.press("back")
        assertEquals(listOf<MessagesScreen>(MessagesScreen.Conversations), model.nav.stack)
        assertTrue(window.has("conversation-1"))
    }

    @Test
    fun aPageFromTheMenuGivesTheConversationBack() {
        val (window, model) = open(1280, 800)
        window.press("conversation-1")
        window.press("list-menu")
        window.clickText("Blocked numbers")
        window.settle()
        // From the menu again, which is still there beside the page.
        model.showBlocked()
        window.settle()
        assertEquals(3, model.nav.stack.size, "open once")
        assertTrue(window.has("conversation-2"))

        // The activity made again under the page: the conversation below it is loaded too.
        val again = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMessages(), SampleDates())
        model.stateSaver().saveInto(again.stateSaver())
        assertEquals(model.nav.stack, again.nav.stack)
        window.advance(0)
        assertTrue(again.messages.isNotEmpty())

        window.press("back")
        assertTrue(window.shows("Perfect. I'll bring the bags."))
        // A conversation chosen while a page is open closes the page.
        window.press("list-menu")
        window.clickText("Blocked numbers")
        window.settle()
        window.press("conversation-2")
        assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(2)), model.nav.stack)
    }

    @Test
    fun aMessageFoundIsMarkedOnlyInItsConversation() {
        val (window, model) = open(1280, 800)
        window.press("message-search")
        window.window.textInput("battery")
        window.advance(0)
        window.advance(SEARCH_DELAY_MILLIS)
        window.settle()
        val hit = model.hits.single()
        window.press("hit-${hit.messageId}")
        assertEquals(hit.messageId, model.marked)
        assertTrue(window.has("hit-${hit.messageId}"), "what was found stays beside it")
        model.openConversation(model.conversations.first { it.id == 1L })
        window.settle()
        assertEquals(null, model.marked)
    }
}
