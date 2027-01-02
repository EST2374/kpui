package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Conversation
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.Person
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.conversationTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Color as SkColor
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/** S1 of APPS-ROADMAP.md: the phone's conversations and their SMS and MMS, read only. */
class MessagesTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(store: MessageStore = SampleMessages(), allowed: Boolean = true): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        if (!allowed) {
            window.answerRequests = { r ->
                if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Denied }) else r.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    /** A real picture, as an MMS would carry. */
    private fun picture(width: Int, height: Int): Image {
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(SkColor.makeRGB(80, 140, 200))
        return decodeImage(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun conversationsAreSortedByTheirLastMessage() = runBlocking {
        val conversations = SampleMessages().conversations()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), conversations.map { it.id })
        assertEquals("Anna Berg", conversations[0].title)
        assertEquals("Call me when you're back?", conversations[0].snippet)
        assertEquals("You: Running out of battery, see you at 6", conversations[1].snippet)
        assertTrue(conversations[2].group)
        assertEquals("+49 89 12345, Mia Schneider, Luca Romano", conversations[2].title)
    }

    @Test
    fun theListShowsTimesAsThePhonesAppsDo() {
        val (window, model) = open()
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("Call me when you're back?"))
        // Today the time, this week the weekday, before that the date.
        assertEquals("11:10", model.timeOf(dates.now() - 50 * 60_000L))
        assertTrue(window.shows("11:10"))
        assertTrue(window.shows("Sat"))
        assertTrue(window.shows("Thu"))
        assertTrue(window.shows("27 Nov"))
        assertTrue(window.shows("27 Oct"))
        assertEquals("27 Oct 2025", dates.shortDate(dates.day(dates.now()) - 405))
        assertEquals("Monday, 27 October 2025", dates.dayName(dates.day(dates.now()) - 405))
        // Anna's two unread.
        assertTrue(window.shows("2"))
    }

    @Test
    fun aThreadShowsSmsAndMmsWithTheirPicturesLoadedWhenShown() {
        val store = SampleMessages()
        val asked = ArrayList<String>()
        val counting = object : MessageStore by store {
            override suspend fun picture(key: String, maxSide: Int): Image? {
                asked += key
                return store.picture(key, maxSide)
            }
        }
        store.pictures["lake"] = picture(64, 48)
        val (window, model) = open(counting)
        assertEquals(emptyList(), asked, "the list loads no pictures")
        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Are we still on for Saturday?"))
        assertTrue(window.shows("Look where we ended up"))
        assertTrue(window.shows("Today"))
        assertTrue(window.shows("Friday, 4 December"))
        assertEquals(listOf("lake"), asked)
        window.advance(0)
        assertTrue("lake" in model.pictures)
        window.renderFrame()
        assertEquals(listOf("lake"), asked, "each picture is loaded once")
        // Back to the list, with the system's back.
        assertTrue(window.window.back())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertNull(model.open)
        assertTrue(window.shows("Search messages"))
    }

    @Test
    fun aConversationOpenedFromOutsideHasTheListBelowIt() {
        // U4: where a notification lands. Back goes to the list, then out of the app.
        val (window, model) = open()
        model.openConversation(3L)
        window.advance(0)
        assertTrue(window.shows("Grazie!"), "the conversation shows at once")
        assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(3L)), model.nav.stack)
        assertTrue(window.window.back())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertNull(model.open)
        assertTrue(window.shows("Search messages"))
        assertFalse(window.window.back(), "the list is the first screen: back leaves the app")
    }

    @Test
    fun theOpenConversationComesBackAfterAndroidDroppedTheApp() {
        // Issue #28: the activity made again has a new model; the conversation opens with its messages.
        val (window, model) = open()
        window.click("conversation-3")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val saver = model.stateSaver()
        window.dispose()

        val (again, restored) = open()
        saver.saveInto(restored.stateSaver())
        again.advance(0)
        assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(3L)), restored.nav.stack)
        assertTrue(again.shows("Grazie!"), "its messages are loaded")
        assertTrue(again.window.back())
        again.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(again.shows("Search messages"))
    }

    @Test
    fun groupsNameTheSenderAndFailedMessagesSaySo() {
        val (window, model) = open()
        window.click("conversation-3")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Mia Schneider"))
        assertTrue(window.shows("Luca Romano"))
        assertTrue(window.shows("Grazie!"))
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("conversation-2")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(2L, model.open?.id)
        assertTrue(window.shows("Not sent"))
    }

    @Test
    fun aNewMessageShowsInTheListAndTheOpenThread() {
        val store = SampleMessages()
        val (window, _) = open(store)
        window.click("conversation-2")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        store.receive(2, Message("new", listOf(MessagePart.Text("Battery's back, on my way")), dates.now() - 60_000L, outgoing = false))
        window.advance(0)
        assertTrue(window.shows("Battery's back, on my way"))
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // Jonas's conversation is now the newest.
        assertEquals("Battery's back, on my way", runBlocking { store.conversations() }.first().snippet)
        assertTrue(window.shows("Battery's back, on my way"))
    }

    @Test
    fun chatMessagesTheProvidersDoNotHaveAreNamed() {
        val now = dates.now()
        val store = object : MessageStore by SampleMessages() {
            // The thread's last message was an RCS chat: later than any message here.
            override suspend fun conversations() = listOf(Conversation(7, listOf(Person("+43 664 1", "Lena")), "", now - 60_000L))
            override suspend fun messages(id: Long) =
                listOf(Message("old", listOf(MessagePart.Text("An SMS from June")), now - 160 * 86_400_000L, outgoing = false))
        }
        val (window, _) = open(store)
        assertTrue(window.shows("Chat message"))
        window.click("conversation-7")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("An SMS from June"))
        assertTrue(window.shows("Later messages here were chat messages (RCS)."))
    }

    @Test
    fun aConversationIsAsOldAsItsNewestMessage() {
        val came = dates.now() - 20 * 3_600_000L
        val restore = dates.now()
        // A restore, or a draft, wrote into the thread now and left its text there.
        assertEquals(came, conversationTime(restore, came, "An SMS of yesterday", restored = null))
        // A restored picture leaves no text, as a chat message does; the restore's own note tells them apart.
        assertEquals(came, conversationTime(restore, came, "", restored = restore))
        // A chat message that came after the restore.
        assertEquals(restore + 90_000L, conversationTime(restore + 90_000L, came, "", restored = restore))
        assertEquals(restore, conversationTime(restore, came, "", restored = null))
        // The phone wrote a picture down a moment after it came.
        assertEquals(came, conversationTime(came + 5_000L, came, "", restored = null))
        // Nothing but chat messages.
        assertEquals(restore, conversationTime(restore, null, "", restored = null))
    }

    @Test
    fun nothingIsReadBeforeTheAppMay() {
        var read = 0
        val store = object : MessageStore by SampleMessages() {
            override suspend fun conversations(): List<Conversation> { read++; return emptyList() }
            override suspend fun messages(id: Long): List<Message> = emptyList()
        }
        val (window, model) = open(store, allowed = false)
        assertEquals(0, read)
        assertFalse(model.loaded)
        assertTrue(window.shows("Your messages"))
        assertTrue(window.shows("Allow"))
    }

    @Test
    fun deliveryOfSentMessagesComesFromTheStore() = runBlocking {
        val failed = SampleMessages().messages(2).last()
        assertTrue(failed.outgoing)
        assertEquals(Delivery.Failed, failed.delivery)
    }
}
