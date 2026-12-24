package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S6 of APPS-ROADMAP.md: reporting a conversation as spam, and the spam folder. */
class MessagesSpamTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(
        store: SampleMessages,
        blocker: MemoryBlockedNumbers = MemoryBlockedNumbers(),
    ): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, blocker = blocker)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) true as Any? else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun aReportedConversationLeavesTheListAndItsSenderIsBlocked() {
        val store = SampleMessages()
        val blocker = MemoryBlockedNumbers()
        val (window, model) = open(store, blocker)
        window.renderFrame()
        assertTrue(window.shows("Jonas Anders"))

        model.openConversation(2)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("conversation-menu")
        window.advance(0)
        window.clickText("Report spam")
        window.renderFrame()
        assertTrue(window.shows("Report this as spam?"))
        assertTrue(store.spamThreads.isEmpty(), "asked first")
        window.click("confirm-action")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()

        assertEquals(MessagesScreen.Conversations, model.nav.top, "back to the list")
        assertEquals(setOf(2L), store.spamThreads)
        assertEquals(listOf("0170 9876543"), blocker.list)
        assertFalse(window.shows("Jonas Anders"))
        assertTrue(window.shows("Anna Berg"))
    }

    @Test
    fun theSpamFolderGivesAConversationBack() {
        val store = SampleMessages().apply { spamThreads += 4 }
        val (window, model) = open(store)
        window.renderFrame()
        assertFalse(window.shows("DHL"), "spam is not in the list")

        window.click("list-menu")
        window.advance(0)
        window.clickText("Spam (1)")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(MessagesScreen.Spam, model.nav.top)
        assertTrue(window.shows("DHL"))

        window.clickText("DHL")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertTrue(window.shows("You reported this"))
        window.click("not-spam")
        window.advance(0)
        window.renderFrame()
        assertTrue(store.spamThreads.isEmpty())
        assertFalse(window.shows("You reported this"))

        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertTrue(window.shows("DHL"), "back in the list")
    }

    @Test
    fun aGroupReportedAsSpamBlocksNobody() {
        val store = SampleMessages()
        val blocker = MemoryBlockedNumbers()
        val (window, model) = open(store, blocker)
        model.reportSpam(model.conversationOf(3)!!)
        window.advance(0)
        assertEquals(setOf(3L), store.spamThreads)
        assertTrue(blocker.list.isEmpty())
        assertEquals(setOf(3L), model.spam)
    }

    @Test
    fun spamArrivesWithoutANotification() = runBlocking {
        val store = SampleMessages()
        val notifications = RecordedNotifications()
        val notifier = MessageNotifier(store, notifications)
        notifier.update(1)
        assertNotNull(notifications[MessageNotifier.idOf(1)])
        store.markSpam(1, true)
        notifier.update(1)
        assertNull(notifications[MessageNotifier.idOf(1)], "and one already shown goes")
    }
}
