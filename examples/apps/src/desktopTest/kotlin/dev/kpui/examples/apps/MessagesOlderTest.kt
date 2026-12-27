package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.ChatActions
import dev.kpui.examples.apps.messages.ChatCapture
import dev.kpui.examples.apps.messages.ChatMessages
import dev.kpui.examples.apps.messages.ChatNotice
import dev.kpui.examples.apps.messages.MESSAGES_PAGE
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.NoticeMessage
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S1 of APPS-ROADMAP.md: a conversation longer than what is read at once goes on as the user scrolls up. */
class MessagesOlderTest {
    private var host: HeadlessWindow? = null
    private val minute = 60_000L
    private val start = SampleDates.DEC_6_2026_NOON - 60 * 24 * 60 * minute

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    /** Conversation 4 with [count] messages more, one every ten minutes from [start] on. */
    private fun long(count: Int) = SampleMessages().also { store ->
        for (i in 0 until count) store.receive(4, message(i))
    }

    private fun message(i: Int, at: Long = start + i * 10 * minute) = Message("n$i", listOf(MessagePart.Text("Number $i.")), at, outgoing = i % 3 == 0)

    private fun open(store: SampleMessages): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates())
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        model.openConversation(4)
        window.advance(1000)
        window.renderFrame()
        return window to model
    }

    private fun HeadlessWindow.numbers(): Map<Int, Float> = window.find { it.isVisible && it.text?.startsWith("Number ") == true }
        .associate { it.text!!.removePrefix("Number ").removeSuffix(".").toInt() to it.bounds.top }

    private fun assertWhole(model: MessagesModel) {
        val ids = model.messages.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "none twice")
        assertEquals(model.messages.sortedBy { it.at }.map { it.id }, ids)
        val numbers = ids.filter { it.startsWith("n") }.map { it.drop(1).toInt() }
        assertEquals((numbers.first()..numbers.last()).toList(), numbers, "none left out")
    }

    @Test
    fun scrollingUpGoesOnToTheFirstMessageWithoutAJump() {
        val (window, model) = open(long(1700))
        assertEquals(MESSAGES_PAGE, model.messages.size, "only the latest at first")
        assertFalse(model.fromTheStart)
        var before = window.numbers()
        var steps = 0
        while (0 !in before && steps++ < 2000) {
            window.window.scroll(200f, 400f, 0f, -STEP)
            window.advance(0)
            window.renderFrame()
            val after = window.numbers()
            // Every line that stays in sight moved by the step (give or take whole pixels), also
            // when messages came in above it.
            for ((n, y) in after) before[n]?.let { assertTrue(abs(y - it - STEP) < 2f || model.fromTheStart, "$n went from $it to $y") }
            assertTrue(after.keys.any { it in before }, "the list jumped from ${before.keys} to ${after.keys}")
            before = after
        }
        assertTrue(0 in before, "the first message is reached after $steps steps: ${before.keys}")
        assertTrue(model.fromTheStart)
        assertEquals(1701, model.messages.size)
        assertWhole(model)
    }

    @Test
    fun aNewMessageLeavesNoGapInWhatWasReadBefore() {
        val store = long(1200)
        val (window, model) = open(store)
        model.loadOlder()
        window.advance(0)
        // The second page begins with the message the first one ended at.
        assertEquals(2 * MESSAGES_PAGE - 1, model.messages.size)
        val first = model.messages.first().id
        // More than a page of new ones: the latest page alone does not reach the old messages.
        for (i in 1200 until 1900) store.receive(4, message(i))
        window.advance(0)
        assertTrue(model.messages.any { it.id == first }, "what was scrolled to is still there")
        assertTrue(model.messages.any { it.id == "n1899" })
        assertWhole(model)
    }

    @Test
    fun messagesOfOneMomentAreAllThere() {
        val store = SampleMessages()
        // As a restored backup may have them: a page's edge falls into forty of the same moment.
        for (i in 0 until 800) store.receive(4, message(i, at = start + (i / 40) * minute))
        val (window, model) = open(store)
        model.loadOlder()
        window.advance(0)
        assertEquals(801, model.messages.size)
        assertEquals(801, model.messages.map { it.id }.toSet().size)
    }

    @Test
    fun aShortConversationIsWholeAtOnceAndShowsItsFirstDay() {
        val (window, model) = open(SampleMessages())
        assertTrue(model.fromTheStart)
        assertTrue(window.window.shows("Friday, 27 November"), "its day is above it")
    }

    @Test
    fun openedAgainItStartsWithItsLatestMessages() {
        val (window, model) = open(long(1200))
        model.loadOlder()
        window.advance(0)
        model.close()
        window.advance(1000)
        model.openConversation(4)
        window.advance(1000)
        window.renderFrame()
        assertEquals(MESSAGES_PAGE, model.messages.size)
    }

    @Test
    fun aCapturedChatFromBeforeThePageDoesNotHideWhatLiesBetween() = runBlocking {
        val store = SampleMessages()
        for (i in 0 until 700) store.receive(1, message(i, at = SampleDates.DEC_6_2026_NOON - (700 - i) * minute))
        val old = SampleDates.DEC_6_2026_NOON - 650 * minute - 1000
        val actions = object : ChatActions {
            override fun reply(key: String, text: String) = true
            override fun markRead(key: String) = true
        }
        val chats = ChatMessages(store, ChatCapture(), actions) { SampleDates.DEC_6_2026_NOON }
        assertEquals(1L, chats.take(ChatNotice("a", "Anna Berg", listOf(NoticeMessage("A chat", old, "Anna Berg", "+4915123456789")))))
        val latest = chats.messages(1)
        assertTrue(latest.none { it.chat }, "it waits for the messages after it")
        val older = chats.messagesBefore(1, latest.first().at)
        val at = older.indexOfFirst { it.chat }
        assertEquals("Number 49.", older[at - 1].text)
        assertEquals("Number 50.", older[at + 1].text)
    }

    private companion object {
        // Within the rows that the list keeps ready above what is in sight: a longer step lands
        // among rows whose heights are guesses.
        const val STEP = 100f
    }
}
