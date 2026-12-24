package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.sameSender
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S6 of APPS-ROADMAP.md: blocking a number, and the list of blocked numbers. */
class MessagesBlockingTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(
        blocker: MemoryBlockedNumbers = MemoryBlockedNumbers(),
        isDefault: Boolean = true,
    ): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMessages(), dates, blocker = blocker)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) isDefault else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun sendersAreTheSameInAnyOfTheirForms() {
        assertTrue(sameSender("0170 9876543", "+49 170 9876543"))
        assertTrue(sameSender("DHL", "dhl "))
        assertFalse(sameSender("DHL", "DPD"))
        assertFalse(sameSender("0170 9876543", "0170 9876544"))
    }

    @Test
    fun theConversationMenuBlocksAndTheBannerUnblocks() {
        val blocker = MemoryBlockedNumbers()
        val (window, model) = open(blocker)
        model.openConversation(2)
        window.advance(0)
        window.renderFrame()
        assertFalse(window.shows("You blocked this number"))

        window.click("conversation-menu")
        window.advance(0)
        window.clickText("Block number")
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("Block Jonas Anders?"))
        assertTrue(blocker.list.isEmpty(), "asked first")
        window.click("confirm-action")
        window.advance(0)
        window.renderFrame()
        assertEquals(listOf("0170 9876543"), blocker.list)
        assertTrue(window.shows("You blocked this number"))

        // The menu now offers the way back.
        window.click("conversation-menu")
        window.advance(0)
        window.clickText("Unblock number")
        window.advance(0)
        window.renderFrame()
        assertTrue(blocker.list.isEmpty())
        assertFalse(window.shows("You blocked this number"))

        // And so does the banner.
        model.block(model.conversationOf(2)!!)
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("You blocked this number"))
        window.click("unblock")
        window.advance(0)
        window.renderFrame()
        assertTrue(blocker.list.isEmpty())
        assertFalse(window.shows("You blocked this number"))
    }

    @Test
    fun theListNamesBlockedSendersAndUnblocksThem() {
        val blocker = MemoryBlockedNumbers(listOf("+49 170 9876543", "+44 20 7946 0000"))
        val (window, model) = open(blocker)
        window.renderFrame()
        // The row of a blocked sender says so.
        assertTrue(window.shows("Blocked"))

        window.click("list-menu")
        window.advance(0)
        window.clickText("Blocked numbers")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(MessagesScreen.Blocked, model.nav.top)
        // A number with a conversation shows the name of its sender.
        assertTrue(window.shows("Jonas"))
        assertTrue(window.shows("+44 20 7946 0000"))

        window.click("unblock-0")
        window.advance(0)
        window.renderFrame()
        assertEquals(listOf("+44 20 7946 0000"), blocker.list)
        assertFalse(window.shows("Jonas"))
        window.click("unblock-0")
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("No numbers are blocked."))
    }

    @Test
    fun onlyTheDefaultAppOffersBlocking() {
        val blocker = MemoryBlockedNumbers(listOf("0170 9876543"))
        val (window, model) = open(blocker, isDefault = false)
        assertFalse(model.canBlock)
        // Another app may not even read the list.
        assertTrue(model.blocked.isEmpty())
        model.openConversation(2)
        window.advance(0)
        window.renderFrame()
        assertFalse(window.shows("You blocked this number"))
        model.block(model.conversationOf(2)!!)
        window.advance(0)
        assertEquals(listOf("0170 9876543"), blocker.list)
        model.showBlocked()
        assertTrue(model.nav.top is MessagesScreen.Thread)
    }

    @Test
    fun aGroupHasNoOneToBlock() {
        val blocker = MemoryBlockedNumbers()
        val (window, model) = open(blocker)
        model.openConversation(3)
        window.advance(0)
        window.renderFrame()
        if (window.find { it.key == "conversation-menu" }.isNotEmpty()) {
            window.click("conversation-menu")
            window.advance(0)
            assertFalse(window.shows("Block number"))
        }
        model.block(model.conversationOf(3)!!)
        window.advance(0)
        assertTrue(blocker.list.isEmpty())
    }
}
